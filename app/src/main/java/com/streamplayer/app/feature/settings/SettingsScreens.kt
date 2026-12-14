package com.streamplayer.app.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.streamplayer.app.XProApp
import com.streamplayer.app.designsystem.tvFocusClickable
import com.streamplayer.app.designsystem.tvFocusHighlight
import com.streamplayer.app.integrations.AppLanguage
import com.streamplayer.app.integrations.AppTheme
import com.streamplayer.app.integrations.BackupManager
import com.streamplayer.app.integrations.BufferSize
import com.streamplayer.app.integrations.CaptionSize
import com.streamplayer.app.integrations.DecoderMode
import com.streamplayer.app.integrations.EpgUpdateMode
import com.streamplayer.app.integrations.LiveFormat
import com.streamplayer.app.integrations.PlayerSkin
import com.streamplayer.app.integrations.SpeedResult
import com.streamplayer.app.integrations.SpeedTest
import com.streamplayer.app.integrations.StalkerClient
import com.streamplayer.app.integrations.VideoQuality
import com.streamplayer.app.ui.AppViewModel
import com.streamplayer.app.ui.CatalogViewModel
import com.streamplayer.app.ui.ExpiryBanner
import com.streamplayer.app.ui.PlayerViewModel
import com.streamplayer.app.ui.Screen
import com.streamplayer.core.ParentalGate
import com.streamplayer.core.TitleCleaner
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.provider.Settings as AndroidSettings

private val ACCENT_CHOICES =
    listOf(
        "Vermelho X Pro" to 0xFFE50914.toInt(),
        "Azul" to 0xFF00A8E1.toInt(),
        "Roxo" to 0xFF7B2FF7.toInt(),
        "Verde" to 0xFF00B36B.toInt(),
        "Laranja" to 0xFFFF8A00.toInt(),
        "Rosa" to 0xFFFF2E88.toInt(),
        "Dourado" to 0xFFFFC107.toInt(),
        "Prata" to 0xFFC7CBD6.toInt(),
    )

private val CAPTION_COLORS =
    listOf(
        "Branco" to 0xFFFFFFFF.toInt(),
        "Amarelo" to 0xFFFFEB3B.toInt(),
        "Ciano" to 0xFF4DD0E1.toInt(),
        "Verde" to 0xFF69F0AE.toInt(),
    )

private val CAPTION_BGS =
    listOf(
        "Preto translúcido" to 0xB3000000.toInt(),
        "Preto" to 0xFF000000.toInt(),
        "Sem fundo" to 0x00000000,
    )

private val LANG_CHOICES =
    listOf(
        "Automático" to "",
        "Português" to "por",
        "Inglês" to "eng",
        "Espanhol" to "spa",
    )

private data class Area(
    val id: String,
    val label: String,
    val icon: String,
)

private val AREAS =
    listOf(
        Area("idioma", "Idioma", "🌐"),
        Area("tema", "Tema e cor", "🎨"),
        Area("player", "Player", "▶️"),
        Area("diagnostico", "Teste de conexão e diagnóstico", "📶"),
        Area("legendas", "Legendas e áudio", "💬"),
        Area("guia", "Guia de TV (EPG)", "📅"),
        Area("parental", "Controle parental", "🔒"),
        Area("interface", "Interface", "🖥️"),
        Area("gerenciar", "Gerenciar canais e categorias", "📋"),
        Area("busca", "Busca global", "🔍"),
        Area("historico", "Histórico de navegação", "🕘"),
        Area("sincronizacao", "Sincronizar aparelhos", "🔁"),
        Area("listas", "Minhas listas", "👥"),
        Area("ferramentas", "Ferramentas", "🧰"),
        Area("transmitir", "Transmitir para a TV", "📡"),
        Area("limpar", "Limpar dados", "🧹"),
        Area("sobre", "Sobre", "ℹ️"),
    )

/**
 * CONFIGURAÇÕES — painel em GRADE DE QUADRADINHOS (v2.1: apresentação que o
 * Willian escolheu, como a grade de Ajustes da Roku; o CONTEÚDO é o completo,
 * em paridade com o painel da LG 1.1.0), com a base do Android + as
 * obrigatórias da pesquisa dos apps grandes, TUDO funcionando e salvo:
 * tema/cor, buffer, decoder HW/SW, formato HLS×TS, layout do player (3),
 * legenda (aparência + idiomas), EPG (atualização, acerto de hora), PIN
 * (parental + proteger o painel), gerenciar canais/categorias, listas,
 * backup, diagnóstico/teste de internet, limpar dados e Sobre.
 * Se o PIN estiver protegendo o painel, pede o PIN antes de abrir.
 */
@Composable
fun SettingsScreen(
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
) {
    val context = LocalContext.current
    val xpro = remember { context.applicationContext as XProApp }
    val settings = xpro.settings
    val scope = rememberCoroutineScope()
    val parentalOn by settings.parentalEnabled.collectAsState(initial = false)
    val lockSettings by settings.lockSettings.collectAsState(initial = false)
    val unlocked by appVm.settingsUnlocked.collectAsState()
    val area by appVm.settingsArea.collectAsState()

    // Sair das Configurações religa o PIN do painel.
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { appVm.lockSettings() }
    }

    BackHandler(enabled = area != null) { appVm.setSettingsArea(null) }

    if (parentalOn && lockSettings && !unlocked) {
        PinGate(onUnlock = { appVm.unlockSettings() }, check = { appVm.checkPin(it) })
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (area != null) {
                Text(
                    "← ",
                    color = Color.White,
                    fontSize = 22.sp,
                    modifier = Modifier.tvFocusClickable { appVm.setSettingsArea(null) }.padding(end = 4.dp),
                )
            }
            Text(
                AREAS.firstOrNull { it.id == area }?.label ?: "Configurações",
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        if (area == null) {
            SettingsAreaMenu(onSelect = { appVm.setSettingsArea(it) })
        } else {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SettingsAreaContent(area = area, xpro = xpro, appVm = appVm, catalogVm = catalogVm, onOpenArea = { appVm.setSettingsArea(it) })
            }
        }
    }
}

/**
 * Menu inicial do painel: GRADE DE QUADRADINHOS (escolha do Willian na
 * v2.1, como a grade de Ajustes da Roku) — um cartão por área, ícone grande
 * + nome, nas cores do X Pro. Nada de lista corrida de linhas.
 */
