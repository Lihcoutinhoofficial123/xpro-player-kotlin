package com.streamplayer.app.feature.profiles

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.streamplayer.app.XProApp
import com.streamplayer.app.designsystem.CinematicBackground
import com.streamplayer.app.designsystem.QrImage
import com.streamplayer.app.designsystem.tvFocusClickable
import com.streamplayer.app.designsystem.tvFocusHighlight
import com.streamplayer.app.ui.AppViewModel
import com.streamplayer.app.ui.CatalogViewModel
import com.streamplayer.app.ui.Screen
import com.streamplayer.core.SavedAccount
import kotlinx.coroutines.launch

/**
 * Avatares dos perfis (escolher/trocar no Gerenciar perfis): 10 gradientes.
 * O índice fica salvo na conta (AccountEntity.avatarIndex).
 */
private const val AV_RED_A: Long = 0xFFE50914
private const val AV_RED_B: Long = 0xFF8F060D
private const val AV_BLUE_A: Long = 0xFF00A8E1
private const val AV_BLUE_B: Long = 0xFF005F80
private const val AV_PURPLE_A: Long = 0xFF7B2FF7
private const val AV_PURPLE_B: Long = 0xFF3B0A75
private const val AV_GREEN_A: Long = 0xFF00B36B
private const val AV_GREEN_B: Long = 0xFF005C36
private const val AV_ORANGE_A: Long = 0xFFFF8A00
private const val AV_ORANGE_B: Long = 0xFF8A4A00
private const val AV_PINK_A: Long = 0xFFFF2E88
private const val AV_PINK_B: Long = 0xFF7A0E3F
private const val AV_GOLD_A: Long = 0xFFFFC107
private const val AV_GOLD_B: Long = 0xFF8A6500
private const val AV_TEAL_A: Long = 0xFF26C6DA
private const val AV_TEAL_B: Long = 0xFF006978
private const val AV_VIOLET_A: Long = 0xFFAB47BC
private const val AV_VIOLET_B: Long = 0xFF4A148C
private const val AV_GRAY_A: Long = 0xFF8D9EAD
private const val AV_GRAY_B: Long = 0xFF37474F

val AVATAR_GRADIENTS: List<List<Color>> =
    listOf(
        listOf(Color(AV_RED_A), Color(AV_RED_B)),
        listOf(Color(AV_BLUE_A), Color(AV_BLUE_B)),
        listOf(Color(AV_PURPLE_A), Color(AV_PURPLE_B)),
        listOf(Color(AV_GREEN_A), Color(AV_GREEN_B)),
        listOf(Color(AV_ORANGE_A), Color(AV_ORANGE_B)),
        listOf(Color(AV_PINK_A), Color(AV_PINK_B)),
        listOf(Color(AV_GOLD_A), Color(AV_GOLD_B)),
        listOf(Color(AV_TEAL_A), Color(AV_TEAL_B)),
        listOf(Color(AV_VIOLET_A), Color(AV_VIOLET_B)),
        listOf(Color(AV_GRAY_A), Color(AV_GRAY_B)),
    )

private val BRAND_RED = Color(0xFFE50914)

/**
 * X PRO 3D CROMADO (aprovado pelo Willian na prévia 13): X em cromado
 * vermelho e PRO em cromado prateado, com brilho — gradiente metálico +
 * sombra, nunca texto chapado.
 */
@Composable
fun ChromeBrand(fontSize: Int = 34) {
    val chromeRed =
        Brush.verticalGradient(
            listOf(Color(0xFFFF8A8A), Color(0xFFE50914), Color(0xFF7A0208), Color(0xFFFF4D4D)),
        )
    val chromeSilver =
        Brush.verticalGradient(
            listOf(Color.White, Color(0xFFD7E3F2), Color(0xFF6E7F95), Color(0xFFEAF2FF), Color(0xFF8FA3BC)),
        )
    val shadow = Shadow(color = Color.Black.copy(alpha = 0.85f), offset = Offset(0f, 3f), blurRadius = 6f)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "X",
            style = TextStyle(brush = chromeRed, fontSize = fontSize.sp, fontWeight = FontWeight.Black, shadow = shadow),
        )
        Text(
            " PRO",
            style = TextStyle(brush = chromeSilver, fontSize = fontSize.sp, fontWeight = FontWeight.Black, shadow = shadow),
        )
        Text("✦", color = Color.White, fontSize = (fontSize / 2).sp, fontWeight = FontWeight.Black)
    }
}

