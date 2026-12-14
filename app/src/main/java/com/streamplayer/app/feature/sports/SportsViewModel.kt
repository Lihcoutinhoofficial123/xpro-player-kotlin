package com.streamplayer.app.feature.sports

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.streamplayer.app.XProApp
import com.streamplayer.app.integrations.LiveStreamDto
import com.streamplayer.app.integrations.Session
import com.streamplayer.app.integrations.TheSportsDbProvider
import com.streamplayer.core.ChannelMatch
import com.streamplayer.core.EpgSlot
import com.streamplayer.core.SportsMatch
import com.streamplayer.core.SportsMatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Canal que transmite o jogo, já resolvido pro stream do servidor do cliente. */
data class PlayableChannel(
    val stream: LiveStreamDto,
    val match: ChannelMatch,
)

data class SportsUiState(
    val loading: Boolean = false,
    // -1 = ontem (resultados), 0 = hoje, 1 = amanhã
    val dayOffset: Int = 0,
    val matches: List<SportsMatch> = emptyList(),
    val channelsByMatch: Map<String, List<PlayableChannel>> = emptyMap(),
    val expandedMatchId: String? = null,
    val guideLoaded: Boolean = false,
    val message: String? = null,
    /** Classificação da liga do jogo em destaque (painel da Central, Refino 4). */
    val standings: List<com.streamplayer.app.integrations.StandingRow> = emptyList(),
    val standingsLeague: String = "",
)

/**
 * Central Esportiva (Refino 2): jogos de hoje/amanhã + resultados, com o
 * cruzamento jogo → canais feito pelo [SportsMatcher] sobre o EPG do próprio
 * servidor do cliente. Provedor configurável (TheSportsDB grátis por padrão).
 */
