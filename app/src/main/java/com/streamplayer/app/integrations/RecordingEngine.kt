package com.streamplayer.app.integrations

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * MOTOR DE GRAVAÇÃO DE VERDADE (v2.3): grava o stream ao vivo num arquivo
 * `.ts` reproduzível no player do app, até [stopAtMs] ou até o usuário parar
 * (cancelamento da coroutine — o arquivo parcial continua válido).
 *
 * Dois formatos, detectados pela URL e confirmados pelo conteúdo:
 * - HLS (.m3u8): segue a media playlist ao vivo (master → melhor variante),
 *   baixa cada segmento novo uma única vez (número de sequência), na ordem,
 *   e concatena. Entende `#EXT-X-KEY` AES-128 (descriptografa), byte-range
 *   e `#EXT-X-MAP` (fMP4: o init segment entra uma vez no começo).
 * - MPEG-TS direto (.ts): grava os bytes do stream contínuo e RECONECTA se o
 *   servidor derrubar a conexão, até o fim da janela.
 *
 * Robustez: no começo, insiste por até 90s (painel lento/limite
 * de telas momentâneo não mata a gravação); no meio, tolera 2min
 * sem dados antes de encerrar com o parcial válido e o motivo registrado.
 * Segmento que falha após as retentativas é pulado (buraco curto) em vez de
 * perder a gravação inteira.
 */