/** Ícone do app: bloco preto brilhante, X cromado e PRO embaixo (identidade oficial). */
@Composable
private fun ChromeIcon(sizeDp: Int = 96) {
    Box(
        Modifier
            .size(sizeDp.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF2A2A32), Color.Black)))
            .border(2.dp, BRAND_RED, RoundedCornerShape(24.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "X",
                style =
                    TextStyle(
                        brush =
                            Brush.verticalGradient(
                                listOf(Color.White, Color(0xFFC9D6E8), Color(0xFF5E6E84), Color(0xFFF2F7FF)),
                            ),
                        fontSize = (sizeDp / 2).sp,
                        fontWeight = FontWeight.Black,
                        shadow = Shadow(color = BRAND_RED.copy(alpha = 0.8f), offset = Offset(0f, 2f), blurRadius = 8f),
                    ),
            )
            Text("PRO", color = Color.White, fontSize = (sizeDp / 6).sp, fontWeight = FontWeight.Black)
        }
    }
}

/** Quadradinho de atalho do login aprovado (QR, M3U, Obter lista, Ativar cliente…). */
@Composable
private fun ShortcutTile(
    icon: String,
    label: String,
    borderColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black.copy(alpha = 0.55f))
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
            .tvFocusClickable(shape = RoundedCornerShape(14.dp), onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(icon, fontSize = 20.sp)
        Text(
            label,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * ENTRADA DO APP (a tela nº 1 em acabamento — "é ela que fala pro cliente"):
 * login cinematográfico com fundos do TMDB + PERFIS ESTILO NETFLIX com avatar,
 * adicionar/editar/remover e o modo GERENCIAR PERFIS.
 * SEM auto-login (regra do Willian): abrir mostra os perfis; conectar é o
 * toque explícito em Entrar (exceção: ativação por QR).
 */
@Composable
@Suppress("CyclomaticComplexMethod", "LongMethod") // tela Compose: ramos são estados da UI
fun ProfilesScreen(appVm: AppViewModel) {
    // Sair da tela enquanto conecta cancela: nada de entrar sozinho depois.
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { appVm.cancelConnect() }
    }
    val accounts by appVm.accounts.collectAsState()
    val ui by appVm.uiState.collectAsState()
    LaunchedEffect(Unit) { appVm.loadBackdrops() }

    var selected by remember { mutableIntStateOf(0) }
    var selectedTouched by remember { mutableStateOf(false) }
    val activeAccountKey by remember {
        (appVm.getApplication<android.app.Application>() as XProApp).settings.activeAccountKey
    }.collectAsState(initial = null)
    // Abre já no perfil da última conta usada (sem auto-login: só selecionado).
    LaunchedEffect(accounts, activeAccountKey) {
        if (!selectedTouched && activeAccountKey != null) {
            val idx = accounts.indexOfFirst { "${it.host}|${it.user}" == activeAccountKey }
            if (idx >= 0) selected = idx
        }
    }
    var managing by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<SavedAccount?>(null) }
    val sel = accounts.getOrNull(selected.coerceIn(0, (accounts.size - 1).coerceAtLeast(0)))

    Box(Modifier.fillMaxSize()) {
        CinematicBackground(ui.backdrops, Modifier.fillMaxSize())
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // X PRO cromado no topo (prévia aprovada) + ícone oficial.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ChromeBrand(fontSize = 30)
                Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(14.dp))
            ChromeIcon(sizeDp = 92)
            Spacer(Modifier.height(10.dp))
            Text("Filmes, séries e canais ao vivo", color = Color(0xFFA1A1AA), fontSize = 14.sp)
            Spacer(Modifier.height(22.dp))

            if (accounts.isEmpty()) {
                // Boas-vindas de quem ainda não tem conta (como no app atual):
                // apresenta o X Pro e chama pro Instagram oficial.
                Text("Bem-vindo ao X Pro!", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Sua TV vira cinema. Entre com sua lista:",
                    color = Color.LightGray,
                    fontSize = 14.sp,
                )
                Spacer(Modifier.height(14.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("📸 Siga a gente no Instagram", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text("@williannn0921", color = BRAND_RED, fontSize = 18.sp, fontWeight = FontWeight.Black)
                    Text(
                        "Novidades, lançamentos e cortes toda semana. Toque pra abrir.",
                        color = Color.LightGray,
                        fontSize = 12.sp,
                    )
                    OutlinedButton(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), onClick = { openInstagram(appVm) }) {
                        Text("Abrir o Instagram", color = Color.White)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text("Quem vai assistir?", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                Text(
                    "Nenhuma conta salva ainda. Adicione sua lista pra começar.",
                    color = Color.LightGray,
                    fontSize = 14.sp,
                )
            } else {
                Text(
                    if (managing) "Gerenciar perfis" else "Quem vai assistir?",
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(18.dp))
                // Fileira de avatares (estilo Netflix)
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(accounts.withIndex().toList(), key = { it.value.host + "|" + it.value.user }) { (idx, account) ->
                        ProfileAvatar(
                            account = account,
                            selected = idx == selected && !managing,
                            managing = managing,
                            onClick = {
                                if (managing) {
                                    editing = account
                                } else {
                                    selected = idx
                                    selectedTouched = true
                                }
                            },
                        )
                    }
                }
                Spacer(Modifier.height(18.dp))

                if (!managing && sel != null) {
                    // SEGUNDA ENTRADA aprovada: rosto da conta, Olá + nome
                    // editável, validade visível e um toque pra entrar.
                    val selColors = AVATAR_GRADIENTS[sel.avatar % AVATAR_GRADIENTS.size]
                    Box(contentAlignment = Alignment.BottomEnd) {
                        Box(
                            Modifier
                                .size(104.dp)
                                .clip(CircleShape)
                                .background(Brush.linearGradient(selColors))
                                .border(2.dp, Color.White.copy(alpha = 0.35f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                sel.name.take(1).uppercase(),
                                color = Color.White,
                                fontSize = 44.sp,
                                fontWeight = FontWeight.Black,
                            )
                        }
                        Box(
                            Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF00B36B))
                                .border(2.dp, Color.Black, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("✓", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Black)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Olá, ${sel.name}!", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Black)
                        Spacer(Modifier.width(8.dp))
                        // Editar o nome direto no "Quem vai assistir?"
                        // (ordem do Willian) — sem precisar do Gerenciar.
                        Text(
                            "✏️",
                            fontSize = 17.sp,
                            modifier =
                                Modifier
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.55f))
                                    .tvFocusClickable(shape = CircleShape) { editing = sel }
                                    .padding(7.dp),
                        )
                    }
                    Text("Sua lista está pronta. É só entrar.", color = Color.LightGray, fontSize = 14.sp)
                    Spacer(Modifier.height(14.dp))
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.Black.copy(alpha = 0.55f))
                            .border(1.dp, Color(0xFF3D3D55), RoundedCornerShape(14.dp))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(Modifier.fillMaxWidth()) {
                            Text("Conta", color = Color.LightGray, fontSize = 13.sp)
                            Spacer(Modifier.weight(1f))
                            Text("● Salva neste aparelho", color = Color(0xFF7CFC9A), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                        Row(Modifier.fillMaxWidth()) {
                            Text("Usuário", color = Color.LightGray, fontSize = 13.sp)
                            Spacer(Modifier.weight(1f))
                            Text(sel.user, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                        val expDate by remember {
                            (appVm.getApplication<android.app.Application>() as XProApp).settings.accountExpDate
                        }.collectAsState(initial = null)
                        val exp = expDate
                        val validity =
                            if (exp != null && activeAccountKey == "${sel.host}|${sel.user}") {
                                "até " +
                                    java
                                        .text
                                        .SimpleDateFormat("dd/MM/yyyy", java.util.Locale("pt", "BR"))
                                        .format(java.util.Date(exp * 1000))
                            } else {
                                sel.expiresAt
                            }
                        if (validity != null) {
                            Row(Modifier.fillMaxWidth()) {
                                Text("Validade", color = Color.LightGray, fontSize = 13.sp)
                                Spacer(Modifier.weight(1f))
                                Text(validity, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    if (ui.connecting) {
                        CircularProgressIndicator(color = BRAND_RED)
                    } else {
                        Button(
                            onClick = { appVm.connectWithAccount(sel) { appVm.resetTo(Screen.Home) } },
                            colors = ButtonDefaults.buttonColors(containerColor = BRAND_RED),
                            modifier = Modifier.fillMaxWidth().height(56.dp).tvFocusHighlight(shape = RoundedCornerShape(50)),
                            shape = RoundedCornerShape(14.dp),
                        ) { Text("▶  ENTRAR AGORA", fontSize = 17.sp, fontWeight = FontWeight.Black) }
                    }
                }
            }

            ui.error?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            }

            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                ShortcutTile("⇄", "Outra lista", Color(0xFF3D3D55), Modifier.weight(1f)) {
                    appVm.navigateTo(Screen.Login)
                }
                ShortcutTile("▦", "Ativar com QR", Color(0xFF00B36B), Modifier.weight(1f)) {
                    appVm.navigateTo(Screen.QrActivation)
                }
                if (accounts.isNotEmpty()) {
                    ShortcutTile("◎", if (managing) "Concluir" else "Perfis", Color(0xFF3D3D55), Modifier.weight(1f)) {
                        managing = !managing
                    }
                }
                ShortcutTile("📺", "Ativar cliente", BRAND_RED, Modifier.weight(1f)) {
                    appVm.navigateTo(Screen.Seller)
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "Filmes, séries e canais ao vivo · @williannn0921",
                color = Color(0xFFA1A1AA),
                fontSize = 12.sp,
            )
        }
    }

    // Edição do perfil (nome + avatar + remover) — dentro do Gerenciar perfis.
    editing?.let { account ->
        EditProfileDialog(
            appVm = appVm,
            account = account,
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun ProfileAvatar(
    account: SavedAccount,
    selected: Boolean,
    managing: Boolean,
    onClick: () -> Unit,
) {
    // Cartão do seletor no molde do v41 (.picker-card): 128px de largura,
    // gradiente escuro, borda #3d3d55, raio 16px; selecionado = borda
    // vermelha com brilho. A bola-avatar (64px) usa o gradiente do perfil.
    val colors = AVATAR_GRADIENTS[account.avatar % AVATAR_GRADIENTS.size]
    Column(
        Modifier
            .width(128.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF262636), Color(0xFF17171F), Color(0xFF101016))))
            .border(
                if (selected) 2.dp else 1.dp,
                if (selected) Color(0xFFE50914) else Color(0xFF3D3D55),
                RoundedCornerShape(16.dp),
            ).tvFocusClickable(shape = RoundedCornerShape(16.dp), onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(colors)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                account.name.take(1).uppercase(),
                color = Color.White,
                fontWeight = FontWeight.Black,
                fontSize = 26.sp,
            )
            if (managing) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .background(Color.Black.copy(alpha = 0.65f), CircleShape)
                        .padding(4.dp),
                ) {
                    Text("✏️", fontSize = 11.sp)
                }
            }
        }
        Text(
            account.name,
            color = if (selected) Color.White else Color.LightGray,
            fontSize = 13.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun EditProfileDialog(
    appVm: AppViewModel,
    account: SavedAccount,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(account.name) }
    var avatar by remember { mutableIntStateOf(account.avatar) }
    var confirmRemove by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Editar perfil") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nome do perfil") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(4.dp)),
                )
                Text("Avatar", fontWeight = FontWeight.Bold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(AVATAR_GRADIENTS.withIndex().toList(), key = { it.index }) { (idx, colors) ->
                        Box(
                            Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Brush.linearGradient(colors))
                                .then(
                                    if (avatar == idx) {
                                        Modifier.border(3.dp, Color.White, RoundedCornerShape(10.dp))
                                    } else {
                                        Modifier
                                    },
                                ).tvFocusClickable(shape = RoundedCornerShape(10.dp)) { avatar = idx },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(name.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Black, fontSize = 18.sp)
                        }
                    }
                }
                Text("Servidor: ${account.host}", color = Color.LightGray, fontSize = 12.sp)
                Text("Usuário: ${account.user}", color = Color.LightGray, fontSize = 12.sp)
                if (confirmRemove) {
                    Text("Remover este perfil do aparelho?", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            TextButton(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), onClick = {
                appVm.renameAccount(account, name)
                appVm.setAccountAvatar(account, avatar)
                onDismiss()
            }) { Text("Salvar") }
        },
        dismissButton = {
            Row {
                TextButton(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), onClick = {
                    if (confirmRemove) {
                        appVm.removeAccount(account)
                        onDismiss()
                    } else {
                        confirmRemove = true
                    }
                }) {
                    Text(if (confirmRemove) "Confirmar remoção" else "Remover perfil", color = MaterialTheme.colorScheme.error)
                }
                TextButton(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), onClick = onDismiss) { Text("Cancelar") }
            }
        },
    )
}

