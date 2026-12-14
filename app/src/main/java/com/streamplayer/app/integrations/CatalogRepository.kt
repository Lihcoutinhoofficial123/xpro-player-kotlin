package com.streamplayer.app.integrations

import android.util.Base64
import android.util.Log
import com.streamplayer.app.integrations.db.AppDb
import com.streamplayer.app.integrations.db.SeriesCacheEntity
import com.streamplayer.core.AccountSource
import com.streamplayer.core.AccountsPolicy
import com.streamplayer.core.ListLinkParser
import com.streamplayer.core.M3uClassifier
import com.streamplayer.core.M3uEntry
import com.streamplayer.core.M3uParser
import com.streamplayer.core.SeriesCacheEntry
import com.streamplayer.core.SeriesCachePolicy
import com.streamplayer.core.SlimEpisode
import com.streamplayer.core.StreamClassifier
import com.streamplayer.core.StreamKind
import com.streamplayer.core.TitleCleaner
import com.streamplayer.core.XmltvGuide
import com.streamplayer.core.XmltvParser
import com.streamplayer.core.XtreamUrls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import retrofit2.Retrofit
import java.util.concurrent.TimeUnit

/**
 * Repositório do catálogo: autenticação, categorias, listas, detalhes,
 * EPG curto (base64 do painel) e XMLTV completo, com o cache de episódios do wp_serc.
 *
 * v2.3 — TRÊS fontes no mesmo catálogo: Xtream (padrão), Stalker (portal+MAC)
 * e M3U genérico (link sem credencial, texto colado ou arquivo). As funções
 * de seção (liveCategories/liveStreams/…) despacham pelo tipo da sessão e
 * devolvem os MESMOS DTOs, então grades/player/favoritos não mudam. A URL de
 * reprodução de cada item sai de [resolvePlayUrl]/[directPlayUrl] — sempre
 * da conta de origem do item (duas listas ao mesmo tempo).
 *
 * DESEMPENHO (v2): o corpo da resposta é lido em Dispatchers.IO e a
 * decodificação JSON roda em Dispatchers.Default, DIRETO da String pros DTOs —
 * nada de árvore JsonElement nem parsing na main thread (causa do travamento
 * da v1 com catálogos grandes).
 */