class RecordingEngine(
    private val client: OkHttpClient = defaultClient(),
) {
    /** Resultado de uma gravação encerrada normalmente (fim da janela ou parcial válido). */
    data class Result(
        val bytesWritten: Long,
        val segments: Int,
        // "hls" | "ts"
        val format: String,
        // null = gravou até o fim; senão o motivo de ter parado antes (parcial válido).
        val interruptedReason: String?,
    )

    private class State(
        val startedAtMs: Long,
        val stopAtMs: Long,
    ) {
        var bytesWritten: Long = 0
        var segments: Int = 0
        var recordedDurationSec: Double = 0.0
        var lastProgressAtMs: Long = 0
        var firstFailureAtMs: Long = 0
        var lastDataAtMs: Long = startedAtMs

        /** Janela pedida em segundos (teto pra playlist fechada/VOD não gravar além). */
        val windowSec: Double get() = (stopAtMs - startedAtMs).coerceAtLeast(0) / MILLIS_PER_SECOND_D
    }

    /**
     * Grava [sourceUrl] em [targetPart] (trunca o arquivo: cada tentativa
     * começa limpa) até [stopAtMs]. [onProgress] recebe o total de bytes,
     * no máximo a cada 5s.
     * Lança [RecordingException] se nada válido foi gravado;
     * [CancellationException] se o usuário parar (parcial fica no arquivo).
     */
    suspend fun record(
        sourceUrl: String,
        targetPart: File,
        stopAtMs: Long,
        onProgress: suspend (Long) -> Unit = {},
    ): Result =
        withContext(Dispatchers.IO) {
            targetPart.parentFile?.mkdirs()
            val state = State(System.currentTimeMillis(), stopAtMs)
            FileOutputStream(targetPart, false).use { out ->
                if (isHlsUrl(sourceUrl)) {
                    recordHls(sourceUrl, null, null, out, state, onProgress)
                } else {
                    recordTs(sourceUrl, out, state, onProgress)
                }
            }
        }

    // ---------- HLS ----------

    @Suppress("ReturnCount", "CyclomaticComplexMethod") // saídas antecipadas claras de cada estado do stream
    private suspend fun recordHls(
        initialUrl: String,
        seedText: String?,
        seedBaseUrl: String?,
        out: FileOutputStream,
        state: State,
        onProgress: suspend (Long) -> Unit,
    ): Result {
        var playlistUrl = initialUrl
        var seed = seedText
        var nextSequence: Long? = null
        var mapWritten = false
        var masterSwitches = 0
        var playlistFailing = false
        val keyCache = mutableMapOf<String, ByteArray>()

        while (System.currentTimeMillis() < state.stopAtMs) {
            currentCoroutineContext().ensureActive()
            val fetched =
                try {
                    val result =
                        if (seed != null) {
                            seed!! to (seedBaseUrl ?: playlistUrl)
                        } else {
                            fetchPlaylist(playlistUrl)
                        }
                    seed = null
                    if (playlistFailing) {
                        playlistFailing = false
                        state.firstFailureAtMs = 0
                    }
                    result
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    seed = null
                    playlistFailing = true
                    if (failureExpired(state)) {
                        return interruptedOrThrow(state, "hls", e)
                    }
                    delay(RETRY_DELAY_MS)
                    continue
                }
            val (text, baseUrl) = fetched
            val parsed = HlsPlaylistParser.parse(text)

            if (parsed.variants.isNotEmpty()) {
                masterSwitches++
                if (masterSwitches > MAX_MASTER_SWITCHES) {
                    return interruptedOrThrow(state, "hls", RecordingException("Playlist HLS inválida do servidor."))
                }
                val best = parsed.variants.maxByOrNull { it.bandwidth } ?: parsed.variants.first()
                playlistUrl = resolveUrl(baseUrl, best.uri)
                continue
            }
            val media = parsed.media
            if (media == null || media.segments.isEmpty()) {
                if (media?.endList == true) {
                    return interruptedOrThrow(state, "hls", RecordingException("O servidor não mandou segmentos do canal."))
                }
                if (failureExpired(state)) {
                    return interruptedOrThrow(state, "hls", RecordingException("O servidor não mandou segmentos do canal."))
                }
                delay(RETRY_DELAY_MS)
                continue
            }

            if (media.mapUri != null && !mapWritten) {
                val initSegment =
                    HlsSegment(sequence = -1, uri = media.mapUri, durationSec = 0.0, byteRange = null, key = null)
                val initBytes = downloadSegmentWithRetries(initSegment, baseUrl, keyCache, state, out)
                if (initBytes != null) {
                    state.bytesWritten += initBytes
                    mapWritten = true
                }
            }

            val fresh = freshSegments(media, nextSequence)
            if (fresh.isEmpty()) {
                if (media.endList) break
                // Playlist congelada (servidor parou de gerar segmento novo):
                // encerra com o parcial em vez de esperar a janela inteira.
                if (System.currentTimeMillis() - state.lastDataAtMs >= STALL_TOLERANCE_MS) {
                    return interruptedOrThrow(state, "hls", RecordingException("O canal parou de mandar vídeo."))
                }
                delay(pollDelayMs(media.targetDurationSec, state))
                continue
            }

            var windowDone = false
            for (segment in fresh) {
                currentCoroutineContext().ensureActive()
                if (System.currentTimeMillis() >= state.stopAtMs) {
                    windowDone = true
                    break
                }
                if (media.endList && state.recordedDurationSec >= state.windowSec) {
                    windowDone = true
                    break
                }
                val written = downloadSegmentWithRetries(segment, baseUrl, keyCache, state, out)
                if (written != null) {
                    state.bytesWritten += written
                    state.segments++
                    state.recordedDurationSec += segment.durationSec
                    state.firstFailureAtMs = 0
                    state.lastDataAtMs = System.currentTimeMillis()
                } else if (failureExpired(state)) {
                    return interruptedOrThrow(state, "hls", RecordingException("O canal parou de mandar vídeo."))
                }
                nextSequence = segment.sequence + 1
                maybeProgress(state, onProgress)
            }
            if (windowDone) break
            if (media.endList) break
            delay(pollDelayMs(media.targetDurationSec, state))
        }
        if (state.bytesWritten == 0L) {
            throw RecordingException("Nada foi gravado: o canal não mandou vídeo na janela da gravação.")
        }
        return Result(state.bytesWritten, state.segments, "hls", null)
    }

    /** Segmentos ainda não gravados; na primeira leitura, começa perto da borda ao vivo. */
    private fun freshSegments(
        media: MediaPlaylist,
        nextSequence: Long?,
    ): List<HlsSegment> =
        if (nextSequence == null) {
            if (media.endList) {
                media.segments
            } else {
                media.segments.drop(maxOf(0, media.segments.size - LIVE_EDGE_SEGMENTS))
            }
        } else {
            media.segments.filter { it.sequence >= nextSequence }
        }

    /**
     * Baixa um segmento em streaming (segmento grande não estoura a memória da
     * TV box) com retentativas e ROLLBACK: se cair no meio, o arquivo volta
     * pra posição de antes da tentativa — nunca duplica pedaço. Devolve os
     * bytes gravados, ou null se o segmento foi pulado (buraco curto).
     */
    private suspend fun downloadSegmentWithRetries(
        segment: HlsSegment,
        baseUrl: String,
        keyCache: MutableMap<String, ByteArray>,
        state: State,
        out: FileOutputStream,
    ): Long? {
        var attempt = 0
        var lastError: Exception? = null
        while (attempt < SEGMENT_ATTEMPTS) {
            currentCoroutineContext().ensureActive()
            val startPosition = out.channel.position()
            try {
                val written = downloadSegmentTo(segment, baseUrl, keyCache, out)
                if (written == 0L) throw IOException("segmento vazio")
                out.flush()
                return written
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching {
                    out.channel.truncate(startPosition)
                    out.channel.position(startPosition)
                }
                lastError = e
                attempt++
                if (attempt < SEGMENT_ATTEMPTS) delay(RETRY_DELAY_MS)
            }
        }
        if (state.bytesWritten == 0L && failureExpired(state)) {
            throw RecordingException(friendlyError(lastError), 0)
        }
        return null
    }

    /** Baixa (e descriptografa, se for o caso) um segmento direto pro arquivo. */
    private fun downloadSegmentTo(
        segment: HlsSegment,
        baseUrl: String,
        keyCache: MutableMap<String, ByteArray>,
        out: FileOutputStream,
    ): Long {
        val url = resolveUrl(baseUrl, segment.uri)
        val builder =
            Request
                .Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .get()
        segment.byteRange?.let { range ->
            val parts = range.split("@")
            val length = parts.getOrNull(0)?.toLongOrNull()
            val offset = parts.getOrNull(1)?.toLongOrNull() ?: 0L
            if (length != null && length > 0) {
                builder.header("Range", "bytes=$offset-${offset + length - 1}")
            }
        }
        return client.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("resposta vazia")
            val key = segment.key
            val input =
                when {
                    key == null || key.method.equals("NONE", ignoreCase = true) -> body.byteStream()
                    key.method.equals("AES-128", ignoreCase = true) ->
                        CipherInputStream(body.byteStream(), cipherFor(key, baseUrl, keyCache, segment.sequence))
                    else -> throw RecordingException("Este canal usa proteção ${key.method}, que não dá pra gravar.")
                }
            input.use { stream ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                var written = 0L
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    out.write(buffer, 0, read)
                    written += read
                }
                written
            }
        }
    }

    /** Cipher AES-128 do HLS: chave da URI do `#EXT-X-KEY`, IV explícito ou o nº de sequência. */
    private fun cipherFor(
        key: HlsKey,
        baseUrl: String,
        keyCache: MutableMap<String, ByteArray>,
        sequence: Long,
    ): Cipher {
        val keyUri = key.uri ?: throw RecordingException("Playlist criptografada sem endereço da chave.")
        val keyUrl = resolveUrl(baseUrl, keyUri)
        val keyBytes =
            keyCache.getOrPut(keyUrl) {
                val req =
                    Request
                        .Builder()
                        .url(keyUrl)
                        .header("User-Agent", USER_AGENT)
                        .get()
                        .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} ao buscar a chave")
                    resp.body?.bytes() ?: throw IOException("chave vazia")
                }
            }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(ivBytes(key.ivHex, sequence)))
        return cipher
    }

    private fun ivBytes(
        ivHex: String?,
        sequence: Long,
    ): ByteArray {
        val iv = ByteArray(IV_BYTES)
        if (!ivHex.isNullOrBlank()) {
            val hex = ivHex.removePrefix("0x").removePrefix("0X").padStart(IV_BYTES * 2, '0')
            for (i in 0 until IV_BYTES) {
                iv[i] = hex.substring(i * 2, i * 2 + 2).toInt(HEX_RADIX).toByte()
            }
        } else {
            var value = sequence
            for (i in IV_BYTES - 1 downTo 0) {
                iv[i] = (value and BYTE_MASK).toByte()
                value = value ushr BITS_PER_BYTE
            }
        }
        return iv
    }

    /** Baixa a playlist e devolve texto + URL final (base pros endereços relativos). */
    private fun fetchPlaylist(url: String): Pair<String, String> {
        val req =
            Request
                .Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val text = resp.body?.string() ?: throw IOException("resposta vazia")
            if (!text.contains("#EXTM3U")) {
                throw RecordingException("O servidor não devolveu a playlist do canal (pode ser limite de telas).")
            }
            text to resp.request.url.toString()
        }
    }

    // ---------- MPEG-TS direto ----------

    @Suppress("ReturnCount") // idem: cada saída é um estado do stream
    private suspend fun recordTs(
        sourceUrl: String,
        out: FileOutputStream,
        state: State,
        onProgress: suspend (Long) -> Unit,
    ): Result {
        var lastError: Exception? = null
        while (System.currentTimeMillis() < state.stopAtMs) {
            currentCoroutineContext().ensureActive()
            try {
                val req =
                    Request
                        .Builder()
                        .url(sourceUrl)
                        .header("User-Agent", USER_AGENT)
                        .get()
                        .build()
                val response = client.newCall(req).execute()
                val contentType = response.header("Content-Type")?.lowercase() ?: ""
                if (contentType.contains("mpegurl")) {
                    // A URL parecia TS, mas o servidor mandou HLS: segue como HLS.
                    val text =
                        response.use { resp ->
                            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                            resp.body?.string() ?: throw IOException("resposta vazia")
                        }
                    return recordHls(sourceUrl, text, response.request.url.toString(), out, state, onProgress)
                }
                val bytesBefore = state.bytesWritten
                response.use { resp ->
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                    val body = resp.body ?: throw IOException("resposta vazia")
                    copyStream(body.byteStream(), out, state, onProgress)
                }
                // Servidor fechou o stream: se ainda há janela, reconecta e continua o arquivo.
                if (state.bytesWritten == bytesBefore && failureExpired(state)) {
                    return interruptedOrThrow(state, "ts", RecordingException("O canal não mandou vídeo."))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                if (failureExpired(state)) {
                    return interruptedOrThrow(state, "ts", e)
                }
            }
            if (System.currentTimeMillis() < state.stopAtMs) {
                delay(RECONNECT_DELAY_MS)
            }
        }
        if (state.bytesWritten == 0L) {
            throw RecordingException(friendlyError(lastError), 0)
        }
        return Result(state.bytesWritten, state.segments, "ts", null)
    }

    /** Copia o stream contínuo até o fim da janela, conferindo parar/fim a cada bloco. */
    private suspend fun copyStream(
        input: java.io.InputStream,
        out: FileOutputStream,
        state: State,
        onProgress: suspend (Long) -> Unit,
    ) {
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        while (System.currentTimeMillis() < state.stopAtMs) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            out.write(buffer, 0, read)
            state.bytesWritten += read
            state.segments = 1
            state.firstFailureAtMs = 0
            state.lastDataAtMs = System.currentTimeMillis()
            maybeProgress(state, onProgress)
        }
        out.flush()
    }

    // ---------- Apoio ----------

    /** Marca o início da falha e diz se a tolerância (começo/meio) já estourou. */
    private fun failureExpired(state: State): Boolean {
        val now = System.currentTimeMillis()
        if (state.firstFailureAtMs == 0L) state.firstFailureAtMs = now
        val tolerance = if (state.bytesWritten == 0L) START_GRACE_MS else STALL_TOLERANCE_MS
        return now - state.firstFailureAtMs >= tolerance || now >= state.stopAtMs
    }

    /** Com bytes válidos, encerra com o parcial; sem nada, falha de verdade. */
    private fun interruptedOrThrow(
        state: State,
        format: String,
        cause: Exception?,
    ): Result {
        if (state.bytesWritten == 0L) {
            throw RecordingException(friendlyError(cause), 0)
        }
        return Result(state.bytesWritten, state.segments, format, friendlyError(cause))
    }

    private suspend fun maybeProgress(
        state: State,
        onProgress: suspend (Long) -> Unit,
    ) {
        val now = System.currentTimeMillis()
        if (now - state.lastProgressAtMs >= PROGRESS_INTERVAL_MS) {
            state.lastProgressAtMs = now
            onProgress(state.bytesWritten)
        }
    }

    private fun pollDelayMs(
        targetDurationSec: Double,
        state: State,
    ): Long {
        val half = (targetDurationSec * MILLIS_PER_SECOND_D / 2).toLong()
        val wanted = half.coerceIn(POLL_MIN_MS, POLL_MAX_MS)
        val remaining = (state.stopAtMs - System.currentTimeMillis()).coerceAtLeast(0)
        return minOf(wanted, remaining)
    }

    companion object {
        const val USER_AGENT: String = "XProPlayer/2.3 (Android; ExoPlayer)"
        private const val MILLIS_PER_SECOND_D: Double = 1000.0
        private const val START_GRACE_MS: Long = 90_000
        private const val STALL_TOLERANCE_MS: Long = 120_000
        private const val RETRY_DELAY_MS: Long = 3_000
        private const val RECONNECT_DELAY_MS: Long = 2_000
        private const val PROGRESS_INTERVAL_MS: Long = 5_000
        private const val POLL_MIN_MS: Long = 1_000
        private const val POLL_MAX_MS: Long = 4_000
        private const val LIVE_EDGE_SEGMENTS: Int = 3
        private const val SEGMENT_ATTEMPTS: Int = 3
        private const val MAX_MASTER_SWITCHES: Int = 2
        private const val COPY_BUFFER_BYTES: Int = 64 * 1024
        private const val IV_BYTES: Int = 16
        private const val HEX_RADIX: Int = 16
        private const val BYTE_MASK: Long = 0xFF
        private const val BITS_PER_BYTE: Int = 8
        private const val CONNECT_TIMEOUT_SEC: Long = 15
        private const val READ_TIMEOUT_SEC: Long = 30

        fun defaultClient(): OkHttpClient =
            OkHttpClient
                .Builder()
                .connectTimeout(CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
                .readTimeout(READ_TIMEOUT_SEC, TimeUnit.SECONDS)
                .build()

        /** A URL parece playlist HLS? (O conteúdo confirma depois, nos dois caminhos.) */
        fun isHlsUrl(url: String): Boolean {
            val path = url.substringBefore('?').lowercase()
            return path.endsWith(".m3u8") || path.contains(".m3u8/")
        }

        /** Endereço relativo da playlist resolvido contra a URL final dela. */
        fun resolveUrl(
            baseUrl: String,
            uri: String,
        ): String =
            when {
                uri.startsWith("http://") || uri.startsWith("https://") -> uri
                else -> baseUrl.toHttpUrlOrNull()?.resolve(uri)?.toString() ?: uri
            }

        /** Erro de rede/servidor traduzido pra pessoa, em pt-BR. */
        fun friendlyError(cause: Exception?): String =
            when {
                cause is RecordingException -> cause.message ?: "Não foi possível gravar."
                cause?.message?.contains("HTTP 401") == true || cause?.message?.contains("HTTP 403") == true ->
                    "O servidor recusou a gravação (login ou limite de telas do plano)."
                cause?.message?.contains("HTTP 404") == true ->
                    "O servidor não encontrou este canal pra gravar."
                cause?.message?.startsWith("HTTP ") == true ->
                    "O servidor respondeu com erro (${cause.message})."
                cause is java.net.SocketTimeoutException ->
                    "O servidor demorou demais pra responder."
                cause is java.net.UnknownHostException ->
                    "Sem conexão com o servidor (confira a internet)."
                else -> "A conexão com o canal caiu durante a gravação."
            }
    }
}