/**
 * Formulário de login — cara do app atual: título "Entrar com sua lista",
 * campos Usuário / Senha / Servidor, pré-preenchidos com a última conta,
 * e o modo M3U (link completo da lista é aceito e extrai as credenciais).
 */
@Composable
@Suppress("LongMethod", "CyclomaticComplexMethod") // tela Compose do login aprovado
fun LoginScreen(
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
) {
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { appVm.cancelConnect() }
    }
    val ui by appVm.uiState.collectAsState()
    val accounts by appVm.accounts.collectAsState()
    val last = accounts.lastOrNull()
    var host by remember { mutableStateOf(last?.host ?: "") }
    var user by remember { mutableStateOf(last?.user ?: "") }
    var pass by remember { mutableStateOf(last?.pass ?: "") }
    var m3uMode by remember { mutableStateOf(false) }
    var m3uLink by remember { mutableStateOf("") }
    var m3uBusy by remember { mutableStateOf(false) }
    var m3uError by remember { mutableStateOf<String?>(null) }
    var showPass by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Arquivo M3U do aparelho (SAF): o motor lê, guarda e entra igual a lista.
    val m3uFileLauncher =
        androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts
                .OpenDocument(),
        ) { uri: android.net.Uri? ->
            if (uri != null) {
                m3uBusy = true
                m3uError = null
                scope.launch {
                    catalogVm
                        .importM3uFile(uri)
                        .onSuccess { session -> appVm.connectSession(session) { appVm.resetTo(Screen.Home) } }
                        .onFailure { m3uError = "Não consegui ler essa lista. Confira o arquivo e tente de novo." }
                    m3uBusy = false
                }
            }
        }
    LaunchedEffect(last) {
        if (last != null && host.isEmpty() && user.isEmpty()) {
            host = last.host
            user = last.user
            pass = last.pass
        }
    }

    Box(Modifier.fillMaxSize()) {
        CinematicBackground(ui.backdrops, Modifier.fillMaxSize())
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ChromeBrand(fontSize = 30)
                Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            ChromeIcon(sizeDp = 92)
            Spacer(Modifier.height(12.dp))

            if (!m3uMode) {
                Text("Bem-vindo ao X Pro!", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Black)
                Text(
                    "Sua TV vira cinema. Entre com sua lista:",
                    color = Color.LightGray,
                    fontSize = 14.sp,
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = user,
                    onValueChange = { user = it },
                    label = { Text("USUÁRIO") },
                    placeholder = { Text("Digite o usuário") },
                    leadingIcon = { Text("👤") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(4.dp)),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text("SENHA") },
                    placeholder = { Text("Digite a senha") },
                    singleLine = true,
                    leadingIcon = { Text("🔒") },
                    trailingIcon = {
                        Text(
                            if (showPass) "🙈" else "👁",
                            modifier = Modifier.tvFocusClickable { showPass = !showPass }.padding(8.dp),
                        )
                    },
                    visualTransformation =
                        if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(4.dp)),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("SERVIDOR") },
                    placeholder = { Text("servidor.online") },
                    leadingIcon = { Text("🌐") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(4.dp)),
                )
                // Servidores recentes: toque preenche o campo.
                val recentServers by remember {
                    (appVm.getApplication<android.app.Application>() as XProApp).settings.recentServers
                }.collectAsState(initial = emptyList())
                val recentFinal =
                    (recentServers + accounts.map { it.host }).distinct().filter { it.isNotBlank() }.take(6)
                if (recentFinal.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Servidores recentes — toque pra preencher:",
                        color = Color.LightGray,
                        fontSize = 12.sp,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        items(recentFinal, key = { it }) { server ->
                            Text(
                                server,
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier =
                                    Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (host == server) BRAND_RED else Color(0xFF272736))
                                        .tvFocusClickable { host = server }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
                Text(
                    "Endereço curto ou link completo — aceita os dois de boa, o aplicativo entende. Fica salvo neste aparelho.",
                    color = Color.LightGray,
                    fontSize = 11.sp,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
                Spacer(Modifier.height(16.dp))
                if (ui.connecting) {
                    CircularProgressIndicator(color = BRAND_RED)
                } else {
                    Button(
                        onClick = { appVm.connectWith(host, user.trim(), pass.trim()) { appVm.resetTo(Screen.Home) } },
                        colors = ButtonDefaults.buttonColors(containerColor = BRAND_RED),
                        modifier = Modifier.fillMaxWidth().height(56.dp).tvFocusHighlight(shape = RoundedCornerShape(50)),
                        shape = RoundedCornerShape(14.dp),
                    ) { Text("▶  ENTRAR", fontSize = 17.sp, fontWeight = FontWeight.Black) }
                }
                Spacer(Modifier.height(14.dp))
                Text("— ou entre sem digitar —", color = Color.LightGray, fontSize = 12.sp)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    ShortcutTile("▦", "Ativar com QR", Color(0xFF00B36B), Modifier.weight(1f)) {
                        appVm.navigateTo(Screen.QrActivation)
                    }
                    ShortcutTile("🔗", "Lista M3U", Color(0xFF3D3D55), Modifier.weight(1f)) {
                        m3uMode = true
                    }
                    ShortcutTile("🎁", "Obter lista", Color(0xFF3D3D55), Modifier.weight(1f)) {
                        openSupplier(appVm)
                    }
                    ShortcutTile("📺", "Ativar cliente", BRAND_RED, Modifier.weight(1f)) {
                        appVm.navigateTo(Screen.Seller)
                    }
                }
            } else {
                Text("Entrar com o link da lista", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = m3uLink,
                    onValueChange = { m3uLink = it },
                    label = { Text("Link da Lista M3U") },
                    placeholder = { Text("http://servidor/get.php?username=…&password=…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(4.dp)),
                )
                Spacer(Modifier.height(16.dp))
                if (ui.connecting) {
                    CircularProgressIndicator(color = BRAND_RED)
                } else {
                    Button(
                        onClick = { appVm.connectWith(m3uLink.trim(), "", "") { appVm.resetTo(Screen.Home) } },
                        colors = ButtonDefaults.buttonColors(containerColor = BRAND_RED),
                        modifier = Modifier.fillMaxWidth().height(52.dp).tvFocusHighlight(shape = RoundedCornerShape(50)),
                    ) { Text("▶ Carregar Link M3U", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { m3uFileLauncher.launch(arrayOf("*/*")) },
                    enabled = !m3uBusy,
                    modifier = Modifier.fillMaxWidth().height(48.dp).tvFocusHighlight(shape = RoundedCornerShape(50)),
                ) { Text("📂 Abrir arquivo M3U do aparelho", color = Color.White) }
                Text(
                    "Também pode colar o TEXTO da lista (começando com #EXTM3U) no campo acima.",
                    color = Color.LightGray,
                    fontSize = 12.sp,
                )
                m3uError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                }
                Spacer(Modifier.height(6.dp))
                TextButton(
                    modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)),
                    onClick = { m3uMode = false },
                ) { Text("← Conta salva", color = Color.LightGray) }
            }

            ui.error?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "Filmes, séries e canais ao vivo · @williannn0921",
                color = Color(0xFFA1A1AA),
                fontSize = 12.sp,
            )
            TextButton(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), onClick = { openInstagram(appVm) }) {
                Text("📸 Instagram @williannn0921", color = Color.LightGray)
            }
            TextButton(
                modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)),
                onClick = { appVm.backOneStep() },
            ) { Text("← Voltar", color = Color.LightGray) }
        }
    }
}

