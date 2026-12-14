package com.streamplayer.app.feature.guide

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.streamplayer.app.XProApp
import com.streamplayer.app.designsystem.AppHeader
import com.streamplayer.app.designsystem.SectionNav
import com.streamplayer.app.designsystem.V41Button
import com.streamplayer.app.designsystem.XProBorder
import com.streamplayer.app.designsystem.XProTextDim
import com.streamplayer.app.designsystem.tvFocusClickable
import com.streamplayer.app.feature.player.PlayerSurface
import com.streamplayer.app.integrations.EpgUpdateManager
import com.streamplayer.app.integrations.LiveStreamDto
import com.streamplayer.app.integrations.RecordingManager
import com.streamplayer.app.integrations.ShortEpgResponse
import com.streamplayer.app.integrations.db.effectiveStartMs
import com.streamplayer.app.ui.AdultPinDialog
import com.streamplayer.app.ui.AppViewModel
import com.streamplayer.app.ui.CatalogViewModel
import com.streamplayer.app.ui.NowPlaying
import com.streamplayer.app.ui.PlayerViewModel
import com.streamplayer.app.ui.Screen
import com.streamplayer.app.ui.guard
import com.streamplayer.app.ui.rememberAdultGate
import com.streamplayer.core.TitleCleaner
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private const val GUIDE_PER_PAGE: Int = 20
private const val GUIDE_DAYS: Int = 7
private const val MILLIS_PER_SECOND: Long = 1000
private const val SECONDS_PER_MINUTE: Long = 60
private const val MAX_GUIDE_REMINDERS: Int = 8
private const val RADIO_RECORD_MINUTES: Int = 60

private fun toast(
    context: android.content.Context,
    message: String,
) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

/** Nome do dia igual ao v41 (wpDayName): Hoje / Amanhã / Seg 12/12. */
private fun guideDayName(offset: Int): String {
    val cal = Calendar.getInstance()
    cal.add(Calendar.DAY_OF_YEAR, offset)
    val names = listOf("Dom", "Seg", "Ter", "Qua", "Qui", "Sex", "Sáb")
    val dayMonth = SimpleDateFormat("dd/MM", Locale.getDefault()).format(cal.time)
    return when (offset) {
        0 -> "Hoje"
        1 -> "Amanhã"
        else -> "${names[cal.get(Calendar.DAY_OF_WEEK) - 1]} $dayMonth"
    }
}

private fun fmtTime(epochSec: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(epochSec * MILLIS_PER_SECOND))

/**
 * Canal no formato da gravação: conta de ORIGEM + id original + URL já
 * resolvida pelo CatalogViewModel (create_link quando precisa). Nunca se
 * monta URL Xtream na mão a partir do session.host — quebra Stalker/M3U e
 * a segunda lista.
 */
private fun recordingChannelOf(
    session: com.streamplayer.app.integrations.Session,
    channel: LiveStreamDto,
    sourceUrl: String = "",
): RecordingManager.Channel =
    RecordingManager.Channel(
        accountKey = channel.accountKey.ifBlank { session.accountKey },
        channelId = channel.sourceId.toString(),
        channelName = TitleCleaner.clean(channel.name),
        sourceUrl = sourceUrl,
        image = channel.streamIcon,
    )

/**
 * Catch-up derivado SÓ da URL ao vivo já resolvida pela conta de origem:
 * se ela é do formato Xtream `/live/...`, vira `/timeshift/...` com as
 * mesmas credenciais/id da conta certa (inclusive segunda lista). Stalker/
 * M3U não têm esse formato: devolve null e a tela avisa em pt-BR.
 * (Falta um resolveCatchupUrl no CatalogViewModel — ver relato da frente.)
 */
private fun catchupUrlFromResolvedLive(
    liveUrl: String,
    durationMin: Long,
    startStamp: String,
): String? {
    val match = XTREAM_LIVE_URL_REGEX.matchEntire(liveUrl) ?: return null
    val (base, user, pass, streamId) = match.destructured
    return "$base/timeshift/$user/$pass/$durationMin/$startStamp/$streamId.m3u8"
}