/** Falha de gravação já em pt-BR, com quantos bytes válidos foram gravados antes. */
class RecordingException(
    message: String,
    val bytesWritten: Long = 0,
) : IOException(message)

/** Chave de criptografia vigente pros segmentos seguintes da playlist. */
internal data class HlsKey(
    val method: String,
    val uri: String?,
    val ivHex: String?,
)

/** Um segmento da media playlist, já com o número de sequência absoluto. */
internal data class HlsSegment(
    val sequence: Long,
    val uri: String,
    val durationSec: Double,
    val byteRange: String?,
    val key: HlsKey?,
)

/** Media playlist parseada (segmentos na ordem, com sequência absoluta). */
internal data class MediaPlaylist(
    val targetDurationSec: Double,
    val segments: List<HlsSegment>,
    val endList: Boolean,
    val mapUri: String?,
)

/** Variante de uma master playlist (qualidade/bandwidth). */
internal data class MasterVariant(
    val bandwidth: Long,
    val uri: String,
)

/** Playlist parseada: ou é master (variantes) ou é media (segmentos). */
internal data class ParsedPlaylist(
    val variants: List<MasterVariant>,
    val media: MediaPlaylist?,
)

/** Parser de playlist HLS (master e media) — só o que a gravação precisa. */
internal object HlsPlaylistParser {
    private val attributeRegex = Regex("""([A-Z0-9-]+)=("[^"]*"|[^,]*)""")
    private const val DEFAULT_TARGET_DURATION_SEC: Double = 6.0

