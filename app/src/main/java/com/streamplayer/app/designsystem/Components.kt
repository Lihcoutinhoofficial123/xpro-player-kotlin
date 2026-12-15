package com.streamplayer.app.designsystem

import android.graphics.Bitmap
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.streamplayer.app.R
import com.streamplayer.app.feature.diagnostics.CrashCapture
import com.streamplayer.app.ui.Screen
import kotlinx.coroutines.delay

/**
 * Fundo cinematográfico: gira os backdrops do TMDB (login e perfis).
 * v2.3: o TMDB entrega esses fundos em `original` (pode passar de 1 MB) e o
 * pedido antigo não tinha tamanho — baixava e decodificava o arquivo inteiro
 * pra uma tela com véu de 62% por cima. Agora pede o tamanho da tela com
 * teto de 1280px (w1280 na TV 1080p, w780 no 720p), placeholder preto
 * estável (sem piscar) e crossfade longo na troca de fundo.
 */
@Composable
fun CinematicBackground(
    backdrops: List<String>,
    modifier: Modifier = Modifier,
) {
    var index by remember { mutableIntStateOf(0) }
    LaunchedEffect(backdrops) {
        while (backdrops.size > 1) {
            delay(6000)
            index = (index + 1) % backdrops.size
        }
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current.density
    // Largura da tela em px, com teto: acima de 1280 o ganho some sob o véu.
    val widthPx = (configuration.screenWidthDp * density).toInt().coerceIn(300, 1280)
    // Fundo LOCAL embutido pinta na primeira composição (sem rede): a
    // capa cinematográfica do TMDB entra por cima com crossfade quando
    // chegar — nunca buraco preto esperando baixar (relato 2026-12-11).
    val paintStartMs = remember { android.os.SystemClock.elapsedRealtime() }
    LaunchedEffect(Unit) {
        CrashCapture.trace(
            "Abertura",
            "fundo local pintado em ${android.os.SystemClock.elapsedRealtime() - paintStartMs}ms",
        )
    }
    Box(modifier.background(Color.Black)) {
        Image(
            painter = painterResource(R.drawable.login_bg_fallback),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (backdrops.isNotEmpty()) {
            val url = backdrops[index % backdrops.size]
            AsyncImage(
                model =
                    remember(url, widthPx) {
                        coil.request.ImageRequest
                            .Builder(context)
                            .data(tmdbBackdropUrl(url, widthPx))
                            .size(widthPx, widthPx * 9 / 16)
                            .crossfade(700)
                            .build()
                    },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                placeholder = ColorPainter(Color.Transparent),
                error = ColorPainter(Color.Transparent),
            )
        }
        // Véu escuro pra leitura do formulário
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.62f)))
    }
}

/** QR Code gerado no aparelho (ZXing) — sem depender de serviço externo. */
@Composable
fun QrImage(
    data: String,
    sizeDp: Int = 220,
    modifier: Modifier = Modifier,
) {
    // v2: geração FORA da main thread e com setPixels em bloco — na v1 eram
    // 409 mil setPixel dentro da composição (trava ao abrir a tela do QR).
    val bitmap by androidx.compose.runtime.produceState<Bitmap?>(initialValue = null, key1 = data) {
        value =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                runCatching {
                    val size = 640
                    val matrix = QRCodeWriter().encode(data, BarcodeFormat.QR_CODE, size, size)
                    val pixels = IntArray(size * size)
                    for (y in 0 until size) {
                        for (x in 0 until size) {
                            pixels[y * size + x] =
                                if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
                        }
                    }
                    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
                    bmp.setPixels(pixels, 0, size, 0, 0, size, size)
                    bmp
                }.getOrNull()
            }
    }
    Box(
        modifier
            .width(sizeDp.dp)
            .height(sizeDp.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(bitmap = bmp.asImageBitmap(), contentDescription = "QR Code", modifier = Modifier.fillMaxSize().padding(8.dp))
        }
    }
}

/**
 * Placeholder/erro de capa: cor SÓLIDA de fundo do slot (v2.9 — gradiente
 * sob cada capa era desenho à toa na rolagem), nunca painter do Coil.
 * CRASH v2.3: gradiente entregue ao Coil como BrushPainter tem intrinsic
 * (0, NaN) e derrubava o desenho. Regra: placeholder é fundo ou
 * ColorPainter (intrinsic Unspecified); BrushPainter de gradiente, nunca.
 */
@Suppress("MagicNumber") // hexadecimal da cor do placeholder
private val COVER_PLACEHOLDER_COLOR = Color(0xFF14161C)