/** Obter lista com o fornecedor (WhatsApp). */
private fun openSupplier(appVm: AppViewModel) {
    val intent =
        android.content.Intent(
            android.content.Intent.ACTION_VIEW,
            android.net.Uri.parse("https://wa.me/5566996209039?text=Quero%20saber%20do%20X-Pro%20Player"),
        )
    intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { appVm.getApplication<android.app.Application>().startActivity(intent) }
}

/** Abre o Instagram oficial (@williannn0921) no app ou no navegador. */
private fun openInstagram(appVm: AppViewModel) {
    val intent =
        android.content.Intent(
            android.content.Intent.ACTION_VIEW,
            android.net.Uri.parse("https://www.instagram.com/williannn0921"),
        )
    intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { appVm.getApplication<android.app.Application>().startActivity(intent) }
}

/** Ativação por QR do cliente — protocolo exato (polling 3s / 10 min). */
@Composable
fun QrActivationScreen(appVm: AppViewModel) {
    val ui by appVm.uiState.collectAsState()
    var code by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Mande a foto deste código para o vendedor. Aguardando ele enviar sua lista...") }
    var polling by remember { mutableStateOf(false) }

    fun start() {
        code = appVm.newActivationCode()
        status = "Mande a foto deste código para o vendedor. Aguardando ele enviar sua lista..."
        polling = true
        appVm.startQrPolling(code, onStatus = { status = it }) {
            status = "Lista recebida! Entrando..."
            polling = false
            appVm.resetTo(Screen.Home)
        }
    }

    LaunchedEffect(Unit) { start() }
    // Voltar do sistema também cancela o polling (não só o botão Cancelar).
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { appVm.cancelQrPolling() }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Mostre este código ao vendedor", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))
            if (code.isNotEmpty()) {
                QrImage(data = "WILLTV-$code", sizeDp = 230)
                Spacer(Modifier.height(12.dp))
                Text(code, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Black, letterSpacing = 4.sp)
            }
            Spacer(Modifier.height(10.dp))
            Text(status, color = Color.LightGray, fontSize = 14.sp)
            ui.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)),
                    onClick = { start() },
                ) { Text("Gerar novo código", color = Color.White) }
                OutlinedButton(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), onClick = {
                    appVm.cancelQr(code)
                    polling = false
                    appVm.backOneStep()
                }) { Text("Cancelar", color = Color.White) }
            }
            if (polling) {
                Spacer(Modifier.height(12.dp))
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

/** Painel do vendedor: digita o código do cliente e envia a lista (PUT no Firebase). */
@Composable
fun SellerScreen(appVm: AppViewModel) {
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Ativar cliente (vendedor)", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = code,
                onValueChange = { code = it },
                label = { Text("Código de 6 letras da foto do cliente") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(4.dp)),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = host,
                onValueChange = { host = it },
                label = { Text("Servidor") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(4.dp)),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = user,
                onValueChange = { user = it },
                label = { Text("Usuário") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(4.dp)),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = pass,
                onValueChange = { pass = it },
                label = { Text("Senha") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(4.dp)),
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    sending = true
                    status = "Enviando..."
                    scope.launch {
                        val ok = appVm.sellerSend(code, host, user, pass)
                        sending = false
                        status =
                            if (ok) {
                                "Lista enviada! O aplicativo do cliente vai entrar sozinho em alguns segundos."
                            } else {
                                "Não consegui enviar. Confira o código (6 letras), servidor, usuário e senha."
                            }
                    }
                },
                enabled = !sending,
                modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(50)),
            ) { Text("Enviar lista") }
            if (status.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(status, color = Color.LightGray, fontSize = 13.sp)
            }
            TextButton(
                modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)),
                onClick = { appVm.backOneStep() },
            ) { Text("Voltar", color = Color.LightGray) }
        }
    }
}
