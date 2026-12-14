@file:Suppress("MagicNumber") // medidas, prazos e tetos são a especificação desta tela

package com.streamplayer.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.streamplayer.app.XProApp
import com.streamplayer.app.designsystem.tvFocusClickable
import com.streamplayer.app.designsystem.tvFocusHighlight
import com.streamplayer.app.integrations.TmdbConfig
import com.streamplayer.core.CoverSizing
import com.streamplayer.core.StreamClassifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Utilidades compartilhadas das telas (v2.3): critério ÚNICO de layout
 * TV/paisagem × retrato estreito, barreira de PIN pro conteúdo adulto,
 * vencimento da conta, botão Horizontal ↔ persistido e consultas TMDB
 * de apresentação (Top 10, nota e trailer).
 *
 * LAYOUT — a TV é o alvo principal (ordem do Willian): paisagem/TV cai
 * SEMPRE no desenho largo (colunas laterais), em qualquer resolução —
 * 1280×720 numa TV costuma ser 640×360dp, abaixo do breakpoint antigo
 * de 700dp, e era isso que empilhava o Ao Vivo (player em cima,
 * categorias embaixo). Empilhar é SÓ pro celular em pé (retrato
 * estreito). As larguras são proporcionais (weights), então o layout
 * preenche qualquer TV "sempre no máximo", sem estourar e sem ficar
 * minúsculo: 1280×720, 1920×1080 e 3840×2160 usam as mesmas frações.
 */
data class TvLayout(
    /** true = desenho largo de TV/paisagem (colunas); false = retrato estreito empilhado. */
    val wide: Boolean,
    val widthDp: Int,
    val heightDp: Int,
) {
    /** Escala tipográfica/cartões: cresce com a tela larga, sem teto artificial pequeno. */
    val posterWidthDp: Int get() = if (wide) (widthDp / 7).coerceIn(120, 220) else 104
    val sectionTitleSp: Int get() = if (wide) 19 else 15
}

/** Critério único: empilha só em retrato estreito; todo o resto é desenho de TV/paisagem. */
@Composable
fun rememberTvLayout(): TvLayout {
    val config = LocalConfiguration.current
    val w = config.screenWidthDp
    val h = config.screenHeightDp
    val stackedPortrait = h > w && w < 600
    return TvLayout(wide = !stackedPortrait, widthDp = w, heightDp = h)
}

/**
 * Aparelho é TV de verdade (uiMode television ou leanback)? Celular
 * deitado também é "wide", mas continua celular — a regra de esconder
 * categorias ao abrir Filme/Série (v2.6, igual ao Cordova) vale pra
 * ele e NÃO pra TV, onde as categorias ficam sempre.
 */
@Composable
fun rememberIsTv(): Boolean {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    return remember(config) {
        val uiModeTv =
            (config.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK) ==
                android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
        uiModeTv ||
            context.packageManager.hasSystemFeature("android.software.leanback")
    }
}

/** Colunas da grade de capas (lógica pura em CoverSizing, testada no :core). */
fun posterGridColumns(
    widthDp: Int,
    wide: Boolean,
): Int = CoverSizing.posterGridColumns(widthDp, wide)

// ---------------- Vencimento da conta ----------------

/** Texto de vencimento pt-BR + nível de aviso (0 ok, 1 perto, 2 vencido). */
data class ExpiryInfo(
    val text: String,
    val level: Int,
)

/**
 * Formata o vencimento (accountExpDate). Aceita epoch em segundos ou
 * milissegundos (painéis variam) e devolve o aviso quando está perto
 * de vencer (≤ 5 dias) ou já venceu.
 */
fun expiryInfo(exp: Long?): ExpiryInfo? {
    if (exp == null || exp <= 0L) return null
    // Segundos até 2100 cabem em ~4,1 bilhões; acima disso já é milissegundo.
    val ms = if (exp < 4_102_444_800L) exp * 1000L else exp
    val fmt = SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR"))
    val days = ((ms - System.currentTimeMillis()) / 86_400_000L).toInt()
    return when {
        days < 0 -> ExpiryInfo("Conta vencida em ${fmt.format(Date(ms))} — renove pra continuar assistindo.", 2)
        days == 0 -> ExpiryInfo("Sua conta vence HOJE (${fmt.format(Date(ms))}). Renove pra não ficar sem.", 1)
        days <= 5 -> ExpiryInfo("Vence em ${fmt.format(Date(ms))} (faltam $days dia(s)) — renove em breve.", 1)
        else -> ExpiryInfo("Vence em ${fmt.format(Date(ms))} (faltam $days dias).", 0)
    }
}