    fun parse(text: String): ParsedPlaylist {
        var targetDuration = DEFAULT_TARGET_DURATION_SEC
        var mediaSequence = 0L
        var endList = false
        var mapUri: String? = null
        var pendingDuration = 0.0
        var pendingByteRange: String? = null
        var pendingKey: HlsKey? = null
        var pendingBandwidth: Long? = null
        var nextByteOffset = 0L
        val rawSegments = mutableListOf<HlsSegment>()
        val variants = mutableListOf<MasterVariant>()

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXT-X-TARGETDURATION:") ->
                    targetDuration = line.substringAfter(':').toDoubleOrNull() ?: targetDuration
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") ->
                    mediaSequence = line.substringAfter(':').toLongOrNull() ?: 0L
                line.startsWith("#EXT-X-ENDLIST") -> endList = true
                line.startsWith("#EXT-X-MAP:") ->
                    mapUri = attributes(line)["URI"]
                line.startsWith("#EXT-X-KEY:") -> {
                    val attrs = attributes(line)
                    val method = attrs["METHOD"] ?: "NONE"
                    pendingKey =
                        if (method.equals("NONE", ignoreCase = true)) {
                            null
                        } else {
                            HlsKey(method, attrs["URI"], attrs["IV"])
                        }
                }
                line.startsWith("#EXT-X-STREAM-INF:") ->
                    pendingBandwidth = attributes(line)["BANDWIDTH"]?.toLongOrNull() ?: 0L
                line.startsWith("#EXTINF:") ->
                    pendingDuration = line.substringAfter(':').substringBefore(',').toDoubleOrNull() ?: 0.0
                line.startsWith("#EXT-X-BYTERANGE:") -> {
                    val range = line.substringAfter(':').trim()
                    val length = range.substringBefore('@').toLongOrNull() ?: 0L
                    val offset = range.substringAfter('@', "").toLongOrNull() ?: nextByteOffset
                    pendingByteRange = "$length@$offset"
                    nextByteOffset = offset + length
                }
                line.startsWith("#") -> Unit
                pendingBandwidth != null -> {
                    variants += MasterVariant(pendingBandwidth ?: 0L, line)
                    pendingBandwidth = null
                }
                else -> {
                    rawSegments +=
                        HlsSegment(
                            sequence = mediaSequence + rawSegments.size,
                            uri = line,
                            durationSec = pendingDuration,
                            byteRange = pendingByteRange,
                            key = pendingKey,
                        )
                    pendingDuration = 0.0
                    pendingByteRange = null
                }
            }
        }
        val media =
            if (variants.isEmpty()) {
                MediaPlaylist(targetDuration, rawSegments, endList, mapUri)
            } else {
                null
            }
        return ParsedPlaylist(variants, media)
    }

    private fun attributes(line: String): Map<String, String> =
        attributeRegex
            .findAll(line.substringAfter(':', ""))
            .associate { match ->
                match.groupValues[1] to match.groupValues[2].trim().removeSurrounding("\"")
            }
}