@Composable
private fun SettingsAreaMenu(onSelect: (String) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 148.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(AREAS, key = { it.id }) { a ->
            Column(
                Modifier
                    .aspectRatio(1.15f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .tvFocusClickable(shape = RoundedCornerShape(14.dp)) { onSelect(a.id) }
                    .padding(14.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(a.icon, fontSize = 30.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    a.label,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }
}

/** Despacha pra tela da área escolhida. */
@Composable
private fun SettingsAreaContent(
    area: String?,
    xpro: XProApp,
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
    onOpenArea: (String) -> Unit,
) {
    when (area) {
        "idioma" -> AreaIdioma(xpro)
        "tema" -> AreaTema(xpro)
        "player" -> AreaPlayer(xpro)
        "legendas" -> AreaLegendas(xpro)
        "guia" -> AreaGuia(xpro, appVm)
        "parental" -> AreaParental(xpro, catalogVm)
        "interface" -> AreaInterface(xpro)
        "gerenciar" -> AreaGerenciar(xpro, appVm, catalogVm)
        "busca" -> AreaBusca(appVm)
        "historico" -> AreaHistorico(xpro)
        "sincronizacao" -> AreaSincronizacao(xpro, catalogVm, onOpenArea)
        "listas" -> AreaListas(appVm, catalogVm)
        "diagnostico" -> {
            // Quadradinho próprio (v2.6): abre direto a tela de teste
            // de conexão + diagnóstico com copiar log.
            androidx.compose.runtime.LaunchedEffect(Unit) {
                appVm.setSettingsArea(null)
                appVm.navigateTo(Screen.Diagnostics)
            }
        }
        "ferramentas" -> AreaFerramentas(xpro, appVm, catalogVm)
        "transmitir" -> AreaTransmitir()
        "limpar" -> AreaLimpar(xpro, appVm)
        "sobre" -> AreaSobre()
    }
}

/** Tela de PIN que protege o próprio painel de Configurações. */
@Composable
private fun PinGate(
    onUnlock: () -> Unit,
    check: suspend (String) -> Boolean,
) {
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("🔒", fontSize = 40.sp)
        Spacer(Modifier.height(10.dp))
        Text("Configurações protegidas", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text("Digite o PIN pra continuar.", color = Color.LightGray, fontSize = 13.sp)
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = pin,
            onValueChange = { pin = it },
            label = { Text("PIN") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(4.dp)),
        )
        if (message.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(message, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
        }
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = {
                scope.launch {
                    if (check(pin)) {
                        onUnlock()
                    } else {
                        message = "PIN incorreto."
                        pin = ""
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50)),
        ) { Text("Desbloquear") }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
private fun RadioRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().tvFocusClickable(shape = RoundedCornerShape(12.dp), focusedScale = 1.03f, onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (selected) "●" else "○", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp)
        Spacer(Modifier.size(8.dp))
        Text(label, color = Color.White, fontSize = 15.sp)
    }
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Switch(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), checked = checked, onCheckedChange = onChange)
    }
}

// ---------------- Áreas ----------------

/** Busca global alcançável também pelas Configurações (a tela já existia). */
@Composable
private fun AreaBusca(appVm: AppViewModel) {
    SettingsCard("🔍 Busca global") {
        Text(
            "Procura em tudo de uma vez: canais, filmes, séries, atores e times. " +
                "Também fica no botão 🔍 Busca da tela inicial.",
            color = Color.LightGray,
            fontSize = 12.sp,
        )
        Button(onClick = { appVm.navigateTo(Screen.Search) }, modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50))) {
            Text("Abrir a busca global")
        }
    }
}

/** Histórico de navegação persistido (telas visitadas) + limpar. */
@Composable
private fun AreaHistorico(xpro: XProApp) {
    val settings = xpro.settings
    val scope = rememberCoroutineScope()
    val history by settings.navHistory.collectAsState(initial = emptyList())
    var message by remember { mutableStateOf("") }
    SettingsCard("🕘 Histórico de navegação") {
        if (history.isEmpty()) {
            Text("Nenhuma tela registrada ainda. Navegue pelo app e volte aqui.", color = Color.LightGray, fontSize = 12.sp)
        } else {
            history.forEachIndexed { index, entry ->
                Text("${index + 1}. $entry", color = Color.White, fontSize = 14.sp) // mais recente primeiro
            }
        }
        OutlinedButton(
            onClick = {
                scope.launch {
                    settings.clearNavHistory()
                    message = "Histórico limpo."
                }
            },
            enabled = history.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50)),
        ) { Text("🧹 Limpar histórico", color = Color.White) }
        if (message.isNotEmpty()) Text(message, color = Color(0xFF7CFC9A), fontSize = 12.sp)
    }
}

/**
 * Sincronização entre aparelhos: liga/desliga + código do cliente
 * (syncEnabled/syncCode da frente de dados). O mesmo código nos dois
 * aparelhos é o que pareia TV e celular; o motor de sincronização usa
 * esse código no caminho /sync/<código>.
 */
@Composable
private fun AreaSincronizacao(
    xpro: XProApp,
    catalogVm: CatalogViewModel,
    onOpenArea: (String) -> Unit,
) {
    val settings = xpro.settings
    val scope = rememberCoroutineScope()
    val syncOn by settings.syncEnabled.collectAsState(initial = false)
    val savedCode by settings.syncCode.collectAsState(initial = null)
    var codeInput by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    LaunchedEffect(savedCode) {
        if (codeInput.isEmpty() && !savedCode.isNullOrEmpty()) codeInput = savedCode!!
    }
    SettingsCard("🔁 Sincronizar aparelhos") {
        Text(
            "Com a sincronização ligada e o MESMO código nos dois aparelhos, favoritos, " +
                "continuar assistindo e ajustes ficam iguais na TV e no celular.",
            color = Color.LightGray,
            fontSize = 12.sp,
        )
        SwitchRow("Sincronização ligada", syncOn) { on ->
            scope.launch {
                // Pelo ViewModel: ligar sem código GERA um código (antes
                // ligava sem código e nunca sincronizava).
                val code = catalogVm.setSyncEnabled(on)
                if (on && !code.isNullOrBlank()) codeInput = code
                message =
                    if (on) {
                        "Sincronização ligada. Use o mesmo código no outro aparelho."
                    } else {
                        "Sincronização desligada neste aparelho."
                    }
            }
        }
        OutlinedTextField(
            value = codeInput,
            onValueChange = { codeInput = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(12) },
            label = { Text("Código de sincronização (o mesmo nos aparelhos)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(4.dp)),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    scope.launch {
                        if (codeInput.isNotBlank()) {
                            catalogVm.setSyncEnabled(true, codeInput)
                        } else {
                            settings.setSyncCode(codeInput)
                        }
                        message =
                            if (codeInput.isBlank()) {
                                "Código apagado."
                            } else {
                                "Código salvo e sincronização ligada. Digite o mesmo código no outro aparelho."
                            }
                    }
                },
                modifier = Modifier.weight(1f).tvFocusHighlight(shape = RoundedCornerShape(50)),
            ) { Text("Salvar código") }
            OutlinedButton(
                onClick = {
                    // Código novo de 6 letras/números, fácil de digitar na TV.
                    val alphabet = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
                    codeInput = (1..6).map { alphabet.random() }.joinToString("")
                    message = "Código gerado — toque em Salvar código e use o mesmo no outro aparelho."
                },
                modifier = Modifier.weight(1f).tvFocusHighlight(shape = RoundedCornerShape(50)),
            ) { Text("Gerar código", color = Color.White) }
        }
        if (message.isNotEmpty()) Text(message, color = Color(0xFF7CFC9A), fontSize = 12.sp)
        OutlinedButton(onClick = { onOpenArea("ferramentas") }, modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50))) {
            Text("💾 Backup e restauração (alternativa manual)", color = Color.White)
        }
    }
}

