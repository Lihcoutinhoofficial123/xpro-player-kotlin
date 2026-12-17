package com.streamplayer.app.integrations

import com.streamplayer.core.ActivationCode
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Ativação por QR no Firebase RTDB — PROTOCOLO EXATO do ecossistema X Pro:
 * - Banco: https://will-player-tv-default-rtdb.firebaseio.com (só /activations/<CODE> é aberto).
 * - Cliente: polling GET a cada 3s por até 10 min; ao receber {h,u,p}, APAGA o nó e entra sozinho.
 * - Vendedor: PUT {"h","u","p","ts"} no código do cliente.
 * NÃO alterar as regras do Firebase.
 */
class FirebaseActivation(
    private val client: OkHttpClient = defaultClient(),
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    @Serializable
    data class Payload(
        val h: String = "",
        val u: String = "",
        val p: String = "",
        val ts: Long = 0,
    )

    private fun nodeUrl(code: String): String = "$DB_URL/activations/$code.json"

    /** Consulta única do nó. Devolve o payload se o vendedor já enviou, senão null. */
    suspend fun fetch(code: String): Payload? {
        val req =
            Request
                .Builder()
                .url(nodeUrl(code))
                .get()
                .build()
        val body =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                client.newCall(req).execute().use { resp ->
                    // Falha de rede/HTTP NÃO é "ainda não chegou": lança pra
                    // tela avisar. TV Box com relógio errado/DNS quebrado
                    // ficava girando em silêncio pra sempre (caso 2026-12-15).
                    if (!resp.isSuccessful) throw java.io.IOException("HTTP ${resp.code}")
                    resp.body?.string()
                }
            } ?: return null
        if (body.isBlank() || body == "null") return null
        val payload = runCatching { json.decodeFromString<Payload>(body) }.getOrNull() ?: return null
        return if (payload.h.isNotEmpty() && payload.u.isNotEmpty() && payload.p.isNotEmpty()) payload else null
    }

    /** Apaga o nó (o código é de uso único — some depois que o cliente entra). */
    suspend fun delete(code: String) {
        val req =
            Request
                .Builder()
                .url(nodeUrl(code))
                .delete()
                .build()
        runCatching {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                client.newCall(req).execute().use { }
            }
        }
    }

    /** Lado do vendedor: envia a lista pro código do cliente. Devolve true se o Firebase aceitou. */
    suspend fun sendToClient(
        code: String,
        host: String,
        user: String,
        pass: String,
    ): Boolean {
        val payload = json.encodeToString(Payload.serializer(), Payload(host, user, pass, System.currentTimeMillis()))
        val req =
            Request
                .Builder()
                .url(nodeUrl(code))
                .put(payload.toRequestBody(JSON_MEDIA))
                .build()
        return runCatching {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                client.newCall(req).execute().use { it.isSuccessful }
            }
        }.getOrDefault(false)
    }

    /**
     * Polling do cliente: chama [onReceived] UMA vez quando a lista chegar
     * (já com o nó apagado). NÃO expira sozinho: em TV Box o vendedor pode
     * demorar mais que 10 min e a tela ficava girando morta (caso real
     * 2026-12-15). Quem encerra é sair da tela/cancelar (cancela a coroutine).
     */
    suspend fun pollUntilReceived(
        code: String,
        onPollError: (consecutiveFailures: Int) -> Unit = {},
        onReceived: suspend (Payload) -> Unit,
    ): Boolean {
        var failures = 0
        while (true) {
            val payload =
                runCatching { fetch(code) }
                    .onSuccess { failures = 0 }
                    .onFailure {
                        if (it is kotlinx.coroutines.CancellationException) throw it
                        failures++
                        onPollError(failures)
                    }.getOrNull()
            if (payload != null) {
                delete(code)
                onReceived(payload)
                return true
            }
            delay(ActivationCode.POLL_INTERVAL_MS)
        }
    }

    companion object {
        const val DB_URL = "https://will-player-tv-default-rtdb.firebaseio.com"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient =
            OkHttpClient
                .Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .build()
    }
}
