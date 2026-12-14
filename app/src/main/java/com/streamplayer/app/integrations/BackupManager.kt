package com.streamplayer.app.integrations

import com.streamplayer.app.integrations.db.AppDb
import com.streamplayer.app.integrations.db.FavoriteEntity
import com.streamplayer.app.integrations.db.ResumeEntity
import com.streamplayer.core.SavedAccount
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Backup e restauração COMPLETO (v2.3): contas/listas (Xtream, Stalker e
 * M3U — o tipo viaja no host codificado), favoritos, continuar assistindo
 * e TODAS as configurações (tema, cor, player, legendas, EPG, parental só
 * como hash+sal — PIN nunca em claro —, ocultos, ordem de canais,
 * histórico, segunda lista, sync). A senha das contas vai no backup porque
 * ELE é o dono das contas — o arquivo é responsabilidade do usuário; a
 * tela avisa isso antes de exportar.
 *
 * Compatível com backup ANTIGO (versão 1): campo ausente = mantém o valor
 * atual (tema/cor do formato antigo são restaurados quando presentes).
 */
@Serializable
data class BackupPayload(
    val version: Int = 2,
    val exportedAtMs: Long = 0,
    val accounts: List<BackupAccount> = emptyList(),
    val favorites: List<BackupFavorite> = emptyList(),
    val theme: String = "XPRO",
    val accentArgb: Int? = null,
    // v2.3: fotografia completa das configurações + continuar assistindo.
    val settings: SettingsSnapshot? = null,
    val resume: List<BackupResume> = emptyList(),
) {
    /** DTO serializável da conta (o :core fica livre de dependência de serialização). */
    @Serializable
    data class BackupAccount(
        val host: String,
        val user: String,
        val pass: String,
        val name: String = "",
        val expiresAt: String? = null,
        val avatar: Int = 0,
    ) {
        fun toSaved(): SavedAccount = SavedAccount(host, user, pass, name, expiresAt, avatar)

        companion object {
            fun from(a: SavedAccount): BackupAccount = BackupAccount(a.host, a.user, a.pass, a.name, a.expiresAt, a.avatar)
        }
    }

    @Serializable
    data class BackupFavorite(
        val accountKey: String,
        val kind: String,
        val itemId: String,
        val name: String,
        val image: String?,
        val category: String?,
        val addedAtMs: Long = 0,
    )

    @Serializable
    data class BackupResume(
        val accountKey: String,
        val kind: String,
        val itemId: String,
        val seriesId: String? = null,
        val name: String,
        val image: String? = null,
        val positionMs: Long = 0,
        val durationMs: Long = 0,
        val updatedAtMs: Long = 0,
    )
}

class BackupManager(
    private val db: AppDb,
    private val settings: SettingsStore? = SettingsStore.instance,
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            prettyPrint = true
        }

    /**
     * Exporta tudo. [themeName]/[accentArgb] mantêm a assinatura antiga da
     * tela; com o SettingsStore disponível, a fotografia completa manda.
     */
    suspend fun export(
        themeName: String,
        accentArgb: Int?,
    ): String {
        val savedAccounts =
            db.accounts().all().map { SavedAccount(it.host, it.user, it.pass, it.name, it.expiresAt, it.avatarIndex) }
        val accounts = savedAccounts.map { BackupPayload.BackupAccount.from(it) }
        val favorites = mutableListOf<BackupPayload.BackupFavorite>()
        val resume = mutableListOf<BackupPayload.BackupResume>()
        for (acc in savedAccounts) {
            val key = "${acc.host}|${acc.user}"
            db.favorites().observeFor(key).first().forEach {
                favorites.add(
                    BackupPayload.BackupFavorite(it.accountKey, it.kind, it.itemId, it.name, it.image, it.category, it.addedAtMs),
                )
            }
            db.resume().observeFor(key).first().forEach {
                resume.add(
                    BackupPayload.BackupResume(
                        it.accountKey,
                        it.kind,
                        it.itemId,
                        it.seriesId,
                        it.name,
                        it.image,
                        it.positionMs,
                        it.durationMs,
                        it.updatedAtMs,
                    ),
                )
            }
        }
        val snapshot = settings?.snapshot()
        val payload =
            BackupPayload(
                exportedAtMs = System.currentTimeMillis(),
                accounts = accounts,
                favorites = favorites,
                theme = snapshot?.theme ?: themeName,
                accentArgb = if (snapshot != null) snapshot.accentArgb else accentArgb,
                settings = snapshot,
                resume = resume,
            )
        return json.encodeToString(BackupPayload.serializer(), payload)
    }

    /**
     * Restaura contas, favoritos, continuar e configurações.
     * Devolve quantas contas entraram. Backup antigo sem um campo mantém
     * o valor atual daquele campo (nada é apagado por ausência).
     */
    suspend fun import(raw: String): Int {
        val root = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
        val payload = json.decodeFromString(BackupPayload.serializer(), raw)
        var restored = 0
        var current =
            db.accounts().all().map { SavedAccount(it.host, it.user, it.pass, it.name, it.expiresAt, it.avatarIndex) }
        for (acc in payload.accounts) {
            val (next, _) =
                com.streamplayer.core.AccountsPolicy
                    .upsert(current, acc.toSaved())
            current = next
            restored++
        }
        db.accounts().replaceAll(
            current.map {
                com.streamplayer.app.integrations.db.AccountEntity(
                    host = it.host,
                    user = it.user,
                    pass = it.pass,
                    name = it.name,
                    expiresAt = it.expiresAt,
                    avatarIndex = it.avatar,
                )
            },
        )
        for (fav in payload.favorites) {
            db.favorites().add(
                FavoriteEntity(
                    fav.accountKey,
                    fav.kind,
                    fav.itemId,
                    fav.name,
                    fav.image,
                    fav.category,
                    if (fav.addedAtMs > 0) fav.addedAtMs else System.currentTimeMillis(),
                ),
            )
        }
        for (item in payload.resume) {
            db.resume().upsert(
                ResumeEntity(
                    item.accountKey,
                    item.kind,
                    item.itemId,
                    item.seriesId,
                    item.name,
                    item.image,
                    item.positionMs,
                    item.durationMs,
                    if (item.updatedAtMs > 0) item.updatedAtMs else System.currentTimeMillis(),
                ),
            )
        }
        // Configurações: fotografia completa quando existe; senão, tema/cor
        // do formato antigo — só os campos PRESENTES no arquivo.
        val store = settings
        if (store != null) {
            val snapshot = payload.settings
            if (snapshot != null) {
                store.applySnapshot(snapshot, includeParental = true)
            } else if (root != null) {
                store.applySnapshot(
                    SettingsSnapshot(
                        theme = if ("theme" in root) payload.theme else null,
                        accentArgb = payload.accentArgb,
                        hasAccent = "accentArgb" in root,
                    ),
                    includeParental = true,
                )
            }
        }
        return restored
    }
}