/** Idioma do app (v41: Português / English / Español) — aplica na casca na hora. */
@Composable
private fun AreaIdioma(xpro: XProApp) {
    val settings = xpro.settings
    val scope = rememberCoroutineScope()
    val language by settings.appLanguage.collectAsState(initial = AppLanguage.PT)
    SettingsCard("🌐 Idioma") {
        AppLanguage.entries.forEach { lang ->
            RadioRow(lang.label, language == lang) { scope.launch { settings.setAppLanguage(lang) } }
        }
        Text(
            "Muda os textos principais do app na hora.",
            color = Color.LightGray,
            fontSize = 12.sp,
        )
    }
}

/** Transmitir para a TV: Cast de verdade (diálogo de aparelhos) + espelhamento como reserva. */
@Composable
private fun AreaTransmitir() {
    val context = LocalContext.current
    var showCast by remember { mutableStateOf(false) }
    SettingsCard("📡 Transmitir para a TV") {
        Text(
            "Transmitir manda o vídeo para a TV e o celular vira o controle. " +
                "Só funciona com TV que tenha Chromecast ou espelhamento; TV muito antiga, sem nada disso, não recebe.",
            color = Color.LightGray,
            fontSize = 12.sp,
        )
        Button(
            onClick = { showCast = true },
            modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50)),
        ) { Text("Escolher a TV") }
        com.streamplayer.app.feature.player
            .CastControlBar()
        Text(
            "Nos players também tem o botão 📺 Transmitir.",
            color = Color.LightGray,
            fontSize = 12.sp,
        )
    }
    if (showCast) {
        com.streamplayer.app.feature.player.CastDeviceDialog(
            onDismiss = { showCast = false },
            onMirrorFallback = {
                showCast = false
                com.streamplayer.app.feature.player.ExternalActions
                    .openCastSettings(context)
            },
        )
    }
}

@Composable
private fun AreaTema(xpro: XProApp) {
    val settings = xpro.settings
    val scope = rememberCoroutineScope()
    val theme by settings.theme.collectAsState(initial = AppTheme.XPRO)
    val accent by settings.accentArgb.collectAsState(initial = null)
    SettingsCard("🎨 Tema") {
        AppTheme.entries.forEach { t ->
            RadioRow(t.label, theme == t) { scope.launch { settings.setTheme(t) } }
        }
    }
    SettingsCard("🌈 Cor de destaque") {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ACCENT_CHOICES.forEach { (_, argb) ->
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(if (accent == argb) 3.dp else 0.dp, Color.White, CircleShape)
                        .tvFocusClickable(shape = CircleShape) { scope.launch { settings.setAccent(argb) } },
                )
            }
        }
        Text("Toque numa cor pra aplicar na hora em todo o app.", color = Color.LightGray, fontSize = 12.sp)
    }
}

