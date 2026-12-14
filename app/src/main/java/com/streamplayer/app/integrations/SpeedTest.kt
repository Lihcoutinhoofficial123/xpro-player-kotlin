package com.streamplayer.app.integrations

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Resultado do teste de internet (diagnóstico do player). */
data class SpeedResult(
    val ok: Boolean,
    val bytesRead: Long,
    val elapsedMs: Long,
    val mbps: Double,
    val pingMs: Long,
    val error: String? = null,
)

/**
 * Teste de internet: mede latência (HEAD) e vazão (download cronometrado de um
 * arquivo de teste) — o suficiente pra dizer se a internet aguenta o streaming.
 */
class SpeedTest(
    private val client: OkHttpClient = testClient(),
) {
    suspend fun run(
        testFileUrl: String = DEFAULT_TEST_URL,
        maxBytes: Long = 8L * 1024 * 1024,
    ): SpeedResult =
        withContext(Dispatchers.IO) {
            try {
                val pingStart = System.nanoTime()
                val headReq =
                    Request
                        .Builder()
                        .url(testFileUrl)
                        .head()
                        .build()
                client.newCall(headReq).execute().use { }
                val pingMs = (System.nanoTime() - pingStart) / 1_000_000

                val start = System.nanoTime()
                var read = 0L
                val req =
                    Request
                        .Builder()
                        .url(testFileUrl)
                        .get()
                        .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext SpeedResult(false, 0, 0, 0.0, pingMs, "HTTP ${resp.code}")
                    val body = resp.body ?: return@withContext SpeedResult(false, 0, 0, 0.0, pingMs, "Sem corpo")
                    body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        while (read < maxBytes) {
                            val n = input.read(buf)
                            if (n < 0) break
                            read += n
                        }
                    }
                }
                val elapsedMs = ((System.nanoTime() - start) / 1_000_000).coerceAtLeast(1)
                val mbps = (read * 8.0) / (elapsedMs / 1000.0) / 1_000_000.0
                SpeedResult(true, read, elapsedMs, mbps, pingMs)
            } catch (t: Throwable) {
                SpeedResult(false, 0, 0, 0.0, 0, t.message ?: t.javaClass.simpleName)
            }
        }

    /** Leitura humana do resultado pro diagnóstico. */
    fun verdict(result: SpeedResult): String =
        when {
            !result.ok -> "Sem conexão ou servidor de teste inacessível (${result.error ?: "erro"})"
            result.mbps >= 25 -> "Excelente — aguenta 4K sem travar"
            result.mbps >= 10 -> "Boa — Full HD tranquilo"
            result.mbps >= 5 -> "Regular — HD funciona, 4K pode travar"
            result.mbps >= 2 -> "Fraca — só qualidade baixa/SD"
            else -> "Muito fraca — o streaming vai travar"
        }

    companion object {
        // Arquivo público de teste de velocidade (Cloudflare) — 25 MB disponíveis; lemos só o começo.
        const val DEFAULT_TEST_URL = "https://speed.cloudflare.com/__down?bytes=25000000"

        fun testClient(): OkHttpClient =
            OkHttpClient
                .Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()
    }
}
