package com.streamplayer.app.feature.diagnostics

import com.streamplayer.core.Diagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Envio direto de log pro fornecedor (v2.10, ideia do Willian): mesmo
 * coletor da Roku — POST /log, leitura protegida do lado do Willian.
 * O relatório já nasce sem credencial e o payload sanitiza URL de novo.
 */
object LogSender {
    private const val COLLECTOR_URL: String =
        "https://xpro-roku-log-test.anacarlabordignon.workers.dev/log"
    private const val TIMEOUT_MS: Int = 12_000
    private const val HTTP_OK: Int = 200

    /** true só com confirmação do coletor (HTTP 200 + ok). */
    suspend fun send(report: String): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val conn = URL(COLLECTOR_URL).openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.connectTimeout = TIMEOUT_MS
                conn.readTimeout = TIMEOUT_MS
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                val body = Diagnostics.logPayloadJson("X Pro Android", report)
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val ok =
                    conn.responseCode == HTTP_OK &&
                        conn.inputStream
                            .bufferedReader()
                            .readText()
                            .contains("\"ok\":true")
                conn.disconnect()
                ok
            }.getOrDefault(false)
        }
}
