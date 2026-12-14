package com.streamplayer.app.feature.sports

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.streamplayer.app.designsystem.tvFocusClickable
import com.streamplayer.app.designsystem.tvFocusHighlight
import com.streamplayer.app.ui.AppViewModel
import com.streamplayer.app.ui.CatalogViewModel
import com.streamplayer.app.ui.HorizontalToggleButton
import com.streamplayer.app.ui.NowPlaying
import com.streamplayer.app.ui.PlayerViewModel
import com.streamplayer.app.ui.rememberTvLayout
import com.streamplayer.core.MatchConfidence
import com.streamplayer.core.SportsMatch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/**
 * Central Esportiva: Hoje / Amanhã / Resultados, com os canais que transmitem
 * cada jogo (cruzamento com o EPG do servidor) e o grau de confirmação.
 */
@Composable
fun SportsScreen(
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
    playerVm: PlayerViewModel,
    sportsVm: SportsViewModel,
) {
    val context = LocalContext.current
    val appState by appVm.uiState.collectAsState()
    val session = appState.session
    val state by sportsVm.state.collectAsState()
    val favorites by (
        if (session != null) {
            catalogVm.favoritesFlow(session)
        } else {
            kotlinx.coroutines.flow.flowOf(emptyList())
        }
    ).collectAsState(initial = emptyList())
    val favoriteTeams = favorites.filter { it.kind == "team" }.map { it.itemId }.toSet()

    LaunchedEffect(session) {
        if (session != null && state.matches.isEmpty() && !state.loading) sportsVm.load(session)
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
        Text("Central Esportiva", color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(
            "Jogos e os canais da sua lista que transmitem — cruzamento pelo guia (EPG).",
            color = Color(0xFFB9BDC7),
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            DayChip("Resultados", state.dayOffset == -1) { if (session != null) sportsVm.selectDay(session, -1) }
            DayChip("Hoje", state.dayOffset == 0) { if (session != null) sportsVm.selectDay(session, 0) }
            DayChip("Amanhã", state.dayOffset == 1) { if (session != null) sportsVm.selectDay(session, 1) }
            Spacer(Modifier.weight(1f))
            HorizontalToggleButton()
        }
        Spacer(Modifier.height(12.dp))

        if (state.loading) {
            Text("Carregando jogos…", color = Color(0xFFB9BDC7))
        }
        state.message?.let { Text(it, color = Color(0xFFB9BDC7)) }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
            // Painel (Refino 4): jogo em destaque + classificação ao lado.
            val featured = state.matches.firstOrNull()
            if (featured != null) {
                item {
                    FeaturedPanel(
                        match = featured,
                        bestChannel = (state.channelsByMatch[featured.id] ?: emptyList()).firstOrNull(),
                        standings = state.standings,
                        standingsLeague = state.standingsLeague,
                        onWatch = { pc ->
                            if (session != null) {
                                playerVm.playResolving(
                                    NowPlaying(
                                        url = catalogVm.livePlayUrl(session, pc.stream),
                                        title = pc.stream.name,
                                        kind = "live",
                                        itemId = pc.stream.streamId.toString(),
                                        image = pc.stream.streamIcon,
                                        accountKey = pc.stream.accountKey,
                                        originalId = pc.stream.sourceId.toString(),
                                    ),
                                    fullscreenContext = context,
                                ) { catalogVm.resolveLivePlayUrl(session, pc.stream) }
                            }
                        },
                    )
                }
            }
            items(state.matches, key = { it.id }) { match ->
                MatchCard(
                    match = match,
                    channels = state.channelsByMatch[match.id] ?: emptyList(),
                    expanded = state.expandedMatchId == match.id,
                    favoriteTeams = favoriteTeams,
                    onToggleExpand = { sportsVm.toggleExpanded(match.id) },
                    onToggleTeam = { team ->
                        if (session != null) {
                            catalogVm.toggleFavorite(session, "team", team, team, null, match.league)
                        }
                    },
                    onWatch = { pc ->
                        if (session != null) {
                            playerVm.playResolving(
                                NowPlaying(
                                    url = catalogVm.livePlayUrl(session, pc.stream),
                                    title = pc.stream.name,
                                    kind = "live",
                                    itemId = pc.stream.streamId.toString(),
                                    image = pc.stream.streamIcon,
                                    accountKey = pc.stream.accountKey,
                                    originalId = pc.stream.sourceId.toString(),
                                ),
                                fullscreenContext = context,
                            ) { catalogVm.resolveLivePlayUrl(session, pc.stream) }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun DayChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) Color(0xFFD5001C) else Color(0xFF1C1E24))
            .tvFocusClickable(shape = RoundedCornerShape(50)) { onClick() }
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun MatchCard(
    match: SportsMatch,
    channels: List<PlayableChannel>,
    expanded: Boolean,
    favoriteTeams: Set<String>,
    onToggleExpand: () -> Unit,
    onToggleTeam: (String) -> Unit,
    onWatch: (PlayableChannel) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF14161B))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                TIME_FMT.format(Instant.ofEpochMilli(match.kickoffMs).atZone(ZoneId.systemDefault())),
                color = Color(0xFFFFC9CE),
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.width(10.dp))
            Text(match.league, color = Color(0xFF9AA0AC), style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.weight(1f))
            if (match.status.isNotBlank()) {
                Text(match.status, color = Color(0xFF7BE495), style = MaterialTheme.typography.labelMedium)
            }
        }
        Spacer(Modifier.height(6.dp))
        TeamLine(match.homeTeam, match.homeScore, match.homeTeam in favoriteTeams) { onToggleTeam(match.homeTeam) }
        TeamLine(match.awayTeam, match.awayScore, match.awayTeam in favoriteTeams) { onToggleTeam(match.awayTeam) }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth().tvFocusClickable(focusedScale = 1.03f) { onToggleExpand() },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                when {
                    channels.isEmpty() -> "Canais: nenhum identificado no guia"
                    expanded -> "Ocultar canais (${channels.size})"
                    else -> "Ver canais que transmitem (${channels.size})"
                },
                color = Color(0xFFD7DAE0),
                style = MaterialTheme.typography.labelLarge,
            )
        }
        if (expanded) {
            Spacer(Modifier.height(8.dp))
            channels.forEach { pc ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(pc.stream.name, color = Color.White, style = MaterialTheme.typography.bodyMedium)
                        Text(pc.match.slot.title, color = Color(0xFF9AA0AC), style = MaterialTheme.typography.bodySmall)
                    }
                    ConfidenceChip(pc.match.confidence)
                    Spacer(Modifier.width(8.dp))
                    Button(
                        modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)),
                        onClick = { onWatch(pc) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD5001C)),
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White)
                        Text("Assistir", color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun TeamLine(
    team: String,
    score: Int?,
    favorite: Boolean,
    onToggleFavorite: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            team,
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        if (score != null) {
            Text(score.toString(), color = Color.White, fontWeight = FontWeight.Bold)
        }
        IconButton(modifier = Modifier.tvFocusHighlight(shape = CircleShape), onClick = onToggleFavorite) {
            Icon(
                if (favorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                contentDescription = if (favorite) "Remover $team dos favoritos" else "Favoritar $team",
                tint = if (favorite) Color(0xFFFFC93C) else Color(0xFF9AA0AC),
            )
        }
    }
}

/**
 * Painel da Central (Refino 4): jogo em destaque com botão de assistir
 * (melhor canal do cruzamento) e a classificação da liga ao lado (TV)
 * ou abaixo (celular).
 */
@Composable
private fun FeaturedPanel(
    match: SportsMatch,
    bestChannel: PlayableChannel?,
    standings: List<com.streamplayer.app.integrations.StandingRow>,
    standingsLeague: String,
    onWatch: (PlayableChannel) -> Unit,
) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        // TV/paisagem sempre lado a lado (640dp numa TV 720p não pode empilhar).
        val wide = rememberTvLayout().wide
        val featuredCard: @Composable () -> Unit = {
            Column(
                Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF1A0508))
                    .padding(18.dp),
            ) {
                Text("⭐ JOGO EM DESTAQUE", color = Color(0xFFFF8A94), style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                Text(match.league, color = Color(0xFFB9BDC7), style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    "${match.homeTeam} x ${match.awayTeam}",
                    color = Color.White,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(4.dp))
                val score =
                    if (match.homeScore != null && match.awayScore != null) {
                        "Placar: ${match.homeScore} x ${match.awayScore}${if (match.status.isNotBlank()) " • ${match.status}" else ""}"
                    } else {
                        "Começa às ${TIME_FMT.format(Instant.ofEpochMilli(match.kickoffMs).atZone(ZoneId.systemDefault()))}"
                    }
                Text(score, color = Color(0xFFD7DAE0), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                if (bestChannel != null) {
                    Button(
                        modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)),
                        onClick = { onWatch(bestChannel) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD5001C)),
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White)
                        Text("Assistir em ${bestChannel.stream.name}", color = Color.White)
                    }
                    Spacer(Modifier.height(4.dp))
                    ConfidenceChip(bestChannel.match.confidence)
                } else {
                    Text(
                        "Canal ainda não identificado no guia — abra o jogo abaixo pra ver as opções.",
                        color = Color(0xFF9AA0AC),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        val tableCard: @Composable () -> Unit = {
            if (standings.isNotEmpty()) {
                Column(
                    Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF14161B))
                        .padding(14.dp),
                ) {
                    Text("Classificação — $standingsLeague", color = Color.White, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    standings.take(if (wide) 10 else 6).forEach { row ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Text("${row.rank}", color = Color(0xFFFF8A94), modifier = Modifier.width(28.dp), fontWeight = FontWeight.Bold)
                            Text(row.team, color = Color.White, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            Text("${row.played}J", color = Color(0xFF9AA0AC), modifier = Modifier.width(34.dp), style = MaterialTheme.typography.bodySmall)
                            Text(
                                "${row.points} pts",
                                color = Color.White,
                                modifier = Modifier.width(52.dp),
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }
        if (wide) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.weight(1.2f)) { featuredCard() }
                Box(Modifier.weight(1f)) { tableCard() }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                featuredCard()
                tableCard()
            }
        }
    }
}

@Composable
private fun ConfidenceChip(confidence: MatchConfidence) {
    val (label, bg) =
        when (confidence) {
            MatchConfidence.ALTA -> "Confirmado" to Color(0xFF1E7B34)
            MatchConfidence.MEDIA -> "Provável" to Color(0xFF8A6D00)
            MatchConfidence.BAIXA -> "Possível" to Color(0xFF3A3F47)
        }
    Box(Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 10.dp, vertical = 4.dp)) {
        Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}
