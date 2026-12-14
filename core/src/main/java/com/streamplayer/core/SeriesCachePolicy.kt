package com.streamplayer.core

/** Episódio enxuto guardado no cache de séries (só nome + url, como o "slim" do wp_serc). */
data class SlimEpisode(
    val name: String,
    val url: String,
)

/** Entrada do cache: temporadas -> episódios, amarrada à conta (host + usuário) e ao instante da gravação. */
data class SeriesCacheEntry(
    val recordedAtMs: Long,
    val host: String,
    val user: String,
    val seasons: Map<String, List<SlimEpisode>>,
)

/**
 * Política do cache de episódios — espelho do wp_serc v2 do app atual.
 * Motivo de existir: episódio LENTO é a reclamação nº 1 dos clientes; com o cache,
 * reabrir a série mostra as temporadas/episódios na hora.
 * Regras: validade de 7 dias por entrada; no máximo 24 séries; ao estourar, sai a mais antiga;
 * uma entrada só é visível pra mesma conta (host + usuário) que a gravou.
 */
object SeriesCachePolicy {
    const val TTL_MS = 7L * 24 * 3600 * 1000
    const val MAX_ITEMS = 24
    const val KEY_PREFIX = "x_"

    fun key(seriesId: String): String = KEY_PREFIX + seriesId

    fun isFresh(
        entry: SeriesCacheEntry,
        nowMs: Long,
    ): Boolean = entry.recordedAtMs > 0 && (nowMs - entry.recordedAtMs) <= TTL_MS

    fun visibleFor(
        entry: SeriesCacheEntry,
        host: String,
        user: String,
    ): Boolean = entry.host == host && entry.user == user

    /** Aplica a poda: remove vencidas e, se passar do máximo, as mais antigas. Devolve o mapa podado. */
    fun prune(
        cache: Map<String, SeriesCacheEntry>,
        nowMs: Long,
    ): Map<String, SeriesCacheEntry> {
        val fresh = cache.filterValues { (nowMs - it.recordedAtMs) <= TTL_MS }
        if (fresh.size <= MAX_ITEMS) return fresh
        val sorted = fresh.entries.sortedBy { it.value.recordedAtMs }
        val keep = sorted.takeLast(MAX_ITEMS).map { it.key }.toSet()
        return fresh.filterKeys { it in keep }
    }

    /** Grava/atualiza uma entrada e já devolve o mapa podado. */
    fun put(
        cache: Map<String, SeriesCacheEntry>,
        seriesId: String,
        entry: SeriesCacheEntry,
    ): Map<String, SeriesCacheEntry> {
        val next = cache.toMutableMap()
        next[key(seriesId)] = entry
        return prune(next, entry.recordedAtMs)
    }
}
