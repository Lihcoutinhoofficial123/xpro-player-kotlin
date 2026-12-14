package com.streamplayer.core

/** Favorito no formato de sincronização entre aparelhos (v2.3). */
data class SyncFavorite(
    val accountKey: String,
    val kind: String,
    val itemId: String,
    val name: String,
    val image: String? = null,
    val category: String? = null,
    val addedAtMs: Long = 0,
) {
    val key: String get() = "$accountKey|$kind|$itemId"
}

/** "Continuar assistindo" no formato de sincronização entre aparelhos (v2.3). */
data class SyncResume(
    val accountKey: String,
    val kind: String,
    val itemId: String,
    val seriesId: String? = null,
    val name: String,
    val image: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val updatedAtMs: Long = 0,
) {
    val key: String get() = "$accountKey|$kind|$itemId"
}

/**
 * Resolução de conflito da sincronização (v2.3): simples e previsível —
 * por item, o MAIS RECENTE vence (addedAtMs/updatedAtMs). Item que só
 * existe de um lado entra. Exclusão não propaga nesta versão (sem
 * "lápide", um favorito apagado num aparelho pode voltar pelo outro —
 * limitação declarada, melhor que apagar o que o outro aparelho acabou
 * de favoritar).
 */
object SyncPolicy {
    fun mergeFavorites(
        local: List<SyncFavorite>,
        remote: List<SyncFavorite>,
    ): List<SyncFavorite> {
        val byKey = LinkedHashMap<String, SyncFavorite>()
        for (fav in local + remote) {
            val current = byKey[fav.key]
            if (current == null || fav.addedAtMs >= current.addedAtMs) byKey[fav.key] = fav
        }
        return byKey.values.sortedByDescending { it.addedAtMs }
    }

    fun mergeResume(
        local: List<SyncResume>,
        remote: List<SyncResume>,
    ): List<SyncResume> {
        val byKey = LinkedHashMap<String, SyncResume>()
        for (item in local + remote) {
            val current = byKey[item.key]
            if (current == null || item.updatedAtMs >= current.updatedAtMs) byKey[item.key] = item
        }
        return byKey.values.sortedByDescending { it.updatedAtMs }
    }

    /**
     * Configurações essenciais: o conjunto inteiro mais recente vence
     * (misturar campo a campo de dois aparelhos gera combinações que
     * ninguém escolheu). Empate = mantém o local.
     */
    fun remoteSettingsWin(
        localUpdatedAtMs: Long,
        remoteUpdatedAtMs: Long,
    ): Boolean = remoteUpdatedAtMs > localUpdatedAtMs
}