@Composable
private fun AreaPlayer(xpro: XProApp) {
    val settings = xpro.settings
    val scope = rememberCoroutineScope()
    val buffer by settings.bufferSize.collectAsState(initial = BufferSize.MEDIO)
    val decoder by settings.decoderMode.collectAsState(initial = DecoderMode.AUTO)
    val quality by settings.videoQuality.collectAsState(initial = VideoQuality.AUTO)
    val format by settings.liveFormat.collectAsState(initial = LiveFormat.HLS)
    val skin by settings.playerSkin.collectAsState(initial = PlayerSkin.XPRO)
    val autoNext by settings.autoNextEpisode.collectAsState(initial = true)
    val sleep by settings.sleepTimerMin.collectAsState(initial = 0)

    SettingsCard("⚡ Buffer (resposta do player)") {
        Text(
            "Buffer maior segura internet fraca; menor abre o canal mais rápido.",
            color = Color.LightGray,
            fontSize = 12.sp,
        )
        BufferSize.entries.forEach { b ->
            RadioRow(b.label, buffer == b) { scope.launch { settings.setBufferSize(b) } }
        }
    }
    SettingsCard("🧩 Decoder de vídeo") {
        Text(
            "Se der tela preta com som, troque pra Software. Hardware é o mais leve quando funciona.",
            color = Color.LightGray,
            fontSize = 12.sp,
        )
        DecoderMode.entries.forEach { d ->
            RadioRow(d.label, decoder == d) { scope.launch { settings.setDecoderMode(d) } }
        }
    }
    SettingsCard("📺 Qualidade de vídeo") {
        Text(
            "Limita a qualidade máxima do vídeo — útil pra internet fraca ou pra economizar dados.",
            color = Color.LightGray,
            fontSize = 12.sp,
        )
        VideoQuality.entries.forEach { q ->
            RadioRow(q.label, quality == q) { scope.launch { settings.setVideoQuality(q) } }
        }
    }
    SettingsCard("📡 Formato dos canais ao vivo") {
        LiveFormat.entries.forEach { f ->
            RadioRow(f.label, format == f) { scope.launch { settings.setLiveFormat(f) } }
        }
        Text("Vale pros próximos canais que você abrir.", color = Color.LightGray, fontSize = 12.sp)
    }
    SettingsCard("🎭 Layout do player") {
        Text(
            "Muda o visual dos controles do player na hora. O X Pro é o padrão.",
            color = Color.LightGray,
            fontSize = 12.sp,
        )
        PlayerSkin.entries.forEach { s ->
            RadioRow(s.label, skin == s) { scope.launch { settings.setPlayerSkin(s) } }
        }
    }
    SettingsCard("⏭️ Reprodução") {
        SwitchRow("Próximo episódio automático", autoNext) { scope.launch { settings.setAutoNextEpisode(it) } }
        Text("Desligar sozinho (sleep timer)", color = Color.White, fontSize = 14.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0, 15, 30, 45, 60).forEach { min ->
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (sleep == min) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                        .tvFocusClickable { scope.launch { settings.setSleepTimerMin(min) } }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(if (min == 0) "Off" else "${min}min", color = Color.White, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun AreaLegendas(xpro: XProApp) {
    val settings = xpro.settings
    val scope = rememberCoroutineScope()
    val size by settings.captionSize.collectAsState(initial = CaptionSize.MEDIA)
    val colorArgb by settings.captionColorArgb.collectAsState(initial = 0xFFFFFFFF.toInt())
    val bgArgb by settings.captionBgArgb.collectAsState(initial = 0xB3000000.toInt())
    val audioLang by settings.prefAudioLang.collectAsState(initial = "")
    val subLang by settings.prefSubLang.collectAsState(initial = "")

    SettingsCard("🔠 Tamanho da legenda") {
        CaptionSize.entries.forEach { s ->
            RadioRow(s.label, size == s) { scope.launch { settings.setCaptionSize(s) } }
        }
    }
    SettingsCard("🎨 Cor da legenda") {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CAPTION_COLORS.forEach { (label, argb) ->
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(if (colorArgb == argb) 3.dp else 0.dp, MaterialTheme.colorScheme.primary, CircleShape)
                        .tvFocusClickable(shape = CircleShape) { scope.launch { settings.setCaptionColor(argb) } },
                )
            }
        }
        Text(CAPTION_COLORS.firstOrNull { it.second == colorArgb }?.first ?: "", color = Color.LightGray, fontSize = 12.sp)
    }
    SettingsCard("⬛ Fundo da legenda") {
        CAPTION_BGS.forEach { (label, argb) ->
            RadioRow(label, bgArgb == argb) { scope.launch { settings.setCaptionBg(argb) } }
        }
    }
    SettingsCard("🗣️ Idioma preferido (lembrado)") {
        Text("Áudio", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        LANG_CHOICES.forEach { (label, code) ->
            RadioRow(label, audioLang == code) { scope.launch { settings.setPrefAudioLang(code) } }
        }
        Text("Legenda", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        (LANG_CHOICES + ("Desligadas" to "off")).forEach { (label, code) ->
            RadioRow(label, subLang == code) { scope.launch { settings.setPrefSubLang(code) } }
        }
    }
}

@Composable
private fun AreaGuia(
    xpro: XProApp,
    appVm: AppViewModel,
) {
    val settings = xpro.settings
    val scope = rememberCoroutineScope()
    val mode by settings.epgUpdateMode.collectAsState(initial = EpgUpdateMode.ON_OPEN)
    val shift by settings.epgTimeShiftHours.collectAsState(initial = 0)
    val lastMs by settings.epgLastUpdateMs.collectAsState(initial = 0L)
    val margin by settings.recordingMarginMin.collectAsState(initial = 0)

    SettingsCard("🔄 Atualização do guia") {
        EpgUpdateMode.entries.forEach { m ->
            RadioRow(m.label, mode == m) {
                scope.launch {
                    settings.setEpgUpdateMode(m)
                    // Trocar o modo entra em vigor NA HORA (agenda/cancela o
                    // periódico), sem esperar o próximo ciclo.
                    com.streamplayer.app.integrations.EpgUpdateManager
                        .applyMode(xpro)
                }
            }
        }
        Button(
            onClick = {
                com.streamplayer.app.integrations.EpgUpdateManager
                    .refreshNow(xpro)
            },
            modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50)),
        ) {
            Text("Atualizar guia agora")
        }
        Text(
            if (lastMs > 0) {
                "Última atualização: ${SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(lastMs))}"
            } else {
                "O guia ainda não foi atualizado neste aparelho."
            },
            color = Color.LightGray,
            fontSize = 12.sp,
        )
    }
    SettingsCard("🕐 Acerto de hora do guia") {
        Text(
            "Se os programas aparecem adiantados ou atrasados, ajuste aqui até bater com o horário real.",
            color = Color.LightGray,
            fontSize = 12.sp,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Button(
                modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)),
                onClick = { scope.launch { settings.setEpgTimeShiftHours(shift - 1) } },
            ) { Text("− 1h") }
            Text(
                when {
                    shift == 0 -> "Sem ajuste"
                    shift > 0 -> "+$shift h"
                    else -> "$shift h"
                },
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Button(
                modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)),
                onClick = { scope.launch { settings.setEpgTimeShiftHours(shift + 1) } },
            ) { Text("+ 1h") }
        }
    }
    SettingsCard("⏺️ Margem da gravação") {
        Text(
            "Ao agendar uma gravação pelo guia, ela começa antes e termina depois do programa.",
            color = Color.LightGray,
            fontSize = 12.sp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0, 5, 10, 15).forEach { min ->
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (margin == min) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                        .tvFocusClickable { scope.launch { settings.setRecordingMarginMin(min) } }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(if (min == 0) "Sem margem" else "${min}min", color = Color.White, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
@Suppress("CyclomaticComplexMethod") // tela Compose: ramos são estados da UI
private fun AreaParental(
    xpro: XProApp,
    catalogVm: CatalogViewModel,
) {
    val settings = xpro.settings
    val scope = rememberCoroutineScope()
    val parentalOn by settings.parentalEnabled.collectAsState(initial = false)
    val adultHidden by settings.adultHidden.collectAsState(initial = true)
    val lock by settings.lockSettings.collectAsState(initial = false)
    var currentPin by remember { mutableStateOf("") }
    var pinInput by remember { mutableStateOf("") }
    var pinMessage by remember { mutableStateOf("") }

    SettingsCard("🔒 PIN parental") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Ativado", color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Switch(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), checked = parentalOn, onCheckedChange = { on ->
                if (on && !parentalOn) {
                    pinMessage = "Defina um PIN abaixo pra ativar o controle parental."
                }
                if (!on && parentalOn) {
                    // Desligar também pede o PIN atual: sem ele, continua ligado.
                    scope.launch {
                        if (settings.checkParentalPin(currentPin)) {
                            settings.disableParental()
                            currentPin = ""
                            pinMessage = "Controle parental desligado."
                        } else {
                            pinMessage = "Digite o PIN atual correto pra desligar."
                        }
                    }
                }
            })
        }
        if (parentalOn) {
            OutlinedTextField(
                value = currentPin,
                onValueChange = { currentPin = it.filter { c -> c.isDigit() }.take(8) },
                label = { Text("PIN atual (obrigatório pra alterar ou desligar)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(4.dp)),
            )
        }
        OutlinedTextField(
            value = pinInput,
            onValueChange = { pinInput = it.filter { c -> c.isDigit() }.take(8) },
            label = { Text(if (parentalOn) "Novo PIN (4 a 8 números)" else "PIN (4 a 8 números)") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(4.dp)),
        )
        Button(
            onClick = {
                scope.launch {
                    when {
                        !ParentalGate.isValidPinFormat(pinInput) ->
                            pinMessage = "PIN inválido: use de 4 a 8 números."
                        // Alterar PIN exige o PIN ATUAL certo primeiro.
                        parentalOn && !settings.checkParentalPin(currentPin) ->
                            pinMessage = "PIN atual incorreto — o PIN não foi alterado."
                        else -> {
                            settings.setParentalPin(pinInput)
                            pinMessage =
                                if (parentalOn) {
                                    "PIN alterado com sucesso."
                                } else {
                                    "PIN definido e controle parental ativado."
                                }
                            pinInput = ""
                            currentPin = ""
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50)),
        ) { Text(if (parentalOn) "Alterar PIN" else "Definir PIN") }
        if (pinMessage.isNotEmpty()) Text(pinMessage, color = Color.LightGray, fontSize = 12.sp)
        Text(
            "Com o PIN ativo, abrir categoria/canal/filme/série adulto pede o PIN na hora — " +
                "não é só esconder da lista.",
            color = Color.LightGray,
            fontSize = 12.sp,
        )
    }
    SettingsCard("🙈 Conteúdo adulto") {
        SwitchRow("Esconder conteúdo adulto das listas", adultHidden) {
            scope.launch {
                settings.setAdultHidden(it)
                // Vale na hora nas grades, mesmo com "atualizar ao abrir" desligado.
                catalogVm.refreshCatalog()
            }
        }
        Text(
            "Desligando aqui, o conteúdo adulto volta pras listas — mas continua pedindo o PIN pra abrir.",
            color = Color.LightGray,
            fontSize = 12.sp,
        )
    }
    SettingsCard("⚙️ Proteção do painel") {
        SwitchRow("Pedir o PIN pra abrir as Configurações", lock && parentalOn) {
            // Sem PIN definido a chave não arma escondida pra depois.
            if (parentalOn) {
                scope.launch { settings.setLockSettings(it) }
            }
        }
        if (!parentalOn) {
            Text("Defina um PIN acima pra poder ligar esta proteção.", color = Color.LightGray, fontSize = 12.sp)
        }
    }
}

@Composable
private fun AreaInterface(xpro: XProApp) {
    val settings = xpro.settings
    val scope = rememberCoroutineScope()
    val horizontal by settings.horizontalMode.collectAsState(initial = false)
    val showSports by settings.showSportsOnHome.collectAsState(initial = true)
    val refresh by settings.refreshOnOpen.collectAsState(initial = true)
    val openLast by settings.openLastChannel.collectAsState(initial = false)
    SettingsCard("🏠 Tela inicial") {
        SwitchRow("Mostrar Jogos de hoje na tela inicial", showSports) {
            scope.launch { settings.setShowSportsOnHome(it) }
        }
        SwitchRow("Ao entrar, abrir o último canal assistido", openLast) {
            scope.launch { settings.setOpenLastChannel(it) }
        }
    }
    SettingsCard("↔ Modo horizontal") {
        SwitchRow("Manter o app na horizontal (paisagem)", horizontal) {
            scope.launch { settings.setHorizontalMode(it) }
        }
        Text(
            "Ligado, o app fica deitado de verdade (vale também pro botão ↔ das telas). " +
                "Desligado, segue a rotação do aparelho.",
            color = Color.LightGray,
            fontSize = 12.sp,
        )
    }
    SettingsCard("🔄 Listas") {
        SwitchRow("Atualizar as listas ao abrir (canais novos aparecem sozinhos)", refresh) {
            scope.launch { settings.setRefreshOnOpen(it) }
        }
    }
}

@Composable
private fun AreaGerenciar(
    xpro: XProApp,
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
) {
    val settings = xpro.settings
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val session =
        appVm.uiState
            .collectAsState()
            .value.session
    val hidden by settings.hiddenCategories.collectAsState(initial = emptySet())
    val liveState by catalogVm.live.collectAsState()
    val moviesState by catalogVm.movies.collectAsState()
    val seriesState by catalogVm.series.collectAsState()
    var search by remember { mutableStateOf("") }

    if (session == null) {
        Text("Entre numa conta pra gerenciar os canais dela.", color = Color.LightGray, fontSize = 14.sp)
        return
    }
    LaunchedEffect(session) {
        catalogVm.loadLive(session)
        catalogVm.loadMovies(session)
        catalogVm.loadSeries(session)
    }

    // SEM ARMADILHA (v2.3): o catálogo filtra os ocultos ANTES de chegar
    // aqui, então categoria/canal escondido sumia desta tela e não tinha
    // como religar. Correção nesta frente: (1) o nome de cada item oculto
    // fica guardado ao esconder; (2) tudo que está oculto continua listado
    // no cartão "Ocultos" abaixo, com a chave pra mostrar de novo;
    // (3) religar FORÇA a recarga da seção (limpa os itens pra não cair no
    // "já carregado, pula" do CatalogViewModel) — depois de recarregar,
    // continua desoculto porque a chave sai do conjunto persistido.
    val namePrefs =
        remember {
            context.getSharedPreferences("xpro_hidden_names", Context.MODE_PRIVATE)
        }

    fun forceReload(section: String) {
        when (section) {
            "live", "ch" -> {
                catalogVm.live.value = catalogVm.live.value.copy(items = emptyList())
                catalogVm.loadLive(session)
            }
            "movie" -> {
                catalogVm.movies.value = catalogVm.movies.value.copy(items = emptyList())
                catalogVm.loadMovies(session)
            }
            "series" -> {
                catalogVm.series.value = catalogVm.series.value.copy(items = emptyList())
                catalogVm.loadSeries(session)
            }
        }
    }

    fun toggle(
        section: String,
        id: String,
        name: String,
        hide: Boolean,
    ) {
        if (hide) {
            namePrefs.edit().putString("$section:$id", name).apply()
        }
        scope.launch {
            settings.setCategoryHidden(section, id, hide)
            forceReload(section)
        }
    }

    Text(
        "Desligue o que você não usa: some da grade na hora e volta quando ligar de novo. Nada é apagado da sua lista.",
        color = Color.LightGray,
        fontSize = 12.sp,
    )

    // Cartão dos OCULTOS: sempre visível aqui, mesmo fora das listas.
    if (hidden.isNotEmpty()) {
        SettingsCard("🙈 Ocultos agora (ligue pra mostrar de novo)") {
            hidden.sorted().forEach { key ->
                val section = key.substringBefore(':')
                val id = key.substringAfter(':')
                val savedName = namePrefs.getString(key, null)
                val sectionLabel =
                    when (section) {
                        "live" -> "Categoria Ao Vivo"
                        "movie" -> "Categoria Filmes"
                        "series" -> "Categoria Séries"
                        "ch" -> "Canal"
                        else -> section
                    }
                SwitchRow(savedName ?: "$sectionLabel oculto(a) (id $id)", false) { show ->
                    if (show) toggle(section, id, savedName ?: id, hide = false)
                }
            }
            Text(
                "Religar aqui traz de volta na hora e continua visível depois de recarregar o app.",
                color = Color(0xFF7CFC9A),
                fontSize = 12.sp,
            )
        }
    }

    CategoryGroup("📺 Categorias — Ao Vivo", "live", liveState.categories.map { it.categoryId to it.categoryName }, hidden) { id, name, hide ->
        toggle("live", id, name, hide)
    }
    CategoryGroup("🎬 Categorias — Filmes", "movie", moviesState.categories.map { it.categoryId to it.categoryName }, hidden) { id, name, hide ->
        toggle("movie", id, name, hide)
    }
    CategoryGroup("🍿 Categorias — Séries", "series", seriesState.categories.map { it.categoryId to it.categoryName }, hidden) { id, name, hide ->
        toggle("series", id, name, hide)
    }

    SettingsCard("📡 Canais ao vivo (mostrar/ocultar)") {
        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            label = { Text("Buscar canal") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(4.dp)),
        )
        val channels =
            remember(liveState.items, search) {
                val all = liveState.items
                val base = if (search.isBlank()) all else all.filter { it.name.contains(search, ignoreCase = true) }
                base.take(200)
            }
        LazyColumn(Modifier.fillMaxWidth().height(380.dp)) {
            items(channels, key = { it.streamId }) { ch ->
                // Chave pelo id ORIGINAL: vale com e sem a mescla de listas.
                val key = "ch:${ch.sourceId}"
                val legacyKey = "ch:${ch.streamId}"
                SwitchRow(TitleCleaner.clean(ch.name), key !in hidden && legacyKey !in hidden) { show ->
                    toggle("ch", ch.sourceId.toString(), TitleCleaner.clean(ch.name), hide = !show)
                }
            }
        }
        if (liveState.items.size > 200 && search.isBlank()) {
            Text("Mostrando os 200 primeiros — use a busca pra achar um canal específico.", color = Color.LightGray, fontSize = 11.sp)
        }
        Text(
            "Canal oculto sai desta lista, mas continua no cartão “Ocultos agora” aqui em cima pra religar.",
            color = Color.LightGray,
            fontSize = 11.sp,
        )
    }
}

@Composable
private fun CategoryGroup(
    title: String,
    section: String,
    cats: List<Pair<String, String>>,
    hidden: Set<String>,
    onToggle: (String, String, Boolean) -> Unit,
) {
    if (cats.isEmpty()) return
    SettingsCard(title) {
        cats.forEach { (id, name) ->
            val rawId = id.substringAfterLast('|')
            SwitchRow(
                name,
                "$section:$id" !in hidden && "$section:$rawId" !in hidden,
            ) { show -> onToggle(rawId, name, !show) }
        }
    }
}

@Composable
private fun AreaListas(
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
) {
    val accounts by appVm.accounts.collectAsState()
    val ui by appVm.uiState.collectAsState()
    val secondSession by catalogVm.secondSession.collectAsState()
    val secondEnabled by catalogVm.secondListEnabled.collectAsState()
    val scope = rememberCoroutineScope()
    var secondMessage by remember { mutableStateOf("") }
    var pendingRemove by remember { mutableStateOf<com.streamplayer.core.SavedAccount?>(null) }
    SettingsCard("📋 Minhas listas") {
        Text(
            "Até 5 contas/listas salvas, todas pré-preenchidas. Trocar de lista volta pra tela de perfis.",
            color = Color.LightGray,
            fontSize = 12.sp,
        )
        accounts.forEach { acc ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(acc.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(acc.host, color = Color.LightGray, fontSize = 11.sp)
                }
                OutlinedButton(
                    modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)),
                    onClick = { pendingRemove = acc },
                ) { Text("Remover", color = Color.White) }
            }
        }
        Button(onClick = { appVm.logout() }, modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50))) {
            Text("Trocar de lista / ver perfis")
        }
        // DUAS LISTAS AO MESMO TEMPO: a segunda conta entra mesclada no
        // catálogo (cada item sabe a conta de origem).
        Text(
            "Duas listas ao mesmo tempo: escolha outra conta salva pra entrar junto da atual.",
            color = Color.LightGray,
            fontSize = 12.sp,
        )
        accounts
            .filter { acc -> ui.session == null || "${acc.host}|${acc.user}" != ui.session?.accountKey }
            .forEach { acc ->
                val isSecond = secondSession?.accountKey == "${acc.host}|${acc.user}"
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(acc.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (isSecond && secondEnabled) "✅ Segunda lista ativa" else acc.host,
                            color = Color.LightGray,
                            fontSize = 11.sp,
                        )
                    }
                    if (isSecond) {
                        OutlinedButton(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), onClick = { catalogVm.setSecondList(null) }) {
                            Text("Desligar", color = Color.White)
                        }
                    } else {
                        OutlinedButton(
                            modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)),
                            onClick = {
                                secondMessage = "Conectando a segunda lista…"
                                scope.launch {
                                    catalogVm
                                        .connectSecondAccount(acc)
                                        .onSuccess { secondMessage = "✅ Segunda lista ligada: os catálogos entraram juntos." }
                                        .onFailure { secondMessage = "Não consegui conectar essa lista agora." }
                                }
                            },
                        ) { Text("Usar junto", color = Color.White) }
                    }
                }
            }
        if (secondMessage.isNotEmpty()) {
            Text(secondMessage, color = Color.White, fontSize = 13.sp)
        }
        OutlinedButton(onClick = { appVm.navigateTo(Screen.Login) }, modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50))) {
            Text("＋ Adicionar outra lista", color = Color.White)
        }
        OutlinedButton(onClick = { appVm.navigateTo(Screen.Stalker) }, modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50))) {
            Text("📡 Portal Stalker (MAC)", color = Color.White)
        }
    }
    pendingRemove?.let { acc ->
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            title = { Text("Remover esta conta?") },
            text = {
                Text(
                    "\"${acc.name}\" sai do aparelho com a senha salva. " +
                        "Pra voltar, vai precisar digitar servidor, usuário e senha de novo.",
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), onClick = {
                    // Se era a segunda lista, desliga a mescla junto —
                    // nada de catálogo fantasma de conta removida.
                    if (secondSession?.accountKey == "${acc.host}|${acc.user}") {
                        catalogVm.setSecondList(null)
                    }
                    appVm.removeAccount(acc)
                    pendingRemove = null
                }) { Text("Remover") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)),
                    onClick = { pendingRemove = null },
                ) {
                    Text("Voltar")
                }
            },
        )
    }
}