@Composable
fun ExpiryBanner(exp: Long?) {
    val info = expiryInfo(exp) ?: return
    val bg =
        when (info.level) {
            2 -> Color(0xFF5A0D13)
            1 -> Color(0xFF4A3405)
            else -> MaterialTheme.colorScheme.surfaceVariant
        }
    Text(
        if (info.level > 0) "⚠ ${info.text}" else "📅 ${info.text}",
        color = Color.White,
        fontSize = 13.sp,
        fontWeight = if (info.level > 0) FontWeight.Bold else FontWeight.SemiBold,
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(bg)
                .padding(horizontal = 10.dp, vertical = 8.dp),
    )
}

// ---------------- Horizontal ↔ persistido ----------------

/**
 * Botão ↔ (modo horizontal): persiste em horizontalMode e a MainActivity
 * aplica a orientação de verdade. Ligado = paisagem forçada.
 */
@Composable
fun HorizontalToggleButton(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val settings = remember { (context.applicationContext as XProApp).settings }
    val scope = rememberCoroutineScope()
    val horizontal by settings.horizontalMode.collectAsState(initial = false)
    Text(
        if (horizontal) "↔ Horizontal: ligado" else "↔ Horizontal",
        color = Color.White,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier =
            modifier
                .clip(RoundedCornerShape(8.dp))
                .background(if (horizontal) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                .tvFocusClickable { scope.launch { settings.setHorizontalMode(!horizontal) } }
                .padding(horizontal = 10.dp, vertical = 8.dp),
    )
}

// ---------------- PIN barrando conteúdo adulto AO ABRIR ----------------

/**
 * Estado da barreira adulta de uma tela: guarda a ação pendente e só
 * executa depois do PIN certo (quando o controle parental está ativo).
 * Esconder da lista continua sendo a configuração adultHidden; isto aqui
 * barra a ABERTURA da categoria/canal/filme/série adulto.
 */
class AdultGateState {
    var pending by mutableStateOf<(() -> Unit)?>(null)
        private set
    var pendingLabel by mutableStateOf("")
        private set

    fun request(
        label: String,
        action: () -> Unit,
    ) {
        pendingLabel = label
        pending = action
    }

    fun dismiss() {
        pending = null
        pendingLabel = ""
    }

    fun approve() {
        val action = pending
        dismiss()
        action?.invoke()
    }
}

@Composable
fun rememberAdultGate(): AdultGateState = remember { AdultGateState() }

/**
 * Se [label] é adulto E o PIN parental está ativo, pede o PIN antes de
 * executar [action]; senão executa na hora. Devolve true se barrou.
 */
suspend fun AdultGateState.guard(
    xpro: XProApp,
    label: String?,
    action: () -> Unit,
): Boolean {
    val adult = StreamClassifier.isAdultLabel(label)
    if (!adult) {
        action()
        return false
    }
    val parentalOn =
        runCatching {
            xpro.settings.parentalEnabled.firstOrNull() ?: false
        }.getOrDefault(false)
    if (!parentalOn) {
        action()
        return false
    }
    request(label ?: "Conteúdo adulto", action)
    return true
}

/** Diálogo do PIN adulto: PIN errado não abre nada; cancelar também não. */
@Composable
fun AdultPinDialog(gate: AdultGateState) {
    val pending = gate.pending ?: return
    val context = LocalContext.current
    val xpro = remember { context.applicationContext as XProApp }
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { gate.dismiss() },
        title = { Text("🔒 Conteúdo protegido") },
        text = {
            Column {
                Text(
                    "\"${gate.pendingLabel}\" é conteúdo adulto. Digite o PIN parental pra abrir.",
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it.filter { c -> c.isDigit() }.take(8) },
                    label = { Text("PIN parental") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape = RoundedCornerShape(4.dp)),
                )
                if (error.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(error, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), onClick = {
                scope.launch {
                    if (xpro.settings.checkParentalPin(pin)) {
                        gate.approve()
                    } else {
                        error = "PIN incorreto. O conteúdo continua fechado."
                        pin = ""
                    }
                }
            }) { Text("Abrir") }
        },
        dismissButton = {
            TextButton(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), onClick = { gate.dismiss() }) { Text("Cancelar") }
        },
    )
    // Referência pra não deixar o pending "morto" em recomposição.
    @Suppress("UNUSED_EXPRESSION")
    pending
}

// ---------------- TMDB de apresentação (Top 10, nota, trailer) ----------------

/**
 * Consultas TMDB da camada de telas. A frente de dados ainda não expôs
 * trailer/nota/Top 10 no TmdbApi (só fundos do login e fotos do elenco),
 * então a UI busca direto reutilizando a TmdbConfig existente — sem
 * duplicar chave. Se o TmdbApi ganhar essas funções, trocar aqui dentro
 * sem mexer nas telas.
 */