private val XTREAM_LIVE_URL_REGEX = Regex("(https?://[^/]+)/live/([^/]+)/([^/]+)/([^/.]+)\\.(?:m3u8|ts)")

private data class GuideSelection(
    val channel: LiveStreamDto,
    val program: ShortEpgResponse.ShortEpgItem,
)

/**
 * GUIA DE PROGRAMAÇÃO — 7 DIAS (v41 #epgView), que faltava na navegação:
 * abas de dia, categorias dos canais ao vivo em ordem alfabética, grade
 * paginada (20 canais) com os programas do dia em lista limpa (horário,
 * título e selo NO AR), painel do programa selecionado com Assistir /
 * catch-up / Lembrar / Gravar, e a lista de gravações agendadas.
 * Canal sem guia mostra "Sem guia", nunca tela vazia.
 */
@Composable
@Suppress("CyclomaticComplexMethod") // tela Compose: ramos são estados da UI
fun GuideScreen(
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
    playerVm: PlayerViewModel,
) {
    val context = LocalContext.current
    val session =
        appVm.uiState
            .collectAsState()
            .value.session
    val liveState by catalogVm.live.collectAsState()
    var day by remember { mutableIntStateOf(0) }
    var categoryId by remember { mutableStateOf<String?>(null) }
    var page by remember { mutableIntStateOf(0) }
    var selection by remember { mutableStateOf<GuideSelection?>(null) }
    val adultGate = rememberAdultGate()
    val xpro = remember { context.applicationContext as XProApp }
    val scope = rememberCoroutineScope()

    LaunchedEffect(session) {
        if (session != null) catalogVm.loadLive(session)
        // Agendamento antigo/preso se conserta ao abrir o guia, e o modo de
        // atualização do EPG é reaplicado (troca nas Configurações vale já).
        runCatching { RecordingManager.reconcile(context) }
        EpgUpdateManager.applyMode(context)
    }

    val categoryNames =
        remember(liveState.categories) {
            liveState.categories.sortedBy { it.categoryName.lowercase() }
        }
    val channels =
        remember(liveState.items, categoryId) {
            if (categoryId == null) {
                liveState.items
            } else {
                liveState.items.filter { it.categoryId == categoryId }
            }
        }
    val pageCount = maxOf(1, (channels.size + GUIDE_PER_PAGE - 1) / GUIDE_PER_PAGE)
    val safePage = page.coerceIn(0, pageCount - 1)
    val pageChannels = channels.drop(safePage * GUIDE_PER_PAGE).take(GUIDE_PER_PAGE)
    val categoryNameById =
        remember(liveState.categories) {
            liveState.categories.associate { it.categoryId to it.categoryName }
        }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AppHeader(
            onLista = {
                playerVm.stopAndClear()
                appVm.logout()
            },
            onSettings = { appVm.navigateTo(Screen.Settings) },
        )
        SectionNav(active = "guide") { screen -> if (screen != Screen.Guide) appVm.navigateToTab(screen) }
        AdultPinDialog(adultGate)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "📅 Guia de Programação — 7 dias",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier.weight(1f),
            )
            V41Button("🔄 Atualizar guia") {
                EpgUpdateManager.refreshNow(context)
                toast(context, "🔄 Atualizando o guia em segundo plano…")
            }
            Spacer(Modifier.width(6.dp))
            V41Button("← Voltar") { appVm.backOneStep() }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(GUIDE_DAYS) { offset ->
                V41Button(guideDayName(offset), red = offset == day) {
                    day = offset
                    page = 0
                    selection = null
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item(key = "todas") {
                V41Button("Todas", red = categoryId == null) {
                    categoryId = null
                    page = 0
                    selection = null
                }
            }
            items(categoryNames, key = { it.categoryId }) { cat ->
                V41Button(cat.categoryName, red = categoryId == cat.categoryId) {
                    categoryId = cat.categoryId
                    page = 0
                    selection = null
                }
            }
        }
        selection?.let { sel ->
            GuideProgramPanel(
                appVm = appVm,
                catalogVm = catalogVm,
                playerVm = playerVm,
                selection = sel,
                day = day,
                onClose = { selection = null },
            )
        }
        if (session == null) {
            Text(
                "Entre numa conta pra ver o guia.",
                color = XProTextDim,
                fontSize = 14.sp,
                modifier = Modifier.padding(12.dp),
            )
            return@Column
        }
        if (pageChannels.isEmpty()) {
            Text(
                when {
                    liveState.loading -> "Carregando canais…"
                    liveState.error != null -> liveState.error!!
                    categoryId == null -> "Nenhum canal."
                    else -> "Nenhum canal nesta categoria."
                },
                color = XProTextDim,
                fontSize = 14.sp,
                modifier = Modifier.padding(12.dp),
            )
        } else {
            LazyColumn(
                Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(pageChannels, key = { it.streamId }) { channel ->
                    GuideChannelRow(
                        catalogVm = catalogVm,
                        session = session,
                        channel = channel,
                        categoryName = categoryNameById[channel.categoryId] ?: "",
                        day = day,
                        onChannelClick = {
                            scope.launch {
                                adultGate.guard(
                                    xpro,
                                    categoryNameById[channel.categoryId] ?: channel.name,
                                ) {
                                    scope.launch {
                                        val url = catalogVm.resolveLivePlayUrl(session, channel)
                                        if (url.isNullOrBlank()) {
                                            toast(context, "Não consegui abrir este canal nesta lista.")
                                        } else {
                                            playerVm.play(
                                                NowPlaying(
                                                    url,
                                                    TitleCleaner.clean(channel.name),
                                                    "live",
                                                    channel.streamId.toString(),
                                                    image = channel.streamIcon,
                                                    accountKey = channel.accountKey,
                                                    originalId = channel.sourceId.toString(),
                                                ),
                                            )
                                            appVm.navigateTo(Screen.Live)
                                        }
                                    }
                                }
                            }
                        },
                        onProgramClick = { program -> selection = GuideSelection(channel, program) },
                    )
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            V41Button("← Anterior") {
                if (safePage > 0) page = safePage - 1 else toast(context, "Já está na primeira página.")
            }
            Text(
                "Página ${safePage + 1} de $pageCount • ${channels.size} canais",
                color = XProTextDim,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
            )
            V41Button("Próxima →") {
                if (safePage < pageCount - 1) page = safePage + 1 else toast(context, "Já está na última página.")
            }
        }
        ScheduledRecordings(onOpenRecordings = { appVm.navigateTo(Screen.Recordings) })
    }
}

/** Fileira de um canal no guia: nome/categoria + programas do dia. */
@Composable
private fun GuideChannelRow(
    catalogVm: CatalogViewModel,
    session: com.streamplayer.app.integrations.Session,
    channel: LiveStreamDto,
    categoryName: String,
    day: Int,
    onChannelClick: () -> Unit,
    onProgramClick: (ShortEpgResponse.ShortEpgItem) -> Unit,
) {
    val programs by produceState<List<ShortEpgResponse.ShortEpgItem>?>(initialValue = null, channel.streamId, day, session) {
        value = catalogVm.epgDay(session, channel, day)
    }
    val nowSec = System.currentTimeMillis() / MILLIS_PER_SECOND
    val onAir =
        programs
            ?.filter { it.startTimestamp <= nowSec && nowSec < it.stopTimestamp }
            ?.maxByOrNull { it.startTimestamp }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, XProBorder, RoundedCornerShape(8.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.tvFocusClickable(focusedScale = 1.03f) { onChannelClick() }) {
            Text(
                TitleCleaner.clean(channel.name),
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (categoryName.isNotEmpty()) {
                Text(categoryName, color = XProTextDim, fontSize = 11.sp)
            }
        }
        when {
            programs == null ->
                Text("Carregando...", color = XProTextDim, fontSize = 12.sp)
            programs!!.isEmpty() ->
                Text("Sem guia", color = XProTextDim, fontSize = 12.sp)
            else ->
                programs!!.forEach { program ->
                    val isOnAir = program === onAir
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (isOnAir) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                } else {
                                    Color.Transparent
                                },
                            ).tvFocusClickable(shape = RoundedCornerShape(6.dp), focusedScale = 1.03f) { onProgramClick(program) }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "${fmtTime(program.startTimestamp)}–${fmtTime(program.stopTimestamp)}",
                            color = XProTextDim,
                            fontSize = 12.sp,
                        )
                        Text(
                            program.title ?: "",
                            color = Color.White,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (isOnAir) {
                            Text(
                                "NO AR",
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Black,
                                modifier =
                                    Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(MaterialTheme.colorScheme.primary)
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
        }
    }
}

/** Painel do programa selecionado (#epgPrev): assistir/catch-up, lembrar, gravar. */
@Suppress("CyclomaticComplexMethod") // assistir/lembrar/gravar × no ar/futuro/encerrado
@Composable
private fun GuideProgramPanel(
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
    playerVm: PlayerViewModel,
    selection: GuideSelection,
    day: Int,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session =
        appVm.uiState
            .collectAsState()
            .value.session
    val program = selection.program
    val channel = selection.channel
    val nowSec = System.currentTimeMillis() / MILLIS_PER_SECOND
    val ended = program.stopTimestamp <= nowSec
    val onAir = nowSec >= program.startTimestamp && nowSec < program.stopTimestamp
    val margin by remember(context) { (context.applicationContext as XProApp).settings.recordingMarginMin }
        .collectAsState(initial = 0)
    val notificationPermission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }
    val playLabel =
        when {
            nowSec >= program.startTimestamp && nowSec < program.stopTimestamp -> "▶ Assistir agora"
            program.stopTimestamp <= nowSec -> "▶ Ver (catch-up)"
            else -> "▶ Assistir quando começar"
        }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, XProBorder, RoundedCornerShape(8.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(program.title ?: "", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Black)
        Text(
            "${guideDayName(day)} • ${fmtTime(program.startTimestamp)} - ${fmtTime(program.stopTimestamp)} • " +
                TitleCleaner.clean(channel.name),
            color = XProTextDim,
            fontSize = 12.sp,
        )
        Text(
            program.description?.takeIf { it.isNotBlank() } ?: "Sem descrição.",
            color = Color(0xFFD4D4D8),
            fontSize = 13.sp,
        )
        if (!ended && margin > 0) {
            Text(
                "⏺ A gravação começa ${margin}min antes e termina ${margin}min depois (margem das Configurações).",
                color = XProTextDim,
                fontSize = 12.sp,
            )
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                V41Button(playLabel, red = true) {
                    if (session == null) {
                        toast(context, "Entre numa conta pra assistir.")
                    } else {
                        askNotificationPermission()
                        scope.launch {
                            playGuideProgram(context, appVm, catalogVm, playerVm, session, selection)
                        }
                    }
                }
            }
            item {
                V41Button("🔔 Lembrar") {
                    when {
                        session == null -> toast(context, "Entre numa conta pra marcar lembrete.")
                        ended -> toast(context, "Este programa já terminou — use ▶ Ver (catch-up).")
                        else -> {
                            askNotificationPermission()
                            scope.launch {
                                val id =
                                    RecordingManager.scheduleReminder(
                                        context = context,
                                        channel = recordingChannelOf(session, channel),
                                        programmeTitle = program.title,
                                        startMs = program.startTimestamp * MILLIS_PER_SECOND,
                                        stopMs = program.stopTimestamp * MILLIS_PER_SECOND,
                                    )
                                toast(
                                    context,
                                    if (id > 0) {
                                        "🔔 Lembrete marcado: ${program.title ?: ""}"
                                    } else {
                                        "Não deu pra marcar o lembrete."
                                    },
                                )
                            }
                        }
                    }
                }
            }
            item {
                V41Button(if (onAir) "⏺ Gravar agora" else "⏺ Gravar") {
                    when {
                        session == null -> toast(context, "Entre numa conta pra gravar.")
                        ended -> toast(context, "Este programa já terminou — use ▶ Ver (catch-up).")
                        else -> {
                            askNotificationPermission()
                            scope.launch {
                                // URL resolvida agora (create_link) como reserva;
                                // na hora de gravar o worker re-resolve fresca.
                                val resolvedUrl = catalogVm.resolveLivePlayUrl(session, channel) ?: ""
                                val id =
                                    RecordingManager.scheduleProgramme(
                                        context = context,
                                        channel = recordingChannelOf(session, channel, resolvedUrl),
                                        programmeTitle = program.title,
                                        startMs = program.startTimestamp * MILLIS_PER_SECOND,
                                        stopMs = program.stopTimestamp * MILLIS_PER_SECOND,
                                    )
                                toast(
                                    context,
                                    when {
                                        id <= 0 -> "Não deu pra agendar a gravação."
                                        onAir -> "⏺ Gravando agora até o fim do programa."
                                        margin > 0 -> "⏺ Gravação agendada (com margem de ${margin}min)."
                                        else -> "⏺ Gravação agendada: ${program.title ?: ""}"
                                    },
                                )
                            }
                        }
                    }
                }
            }
            item {
                V41Button("Fechar") { onClose() }
            }
        }
    }
}

