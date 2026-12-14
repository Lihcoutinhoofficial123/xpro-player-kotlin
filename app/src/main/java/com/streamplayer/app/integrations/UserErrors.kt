package com.streamplayer.app.integrations

import android.util.Log
import kotlinx.serialization.SerializationException
import retrofit2.HttpException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * REGRA DA v2 (pedido do Willian): NENHUM erro cru/técnico aparece pro usuário
 * em tela nenhuma — a foto do teste da v1 mostrou a exceção do kotlinx vazando
 * na tela do QR. Toda exceção vira uma mensagem limpa em pt-BR aqui, e o
 * detalhe técnico vai SÓ pro log interno (Log.e com a tag XPro).
 */
class CleanMessageException(
    message: String,
) : Exception(message)

object UserErrors {
    private const val TAG = "XPro"

    /** Traduz qualquer falha pra mensagem limpa e registra o detalhe técnico no log. */
    fun friendly(
        t: Throwable?,
        context: String,
    ): String {
        if (t != null) Log.e(TAG, "Falha em $context", t)
        return when {
            t is CleanMessageException -> t.message ?: GENERIC
            t is UnknownHostException ->
                "Não encontrei o servidor. Confira o endereço da lista e a sua internet."
            t is SocketTimeoutException ->
                "O servidor demorou demais pra responder. Tente de novo em alguns instantes."
            t is ConnectException ->
                "Não foi possível conectar ao servidor. Confira o endereço e tente de novo."
            t is HttpException ->
                when (t.code()) {
                    java.net.HttpURLConnection.HTTP_UNAUTHORIZED,
                    java.net.HttpURLConnection.HTTP_FORBIDDEN,
                    -> "Usuário ou senha incorretos. Confira os dados da sua lista."
                    java.net.HttpURLConnection.HTTP_NOT_FOUND ->
                        "O servidor não encontrou esse conteúdo."
                    else ->
                        if (t.code() >= java.net.HttpURLConnection.HTTP_INTERNAL_ERROR) {
                            "O servidor está com problemas no momento. Tente de novo mais tarde."
                        } else {
                            "O servidor respondeu com um erro. Tente de novo."
                        }
                }
            t is SerializationException ->
                "A lista respondeu num formato que o app não reconhece. Confira o endereço: " +
                    "se a sua lista é um link M3U completo, cole o link no campo do servidor."
            else -> GENERIC
        }
    }

    /** Erro de reprodução do Media3 → mensagem limpa (o código técnico fica no log). */
    fun playback(errorCodeName: String?): String {
        Log.e(TAG, "Erro de reprodução: $errorCodeName")
        return when {
            errorCodeName == null -> "Não foi possível reproduzir este conteúdo."
            errorCodeName.contains("IO_NETWORK", ignoreCase = true) ||
                errorCodeName.contains("IO_BAD_HTTP_STATUS", ignoreCase = true) ->
                "O servidor não respondeu durante a reprodução. Tente de novo."
            errorCodeName.contains("PARSING", ignoreCase = true) ||
                errorCodeName.contains("UNSPECIFIED", ignoreCase = true) ->
                "Este conteúdo está num formato que o aparelho não conseguiu tocar."
            errorCodeName.contains("DECODER", ignoreCase = true) ->
                "O aparelho não conseguiu decodificar este vídeo."
            else -> "Não foi possível reproduzir este conteúdo."
        }
    }

    private const val GENERIC = "Algo deu errado. Tente de novo."
}