@Composable
private fun AreaFerramentas(
    xpro: XProApp,
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val theme by xpro.settings.theme.collectAsState(initial = AppTheme.XPRO)
    val accent by xpro.settings.accentArgb.collectAsState(initial = null)
    var backupMessage by remember { mutableStateOf("") }
    var backupText by remember { mutableStateOf("") }
    val exportLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
            if (uri != null) {
                scope.launch {
                    val text = BackupManager(xpro.db).export(theme.name, accent)
                    context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                    backupMessage = "Backup salvo. Guarde o arquivo em local seguro: ele contém suas contas."
                }
            }
        }
    val importLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) {
                scope.launch {
                    val text =
                        context.contentResolver
                            .openInputStream(uri)
                            ?.readBytes()
                            ?.toString(Charsets.UTF_8)
                    if (text != null) {
                        runCatching { BackupManager(xpro.db).import(text) }
                            .onSuccess {
                                backupMessage = "Backup restaurado: $it conta(s) recuperada(s)."
                                catalogVm.refreshCatalog()
                                scope.launch { catalogVm.restoreSecondList() }
                            }.onFailure { backupMessage = "Arquivo de backup inválido." }
                    }
                }
            }
        }

    SettingsCard("🧰 Ferramentas") {
        OutlinedButton(
            onClick = { appVm.navigateTo(Screen.Diagnostics) },
            modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50)),
        ) {
            Text("📶 Teste de internet e diagnóstico do player", color = Color.White)
        }
        OutlinedButton(onClick = { appVm.navigateTo(Screen.Renew) }, modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50))) {
            Text("💳 Renovar mensalidade (Pix)", color = Color.White)
        }
    }
    SettingsCard("💾 Backup e restauração") {
        Text(
            "O backup guarda suas contas, favoritos e ajustes num arquivo. Atenção: o arquivo contém as senhas das contas — guarde em local seguro.",
            color = Color.LightGray,
            fontSize = 12.sp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { exportLauncher.launch("xpro-backup.json") },
                modifier = Modifier.weight(1f).tvFocusHighlight(shape = RoundedCornerShape(50)),
            ) { Text("⬇ Exportar") }
            OutlinedButton(
                onClick = { importLauncher.launch(arrayOf("application/json")) },
                modifier = Modifier.weight(1f).tvFocusHighlight(shape = RoundedCornerShape(50)),
            ) {
                Text("📂 Restaurar de arquivo", color = Color.White)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    scope.launch {
                        val text = BackupManager(xpro.db).export(theme.name, accent)
                        backupText = text
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("backup-xpro", text))
                        backupMessage = "Backup copiado. Guarde em local seguro: ele contém suas contas."
                    }
                },
                modifier = Modifier.weight(1f).tvFocusHighlight(shape = RoundedCornerShape(50)),
            ) { Text("📋 Copiar backup", color = Color.White) }
            OutlinedButton(
                onClick = {
                    if (backupText.isBlank()) {
                        backupMessage = "Cole o texto do backup no campo abaixo primeiro."
                    } else {
                        scope.launch {
                            runCatching { BackupManager(xpro.db).import(backupText) }
                                .onSuccess {
                                    backupMessage = "Backup restaurado: $it conta(s) recuperada(s)."
                                    catalogVm.refreshCatalog()
                                    scope.launch { catalogVm.restoreSecondList() }
                                }.onFailure { backupMessage = "Texto de backup inválido." }
                        }
                    }
                },
                modifier = Modifier.weight(1f).tvFocusHighlight(shape = RoundedCornerShape(50)),
            ) { Text("↩ Restaurar do texto", color = Color.White) }
        }
        OutlinedTextField(
            value = backupText,
            onValueChange = { backupText = it },
            label = { Text("Texto do backup") },
            modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(4.dp)),
            minLines = 2,
            maxLines = 4,
        )
        if (backupMessage.isNotEmpty()) Text(backupMessage, color = Color.LightGray, fontSize = 12.sp)
    }
}