/**
 * Cartão de capa com nome embaixo — MOLDE DO APP ATUAL (v41):
 * - Fileira da Home (.nf-card): sem fundo/borda, capa 2:3 raio 6px, título
 *   ABAIXO da capa (12sp 800, até 2 linhas).
 * - Grade de Filmes/Séries (.poster-card, [framed]=true): cartão #181822 com
 *   borda #2d2d3c, raio 8px, padding 5px; título 11sp 800 + subtítulo
 *   (ano/nota) 9sp apagado em 1 linha.
 * Coil com a largura REAL do cartão ([coverWidthPx], calculada UMA vez no
 * painel/fileira — v2.9, sem BoxWithConstraints por item): vira bucket fixo
 * (CoverSizing) idêntico ao da pré-busca = hit de cache ao rolar. Sem
 * crossfade na grade (100ms por capa era animação em dezenas de cartões),
 * placeholder sólido e altura de título reservada (2 linhas sempre — a
 * grade não pula quando o título tem 1 ou 2 linhas).
 * O título passa pela limpeza de prefixos ("- A Fera" → "A Fera").
 */
@Composable
fun PosterCard(
    title: String,
    image: String?,
    modifier: Modifier = Modifier,
    badge: String? = null,
    subtitle: String? = null,
    framed: Boolean = false,
    // Largura real da imagem em px, calculada no painel (CoverSizing).
    coverWidthPx: Int = 342,
    onClick: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val palette = LocalXProPalette.current
    val cleanTitle =
        remember(title) {
            com.streamplayer.core.TitleCleaner
                .clean(title)
        }
    val frame =
        if (framed) {
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(palette.card)
                .border(1.dp, palette.border, RoundedCornerShape(8.dp))
                .padding(5.dp)
        } else {
            Modifier
        }
    Column(
        modifier
            .then(frame)
            .tvFocusClickable(focusedScale = 1.08f) {
                CrashCapture.trace("Seleção", cleanTitle)
                onClick()
            },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(6.dp))
                // Placeholder sólido = fundo do slot: aparece carregando,
                // no erro e sem capa; a capa entra por cima, sem piscar.
                .background(COVER_PLACEHOLDER_COLOR),
        ) {
            if (!image.isNullOrEmpty()) {
                // SEM placeholder/error painter: o fundo sólido já é o
                // placeholder. Carregando/erro, o painter do Coil fica sem
                // imagem (intrinsic Unspecified, tamanho = slot) e o fundo
                // aparece; sucesso é bitmap de tamanho positivo. Pedido do
                // mesmo construtor da pré-busca, na largura do painel e SEM
                // crossfade (v2.9): capa pré-buscada entra na hora.
                val painter =
                    rememberAsyncImagePainter(
                        model =
                            remember(image, coverWidthPx) {
                                buildCoverRequest(context, image, coverWidthPx, crossfadeMs = 0)
                            },
                        placeholder = null,
                        error = null,
                        contentScale = ContentScale.Crop,
                        // Redução bucket→tela com filtragem média: sem
                        // tremulação na rolagem.
                        filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium,
                    )
                Image(
                    painter = painter,
                    contentDescription = cleanTitle,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                // Capa que FALHA (404, servidor fora) mostra o título sobre
                // o placeholder — igual ao cartão sem capa, nunca um
                // buraco vazio na grade.
                if (painter.state is AsyncImagePainter.State.Error) {
                    Text(
                        cleanTitle,
                        color = palette.textDim,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.Center).padding(6.dp),
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                // Sem capa: placeholder com o título (nunca retângulo morto).
                Text(
                    cleanTitle,
                    color = palette.textDim,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.Center).padding(6.dp),
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (badge != null) {
                Text(
                    badge,
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier =
                        Modifier
                            .align(Alignment.TopStart)
                            .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(0.dp, 0.dp, 6.dp, 0.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        // Altura reservada: título sempre ocupa 2 linhas e o subtítulo da
        // grade 1 — cartão de título curto não encolhe a fileira (v2.9).
        Text(
            cleanTitle,
            color = Color.White,
            fontSize = if (framed) 11.sp else 12.sp,
            fontWeight = FontWeight.ExtraBold,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (framed || subtitle != null) {
            Text(
                subtitle ?: " ",
                color = palette.textDim,
                fontSize = 9.sp,
                minLines = 1,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Aviso de rotação com a frase EXATA do Willian.
 * Aparece no player em tela cheia com o aparelho em pé.
 */
@Composable
fun RotationHintOverlay() {
    val configuration = LocalConfiguration.current
    val isPortrait = configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
    var dismissed by remember { mutableStateOf(false) }
    if (!isPortrait || dismissed) return
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.78f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("📱↻", fontSize = 40.sp)
            Text("Vire o telefone", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text(
                "Para melhor aproveitamento de entretenimento, vire o telefone.",
                color = Color.White,
                fontSize = 14.sp,
            )
            Text(
                "Ou ative a rotação automática nas notificações do telefone.",
                color = Color.LightGray,
                fontSize = 12.sp,
            )
            Button(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), onClick = { dismissed = true }) { Text("🔄 Ativar rotação") }
            OutlinedButton(
                modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)),
                onClick = { dismissed = true },
            ) { Text("Continuar mesmo assim") }
        }
    }
}

// ---------------------------------------------------------------------------
// Casca do app no MOLDE DO V41 (fidelidade da v2.1): cabeçalho global, barra
// de navegação, campo de busca e coluna de categorias — os mesmos elementos,
// nas mesmas cores/formas, em todas as seções.
// ---------------------------------------------------------------------------

// v2.3: a casca lê a paleta do TEMA (LocalXProPalette) — trocar o tema
// pinta o app inteiro, não só a cor primária.

/** Botão `.btn` do v41: gradiente escuro, borda #3c3c50, raio 8px, texto 800. */
@Composable
fun V41Button(
    label: String,
    modifier: Modifier = Modifier,
    red: Boolean = false,
    white: Boolean = false,
    onClick: () -> Unit,
) {
    val palette = LocalXProPalette.current
    val bg =
        when {
            red -> Brush.verticalGradient(listOf(Color(0xFFF6121D), Color(0xFFC40710)))
            white -> Brush.verticalGradient(listOf(Color.White, Color(0xFFDCDCE2)))
            else -> Brush.verticalGradient(listOf(Color(0xFF2B2B3A), Color(0xFF1C1C27)))
        }
    Box(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, if (red) palette.primary else palette.fieldBorder, RoundedCornerShape(8.dp))
            .tvFocusClickable {
                CrashCapture.trace("Seleção", label)
                onClick()
            }.padding(horizontal = 11.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (white) Color.Black else Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
        )
    }
}

/** Marca "X PRO" do v41: X em vermelho vivo (#ff1e29), PRO em branco, 900. */
@Composable
fun BrandMark(fontSize: Int = 20) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("X", color = XProLiveRed, fontSize = fontSize.sp, fontWeight = FontWeight.Black)
        Text(" PRO", color = Color.White, fontSize = fontSize.sp, fontWeight = FontWeight.Black)
    }
}

/**
 * Cabeçalho global do v41 (sempre visível): ícone + marca + @williannn0921 à
 * esquerda; à direita, "⚙️ Lista" (volta à entrada) e "⚙️" (Configurações).
 */
@Composable
fun AppHeader(
    onLista: () -> Unit,
    onSettings: () -> Unit,
) {
    val palette = LocalXProPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(palette.bar)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(40.dp)
                .height(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Brush.linearGradient(listOf(XProLiveRed, Color(0xFF8F060D)))),
            contentAlignment = Alignment.Center,
        ) {
            Text("▶", color = Color.White, fontSize = 16.sp)
        }
        Spacer(Modifier.width(8.dp))
        Column {
            BrandMark(19)
            Text("@williannn0921", color = palette.textDim, fontSize = 10.sp)
        }
        Spacer(Modifier.weight(1f))
        V41Button(
            shellText(LocalAppLanguage.current, "⚙️ Lista", "⚙️ List", "⚙️ Lista"),
            onClick = onLista,
        )
        Spacer(Modifier.width(6.dp))
        V41Button("⚙️", onClick = onSettings)
    }
}

/** Idioma do app (Configurações → Idioma) disponível pra casca inteira. */
val LocalAppLanguage =
    compositionLocalOf<com.streamplayer.app.integrations.AppLanguage> {
        com.streamplayer.app.integrations.AppLanguage.PT
    }

/** Texto da casca nos 3 idiomas do v41 (pt/en/es). */
fun shellText(
    language: com.streamplayer.app.integrations.AppLanguage,
    pt: String,
    en: String,
    es: String,
): String =
    when (language) {
        com.streamplayer.app.integrations.AppLanguage.PT -> pt
        com.streamplayer.app.integrations.AppLanguage.EN -> en
        com.streamplayer.app.integrations.AppLanguage.ES -> es
    }

private data class NavEntry(
    val labelPt: String,
    val labelEn: String,
    val labelEs: String,
    val key: String,
    val screen: Screen,
)

private val NAV_ENTRIES =
    listOf(
        NavEntry("⊞ Início", "⊞ Home", "⊞ Inicio", "home", Screen.Home),
        NavEntry("📡 Ao Vivo", "📡 Live TV", "📡 En Vivo", "live", Screen.Live),
        NavEntry("🎬 Filmes", "🎬 Movies", "🎬 Películas", "movies", Screen.Movies),
        NavEntry("📺 Séries", "📺 Series", "📺 Series", "series", Screen.Series),
        NavEntry("⚽ Futebol", "⚽ Football", "⚽ Fútbol", "sports", Screen.Sports),
        NavEntry("📅 Guia", "📅 Guide", "📅 Guía", "guide", Screen.Guide),
        NavEntry("📻 Rádio", "📻 Radio", "📻 Radio", "radio", Screen.Radio),
        NavEntry("⭐ Favoritos", "⭐ Favorites", "⭐ Favoritos", "favorites", Screen.Favorites),
    )

/** Barra de navegação do v41 (.nav-bar): botões .btn, a seção ativa em vermelho. */
@Composable
fun SectionNav(
    active: String,
    onNavigate: (Screen) -> Unit,
) {
    val language = LocalAppLanguage.current
    val palette = LocalXProPalette.current
    LazyRow(
        Modifier
            .fillMaxWidth()
            .background(palette.bar)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        items(NAV_ENTRIES, key = { it.key }) { entry ->
            V41Button(
                shellText(language, entry.labelPt, entry.labelEn, entry.labelEs),
                red = entry.key == active,
            ) { onNavigate(entry.screen) }
        }
    }
}

/** Campo de busca global do v41 (.search-row): fundo #0d0d13, raio 8px. */
@Composable
fun SearchFieldV41(
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalXProPalette.current
    val focusManager = LocalFocusManager.current
    Box(
        modifier
            .background(palette.bar)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
            cursorBrush = SolidColor(palette.primary),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.fieldBg)
                    .border(1.dp, palette.fieldBorder, RoundedCornerShape(8.dp))
                    // TV: ↓/↑ na busca sai do campo pro conteúdo/menu
                    // (o campo de texto consome o D-pad pro cursor e
                    // prendia o controle na busca — provado no emulador).
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) {
                            false
                        } else {
                            when (event.key) {
                                Key.DirectionDown -> focusManager.moveFocus(FocusDirection.Down)
                                Key.DirectionUp -> focusManager.moveFocus(FocusDirection.Up)
                                else -> false
                            }
                        }
                    }.tvFocusHighlight(focusedScale = 1.02f)
                    .padding(horizontal = 10.dp, vertical = 9.dp),
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text(
                        shellText(
                            LocalAppLanguage.current,
                            "Buscar canal, filme ou série...",
                            "Search channel, movie or series...",
                            "Buscar canal, película o serie...",
                        ),
                        color = palette.textDim,
                        fontSize = 14.sp,
                    )
                }
                inner()
            },
        )
    }
}

