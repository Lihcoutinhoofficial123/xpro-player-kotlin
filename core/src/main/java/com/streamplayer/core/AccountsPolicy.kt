package com.streamplayer.core

/** Conta salva (espelho do wp_accounts/wp_sr do app atual). */
data class SavedAccount(
    val host: String,
    val user: String,
    val pass: String,
    val name: String = user,
    val expiresAt: String? = null,
    // Índice do avatar do perfil (tela de perfis estilo Netflix — escolher/trocar).
    val avatar: Int = 0,
) {
    /** Tipo da fonte desta conta (derivado do host — ver [AccountsPolicy.sourceOf]). */
    val source: AccountSource get() = AccountsPolicy.sourceOf(host)
}

/**
 * Tipo de fonte de uma conta/lista (v2.3). Xtream é o padrão histórico;
 * Stalker (portal + MAC) e M3U genérico (link, texto colado ou arquivo)
 * entram no MESMO catálogo como contas normais. O tipo viaja codificado no
 * campo host da conta salva, então banco/backup/política de contas não
 * precisam de coluna nova:
 * - Xtream: host = "https://servidor:porta", user/senha normais.
 * - Stalker: host = "stalker:<url do portal>", user = MAC, pass = "".
 * - M3U por link: host = "m3u:<url da playlist>", user = "m3u", pass = "".
 * - M3U colado/arquivo: host = "m3u-local:<hash do texto>", user = "m3u",
 *   pass = "" (o texto fica guardado em arquivo no aparelho).
 */
enum class AccountSource { XTREAM, STALKER, M3U_URL, M3U_LOCAL }

/**
 * Política das contas salvas — espelho do app atual:
 * até 5 contas; upsert pela dupla (host, usuário); ao estourar o limite, sai a mais antiga.
 */
object AccountsPolicy {
    const val MAX_ACCOUNTS = 5

    /** Insere ou atualiza a conta; devolve a nova lista e o índice da conta. */
    fun upsert(
        accounts: List<SavedAccount>,
        account: SavedAccount,
    ): Pair<List<SavedAccount>, Int> {
        val list = accounts.toMutableList()
        val idx = list.indexOfFirst { it.host == account.host && it.user == account.user }
        return if (idx >= 0) {
            list[idx] = account
            list.toList() to idx
        } else {
            list.add(account)
            var newIdx = list.size - 1
            while (list.size > MAX_ACCOUNTS) {
                list.removeAt(0)
                newIdx--
            }
            list.toList() to newIdx
        }
    }

    const val STALKER_PREFIX = "stalker:"
    const val M3U_PREFIX = "m3u:"
    const val M3U_LOCAL_PREFIX = "m3u-local:"
    const val M3U_USER = "m3u"

    /** Tipo da fonte a partir do host salvo (sem prefixo conhecido = Xtream). */
    fun sourceOf(host: String): AccountSource =
        when {
            host.startsWith(STALKER_PREFIX, ignoreCase = true) -> AccountSource.STALKER
            host.startsWith(M3U_LOCAL_PREFIX, ignoreCase = true) -> AccountSource.M3U_LOCAL
            host.startsWith(M3U_PREFIX, ignoreCase = true) -> AccountSource.M3U_URL
            else -> AccountSource.XTREAM
        }

    /** Host salvo de uma conta Stalker a partir da URL do portal. */
    fun stalkerHost(portalUrl: String): String = STALKER_PREFIX + portalUrl.trim().trimEnd('/')

    /** URL do portal de um host Stalker salvo ("" se não for Stalker). */
    fun stalkerPortal(host: String): String = if (sourceOf(host) == AccountSource.STALKER) host.substring(STALKER_PREFIX.length) else ""

    /** Host salvo de uma conta M3U por link. */
    fun m3uHost(playlistUrl: String): String = M3U_PREFIX + playlistUrl.trim()

    /** URL da playlist de um host M3U salvo ("" se não for M3U por link). */
    fun m3uPlaylistUrl(host: String): String = if (sourceOf(host) == AccountSource.M3U_URL) host.substring(M3U_PREFIX.length) else ""

    /** Host salvo de uma conta M3U local (texto colado/arquivo), pelo hash do texto. */
    fun m3uLocalHost(contentHash: String): String = M3U_LOCAL_PREFIX + contentHash.trim()

    /** Hash do texto de um host M3U local ("" se não for M3U local). */
    fun m3uLocalHash(host: String): String = if (sourceOf(host) == AccountSource.M3U_LOCAL) host.substring(M3U_LOCAL_PREFIX.length) else ""

    fun remove(
        accounts: List<SavedAccount>,
        host: String,
        user: String,
    ): List<SavedAccount> = accounts.filterNot { it.host == host && it.user == user }
}