object TmdbUi {
    data class TopItem(
        val title: String,
        val posterUrl: String?,
        /** "movie" ou "series" (media_type tv vira series). */
        val kind: String,
        val rating: Double?,
    )

    data class Details(
        val rating: Double?,
        val trailerYoutubeKey: String?,
        val overview: String?,
    )

    @Volatile private var topCache: List<TopItem> = emptyList()
    private val detailsCache = java.util.concurrent.ConcurrentHashMap<String, Details>()

    /**
     * Semeia o cache do Top 10 (portão de desenho/catálogo grande): o
     * teste precisa do casamento TMDB × catálogo rodando sem rede real.
     */
    internal fun primeTopCache(items: List<TopItem>) {
        topCache = items
    }

    /**
     * Ranking da semana do TMDB (filmes + séries em alta) — SÓ ranking
     * (v2.6): quem aparece na Início vem da lista do cliente, casado
     * pelo título em matchTmdbTop10. Busca 2 páginas (até 40) pra ter
     * candidatos suficientes que existam na lista e fechar o Top 10.
     */
    suspend fun top10(): List<TopItem> {
        if (topCache.isNotEmpty()) return topCache
        val items = mutableListOf<TopItem>()
        for (page in 1..2) {
            val json =
                getJson(
                    "https://api.themoviedb.org/3/trending/all/week?api_key=${TmdbConfig.API_KEY}&language=pt-BR&page=$page",
                ) ?: break
            val results = json.optJSONArray("results") ?: break
            for (i in 0 until results.length()) {
                val o = results.optJSONObject(i) ?: continue
                val media = o.optString("media_type")
                if (media != "movie" && media != "tv") continue
                val title = o.optString("title").ifEmpty { o.optString("name") }
                if (title.isEmpty()) continue
                val poster = o.optString("poster_path").takeIf { it.isNotEmpty() && it != "null" }
                items +=
                    TopItem(
                        title = title,
                        posterUrl = poster?.let { "https://image.tmdb.org/t/p/w500$it" },
                        kind = if (media == "tv") "series" else "movie",
                        rating = o.optDouble("vote_average").takeIf { !it.isNaN() && it > 0 },
                    )
            }
            if (items.size >= 40) break
        }
        topCache = items
        return items
    }

    /** Nota + trailer (YouTube) + sinopse pelo título limpo; null se não achar. */
    suspend fun details(
        title: String,
        isSeries: Boolean,
    ): Details? {
        val key = "${if (isSeries) "tv" else "movie"}:${title.lowercase()}"
        detailsCache[key]?.let { return it }
        val type = if (isSeries) "tv" else "movie"
        val query = URLEncoder.encode(title, "UTF-8")
        val search =
            getJson(
                "https://api.themoviedb.org/3/search/$type?api_key=${TmdbConfig.API_KEY}" +
                    "&query=$query&language=pt-BR",
            ) ?: return null
        val first = search.optJSONArray("results")?.optJSONObject(0) ?: return null
        val id = first.optLong("id")
        if (id <= 0L) return null
        val rating = first.optDouble("vote_average").takeIf { !it.isNaN() && it > 0 }
        val overview = first.optString("overview").takeIf { it.isNotEmpty() }
        var trailerKey: String? = null
        // Trailer em pt-BR primeiro; sem trailer traduzido, qualquer idioma.
        for (lang in listOf("pt-BR", "en-US")) {
            val videos =
                getJson(
                    "https://api.themoviedb.org/3/$type/$id/videos?api_key=${TmdbConfig.API_KEY}&language=$lang",
                ) ?: continue
            val arr = videos.optJSONArray("results") ?: continue
            for (i in 0 until arr.length()) {
                val v = arr.optJSONObject(i) ?: continue
                if (v.optString("site") == "YouTube" && v.optString("type") == "Trailer") {
                    trailerKey = v.optString("key").takeIf { it.isNotEmpty() }
                    break
                }
            }
            if (trailerKey != null) break
        }
        return Details(rating, trailerKey, overview).also { detailsCache[key] = it }
    }

    /** Abre o trailer no YouTube (app ou navegador). */
    fun openTrailer(
        context: android.content.Context,
        youtubeKey: String,
    ) {
        val intent =
            Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$youtubeKey"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    private suspend fun getJson(url: String): JSONObject? =
        withContext(Dispatchers.IO) {
            runCatching {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 8_000
                conn.readTimeout = 8_000
                try {
                    if (conn.responseCode !in 200..299) {
                        null
                    } else {
                        JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    }
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
        }
}