/** Uma categoria da coluna lateral (id, nome, quantidade de itens). */
data class CategoryEntry(
    val id: String?,
    val name: String,
    val count: Int,
)

/**
 * Coluna de categorias do v41 (.left-col): fundo #0b0b10, cabeçalho com o
 * nome da lista + total, itens .cat-btn (#181822, borda #2e2e3d, raio 7px,
 * texto 800 com o contador à direita; ativo = fundo/borda vermelhos).
 */
@Composable
fun CategoryColumn(
    header: String,
    entries: List<CategoryEntry>,
    selectedId: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
    // Total de itens da seção (o cabeçalho NÃO soma as entradas: a primeira
    // é "Todas" e somar dobrava o total — defeito corrigido na v2.2).
    totalCount: Int = 0,
) {
    val palette = LocalXProPalette.current
    Column(modifier.background(palette.sideBg).padding(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 4.dp)) {
            Text(header, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text(totalCount.toString(), color = palette.textDim, fontSize = 11.sp)
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(entries, key = { it.id ?: "all" }) { entry ->
                val selected = entry.id == selectedId
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (selected) palette.primary else palette.card)
                        .border(1.dp, if (selected) palette.primary else palette.border, RoundedCornerShape(7.dp))
                        .tvFocusClickable(shape = RoundedCornerShape(7.dp), focusedScale = 1.03f) {
                            CrashCapture.trace("Seleção", "Categoria: " + entry.name)
                            onSelect(entry.id)
                        }.padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        entry.name,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(entry.count.toString(), color = if (selected) Color.White else palette.textDim, fontSize = 11.sp)
                }
            }
        }
    }
}