@Composable
private fun AreaLimpar(
    xpro: XProApp,
    appVm: AppViewModel,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val session =
        appVm.uiState
            .collectAsState()
            .value.session
    var message by remember { mutableStateOf("") }
    SettingsCard("🧹 Limpar dados do app") {
        Text(
            "Se algo travar, limpar o cache costuma resolver — sem apagar suas contas.",
            color = Color.LightGray,
            fontSize = 12.sp,
        )
        OutlinedButton(
            onClick = {
                scope.launch {
                    runCatching {
                        val loader = coil.Coil.imageLoader(context)
                        loader.memoryCache?.clear()
                        loader.diskCache?.clear()
                    }
                    message = "Cache de imagens limpo."
                }
            },
            modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50)),
        ) { Text("Limpar cache de imagens (capas)", color = Color.White) }
        OutlinedButton(
            onClick = {
                scope.launch {
                    xpro.db.seriesCache().clear()
                    message = "Cache de episódios limpo."
                }
            },
            modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50)),
        ) { Text("Limpar cache de episódios", color = Color.White) }
        OutlinedButton(
            onClick = {
                scope.launch {
                    xpro.db.catalogCache().clear()
                    message = "Cache do catálogo limpo — as listas baixam de novo ao abrir."
                }
            },
            modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50)),
        ) { Text("Limpar cache do catálogo", color = Color.White) }
        OutlinedButton(
            onClick = {
                scope.launch {
                    if (session != null) {
                        xpro.db.resume().clearFor(
                            com.streamplayer.app.integrations.db
                                .accountKeyOf(session.host, session.user),
                        )
                        message = "Continuar assistindo zerado."
                    }
                }
            },
            enabled = session != null,
            modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50)),
        ) { Text("Zerar o Continuar assistindo", color = Color.White) }
        if (message.isNotEmpty()) Text(message, color = Color(0xFF7CFC9A), fontSize = 12.sp)
    }
}

