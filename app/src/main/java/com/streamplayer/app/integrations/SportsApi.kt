package com.streamplayer.app.integrations

import com.streamplayer.core.SportsMatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Time retornado pela busca de times (favoritos universais + busca inteligente). */
data class TeamInfo(
    val id: String,
    val name: String,
    val league: String,
    val badgeUrl: String?,
)

/** Linha da classificação (tabela) de uma liga. */
data class StandingRow(
    val rank: Int,
    val team: String,
    val played: Int,
    val won: Int,
    val draw: Int,
    val lost: Int,
    val points: Int,
)

/**
 * Provedor de dados esportivos CONFIGURÁVEL (Refino 2). A interface permite
 * trocar de fonte sem tocar nas telas; a implementação inicial é o
 * TheSportsDB (grátis). Nenhuma API paga é obrigatória.
 */
interface SportsProvider {
    suspend fun eventsForDay(
        date: LocalDate,
        sport: String = "Soccer",
    ): List<SportsMatch>

    suspend fun searchTeams(query: String): List<TeamInfo>

    suspend fun standings(
        leagueId: String,
        season: String,
    ): List<StandingRow>
}

/**
 * TheSportsDB v1. A chave gratuita pública de testes é "3"; o usuário pode
 * colocar a própria chave nas Configurações (campo sports_api_key).
 * Endpoints usados:
 *  - eventsday.php?d=AAAA-MM-DD&s=Soccer  (jogos do dia; inclui placar/status)
 *  - searchteams.php?t=<nome>             (busca de times)
 */
class TheSportsDbProvider(
    private val apiKey: String,
    private val client: OkHttpClient = OkHttpClient(),
) : SportsProvider {
    private val json = Json { ignoreUnknownKeys = true }
    private val base = "https://www.thesportsdb.com/api/v1/json/$apiKey"

    private suspend fun getJson(url: String): JsonObject? =
        withContext(Dispatchers.IO) {
            runCatching {
                val req =
                    Request
                        .Builder()
                        .url(url)
                        .header("User-Agent", "XProPlayer/1.0")
                        .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching null
                    val body = resp.body?.string() ?: return@runCatching null
                    json.parseToJsonElement(body).jsonObject
                }
            }.getOrNull()
        }

    override suspend fun eventsForDay(
        date: LocalDate,
        sport: String,
    ): List<SportsMatch> {
        val d = date.format(DateTimeFormatter.ISO_LOCAL_DATE)
        val root = getJson("$base/eventsday.php?d=$d&s=$sport") ?: return emptyList()
        val events = root["events"]?.jsonArray ?: return emptyList()
        return events
            .mapNotNull { el ->
                val o = el.jsonObject
                val home = o.str("strHomeTeam") ?: return@mapNotNull null
                val away = o.str("strAwayTeam") ?: return@mapNotNull null
                val dateStr = o.str("dateEvent") ?: d
                val timeStr = o.str("strTime") ?: "00:00:00"
                val kickoff =
                    runCatching {
                        val ld = LocalDate.parse(dateStr, DateTimeFormatter.ISO_LOCAL_DATE)
                        val lt = runCatching { LocalTime.parse(timeStr) }.getOrDefault(LocalTime.MIDNIGHT)
                        ld.atTime(lt).toInstant(ZoneOffset.UTC).toEpochMilli()
                    }.getOrDefault(0L)
                SportsMatch(
                    id = o.str("idEvent") ?: "$home-$away-$dateStr",
                    homeTeam = home,
                    awayTeam = away,
                    league = o.str("strLeague") ?: "",
                    kickoffMs = kickoff,
                    homeScore = o.intOrNull("intHomeScore"),
                    awayScore = o.intOrNull("intAwayScore"),
                    status = o.str("strStatus") ?: "",
                    leagueId = o.str("idLeague") ?: "",
                )
            }.sortedBy { it.kickoffMs }
    }

    override suspend fun searchTeams(query: String): List<TeamInfo> {
        val q = java.net.URLEncoder.encode(query, "UTF-8")
        val root = getJson("$base/searchteams.php?t=$q") ?: return emptyList()
        val teams = root["teams"]?.jsonArray ?: return emptyList()
        return teams.mapNotNull { el ->
            val o = el.jsonObject
            val name = o.str("strTeam") ?: return@mapNotNull null
            TeamInfo(
                id = o.str("idTeam") ?: name,
                name = name,
                league = o.str("strLeague") ?: "",
                badgeUrl = o.str("strTeamBadge"),
            )
        }
    }

    override suspend fun standings(
        leagueId: String,
        season: String,
    ): List<StandingRow> {
        if (leagueId.isBlank()) return emptyList()
        val root = getJson("$base/lookuptable.php?l=$leagueId&s=$season") ?: return emptyList()
        val table = root["table"]?.jsonArray ?: return emptyList()
        return table
            .mapNotNull { el ->
                val o = el.jsonObject
                val team = o.str("strTeam") ?: return@mapNotNull null
                StandingRow(
                    rank = o.intOrNull("intRank") ?: 0,
                    team = team,
                    played = o.intOrNull("intPlayed") ?: 0,
                    won = o.intOrNull("intWin") ?: 0,
                    draw = o.intOrNull("intDraw") ?: 0,
                    lost = o.intOrNull("intLoss") ?: 0,
                    points = o.intOrNull("intPoints") ?: 0,
                )
            }.sortedBy { it.rank }
    }

    private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }

    private fun JsonObject.intOrNull(key: String): Int? = this[key]?.jsonPrimitive?.intOrNull
}
