package com.streamplayer.app.designsystem

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/**
 * FOCO DE TV / CONTROLE REMOTO (pedido do Willian, 2026-12-14): no celular
 * o dedo toca direto na capa e não precisa de seletor; na TV quem navega é
 * o controle (D-pad), então o item onde o controle está TEM que aparecer:
 * zoom leve + borda de cor diferente ao focar, voltando ao normal ao sair.
 * Antes disso o app não tinha NENHUM tratamento de foco — na TV a pessoa
 * apertava as setas sem enxergar onde estava.
 *
 * Borda DUPLA (branca por fora, cor primária do tema por dentro) pra ficar
 * visível sobre qualquer fundo: capa clara, botão branco, categoria já
 * vermelha de selecionada. O zoom é só desenho (graphicsLayer): não muda
 * layout, não empurra vizinho, não quebra grade nenhuma; o zIndex faz o
 * item focado desenhar por cima dos vizinhos ao crescer.
 *
 * Vale pra TODO item navegável: capa, canal, categoria, opção e botão.
 * Quem é clicável usa [tvFocusClickable] no lugar do clickable comum;
 * botão pronto do Material (Button/Switch/...) recebe este modificador.
 */
@Composable
fun Modifier.tvFocusHighlight(
    shape: Shape = RoundedCornerShape(FOCUS_CORNER_DP.dp),
    focusedScale: Float = FOCUS_SCALE,
): Modifier {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) focusedScale else 1f,
        animationSpec = tween(durationMillis = FOCUS_ANIMATION_MS),
        label = "tvFocusScale",
    )
    val ringColor = LocalXProPalette.current.primary
    return this
        // hasFocus (não isFocused): o nó focável fica ABAIXO deste
        // modificador na cadeia (focusable/clickable ou o botão do
        // Material), então quem recebe o foco é o descendente.
        .onFocusChanged { focused = it.hasFocus }
        .zIndex(if (focused) 1f else 0f)
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }.drawWithContent {
            drawContent()
            if (focused && size.width > 0f && size.height > 0f) {
                val outerWidth = FOCUS_OUTER_BORDER_DP.dp.toPx()
                val innerWidth = FOCUS_INNER_BORDER_DP.dp.toPx()
                val radius = focusCornerRadius(shape, size)
                // Anel de fora: branco, bem grosso — é o que o olho pega
                // de longe, do sofá.
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(outerWidth / 2f, outerWidth / 2f),
                    size = Size(size.width - outerWidth, size.height - outerWidth),
                    cornerRadius = radius,
                    style = Stroke(width = outerWidth),
                )
                // Anel de dentro: cor do tema, pra não sumir em botão
                // branco nem em capa clara.
                val inset = outerWidth + innerWidth / 2f
                drawRoundRect(
                    color = ringColor,
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - inset * 2f, size.height - inset * 2f),
                    cornerRadius =
                        CornerRadius(
                            (radius.x - outerWidth).coerceAtLeast(0f),
                            (radius.y - outerWidth).coerceAtLeast(0f),
                        ),
                    style = Stroke(width = innerWidth),
                )
            }
        }
}

/**
 * Clickable com o destaque de foco da TV embutido: troca direta do
 * `Modifier.tvFocusClickable` em todo item navegável por controle.
 */
@Composable
fun Modifier.tvFocusClickable(
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(FOCUS_CORNER_DP.dp),
    focusedScale: Float = FOCUS_SCALE,
    onClick: () -> Unit,
): Modifier =
    this
        .tvFocusHighlight(shape = shape, focusedScale = focusedScale)
        // Sem focusable() explícito o D-pad da TV não para no item
        // clicável customizado (provado no emulador: requestFocus não
        // focava o menu). Botão pronto do Material já é focável por
        // dentro e usa só o tvFocusHighlight.
        .focusable(enabled = enabled)
        // OK/Enter do controle: o foco para neste nó, então o Enter é
        // tratado aqui (o clickable abaixo é pro toque/clique).
        .onKeyEvent { event ->
            val isConfirm =
                event.key == Key.DirectionCenter ||
                    event.key == Key.Enter ||
                    event.key == Key.NumPadEnter ||
                    event.key == Key.Spacebar
            if (enabled && isConfirm && event.type == KeyEventType.KeyUp) {
                onClick()
                true
            } else {
                false
            }
        }.clickable(enabled = enabled, onClick = onClick)

/** Raio do canto do anel, seguindo a forma do próprio item. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.focusCornerRadius(
    shape: Shape,
    size: Size,
): CornerRadius =
    when (shape) {
        CircleShape -> CornerRadius(size.minDimension / 2f, size.minDimension / 2f)
        is RoundedCornerShape -> {
            val px = shape.topStart.toPx(size, this)
            CornerRadius(px, px)
        }
        else -> CornerRadius(FOCUS_CORNER_DP.dp.toPx(), FOCUS_CORNER_DP.dp.toPx())
    }

private const val FOCUS_SCALE = 1.06f
private const val FOCUS_CORNER_DP = 8
private const val FOCUS_OUTER_BORDER_DP = 3
private const val FOCUS_INNER_BORDER_DP = 2
private const val FOCUS_ANIMATION_MS = 140