@Suppress("TooManyFunctions") // Fachada única da frente (três fontes/duas listas): dividir espalharia o estado.
class CatalogRepository(
    private val db: AppDb,
    private val cacheDir: java.io.File,
    httpClient: OkHttpClient = defaultHttp(),
) {
    internal val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
        }
    private val api: XtreamApi =
        Retrofit
            .Builder()
            .baseUrl("http://localhost/") // base fictícia: todas as chamadas usam @Url absoluta
            .client(httpClient)
            .build()
            .create(XtreamApi::class.java)
    private val rawClient = httpClient

    /** Cliente do portal Stalker (token reaproveitado entre chamadas). */
    private val stalker = StalkerClient(httpClient)

    /** Serializa o carregamento de fontes M3U/Stalker (categorias+itens em paralelo). */
    private val sourceMutex = Mutex()

    /** Corpo cru da URL, lido fora da main thread. */
    private suspend fun fetchText(url: String): String =
        withContext(Dispatchers.IO) {
            api.get(url).use { it.string() }
        }

    /** Decodificação JSON fora da main thread (catálogos têm dezenas de milhares de itens). */
    internal suspend inline fun <reified T> decode(text: String): T =
        withContext(Dispatchers.Default) {
            json.decodeFromString<T>(text)
        }

    // ---------- Cache offline-first do catálogo (ARQUIVOS, v2.2) ----------
    //
    // Causa provada do "não abre mais": o JSON cru das listas ia pra uma
    // coluna do Room sem teto. Gravar funcionava; LER a linha gigante
    // estourava o CursorWindow (~2 MB) com SQLiteBlobTooBigException fora de
    // qualquer proteção — a 1ª sessão gravava, as seguintes crashavam ao
    // entrar, até limpar os dados. Agora o cache é arquivo em disco (sem
    // limite de linha), escrita atômica, leitura protegida que se autocura:
    // arquivo ilegível é apagado e a rede assume. As linhas antigas do Room
    // nunca mais são lidas (limpas uma vez na abertura).

    private fun cacheFile(
        accountKey: String,
        section: String,
    ): java.io.File {
        val digest =
            java.security.MessageDigest
                .getInstance("SHA-256")
                .digest(accountKey.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
                .take(HASH_PREFIX_CHARS)
        return java.io.File(cacheDir, "$digest-$section.json")
    }

    /** Lista cacheada de uma seção (live_items, movie_items…), ou vazia se não houver cache. */
    internal suspend inline fun <reified T> cachedList(
        accountKey: String,
        section: String,
    ): List<T> {
        val file = cacheFile(accountKey, section)
        val text =
            withContext(Dispatchers.IO) {
                runCatching { if (file.exists()) file.readText() else null }.getOrNull()
            } ?: return emptyList()
        return runCatching { decode<List<T>>(text) }
            .onFailure {
                // Cache corrompido se autocura: apaga e segue pra rede.
                withContext(Dispatchers.IO) { runCatching { file.delete() } }
            }.getOrDefault(emptyList())
    }

    suspend fun cachedCategories(
        accountKey: String,
        section: String,
    ): List<CategoryDto> = cachedList(accountKey, section)

    private suspend fun storeList(
        accountKey: String,
        section: String,
        text: String,
    ) {
        withContext(Dispatchers.IO) {
            runCatching {
                cacheDir.mkdirs()
                val target = cacheFile(accountKey, section)
                val tmp = java.io.File(cacheDir, target.name + ".tmp")
                tmp.writeText(text)
                if (!tmp.renameTo(target)) {
                    target.writeText(text)
                    tmp.delete()
                }
            }
        }
    }

    // ---------- Autenticação (com a tentativa http herdada do APK atual) ----------

    suspend fun authenticate(
        hostInput: String,
        user: String,
        pass: String,
    ): Result<Session> {
        // v2.3 — fontes não-Xtream entram pelo MESMO botão Entrar:
        // conta salva Stalker/M3U (host codificado), link M3U genérico sem
        // credencial e texto M3U colado no campo do servidor.
        val hostTrim = hostInput.trim()
        when (AccountsPolicy.sourceOf(hostTrim)) {
            AccountSource.STALKER -> return authenticateStalker(AccountsPolicy.stalkerPortal(hostTrim), user)
            AccountSource.M3U_URL -> return authenticateM3uUrl(AccountsPolicy.m3uPlaylistUrl(hostTrim))
            AccountSource.M3U_LOCAL -> return openLocalM3u(AccountsPolicy.m3uLocalHash(hostTrim))
            AccountSource.XTREAM -> Unit
        }
        if (ListLinkParser.isGenericPlaylistUrl(hostTrim)) return authenticateM3uUrl(hostTrim)
        if (ListLinkParser.isGenericPlaylistUrl(user.trim())) return authenticateM3uUrl(user.trim())
        if (ListLinkParser.looksLikeM3uText(hostInput)) return importM3uText(hostInput)
        // M3U COMPLETO (v2): se o campo do servidor (ou o do usuário) for o link
        // da lista (get.php?username=…&password=…), extrai host/usuário/senha —
        // mesma lógica do parseListLink da Roku, no :core com testes.
        val fromLink = ListLinkParser.resolve(hostInput, user, pass)
        val effHost: String
        val effUser: String
        val effPass: String
        if (fromLink != null) {
            if (fromLink.user.isEmpty() || fromLink.pass.isEmpty()) {
                return Result.failure(
                    CleanMessageException("Esse link não traz usuário e senha. Confira o link da lista ou entre com servidor, usuário e senha."),
                )
            }
            effHost = fromLink.host
            effUser = fromLink.user
            effPass = fromLink.pass
        } else {
            effHost = hostInput
            effUser = user.trim()
            effPass = pass.trim()
        }
        val normalized = XtreamUrls.normalizeHostInput(effHost)
        if (normalized.isEmpty()) {
            return Result.failure(CleanMessageException("Informe o servidor da sua lista."))
        }
        var lastError: Throwable? = null
        for (candidate in XtreamUrls.hostCandidates(normalized)) {
            try {
                val auth = decode<AuthResponse>(fetchText(XtreamUrls.apiBase(candidate, effUser, effPass)))
                if (auth.userInfo?.auth == 1) {
                    // Vencimento da conta (v2.3): exp_date do user_info.
                    val exp = XtreamUrls.parseExpDateEpochSeconds(auth.userInfo.expDate)
                    return Result.success(Session(candidate, effUser, effPass, AccountSource.XTREAM, exp))
                }
                // O servidor respondeu e recusou: não adianta tentar o outro esquema.
                return Result.failure(
                    CleanMessageException("O servidor recusou o login. Confira usuário e senha — ou se a lista venceu, fale com o fornecedor."),
                )
            } catch (t: CleanMessageException) {
                return Result.failure(t)
            } catch (t: Throwable) {
                lastError = t
            }
        }
        return Result.failure(lastError ?: CleanMessageException("Não foi possível conectar. Tente de novo."))
    }

    suspend fun authInfo(session: Session): AuthResponse? {
        if (session.sourceKind != AccountSource.XTREAM) return null
        return runCatching {
            decode<AuthResponse>(fetchText(XtreamUrls.apiBase(session.host, session.user, session.pass)))
        }.getOrNull()
    }

    // ---------- Listas ----------

    private suspend inline fun <reified T> actionList(
        session: Session,
        action: String,
        cacheSection: String,
        extra: Map<String, String> = emptyMap(),
    ): List<T> {
        val text = fetchText(XtreamUrls.actionUrl(session.host, session.user, session.pass, action, extra))
        val decoded =
            runCatching { decode<List<T>>(text) }
                .onFailure { Log.e("XPro", "Falha decodificando $action", it) }
                .getOrDefault(emptyList())
        // Alimenta o cache offline-first (arquivo): a próxima abertura é instantânea.
        if (decoded.isNotEmpty()) {
            storeList(
                com.streamplayer.app.integrations.db
                    .accountKeyOf(session.host, session.user),
                cacheSection,
                text,
            )
        }
        return decoded
    }

    suspend fun liveCategories(s: Session): List<CategoryDto> =
        when (s.sourceKind) {
            AccountSource.XTREAM -> actionList(s, "get_live_categories", "live_cats")
            AccountSource.STALKER -> stalkerCategories(s, "live")
            AccountSource.M3U_URL, AccountSource.M3U_LOCAL -> m3uCatalog(s).liveCategories
        }

    suspend fun vodCategories(s: Session): List<CategoryDto> =
        when (s.sourceKind) {
            AccountSource.XTREAM -> actionList(s, "get_vod_categories", "movie_cats")
            AccountSource.STALKER -> stalkerCategories(s, "movie")
            AccountSource.M3U_URL, AccountSource.M3U_LOCAL -> m3uCatalog(s).movieCategories
        }

    suspend fun seriesCategories(s: Session): List<CategoryDto> =
        when (s.sourceKind) {
            AccountSource.XTREAM -> actionList(s, "get_series_categories", "series_cats")
            AccountSource.STALKER -> stalkerCategories(s, "series")
            AccountSource.M3U_URL, AccountSource.M3U_LOCAL -> m3uCatalog(s).seriesCategories
        }

    suspend fun liveStreams(s: Session): List<LiveStreamDto> =
        when (s.sourceKind) {
            AccountSource.XTREAM -> actionList(s, "get_live_streams", "live_items")
            AccountSource.STALKER -> stalkerLive(s)
            AccountSource.M3U_URL, AccountSource.M3U_LOCAL -> m3uCatalog(s).live
        }

    suspend fun vodStreams(s: Session): List<VodStreamDto> =
        when (s.sourceKind) {
            AccountSource.XTREAM -> actionList(s, "get_vod_streams", "movie_items")
            AccountSource.STALKER -> stalkerMovies(s)
            AccountSource.M3U_URL, AccountSource.M3U_LOCAL -> m3uCatalog(s).movies
        }

    suspend fun seriesList(s: Session): List<SeriesItemDto> =
        when (s.sourceKind) {
            AccountSource.XTREAM -> actionList(s, "get_series", "series_items")
            AccountSource.STALKER -> stalkerSeries(s)
            AccountSource.M3U_URL, AccountSource.M3U_LOCAL -> m3uCatalog(s).series
        }

    suspend fun vodInfo(
        s: Session,
        vodId: String,
    ): VodInfoResponse? {
        if (s.sourceKind != AccountSource.XTREAM) return synthesizedVodInfo(s, vodId)
        return runCatching {
            decode<VodInfoResponse>(
                fetchText(XtreamUrls.actionUrl(s.host, s.user, s.pass, "get_vod_info", mapOf("vod_id" to vodId))),
            )
        }.getOrNull()
    }

    // ---------- Séries: detalhe com cache rápido de episódios ----------

    /**
     * Temporadas da série vindas do CACHE (instantâneo) ou null.
     * v2: lê SÓ a linha da série (getByKey) — na v1 lia e decodificava o cache
     * INTEIRO a cada abertura de série.
     */
    suspend fun cachedSeriesSeasons(
        s: Session,
        seriesId: String,
    ): Map<String, List<SlimEpisode>>? {
        // Leitura protegida (v2.2): falha do banco = sem cache, nunca crash.
        val entity =
            runCatching { db.seriesCache().getByKey(SeriesCachePolicy.key(seriesId)) }
                .onFailure { runCatching { db.seriesCache().delete(SeriesCachePolicy.key(seriesId)) } }
                .getOrNull() ?: return null
        val entry = SeriesCacheEntry(entity.recordedAtMs, entity.host, entity.user, decodeSeasons(entity.seasonsJson))
        val now = System.currentTimeMillis()
        return if (SeriesCachePolicy.isFresh(entry, now) && SeriesCachePolicy.visibleFor(entry, s.host, s.user)) {
            entry.seasons
        } else {
            null
        }
    }

    /** Busca o detalhe no servidor e grava o cache enxuto de episódios. */
    suspend fun fetchSeriesInfo(
        s: Session,
        seriesId: String,
    ): SeriesInfoResponse? {
        if (s.sourceKind != AccountSource.XTREAM) return sourceSeriesInfo(s, seriesId)
        val info =
            runCatching {
                decode<SeriesInfoResponse>(
                    fetchText(XtreamUrls.actionUrl(s.host, s.user, s.pass, "get_series_info", mapOf("series_id" to seriesId))),
                )
            }.getOrNull() ?: return null

        val slim: Map<String, List<SlimEpisode>> =
            info.episodes.mapValues { (_, episodes) ->
                episodes.map { ep ->
                    SlimEpisode(
                        name = ep.title.ifEmpty { "Episódio ${ep.episodeNum}" },
                        url = XtreamUrls.seriesUrl(s.host, s.user, s.pass, ep.id, ep.containerExtension),
                    )
                }
            }
        val now = System.currentTimeMillis()
        // Gravar o cache é melhor-esforço (v2.2): falha aqui nunca derruba a
        // abertura da série. Poda com METADADOS apenas (sem decodificar o
        // JSON de todas as séries).
        runCatching {
            val metas = db.seriesCache().metaAll()
            val metaMap =
                metas.associate { m ->
                    m.cacheKey to SeriesCacheEntry(m.recordedAtMs, m.host, m.user, emptyMap())
                }
            val pruned = SeriesCachePolicy.put(metaMap, seriesId, SeriesCacheEntry(now, s.host, s.user, slim))
            for (m in metas) {
                if (m.cacheKey !in pruned) db.seriesCache().delete(m.cacheKey)
            }
            db.seriesCache().put(
                SeriesCacheEntity(SeriesCachePolicy.key(seriesId), s.host, s.user, now, encodeSeasons(slim)),
            )
        }
        return info
    }

    private val seasonsSerializer =
        kotlinx.serialization.builtins.MapSerializer(
            kotlinx.serialization.serializer<String>(),
            kotlinx.serialization.builtins.ListSerializer(SeasonEpDto.serializer()),
        )

    private fun encodeSeasons(seasons: Map<String, List<SlimEpisode>>): String {
        val dto = seasons.mapValues { (_, eps) -> eps.map { SeasonEpDto(it.name, it.url) } }
        return json.encodeToString(seasonsSerializer, dto)
    }

    private fun decodeSeasons(raw: String): Map<String, List<SlimEpisode>> =
        runCatching {
            json
                .decodeFromString(seasonsSerializer, raw)
                .mapValues { (_, eps) -> eps.map { SlimEpisode(it.name, it.url) } }
        }.getOrDefault(emptyMap())

    @kotlinx.serialization.Serializable
    private data class SeasonEpDto(
        val name: String,
        val url: String,
    )

    // ---------- EPG ----------

    /** EPG curto do painel (títulos em base64) — "agora/seguinte" rápido por canal. */
    suspend fun shortEpg(
        s: Session,
        streamId: String,
        limit: Int = 6,
    ): List<ShortEpgResponse.ShortEpgItem> {
        when (s.sourceKind) {
            AccountSource.STALKER -> {
                ensurePlayableRegistry(s)
                val portalChannelId = playableEntry(s, "live", streamId)?.portalId?.ifEmpty { streamId } ?: streamId
                return stalker
                    .shortEpg(AccountsPolicy.stalkerPortal(s.host), s.user, portalChannelId, limit)
                    .map {
                        ShortEpgResponse.ShortEpgItem(
                            title = it.title,
                            description = it.description,
                            startTimestamp = it.startTimestamp,
                            stopTimestamp = it.stopTimestamp,
                        )
                    }
            }
            AccountSource.M3U_URL, AccountSource.M3U_LOCAL -> return m3uShortEpg(s, streamId, limit)
            AccountSource.XTREAM -> Unit
        }
        val resp =
            runCatching {
                decode<ShortEpgResponse>(
                    fetchText(
                        XtreamUrls.actionUrl(s.host, s.user, s.pass, "get_short_epg", mapOf("stream_id" to streamId, "limit" to limit.toString())),
                    ),
                )
            }.getOrNull() ?: return emptyList()
        return resp.listings.map { item ->
            item.copy(title = decodeB64(item.title), description = decodeB64(item.description))
        }
    }

    private fun decodeB64(value: String?): String {
        if (value.isNullOrEmpty()) return ""
        return runCatching { String(Base64.decode(value, Base64.DEFAULT), Charsets.UTF_8) }
            .getOrDefault(value)
    }

    /** Guia completo XMLTV do painel, parseado pelo núcleo puro. */
    suspend fun fullGuide(s: Session): XmltvGuide? {
        if (s.sourceKind == AccountSource.M3U_URL || s.sourceKind == AccountSource.M3U_LOCAL) {
            val epgUrl = m3uCatalog(s).epgUrl
            if (epgUrl.isEmpty()) return null
            val guideBody = fetchUrlText(epgUrl) ?: return null
            return withContext(Dispatchers.Default) { XmltvParser.parse(guideBody) }
        }
        if (s.sourceKind == AccountSource.STALKER) return null // EPG do portal é por canal (shortEpg)
        val body =
            withContext(Dispatchers.IO) {
                runCatching {
                    val req =
                        Request
                            .Builder()
                            .url(XtreamUrls.xmltvUrl(s.host, s.user, s.pass))
                            .get()
                            .build()
                    rawClient.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null }
                }.getOrNull()
            } ?: return null
        return withContext(Dispatchers.Default) { XmltvParser.parse(body) }
    }

    // ---------- v2.3: registro de reprodução (Stalker/M3U/duas listas) ----------

    /**
     * Como tocar um item fora do Xtream: URL direta (M3U, cmd direto do
     * Stalker) ou cmd do portal (create_link na hora de tocar). Guardado em
     * memória + arquivo por conta, pra favorito/continuar funcionarem mesmo
     * antes de a grade recarregar. NUNCA guarda senha/token.
     */
    @Serializable
    data class PlayableEntry(
        // live | movie | episode
        val kind: String,
        val originalId: String,
        val directUrl: String = "",
        val cmd: String = "",
        val isVod: Boolean = false,
        val name: String = "",
        val image: String? = null,
        val plot: String? = null,
        val rating: String? = null,
        val portalId: String = "",
        val userAgent: String = "",
        val referrer: String = "",
    )

    private val playableRegistry =
        java.util.concurrent.ConcurrentHashMap<String, Map<String, PlayableEntry>>()

    private fun registryKey(
        kind: String,
        originalId: String,
    ): String = "$kind:$originalId"

    /** Id numérico estável (positivo) pra itens sem id numérico próprio. */
    internal fun stableId(seed: String): Long {
        val digest =
            java.security.MessageDigest
                .getInstance("SHA-256")
                .digest(seed.toByteArray(Charsets.UTF_8))
        var value = 0L
        for (i in 0 until 8) value = (value shl 8) or (digest[i].toLong() and 0xFF)
        val positive = value and Long.MAX_VALUE
        return if (positive == 0L) 1L else positive
    }

    private suspend fun registerPlayables(
        session: Session,
        entries: List<PlayableEntry>,
    ) {
        if (entries.isEmpty()) return
        val merged = (playableRegistry[session.accountKey] ?: emptyMap()).toMutableMap()
        for (entry in entries) merged[registryKey(entry.kind, entry.originalId)] = entry
        playableRegistry[session.accountKey] = merged
        // Persiste (arquivo, sem teto de linha): favorito/continuar de
        // Stalker/M3U sobrevivem ao fechamento do app.
        runCatching {
            val text =
                withContext(Dispatchers.Default) {
                    json.encodeToString(ListSerializer(PlayableEntry.serializer()), merged.values.toList())
                }
            storeList(session.accountKey, "playable", text)
        }
    }

    /** Carrega o registro persistido da conta (uma vez por sessão do app). */
    suspend fun ensurePlayableRegistry(session: Session) {
        if (playableRegistry.containsKey(session.accountKey)) return
        val stored = cachedList<PlayableEntry>(session.accountKey, "playable")
        if (stored.isNotEmpty()) {
            playableRegistry[session.accountKey] =
                stored.associateBy { registryKey(it.kind, it.originalId) }
        }
    }

    fun playableEntry(
        session: Session,
        kind: String,
        originalId: String,
    ): PlayableEntry? = playableRegistry[session.accountKey]?.get(registryKey(kind, originalId))

    /**
     * URL pronta SEM rede (caminho do zap, mira ≤4s): Xtream monta na hora,
     * M3U/cmd direto já está no registro. Null = precisa de [resolvePlayUrl]
     * (create_link do Stalker) ou o item ainda não foi registrado.
     */
    fun directPlayUrl(
        session: Session,
        kind: String,
        originalId: String,
        liveExtension: String = "m3u8",
        containerExtension: String? = null,
    ): String? =
        when (session.sourceKind) {
            AccountSource.XTREAM ->
                when (kind) {
                    "live" -> XtreamUrls.liveUrl(session.host, session.user, session.pass, originalId, liveExtension)
                    "movie" -> XtreamUrls.movieUrl(session.host, session.user, session.pass, originalId, containerExtension)
                    "episode" -> XtreamUrls.seriesUrl(session.host, session.user, session.pass, originalId, containerExtension)
                    else -> null
                }
            else -> playableEntry(session, kind, originalId)?.directUrl?.takeIf { it.isNotEmpty() }
        }

    /**
     * URL de reprodução utilizável de qualquer fonte/conta. Só faz rede
     * quando é inevitável (create_link do Stalker com cmd interno).
     */
    suspend fun resolvePlayUrl(
        session: Session,
        kind: String,
        originalId: String,
        liveExtension: String = "m3u8",
        containerExtension: String? = null,
    ): String? {
        directPlayUrl(session, kind, originalId, liveExtension, containerExtension)?.let { return it }
        ensurePlayableRegistry(session)
        directPlayUrl(session, kind, originalId, liveExtension, containerExtension)?.let { return it }
        if (session.sourceKind == AccountSource.STALKER) {
            val entry = playableEntry(session, kind, originalId) ?: return null
            if (entry.cmd.isEmpty()) return null
            val resolved =
                stalker.resolvePlayUrl(
                    AccountsPolicy.stalkerPortal(session.host),
                    session.user,
                    entry.cmd,
                    entry.isVod || kind != "live",
                )
            if (!resolved.isNullOrEmpty()) {
                registerPlayables(session, listOf(entry.copy(directUrl = resolved)))
            }
            return resolved
        }
        return null
    }

    // ---------- v2.3: conectar Stalker / M3U genérico ----------

    private val macPattern = Regex("""^([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}$""")

    /**
     * Conecta num portal Stalker (endereço do portal + MAC). Valida o
     * handshake E o perfil; portal que só tem ao vivo conecta igual.
     */
    suspend fun authenticateStalker(
        portalUrl: String,
        mac: String,
    ): Result<Session> {
        val portal = portalUrl.trim().trimEnd('/')
        val cleanMac = mac.trim().uppercase().replace('-', ':')
        if (portal.isEmpty()) {
            return Result.failure(CleanMessageException("Informe o endereço do portal Stalker."))
        }
        if (!macPattern.matches(cleanMac)) {
            return Result.failure(
                CleanMessageException("MAC inválido. Use o formato 00:1A:79:00:00:00 (o MAC autorizado pelo fornecedor)."),
            )
        }
        val candidates =
            if (portal.startsWith("http://", true) || portal.startsWith("https://", true)) {
                listOf(portal)
            } else {
                listOf("https://$portal", "http://$portal")
            }
        var normalizedPortal = candidates.first()
        var opened: StalkerClient.StalkerSession? = null
        for (candidate in candidates) {
            opened = stalker.openSession(candidate, cleanMac)
            if (opened != null) {
                normalizedPortal = candidate
                break
            }
        }
        if (opened == null) {
            return Result.failure(
                CleanMessageException(
                    "O portal não respondeu ao handshake. Confira o endereço do portal, o MAC e a sua internet.",
                ),
            )
        }
        val profile = stalker.profileInfo(normalizedPortal, cleanMac)
        if (profile == null) {
            return Result.failure(
                CleanMessageException("O portal respondeu, mas não aceitou este MAC. Confira o MAC com o fornecedor."),
            )
        }
        return Result.success(
            Session(
                host = AccountsPolicy.stalkerHost(normalizedPortal),
                user = cleanMac,
                pass = "",
                sourceKind = AccountSource.STALKER,
                expDateEpochSeconds = profile.expDateEpochSeconds,
            ),
        )
    }

    /**
     * Conecta numa playlist M3U genérica por LINK (sem usuário/senha
     * Xtream). Baixa e interpreta a lista na hora pra falhar limpo se o
     * link não for uma playlist de verdade.
     */
    suspend fun authenticateM3uUrl(playlistUrl: String): Result<Session> {
        val url = playlistUrl.trim()
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
            return Result.failure(CleanMessageException("Informe o link completo da playlist M3U (começando com http)."))
        }
        val session =
            Session(
                host = AccountsPolicy.m3uHost(url),
                user = AccountsPolicy.M3U_USER,
                pass = "",
                sourceKind = AccountSource.M3U_URL,
            )
        val catalog = runCatching { m3uCatalog(session, forceRefresh = true) }.getOrNull()
        if (catalog == null || catalog.totalItems == 0) {
            return Result.failure(
                CleanMessageException(
                    "Não consegui ler essa playlist. Confira o link: ele precisa abrir a lista M3U direto, sem login.",
                ),
            )
        }
        return Result.success(session)
    }

    /**
     * Importa playlist M3U de TEXTO colado ou de ARQUIVO já lido pela tela
     * (o seletor de arquivo é da UI; ela lê o texto e chama aqui — ou
     * [CatalogViewModel.importM3uFile] com a Uri resolvida). O texto fica
     * guardado no aparelho e a lista vira conta/fonte normal do catálogo.
     */
    suspend fun importM3uText(text: String): Result<Session> {
        val clean = text.trim()
        if (clean.isEmpty()) {
            return Result.failure(CleanMessageException("Cole o conteúdo da playlist M3U ou escolha o arquivo da lista."))
        }
        val parsed = withContext(Dispatchers.Default) { M3uParser.parsePlaylist(clean) }
        if (parsed.entries.isEmpty()) {
            return Result.failure(
                CleanMessageException("Esse texto não parece uma playlist M3U (nenhum canal encontrado)."),
            )
        }
        val hash =
            java.security.MessageDigest
                .getInstance("SHA-256")
                .digest(clean.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
                .take(HASH_PREFIX_CHARS)
        val written =
            withContext(Dispatchers.IO) {
                runCatching {
                    val dir = localM3uDir()
                    dir.mkdirs()
                    java.io.File(dir, "$hash.m3u").writeText(clean)
                    true
                }.getOrDefault(false)
            }
        if (!written) {
            return Result.failure(CleanMessageException("Não consegui guardar a playlist no aparelho. Tente de novo."))
        }
        val session =
            Session(
                host = AccountsPolicy.m3uLocalHost(hash),
                user = AccountsPolicy.M3U_USER,
                pass = "",
                sourceKind = AccountSource.M3U_LOCAL,
            )
        runCatching { m3uCatalog(session, forceRefresh = true) }
        return Result.success(session)
    }

    /** Reabre uma conta M3U local salva (texto guardado no aparelho). */
    suspend fun openLocalM3u(contentHash: String): Result<Session> {
        val session =
            Session(
                host = AccountsPolicy.m3uLocalHost(contentHash),
                user = AccountsPolicy.M3U_USER,
                pass = "",
                sourceKind = AccountSource.M3U_LOCAL,
            )
        val catalog = runCatching { m3uCatalog(session, forceRefresh = true) }.getOrNull()
        if (catalog == null || catalog.totalItems == 0) {
            return Result.failure(
                CleanMessageException("A playlist guardada não foi encontrada neste aparelho. Importe a lista de novo."),
            )
        }
        return Result.success(session)
    }

    private fun localM3uDir(): java.io.File = java.io.File(cacheDir.parentFile ?: cacheDir, "m3u-lists")

    private suspend fun fetchUrlText(
        url: String,
        userAgent: String = "",
    ): String? =
        withContext(Dispatchers.IO) {
            runCatching {
                val builder = Request.Builder().url(url).get()
                if (userAgent.isNotEmpty()) builder.header("User-Agent", userAgent)
                rawClient.newCall(builder.build()).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string() else null
                }
            }.getOrNull()
        }

    // ---------- v2.3: catálogo M3U genérico ----------

    /** Catálogo interpretado de uma playlist M3U (mesmos DTOs do Xtream). */
    data class M3uCatalog(
        val liveCategories: List<CategoryDto> = emptyList(),
        val live: List<LiveStreamDto> = emptyList(),
        val movieCategories: List<CategoryDto> = emptyList(),
        val movies: List<VodStreamDto> = emptyList(),
        val seriesCategories: List<CategoryDto> = emptyList(),
        val series: List<SeriesItemDto> = emptyList(),
        // seriesId (texto) -> temporada (texto) -> episódios
        val episodesBySeries: Map<String, Map<String, List<SeriesInfoResponse.EpisodeDto>>> = emptyMap(),
        val epgUrl: String = "",
        val playables: List<PlayableEntry> = emptyList(),
    ) {
        val totalItems: Int get() = live.size + movies.size + series.size
    }

    private val m3uCatalogCache = java.util.concurrent.ConcurrentHashMap<String, M3uCatalog>()

    /**
     * Carrega (e cacheia em memória + arquivo) o catálogo da playlist.
     * Progressivo igual ao Xtream: o cache em arquivo alimenta a primeira
     * pintura; aqui a rede/arquivo atualiza atrás.
     */
    suspend fun m3uCatalog(
        session: Session,
        forceRefresh: Boolean = false,
    ): M3uCatalog {
        if (!forceRefresh) m3uCatalogCache[session.accountKey]?.let { return it }
        return sourceMutex.withLock {
            if (!forceRefresh) m3uCatalogCache[session.accountKey]?.let { return@withLock it }
            val text =
                when (session.sourceKind) {
                    AccountSource.M3U_URL -> fetchUrlText(AccountsPolicy.m3uPlaylistUrl(session.host))
                    AccountSource.M3U_LOCAL ->
                        withContext(Dispatchers.IO) {
                            runCatching {
                                val file = java.io.File(localM3uDir(), "${AccountsPolicy.m3uLocalHash(session.host)}.m3u")
                                if (file.exists()) file.readText() else null
                            }.getOrNull()
                        }
                    else -> null
                } ?: throw CleanMessageException("Não consegui baixar a playlist. Confira o link e a sua internet.")
            val catalog = withContext(Dispatchers.Default) { buildM3uCatalog(session, text) }
            m3uCatalogCache[session.accountKey] = catalog
            registerPlayables(session, catalog.playables)
            storeCatalogCache(session, catalog)
            catalog
        }
    }

    private fun buildM3uCatalog(
        session: Session,
        text: String,
    ): M3uCatalog {
        val playlist = M3uParser.parsePlaylist(text)
        val live = mutableListOf<LiveStreamDto>()
        val movies = mutableListOf<VodStreamDto>()
        val playables = mutableListOf<PlayableEntry>()

        // Séries agrupadas pelo nome (episódios SxxExx da mesma série).
        class SeriesBucket(
            val name: String,
            val group: String,
            var cover: String?,
            val seasons: MutableMap<Int, MutableList<SeriesInfoResponse.EpisodeDto>> = mutableMapOf(),
        )
        val seriesBuckets = LinkedHashMap<String, SeriesBucket>()

        fun categoryIdOf(group: String): String = stableId("cat|${group.lowercase()}").toString()

        for (entry in playlist.entries) {
            if (entry.url.isBlank()) continue
            val group = entry.group.ifEmpty { "Sem categoria" }
            val catId = categoryIdOf(group)
            when (M3uClassifier.classify(entry)) {
                StreamKind.SERIES -> {
                    val ref = M3uClassifier.episodeRef(entry.name)
                    val seriesName = ref?.seriesName ?: entry.name
                    val season = ref?.season ?: 1
                    val episodeNum = ref?.episode ?: 0
                    val bucketKey = seriesName.lowercase()
                    val bucket =
                        seriesBuckets.getOrPut(bucketKey) {
                            SeriesBucket(seriesName, group, entry.logo.takeIf { it.isNotEmpty() })
                        }
                    if (bucket.cover.isNullOrEmpty()) bucket.cover = entry.logo.takeIf { it.isNotEmpty() }
                    val epId = stableId("${session.accountKey}|episode|${entry.url}|${entry.name}")
                    bucket.seasons.getOrPut(season) { mutableListOf() }.add(
                        SeriesInfoResponse.EpisodeDto(
                            id = epId.toString(),
                            title = entry.name,
                            episodeNum = episodeNum,
                            season = season,
                            containerExtension = StreamClassifier.extFromUrl(entry.url).ifEmpty { null },
                            accountKey = session.accountKey,
                            originalId = epId.toString(),
                        ),
                    )
                    playables.add(entry.toPlayable("episode", epId.toString(), isVod = true))
                }
                StreamKind.MOVIE -> {
                    val id = stableId("${session.accountKey}|movie|${entry.url}|${entry.name}")
                    movies.add(
                        VodStreamDto(
                            name = entry.name,
                            streamId = id,
                            streamIcon = entry.logo.takeIf { it.isNotEmpty() },
                            categoryId = catId,
                            containerExtension = StreamClassifier.extFromUrl(entry.url).ifEmpty { null },
                            accountKey = session.accountKey,
                            originalId = id,
                        ),
                    )
                    playables.add(entry.toPlayable("movie", id.toString(), isVod = true))
                }
                else -> {
                    val id = stableId("${session.accountKey}|live|${entry.url}|${entry.name}")
                    live.add(
                        LiveStreamDto(
                            name = entry.name,
                            streamId = id,
                            streamIcon = entry.logo.takeIf { it.isNotEmpty() },
                            epgChannelId = entry.tvgId.takeIf { it.isNotEmpty() },
                            categoryId = catId,
                            accountKey = session.accountKey,
                            originalId = id,
                        ),
                    )
                    playables.add(entry.toPlayable("live", id.toString(), isVod = false))
                }
            }
        }

        fun categoriesOf(groups: List<String>): List<CategoryDto> =
            groups.distinct().map { group ->
                CategoryDto(categoryId = categoryIdOf(group), categoryName = group, accountKey = session.accountKey)
            }

        // Grupos por seção a partir dos próprios itens (ordem da playlist).
        val seriesList =
            seriesBuckets.values.map { bucket ->
                val id = stableId("${session.accountKey}|series|${bucket.name.lowercase()}")
                SeriesItemDto(
                    name = bucket.name,
                    seriesId = id,
                    cover = bucket.cover,
                    categoryId = categoryIdOf(bucket.group),
                    accountKey = session.accountKey,
                    originalId = id,
                )
            }
        val episodesBySeries =
            seriesBuckets.values.associate { bucket ->
                val id = stableId("${session.accountKey}|series|${bucket.name.lowercase()}").toString()
                id to
                    bucket.seasons.entries.sortedBy { it.key }.associate { (season, eps) ->
                        season.toString() to eps.sortedBy { it.episodeNum }
                    }
            }
        val catalog =
            M3uCatalog(
                liveCategories = categoriesOf(groupsInOrder(playlist.entries, StreamKind.LIVE)),
                live = live,
                movieCategories = categoriesOf(groupsInOrder(playlist.entries, StreamKind.MOVIE)),
                movies = movies,
                seriesCategories = categoriesOf(seriesBuckets.values.map { it.group }),
                series = seriesList,
                episodesBySeries = episodesBySeries,
                epgUrl = playlist.epgUrl,
                playables = playables,
            )
        return catalog
    }

    private fun groupsInOrder(
        entries: List<M3uEntry>,
        kind: StreamKind,
    ): List<String> =
        entries
            .filter { M3uClassifier.classify(it) == kind }
            .map { it.group.ifEmpty { "Sem categoria" } }

    private fun M3uEntry.toPlayable(
        kind: String,
        originalId: String,
        isVod: Boolean,
    ): PlayableEntry =
        PlayableEntry(
            kind = kind,
            originalId = originalId,
            directUrl = url,
            isVod = isVod,
            name = name,
            image = logo.takeIf { it.isNotEmpty() },
            userAgent = userAgent,
            referrer = referrer,
        )

    /** EPG curto do M3U: guia XMLTV do cabeçalho (x-tvg-url) filtrado pelo tvg-id. */
    private suspend fun m3uShortEpg(
        session: Session,
        streamId: String,
        limit: Int,
    ): List<ShortEpgResponse.ShortEpgItem> {
        val catalog = runCatching { m3uCatalog(session) }.getOrNull() ?: return emptyList()
        val channel = catalog.live.firstOrNull { it.sourceId.toString() == streamId } ?: return emptyList()
        val tvgId = channel.epgChannelId?.takeIf { it.isNotEmpty() } ?: return emptyList()
        val guide = runCatching { fullGuide(session) }.getOrNull() ?: return emptyList()
        val nowMs = System.currentTimeMillis()
        return guide.programmes
            .filter { it.channelId == tvgId && it.stopMs > nowMs }
            .sortedBy { it.startMs }
            .take(limit)
            .map {
                ShortEpgResponse.ShortEpgItem(
                    title = TitleCleaner.clean(it.title),
                    description = it.description,
                    startTimestamp = it.startMs / 1000,
                    stopTimestamp = it.stopMs / 1000,
                )
            }
    }

    // ---------- v2.3: catálogo Stalker ----------

    private suspend fun stalkerCategories(
        session: Session,
        section: String,
    ): List<CategoryDto> {
        val portal = AccountsPolicy.stalkerPortal(session.host)
        val cats =
            when (section) {
                "live" -> stalker.liveCategories(portal, session.user)
                "movie" -> stalker.vodCategories(portal, session.user)
                else -> stalker.seriesCategories(portal, session.user)
            }
        val dtos = cats.map { CategoryDto(it.id, it.name, accountKey = session.accountKey) }
        storeDtoCache(session, "${section}_cats", dtos, CategoryDto.serializer())
        return dtos
    }

    private fun stalkerNumericId(
        session: Session,
        kind: String,
        portalId: String,
    ): Long = portalId.toLongOrNull() ?: stableId("${session.accountKey}|$kind|$portalId")

    private suspend fun stalkerLive(session: Session): List<LiveStreamDto> {
        val portal = AccountsPolicy.stalkerPortal(session.host)
        val items = stalker.liveChannels(portal, session.user)
        val dtos =
            items.map { item ->
                LiveStreamDto(
                    name = item.name,
                    streamId = stalkerNumericId(session, "live", item.id),
                    streamIcon = item.logo,
                    epgChannelId = item.epgChannelId,
                    categoryId = item.categoryId,
                    accountKey = session.accountKey,
                    originalId = stalkerNumericId(session, "live", item.id),
                )
            }
        registerPlayables(
            session,
            items.map { item ->
                PlayableEntry(
                    kind = "live",
                    originalId = stalkerNumericId(session, "live", item.id).toString(),
                    directUrl = StalkerClient.directUrlOf(item.cmd) ?: "",
                    cmd = item.cmd,
                    portalId = item.id,
                    isVod = false,
                    name = item.name,
                    image = item.logo,
                    plot = item.plot,
                    rating = item.rating,
                )
            },
        )
        storeDtoCache(session, "live_items", dtos, LiveStreamDto.serializer())
        return dtos
    }

    private suspend fun stalkerMovies(session: Session): List<VodStreamDto> {
        val portal = AccountsPolicy.stalkerPortal(session.host)
        val items = stalker.vodItems(portal, session.user)
        val dtos =
            items.map { item ->
                VodStreamDto(
                    name = item.name,
                    streamId = stalkerNumericId(session, "movie", item.id),
                    streamIcon = item.logo,
                    categoryId = item.categoryId,
                    containerExtension = StreamClassifier.extFromUrl(StalkerClient.directUrlOf(item.cmd)).ifEmpty { null },
                    rating = item.rating,
                    accountKey = session.accountKey,
                    originalId = stalkerNumericId(session, "movie", item.id),
                )
            }
        registerPlayables(
            session,
            items.map { item ->
                PlayableEntry(
                    kind = "movie",
                    originalId = stalkerNumericId(session, "movie", item.id).toString(),
                    directUrl = StalkerClient.directUrlOf(item.cmd) ?: "",
                    cmd = item.cmd,
                    portalId = item.id,
                    isVod = true,
                    name = item.name,
                    image = item.logo,
                    plot = item.plot,
                    rating = item.rating,
                )
            },
        )
        storeDtoCache(session, "movie_items", dtos, VodStreamDto.serializer())
        return dtos
    }

    private suspend fun stalkerSeries(session: Session): List<SeriesItemDto> {
        val portal = AccountsPolicy.stalkerPortal(session.host)
        val items = stalker.seriesItems(portal, session.user)
        val dtos =
            items.map { item ->
                SeriesItemDto(
                    name = item.name,
                    seriesId = stalkerNumericId(session, "series", item.id),
                    cover = item.logo,
                    plot = item.plot,
                    releaseDate = item.year,
                    rating = item.rating,
                    categoryId = item.categoryId,
                    accountKey = session.accountKey,
                    originalId = stalkerNumericId(session, "series", item.id),
                )
            }
        // Guarda o id do portal por série (episódios pedem o id original).
        registerPlayables(
            session,
            items.map { item ->
                PlayableEntry(
                    kind = "series",
                    originalId = stalkerNumericId(session, "series", item.id).toString(),
                    portalId = item.id,
                    isVod = true,
                    name = item.name,
                    image = item.logo,
                    plot = item.plot,
                    rating = item.rating,
                )
            },
        )
        storeDtoCache(session, "series_items", dtos, SeriesItemDto.serializer())
        return dtos
    }

    /** Detalhe de filme Stalker/M3U sintetizado do catálogo (sem endpoint próprio). */
    private suspend fun synthesizedVodInfo(
        session: Session,
        vodId: String,
    ): VodInfoResponse? {
        ensurePlayableRegistry(session)
        val entry = playableEntry(session, "movie", vodId)
        val movie =
            when (session.sourceKind) {
                AccountSource.M3U_URL, AccountSource.M3U_LOCAL ->
                    runCatching { m3uCatalog(session) }.getOrNull()?.movies?.firstOrNull { it.sourceId.toString() == vodId }
                else -> null
            }
        if (entry == null && movie == null) return null
        return VodInfoResponse(
            info =
                VodInfoResponse.VodInfoDetails(
                    name = entry?.name ?: movie?.name,
                    movieImage = entry?.image ?: movie?.streamIcon,
                    plot = entry?.plot,
                    rating = entry?.rating ?: movie?.rating,
                ),
            movieData =
                VodInfoResponse.MovieData(
                    streamId = vodId.toLongOrNull() ?: 0,
                    containerExtension = movie?.containerExtension,
                ),
        )
    }

    /** Temporadas/episódios Stalker/M3U no mesmo formato do Xtream. */
    private suspend fun sourceSeriesInfo(
        session: Session,
        seriesId: String,
    ): SeriesInfoResponse? {
        return when (session.sourceKind) {
            AccountSource.M3U_URL, AccountSource.M3U_LOCAL -> {
                val catalog = runCatching { m3uCatalog(session) }.getOrNull() ?: return null
                val info = catalog.series.firstOrNull { it.sourceId.toString() == seriesId }
                val episodes = catalog.episodesBySeries[seriesId] ?: return null
                SeriesInfoResponse(info = info, episodes = episodes)
            }
            AccountSource.STALKER -> {
                ensurePlayableRegistry(session)
                val portalSeriesId = playableEntry(session, "series", seriesId)?.portalId?.ifEmpty { seriesId } ?: seriesId
                val portal = AccountsPolicy.stalkerPortal(session.host)
                val bySeason = stalker.seriesEpisodes(portal, session.user, portalSeriesId)
                if (bySeason.isEmpty()) return null
                val playables = mutableListOf<PlayableEntry>()
                val episodes =
                    bySeason.entries.sortedBy { it.key }.associate { (season, eps) ->
                        season.toString() to
                            eps.map { ep ->
                                val epKey = "$seriesId:${ep.id.ifEmpty { "${ep.season}x${ep.episodeNum}" }}"
                                playables.add(
                                    PlayableEntry(
                                        kind = "episode",
                                        originalId = epKey,
                                        directUrl = StalkerClient.directUrlOf(ep.cmd) ?: "",
                                        cmd = ep.cmd,
                                        isVod = true,
                                        name = ep.name,
                                        image = ep.image,
                                        plot = ep.plot,
                                    ),
                                )
                                SeriesInfoResponse.EpisodeDto(
                                    id = epKey,
                                    title = ep.name,
                                    episodeNum = ep.episodeNum,
                                    season = ep.season,
                                    info =
                                        SeriesInfoResponse.EpisodeDto.EpisodeInfo(
                                            plot = ep.plot,
                                            movieImage = ep.image,
                                        ),
                                    accountKey = session.accountKey,
                                    originalId = epKey,
                                )
                            }
                    }
                registerPlayables(session, playables)
                SeriesInfoResponse(episodes = episodes)
            }
            AccountSource.XTREAM -> null
        }
    }

    // Cache em arquivo dos DTOs de Stalker/M3U: primeira pintura instantânea
    // igual ao Xtream (progressivo, sem espera longa).
    private suspend fun <T> storeDtoCache(
        session: Session,
        section: String,
        items: List<T>,
        serializer: kotlinx.serialization.KSerializer<T>,
    ) {
        if (items.isEmpty()) return
        runCatching {
            val text =
                withContext(Dispatchers.Default) {
                    json.encodeToString(ListSerializer(serializer), items)
                }
            storeList(session.accountKey, section, text)
        }
    }

    private suspend fun storeCatalogCache(
        session: Session,
        catalog: M3uCatalog,
    ) {
        storeDtoCache(session, "live_cats", catalog.liveCategories, CategoryDto.serializer())
        storeDtoCache(session, "live_items", catalog.live, LiveStreamDto.serializer())
        storeDtoCache(session, "movie_cats", catalog.movieCategories, CategoryDto.serializer())
        storeDtoCache(session, "movie_items", catalog.movies, VodStreamDto.serializer())
        storeDtoCache(session, "series_cats", catalog.seriesCategories, CategoryDto.serializer())
        storeDtoCache(session, "series_items", catalog.series, SeriesItemDto.serializer())
    }

    companion object {
        private const val HASH_PREFIX_CHARS: Int = 24

        fun defaultHttp(): OkHttpClient =
            OkHttpClient
                .Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build()
    }
}