class SportsViewModel(
    app: Application,
) : AndroidViewModel(app) {
    private val container = app as XProApp

    private val _state = MutableStateFlow(SportsUiState())
    val state: StateFlow<SportsUiState> = _state

    private companion object {
        const val HOUR_MS: Long = 3_600_000
        const val INTERVAL_6H_MS: Long = 6 * HOUR_MS
        const val INTERVAL_12H_MS: Long = 12 * HOUR_MS
        const val INTERVAL_24H_MS: Long = 24 * HOUR_MS
    }

    private var loadJob: Job? = null
    private var loadedForAccount: String? = null
    private var slots: List<EpgSlot> = emptyList()
    private var streamBySlotChannel: Map<String, LiveStreamDto> = emptyMap()

    fun selectDay(
        session: Session,
        dayOffset: Int,
    ) {
        if (_state.value.dayOffset != dayOffset) {
            // Chip novo não mostra jogo do dia anterior como se fosse dele.
            _state.value =
                _state.value.copy(
                    dayOffset = dayOffset,
                    matches = emptyList(),
                    channelsByMatch = emptyMap(),
                    expandedMatchId = null,
                    standings = emptyList(),
                    standingsLeague = "",
                )
        }
        load(session)
    }

    fun toggleExpanded(matchId: String) {
        _state.value =
            _state.value.copy(
                expandedMatchId = if (_state.value.expandedMatchId == matchId) null else matchId,
            )
    }

    fun load(session: Session) {
        val offset = _state.value.dayOffset
        // Trocar de lista zera o guia cruzado da conta anterior.
        if (loadedForAccount != session.accountKey) {
            loadedForAccount = session.accountKey
            slots = emptyList()
            streamBySlotChannel = emptyMap()
            _state.value =
                _state.value.copy(
                    guideLoaded = false,
                    matches = emptyList(),
                    channelsByMatch = emptyMap(),
                    standings = emptyList(),
                    standingsLeague = "",
                )
        }
        loadJob?.cancel()
        loadJob =
            viewModelScope.launch {
                _state.value = _state.value.copy(loading = true, message = null)
                runCatching {
                    val key = container.settings.sportsApiKey.first()
                    val provider = TheSportsDbProvider(key)
                    val date = LocalDate.now().plusDays(offset.toLong())
                    val matches = provider.eventsForDay(date)
                    if (!_state.value.guideLoaded) loadGuide(session)
                    val byMatch =
                        matches.associate { m ->
                            m.id to
                                SportsMatcher.matchChannels(m, slots).mapNotNull { cm ->
                                    streamBySlotChannel[cm.slot.channelId]?.let { PlayableChannel(it, cm) }
                                }
                        }
                    _state.value =
                        _state.value.copy(
                            loading = false,
                            matches = matches,
                            channelsByMatch = byMatch,
                            message = if (matches.isEmpty()) "Nenhum jogo encontrado para este dia." else null,
                        )
                    // Painel: classificação da liga do primeiro jogo do dia.
                    val featured = matches.firstOrNull()
                    if (featured == null || featured.leagueId.isBlank()) {
                        _state.value = _state.value.copy(standings = emptyList(), standingsLeague = "")
                    }
                    if (featured != null && featured.leagueId.isNotBlank()) {
                        runCatching {
                            val table = provider.standings(featured.leagueId, currentSeason())
                            _state.value = _state.value.copy(standings = table, standingsLeague = featured.league)
                        }
                    }
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    _state.value =
                        _state.value.copy(
                            loading = false,
                            message =
                                "Não foi possível carregar os jogos. " +
                                    com.streamplayer.app.integrations.UserErrors
                                        .friendly(e, "central esportiva"),
                        )
                }
            }
    }

    /** Temporada europeia corrente no formato do provedor: "2025-2026". */
    private fun currentSeason(): String {
        val now = LocalDate.now()
        return if (now.monthValue >= 7) "${now.year}-${now.year + 1}" else "${now.year - 1}-${now.year}"
    }

    /** Baixa o guia completo (XMLTV) + canais e monta os slots jogáveis. */
    private suspend fun loadGuide(session: Session) {
        // Modo de atualização do guia (Configurações): em modo intervalo, o guia
        // em memória é reaproveitado enquanto estiver dentro do intervalo.
        val mode = runCatching { container.settings.epgUpdateMode.first() }.getOrNull()
        val intervalMs =
            when (mode) {
                com.streamplayer.app.integrations.EpgUpdateMode.H6 -> INTERVAL_6H_MS
                com.streamplayer.app.integrations.EpgUpdateMode.H12 -> INTERVAL_12H_MS
                com.streamplayer.app.integrations.EpgUpdateMode.H24 -> INTERVAL_24H_MS
                else -> 0L
            }
        if (intervalMs > 0 && slots.isNotEmpty()) {
            val last = runCatching { container.settings.epgLastUpdateMs.first() }.getOrDefault(0L)
            if (System.currentTimeMillis() - last < intervalMs) return
        }
        val streams = runCatching { container.catalog.liveStreams(session) }.getOrDefault(emptyList())
        val guide = runCatching { container.catalog.fullGuide(session) }.getOrNull() ?: return
        runCatching { container.settings.setEpgLastUpdateMs(System.currentTimeMillis()) }
        val byEpgId =
            streams
                .filter { !it.epgChannelId.isNullOrBlank() }
                .associateBy { it.epgChannelId!! }
        val builtSlots = ArrayList<EpgSlot>()
        val bySlot = HashMap<String, LiveStreamDto>()
        for (p in guide.programmes) {
            val stream = byEpgId[p.channelId] ?: continue
            builtSlots +=
                EpgSlot(
                    channelId = stream.streamId.toString(),
                    channelName = stream.name,
                    title = p.title,
                    description = p.description,
                    startMs = p.startMs,
                    stopMs = p.stopMs,
                )
            bySlot[stream.streamId.toString()] = stream
        }
        slots = builtSlots
        streamBySlotChannel = bySlot
        _state.value = _state.value.copy(guideLoaded = true)
    }
}