@Composable
private fun AreaSobre() {
    val context = LocalContext.current
    val info =
        remember {
            runCatching {
                val pi = context.packageManager.getPackageInfo(context.packageName, 0)
                @Suppress("DEPRECATION")
                "${pi.versionName} (código ${pi.versionCode})"
            }.getOrDefault("—")
        }
    val deviceId =
        remember {
            runCatching {
                AndroidSettings.Secure.getString(context.contentResolver, AndroidSettings.Secure.ANDROID_ID) ?: "—"
            }.getOrDefault("—")
        }
    SettingsCard("ℹ️ Sobre o X Pro Player") {
        Text("Versão do app: $info", color = Color.White, fontSize = 14.sp)
        Text("ID deste aparelho: $deviceId", color = Color.LightGray, fontSize = 12.sp)
        Text(
            "Motor de vídeo: Media3/ExoPlayer com decoder FFmpeg (HLS, DASH, SmoothStreaming, MKV, AVI e os codecs dos painéis).",
            color = Color.LightGray,
            fontSize = 12.sp,
        )
        Text(
            "Em caso de problema, informe a versão e o ID do aparelho pro suporte.",
            color = Color.LightGray,
            fontSize = 12.sp,
        )
    }
}

/** Renovação: cartão Pix + fornecedor (textos e chave EXATOS do app atual). */
@Composable
fun RenewScreen(appVm: AppViewModel) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    // Vencimento da conta (accountExpDate) com aviso de perto/vencido.
    val expDate by remember {
        (context.applicationContext as XProApp).settings.accountExpDate
    }.collectAsState(initial = null)

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Renovar mensalidade", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        if (expDate != null) {
            ExpiryBanner(expDate)
        } else {
            Text(
                "Vencimento da conta ainda não informado pelo servidor.",
                color = Color.LightGray,
                fontSize = 12.sp,
            )
        }
        SettingsCard("💠 Pagar com Pix") {
            Text("Chave Pix (celular):", color = Color.LightGray, fontSize = 13.sp)
            Text(PIX_KEY_DISPLAY, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("William Oliveira Coutinho — Mercado Pago", color = Color.LightGray, fontSize = 13.sp)
            Button(
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("pix", PIX_KEY_RAW))
                    copied = true
                },
                modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50)),
            ) { Text(if (copied) "✓ Chave copiada" else "📋 Copiar chave Pix") }
            Text(
                "Depois de pagar, envie o comprovante pro fornecedor pra sua lista ser renovada na hora.",
                color = Color.LightGray,
                fontSize = 12.sp,
            )
        }
        Button(
            onClick = {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/5566996209039?text=Quero%20renovar%20minha%20lista%20do%20X-Pro%20Player"))
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(intent) }
            },
            modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50)),
        ) { Text("Obter lista com fornecedor") }
    }
}

private const val PIX_KEY_RAW = "66996209039"
private const val PIX_KEY_DISPLAY = "(66) 99620-9039"

/**
 * Diagnóstico igual ao do app atual: teste de internet + log de diagnóstico,
 * somados ao estado do player (decoder em uso, formato) da v2.2.
 */
