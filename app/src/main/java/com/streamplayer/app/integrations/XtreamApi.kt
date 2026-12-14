package com.streamplayer.app.integrations

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.ResponseBody
import retrofit2.http.GET
import retrofit2.http.Url

/**
 * API Xtream Codes (player_api.php). Interface única com @Url porque o host é
 * dinâmico (qualquer servidor do cliente — NADA de servidor fixo no código).
 * As URLs completas são montadas por [com.streamplayer.core.XtreamUrls].
 *
 * v2 (desempenho): devolve o CORPO CRU (ResponseBody). Na v1 devolvia
 * JsonElement — o Retrofit montava a ÁRVORE JSON INTEIRA do catálogo em
 * memória e a decodificação rodava na main thread: era uma das causas do
 * "travando muito" com listas de dezenas de milhares de itens. Agora quem
 * chama lê o corpo fora da main e decodifica direto da String pros DTOs
 * (decodeFromString) em Dispatchers.Default.
 */
interface XtreamApi {
    @GET
    suspend fun get(
        @Url url: String,
    ): ResponseBody
}

/**
 * Credenciais + host normalizado da sessão atual.
 *
 * v2.3: a sessão também carrega o TIPO da fonte ([sourceKind]) e o
 * vencimento da conta. Host por tipo (mesma codificação da conta salva,
 * ver AccountsPolicy): Xtream = URL do servidor; Stalker =
 * "stalker:<portal>" com user = MAC; M3U = "m3u:<url da playlist>" ou
 * "m3u-local:<hash>" com user = "m3u". Quem monta URL de reprodução é o
 * CatalogRepository/CatalogViewModel — telas NÃO devem montar URL Xtream
 * direto do host (quebra Stalker/M3U e a segunda lista).
 */
data class Session(
    val host: String,
    val user: String,
    val pass: String,
    val sourceKind: com.streamplayer.core.AccountSource =
        com.streamplayer.core.AccountsPolicy
            .sourceOf(host),
    // Vencimento da conta (user_info.exp_date), epoch em segundos.
    val expDateEpochSeconds: Long? = null,
) {
    /** Chave da conta ("host|user") — favoritos/continuar/cache por conta. */
    val accountKey: String get() = "$host|$user"
}

@Serializable
data class AuthResponse(
    @SerialName("user_info") val userInfo: UserInfo? = null,
    @SerialName("server_info") val serverInfo: ServerInfo? = null,
) {
    @Serializable
    data class UserInfo(
        val username: String? = null,
        val auth: Int = 0,
        val status: String? = null,
        @SerialName("exp_date") val expDate: String? = null,
        @SerialName("max_connections") val maxConnections: String? = null,
        @SerialName("active_cons") val activeCons: String? = null,
    )

    @Serializable
    data class ServerInfo(
        val url: String? = null,
        val port: String? = null,
        @SerialName("server_protocol") val serverProtocol: String? = null,
        val timezone: String? = null,
    )
}

@Serializable
data class CategoryDto(
    @SerialName("category_id") val categoryId: String = "",
    @SerialName("category_name") val categoryName: String = "",
    @SerialName("parent_id") val parentId: Int = 0,
    // v2.3 (duas listas): conta de origem; "" = conta principal/sessão atual.
    val accountKey: String = "",
)

@Serializable
data class LiveStreamDto(
    val name: String = "",
    @SerialName("stream_id") val streamId: Long = 0,
    @SerialName("stream_icon") val streamIcon: String? = null,
    @SerialName("epg_channel_id") val epgChannelId: String? = null,
    @SerialName("category_id") val categoryId: String? = null,
    // v2.3: conta de origem + id ORIGINAL na conta dela. Com duas listas o
    // streamId exibido é remapeado (sem colisão entre contas); reprodução,
    // favorito e continuar usam sempre (accountKey, originalId).
    val accountKey: String = "",
    val originalId: Long = 0,
) {
    /** Id verdadeiro na conta de origem (0 = o próprio streamId). */
    val sourceId: Long get() = if (originalId != 0L) originalId else streamId
}

@Serializable
data class VodStreamDto(
    val name: String = "",
    @SerialName("stream_id") val streamId: Long = 0,
    @SerialName("stream_icon") val streamIcon: String? = null,
    @SerialName("category_id") val categoryId: String? = null,
    @SerialName("container_extension") val containerExtension: String? = null,
    val rating: String? = null,
    val added: String? = null,
    // Alguns painéis mandam o elenco já na lista (filmografia do ator, v41).
    val cast: String? = null,
    val accountKey: String = "",
    val originalId: Long = 0,
) {
    val sourceId: Long get() = if (originalId != 0L) originalId else streamId
}

@Serializable
data class SeriesItemDto(
    val name: String = "",
    @SerialName("series_id") val seriesId: Long = 0,
    val cover: String? = null,
    val plot: String? = null,
    val cast: String? = null,
    val director: String? = null,
    val genre: String? = null,
    @SerialName("releaseDate") val releaseDate: String? = null,
    val rating: String? = null,
    @SerialName("category_id") val categoryId: String? = null,
    val accountKey: String = "",
    val originalId: Long = 0,
) {
    val sourceId: Long get() = if (originalId != 0L) originalId else seriesId
}

@Serializable
data class SeriesInfoResponse(
    val info: SeriesItemDto? = null,
    val episodes: Map<String, List<EpisodeDto>> = emptyMap(),
    val seasons: List<SeasonDto> = emptyList(),
) {
    @Serializable
    data class SeasonDto(
        @SerialName("season_number") val seasonNumber: Int = 0,
        val name: String? = null,
        @SerialName("episode_count") val episodeCount: Int = 0,
        val overview: String? = null,
        @SerialName("cover") val cover: String? = null,
    )

    @Serializable
    data class EpisodeDto(
        val id: String = "",
        val title: String = "",
        @SerialName("episode_num") val episodeNum: Int = 0,
        val season: Int = 0,
        @SerialName("container_extension") val containerExtension: String? = null,
        val info: EpisodeInfo? = null,
        // v2.3: conta de origem + id original do episódio (duas listas/Stalker/M3U).
        val accountKey: String = "",
        val originalId: String = "",
    ) {
        /** Id verdadeiro na conta de origem ("" = o próprio id). */
        val sourceId: String get() = originalId.ifEmpty { id }

        @Serializable
        data class EpisodeInfo(
            val plot: String? = null,
            val duration: String? = null,
            val movieImage: String? = null,
        )
    }
}

@Serializable
data class VodInfoResponse(
    val info: VodInfoDetails? = null,
    @SerialName("movie_data") val movieData: MovieData? = null,
) {
    @Serializable
    data class VodInfoDetails(
        val name: String? = null,
        @SerialName("movie_image") val movieImage: String? = null,
        val plot: String? = null,
        val cast: String? = null,
        val director: String? = null,
        val genre: String? = null,
        val releasedate: String? = null,
        val duration: String? = null,
        val rating: String? = null,
    )

    @Serializable
    data class MovieData(
        @SerialName("stream_id") val streamId: Long = 0,
        @SerialName("container_extension") val containerExtension: String? = null,
    )
}

@Serializable
data class ShortEpgResponse(
    @SerialName("epg_listings") val listings: List<ShortEpgItem> = emptyList(),
) {
    @Serializable
    data class ShortEpgItem(
        val id: String? = null,
        // vem em base64 do painel
        val title: String? = null,
        // idem
        val description: String? = null,
        val start: String? = null,
        val end: String? = null,
        @SerialName("start_timestamp") val startTimestamp: Long = 0,
        @SerialName("stop_timestamp") val stopTimestamp: Long = 0,
    )
}