/**
 * Ação principal do programa: no ar = assistir (URL resolvida pelo
 * CatalogViewModel); já passou = catch-up derivado da URL resolvida;
 * futuro = lembrete. Nada de montar URL Xtream do session.host.
 */
private suspend fun playGuideProgram(
    context: android.content.Context,
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
    playerVm: PlayerViewModel,
    session: com.streamplayer.app.integrations.Session,
    selection: GuideSelection,
) {
    val program = selection.program
    val channel = selection.channel
    val nowSec = System.currentTimeMillis() / MILLIS_PER_SECOND
    when {
        nowSec >= program.startTimestamp && nowSec < program.stopTimestamp -> {
            val url = catalogVm.resolveLivePlayUrl(session, channel)
            if (url.isNullOrBlank()) {
                toast(context, "Não consegui abrir este canal nesta lista.")
            } else {
                playerVm.play(
                    NowPlaying(
                        url,
                        TitleCleaner.clean(channel.name),
                        "live",
                        channel.streamId.toString(),
                        image = channel.streamIcon,
                        accountKey = channel.accountKey,
                        originalId = channel.sourceId.toString(),
                    ),
                )
                appVm.navigateTo(Screen.Live)
            }
        }
        program.stopTimestamp <= nowSec -> {
            val durationMin =
                maxOf(1, (program.stopTimestamp - program.startTimestamp + SECONDS_PER_MINUTE - 1) / SECONDS_PER_MINUTE)
            val stamp =
                SimpleDateFormat("yyyy-MM-dd:HH-mm", Locale.getDefault())
                    .format(Date(program.startTimestamp * MILLIS_PER_SECOND))
            val liveUrl = catalogVm.resolveLivePlayUrl(session, channel)
            val catchupUrl = liveUrl?.let { catchupUrlFromResolvedLive(it, durationMin, stamp) }
            if (catchupUrl == null) {
                toast(context, "Catch-up não está disponível nesta lista/servidor.")
            } else {
                playerVm.playFullscreen(
                    context,
                    NowPlaying(
                        catchupUrl,
                        "${program.title ?: ""} — ${TitleCleaner.clean(channel.name)}",
                        "live",
                        channel.streamId.toString(),
                        image = channel.streamIcon,
                        accountKey = channel.accountKey,
                        originalId = channel.sourceId.toString(),
                    ),
                )
                toast(context, "Catch-up: se o provedor não tiver o arquivo, o player avisa.")
            }
        }
        else -> {
            RecordingManager.scheduleReminder(
                context = context,
                channel = recordingChannelOf(session, channel),
                programmeTitle = program.title,
                startMs = program.startTimestamp * MILLIS_PER_SECOND,
                stopMs = program.stopTimestamp * MILLIS_PER_SECOND,
            )
            toast(context, "Lembrete marcado para ${fmtTime(program.startTimestamp)}")
        }
    }
}