@Composable
fun DiagnosticsScreen(
    appVm: AppViewModel,
    playerVm: PlayerViewModel,
) {
    val scope = rememberCoroutineScope()
    val speedTest = remember { SpeedTest() }
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<SpeedResult?>(null) }
    val playerState by playerVm.state.collectAsState()
    val nowPlaying by playerVm.nowPlaying.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    var events by remember {
        mutableStateOf(
            com.streamplayer.app.feature.diagnostics.CrashCapture
                .eventsText(context),
        )
    }
    var copiedLog by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Diagnóstico", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        SettingsCard("📶 Teste de internet") {
            Button(
                onClick = {
                    running = true
                    scope.launch {
                        result = speedTest.run()
                        running = false
                    }
                },
                enabled = !running,
                modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50)),
            ) { Text(if (running) "Testando…" else "Iniciar teste") }
            if (running) CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            result?.let { r ->
                if (r.ok) {
                    Text("Velocidade: ${"%.1f".format(r.mbps)} Mb/s", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("Ping: ${r.pingMs} ms · Baixado: ${r.bytesRead / 1024} KB em ${r.elapsedMs} ms", color = Color.LightGray, fontSize = 13.sp)
                    Text(speedTest.verdict(r), color = Color(0xFF7CFC9A), fontSize = 14.sp)
                } else {
                    Text(speedTest.verdict(r), color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
                }
            }
        }
        SettingsCard("🎬 Player") {
            // Nunca a URL do stream aqui (carrega usuário/senha da lista).
            Text(
                "Tocando agora: ${nowPlaying?.title ?: "nada"}",
                color = Color.LightGray,
                fontSize = 13.sp,
            )
            Text(
                "Formato: ${com.streamplayer.core.Diagnostics.streamFormatLabel(playerState.currentUrl)}",
                color = Color.LightGray,
                fontSize = 13.sp,
            )
            Text(
                "Decoder de vídeo: ${com.streamplayer.core.Diagnostics.decoderLabel(playerState.videoDecoder)}",
                color = Color.LightGray,
                fontSize = 13.sp,
            )
            Text(
                "Decoder de áudio: ${com.streamplayer.core.Diagnostics.decoderLabel(playerState.audioDecoder)}",
                color = Color.LightGray,
                fontSize = 13.sp,
            )
            Text("Resolução: ${playerState.videoWidth}×${playerState.videoHeight}", color = Color.LightGray, fontSize = 13.sp)
            Text("Posição: ${playerState.positionMs / 1000}s de ${playerState.durationMs / 1000}s", color = Color.LightGray, fontSize = 13.sp)
            Text("Carregando (buffering): ${if (playerState.isBuffering) "sim" else "não"}", color = Color.LightGray, fontSize = 13.sp)
            playerState.error?.let {
                Text("Último erro: $it", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                playerState.errorCode?.let { code ->
                    Text(code, color = Color.Gray, fontSize = 11.sp)
                }
            }
            Text(
                "Motor: Media3/ExoPlayer com decoder FFmpeg — áudio AC3/EAC3/DTS sempre decodifica.",
                color = Color.LightGray,
                fontSize = 12.sp,
            )
        }
        SettingsCard("📋 Log de diagnóstico") {
            if (events.isBlank()) {
                Text("Nenhum evento registrado ainda.", color = Color.LightGray, fontSize = 13.sp)
            } else {
                Text(
                    events.takeLast(4000),
                    color = Color.LightGray,
                    fontSize = 11.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        // Relatório completo copiável (v2.6): player +
                        // eventos, mesmo sem evento registrado. Nunca a
                        // URL do stream (carrega usuário/senha).
                        // Busca fresco: a trilha de uso entra mesmo sem
                        // tocar em Atualizar antes de copiar (v2.8).
                        val freshEvents =
                            com.streamplayer.app.feature.diagnostics.CrashCapture
                                .eventsText(context)
                        events = freshEvents
                        val report =
                            buildString {
                                appendLine("X PRO — DIAGNÓSTICO")
                                appendLine("Tocando agora: ${nowPlaying?.title ?: "nada"}")
                                appendLine(
                                    "Formato: " +
                                        com.streamplayer.core.Diagnostics
                                            .streamFormatLabel(playerState.currentUrl),
                                )
                                appendLine(
                                    "Decoder de vídeo: " +
                                        com.streamplayer.core.Diagnostics
                                            .decoderLabel(playerState.videoDecoder),
                                )
                                appendLine(
                                    "Decoder de áudio: " +
                                        com.streamplayer.core.Diagnostics
                                            .decoderLabel(playerState.audioDecoder),
                                )
                                playerState.error?.let { appendLine("Último erro: $it") }
                                playerState.errorCode?.let { appendLine(it) }
                                appendLine()
                                appendLine("---- Eventos ----")
                                appendLine(freshEvents.ifBlank { "Nenhum evento registrado ainda." })
                            }
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("log-xpro", report))
                        copiedLog = true
                    },
                    modifier = Modifier.weight(1f).tvFocusHighlight(shape = RoundedCornerShape(50)),
                ) { Text(if (copiedLog) "✓ Copiado" else "📋 Copiar relatório/log", color = Color.White) }
                OutlinedButton(
                    onClick = {
                        events =
                            com.streamplayer.app.feature.diagnostics.CrashCapture
                                .eventsText(context)
                    },
                    modifier = Modifier.weight(1f).tvFocusHighlight(shape = RoundedCornerShape(50)),
                ) { Text("Atualizar", color = Color.White) }
            }
        }
    }
}

/** Portal Stalker (MAC): formulário + teste de handshake/perfil. */
@Composable
fun StalkerScreen(
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
) {
    val scope = rememberCoroutineScope()
    val client = remember { StalkerClient() }
    var portal by remember { mutableStateOf("") }
    var mac by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Portal Stalker (MAC)", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(
            "Pra listas que funcionam por endereço MAC (MAG/Stalker). Informe o portal do fornecedor e o MAC deste aparelho.",
            color = Color.LightGray,
            fontSize = 13.sp,
        )
        OutlinedTextField(
            value = portal,
            onValueChange = { portal = it },
            label = { Text("Endereço do portal") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(4.dp)),
        )
        OutlinedTextField(
            value = mac,
            onValueChange = { mac = it },
            label = { Text("MAC (ex.: 00:1A:79:00:00:00)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(4.dp)),
        )
        Button(
            onClick = {
                testing = true
                status = "Consultando o portal…"
                scope.launch {
                    val session = client.openSession(portal.trim(), mac.trim().uppercase())
                    testing = false
                    status =
                        if (session != null) {
                            val profile = client.profile(portal.trim(), mac.trim().uppercase(), session.token)
                            if (profile != null) {
                                "✅ Portal respondeu e o MAC foi aceito (perfil carregado)."
                            } else {
                                "⚠️ Handshake ok, mas o perfil não carregou — confira o MAC."
                            }
                        } else {
                            "❌ O portal não respondeu ao handshake — confira o endereço e o MAC."
                        }
                }
            },
            enabled = !testing && portal.isNotBlank() && mac.isNotBlank(),
            modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50)),
        ) { Text("Testar conexão com o portal") }
        // ENTRAR de verdade com o portal: vira conta salva e o catálogo
        // inteiro (canais/filmes/séries/EPG) vem do Stalker.
        Button(
            onClick = {
                testing = true
                status = "Entrando pelo portal…"
                scope.launch {
                    catalogVm
                        .connectStalker(portal.trim(), mac.trim().uppercase())
                        .onSuccess { session ->
                            testing = false
                            appVm.connectSession(session) { appVm.resetTo(com.streamplayer.app.ui.Screen.Home) }
                        }.onFailure {
                            testing = false
                            status = "❌ Não consegui entrar por esse portal — confira o endereço e o MAC."
                        }
                }
            },
            enabled = !testing && portal.isNotBlank() && mac.isNotBlank(),
            modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50)),
        ) { Text("▶ Entrar com este portal") }
        if (status.isNotEmpty()) Text(status, color = Color.White, fontSize = 14.sp)
    }
}
