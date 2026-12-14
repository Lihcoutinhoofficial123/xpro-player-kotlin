package com.streamplayer.core

/** Credenciais extraídas de um link de lista (M3U/Xtream). */
data class ListCredentials(
    // host com esquema, ex.: "http://painel.tv:8080"
    val host: String,
    // pode vir vazio quando o link não traz credenciais
    val user: String,
    val pass: String,
)

/**
 * Reconhece um LINK DE LISTA completo (get.php?username=…&password=…, .m3u com
 * credenciais na query etc.) e extrai {host, usuário, senha}.
 *
 * Espelho da lógica `parseListLink` do canal Roku (provada lá pela suíte
 * Rooibos ParseListLink.spec.bs — os mesmos casos estão nos testes daqui):
 * - É link se contém "get.php", ou "username=" + "password=", ou ".m3u" com "://".
 * - Sem esquema, assume http. Esquema diferente de http/https vira http.
 * - O host vai até a primeira "/" ou "?" (porta é preservada).
 * - username/password são lidos da query em qualquer ordem, com percent-decoding;
 *   a senha pode conter "=" (só o primeiro "=" separa chave de valor).
 * - Texto que não é link (host curto, host com porta, vazio) devolve null.
 */
object ListLinkParser {
    fun parse(raw: String?): ListCredentials? {
        val t = (raw ?: "").trim()
        if (t.isEmpty()) return null
        val low = t.lowercase()
        val isLink =
            low.contains("get.php") ||
                (low.contains("username=") && low.contains("password=")) ||
                (low.contains(".m3u") && low.contains("://"))
        if (!isLink) return null

        var scheme = "http"
        var rest = t
        val sp = t.indexOf("://")
        if (sp > 0) {
            val s = t.substring(0, sp).lowercase()
            scheme = if (s == "http" || s == "https") s else "http"
            rest = t.substring(sp + 3)
        }

        var cut = rest.length
        val slash = rest.indexOf('/')
        if (slash >= 0 && slash < cut) cut = slash
        val qmark = rest.indexOf('?')
        if (qmark >= 0 && qmark < cut) cut = qmark
        val host = rest.substring(0, cut)
        if (host.isEmpty()) return null

        var user = ""
        var pass = ""
        if (qmark >= 0) {
            val query = rest.substring(qmark + 1)
            user = queryParam(query, "username")
            pass = queryParam(query, "password")
        }
        return ListCredentials("$scheme://$host", user, pass)
    }

    /**
     * Resolução completa do login: se o campo do SERVIDOR for um link de lista,
     * usa as credenciais dele; senão, tenta o campo do USUÁRIO (tem cliente que
     * cola o link no campo errado); senão, devolve null e o login segue o fluxo
     * normal host + usuário + senha.
     */
    fun resolve(
        hostInput: String?,
        user: String?,
        pass: String?,
    ): ListCredentials? {
        parse(hostInput)?.let { fromHost ->
            return ListCredentials(
                host = fromHost.host,
                user = fromHost.user.ifEmpty { (user ?: "").trim() },
                pass = fromHost.pass.ifEmpty { (pass ?: "").trim() },
            )
        }
        parse(user)?.let { fromUser ->
            return ListCredentials(
                host = fromUser.host,
                user = fromUser.user.ifEmpty { (user ?: "").trim() },
                pass = fromUser.pass.ifEmpty { (pass ?: "").trim() },
            )
        }
        return null
    }

    /**
     * Link M3U GENÉRICO (v2.3): URL http(s) de playlist (.m3u/.m3u8 no
     * caminho) SEM credencial Xtream na query — a lista é a própria URL,
     * não um servidor+usuário+senha. Link com username/password continua
     * sendo M3U completo do painel (extração de credenciais, [parse]).
     */
    fun isGenericPlaylistUrl(raw: String?): Boolean {
        val t = (raw ?: "").trim()
        val low = t.lowercase()
        if (!low.startsWith("http://") && !low.startsWith("https://")) return false
        if (low.contains("username=") || low.contains("password=")) return false
        if (low.contains("get.php") || low.contains("player_api.php")) return false
        val path = low.substringBefore('?').substringBefore('#')
        return path.endsWith(".m3u") || path.endsWith(".m3u8")
    }

    /** O texto colado parece uma playlist M3U (cabeçalho ou itens #EXTINF)? */
    fun looksLikeM3uText(raw: String?): Boolean {
        val t = (raw ?: "").trimStart()
        if (t.isEmpty()) return false
        val head = t.take(4096)
        return head.contains("#EXTM3U", ignoreCase = true) || head.contains("#EXTINF", ignoreCase = true)
    }

    private fun queryParam(
        query: String,
        name: String,
    ): String {
        for (part in query.split('&')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            if (part.substring(0, eq).equals(name, ignoreCase = true)) {
                return percentDecode(part.substring(eq + 1))
            }
        }
        return ""
    }

    /** Decodifica %XX (UTF-8). "+" fica literal — senha de painel pode conter "+". */
    private fun percentDecode(s: String): String {
        if (!s.contains('%')) return s
        val bytes = mutableListOf<Byte>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length) {
                val hex = s.substring(i + 1, i + 3)
                val value = hex.toIntOrNull(16)
                if (value != null) {
                    bytes.add(value.toByte())
                    i += 3
                    continue
                }
            }
            for (b in c.toString().toByteArray(Charsets.UTF_8)) bytes.add(b)
            i++
        }
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }
}