/**
 * "🔔 Meus lembretes" do v41, agora vivo: lembretes, gravações agendadas
 * (com o horário real, já com a margem) e gravação em andamento, com
 * cancelar/parar de verdade e atalho pras Gravações.
 */
@Composable
private fun ScheduledRecordings(onOpenRecordings: () -> Unit) {
    val context = LocalContext.current
    val db = remember { (context.applicationContext as XProApp).db }
    val scope = rememberCoroutineScope()
    val recordings by db.recordings().observeAll().collectAsState(initial = emptyList())
    val upcoming =
        recordings
            .filter {
                it.status == RecordingManager.STATUS_REMINDER ||
                    it.status == RecordingManager.STATUS_SCHEDULED ||
                    it.status == RecordingManager.STATUS_RECORDING
            }.sortedBy { it.effectiveStartMs }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "🔔 Meus lembretes e gravações",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier.weight(1f),
            )
            V41Button("⏺ Gravações →") { onOpenRecordings() }
        }
        if (upcoming.isEmpty()) {
            Text(
                "Nenhum lembrete. Toque num programa na grade e marque 🔔 Lembrar ou ⏺ Gravar.",
                color = XProTextDim,
                fontSize = 12.sp,
            )
        } else {
            upcoming.take(MAX_GUIDE_REMINDERS).forEach { rec ->
                val statusLabel =
                    when (rec.status) {
                        RecordingManager.STATUS_RECORDING -> "🔴 Gravando agora"
                        RecordingManager.STATUS_SCHEDULED ->
                            if (rec.marginMin > 0) {
                                "⏺ Gravação agendada (margem ${rec.marginMin}min)"
                            } else {
                                "⏺ Gravação agendada"
                            }
                        else -> "🔔 Lembrete"
                    }
                val whenLabel =
                    SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(rec.effectiveStartMs))
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(rec.programmeTitle ?: rec.channelName, color = Color.White, fontSize = 13.sp)
                        Text(
                            "$statusLabel • $whenLabel • ${rec.channelName}",
                            color = XProTextDim,
                            fontSize = 11.sp,
                        )
                    }
                    if (rec.status == RecordingManager.STATUS_RECORDING) {
                        V41Button("⏹ Parar") {
                            RecordingManager.stopRecording(context, rec.id)
                            toast(context, "⏹ Parando a gravação… o trecho fica em Gravações.")
                        }
                    } else {
                        Text(
                            "✕",
                            color = Color.White,
                            modifier =
                                Modifier
                                    .tvFocusClickable {
                                        scope.launch { RecordingManager.cancelScheduled(context, rec.id) }
                                        toast(context, "Cancelado.")
                                    }.padding(8.dp),
                        )
                    }
                }
            }
            if (upcoming.size > MAX_GUIDE_REMINDERS) {
                Text(
                    "…e mais ${upcoming.size - MAX_GUIDE_REMINDERS} em ⏺ Gravações.",
                    color = XProTextDim,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

/**
 * RÁDIO (v41 #radioView), que faltava na navegação: canais cuja categoria ou
 * nome contém "rádio", toque pra ouvir no player pequeno (com play/pause),
 * no molde da lista do v41.
 */
@Composable
fun RadioScreen(
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
    playerVm: PlayerViewModel,
) {
    val session =
        appVm.uiState
            .collectAsState()
            .value.session
    val liveState by catalogVm.live.collectAsState()
    val playerState by playerVm.state.collectAsState()
    val nowPlaying by playerVm.nowPlaying.collectAsState()
    val fullscreenOpen by com.streamplayer.app.feature.player.PlayerHolder.fullscreenOpenFlow
        .collectAsState()
    var query by remember { mutableStateOf("") }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(session) {
        if (session != null) catalogVm.loadLive(session)
    }

    val categoryNameById =
        remember(liveState.categories) {
            liveState.categories.associate { it.categoryId to it.categoryName }
        }
    val radios =
        remember(liveState.items, categoryNameById, query) {
            val radioRegex = Regex("r[áa]dio", RegexOption.IGNORE_CASE)
            liveState.items.filter { channel ->
                val category = categoryNameById[channel.categoryId] ?: ""
                (radioRegex.containsMatchIn(category) || radioRegex.containsMatchIn(channel.name)) &&
                    (query.isBlank() || channel.name.contains(query, ignoreCase = true))
            }
        }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AppHeader(
            onLista = {
                playerVm.stopAndClear()
                appVm.logout()
            },
            onSettings = { appVm.navigateTo(Screen.Settings) },
        )
        SectionNav(active = "radio") { screen -> if (screen != Screen.Radio) appVm.navigateToTab(screen) }
        com.streamplayer.app.designsystem.SearchFieldV41(
            value = query,
            onChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("📻 Rádio", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
            V41Button("← Voltar") { appVm.backOneStep() }
        }
        Text(
            "${radios.size} rádios",
            color = XProTextDim,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        nowPlaying?.let { np ->
            if (np.kind == "live") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .border(1.dp, XProBorder, RoundedCornerShape(8.dp))
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier
                            .width(160.dp)
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black),
                    ) {
                        PlayerSurface(
                            controller = playerVm.controller,
                            modifier = Modifier.fillMaxSize(),
                            useController = false,
                            active = !fullscreenOpen,
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(np.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text("Tocando agora", color = XProTextDim, fontSize = 11.sp)
                    }
                    V41Button(if (playerState.isPlaying) "⏸ Pausar" else "▶ Tocar") {
                        if (playerState.isPlaying) playerVm.pause() else playerVm.resume()
                    }
                    Spacer(Modifier.width(6.dp))
                    V41Button("⏺ Gravar") {
                        if (session == null) {
                            toast(context, "Entre numa conta pra gravar.")
                        } else {
                            scope.launch {
                                // Grava a URL resolvida que está tocando; se a
                                // rádio está na lista, leva a conta de origem
                                // pro worker re-resolver fresca (create_link).
                                val origin =
                                    radios.firstOrNull {
                                        it.sourceId.toString() == np.itemId ||
                                            it.streamId.toString() == np.itemId
                                    }
                                val id =
                                    RecordingManager.startNowUrl(
                                        context = context,
                                        sourceUrl = np.url,
                                        title = np.title,
                                        durationMin = RADIO_RECORD_MINUTES,
                                        channelName = np.title,
                                        accountKey = origin?.accountKey ?: "",
                                        channelId = origin?.sourceId?.toString() ?: "",
                                    )
                                toast(
                                    context,
                                    if (id > 0) {
                                        "⏺ Gravando a rádio por ${RADIO_RECORD_MINUTES}min (pare em Gravações)."
                                    } else {
                                        "Não deu pra começar a gravação."
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
        if (radios.isEmpty()) {
            Text(
                when {
                    liveState.loading -> "Carregando canais…"
                    liveState.error != null -> liveState.error!!
                    else -> "Nenhuma rádio nesta lista. O provedor precisa ter canais de rádio."
                },
                color = XProTextDim,
                fontSize = 14.sp,
                modifier = Modifier.padding(12.dp),
            )
        } else {
            LazyColumn(
                Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                items(radios, key = { it.streamId }) { channel ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, XProBorder, RoundedCornerShape(8.dp))
                            .tvFocusClickable(focusedScale = 1.03f) {
                                if (session != null) {
                                    scope.launch {
                                        val url = catalogVm.resolveLivePlayUrl(session, channel)
                                        if (url.isNullOrBlank()) {
                                            toast(context, "Não consegui abrir esta rádio nesta lista.")
                                        } else {
                                            playerVm.play(
                                                NowPlaying(
                                                    url,
                                                    TitleCleaner.clean(channel.name),
                                                    "live",
                                                    channel.streamId.toString(),
                                                    image = channel.streamIcon,
                                                    accountKey = channel.accountKey,
                                                    originalId = channel.sourceId.toString(),
                                                ),
                                            )
                                        }
                                    }
                                }
                            }.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "🎵 ${TitleCleaner.clean(channel.name)}",
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${categoryNameById[channel.categoryId] ?: ""} • toque para ouvir",
                                color = XProTextDim,
                                fontSize = 11.sp,
                            )
                        }
                        Text("▶", color = Color.White, fontSize = 16.sp)
                    }
                }
            }
        }
    }
}
