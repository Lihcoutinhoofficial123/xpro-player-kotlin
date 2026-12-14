package com.streamplayer.app.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.streamplayer.app.integrations.AppTheme

// Identidade X Pro — hexadecimais EXATOS do app atual (v41, spec de
// fidelidade em fidelidade/spec-v41.md): --bg #07070b, --pn #12121a,
// --cd #1a1a25, --rd #e50914, --bd #2a2a3b, --mt #a1a1aa, --gd #f5c518.
val XProBlack = Color(0xFF07070B)
val XProSurface = Color(0xFF12121A)
val XProSurfaceHigh = Color(0xFF1A1A25)
val XProChrome = Color(0xFFC7CBD6)
val XProChromeDark = Color(0xFF7A7F8C)
val XProRed = Color(0xFFE50914)
val XProTextDim = Color(0xFFA1A1AA)

/** Cartão de grade/categoria do v41 (#181822) e suas bordas. */
val XProCard = Color(0xFF181822)
val XProBorder = Color(0xFF2A2A3B)
val XProBorderCard = Color(0xFF2D2D3C)
val XProGold = Color(0xFFF5C518)
val XProLiveRed = Color(0xFFFF1E29)

/** Superfícies da casca do v41: barra global, coluna lateral, campos e bordas de botão. */
val XProBar = Color(0xFF0E0E15)
val XProSideBg = Color(0xFF0B0B10)
val XProFieldBg = Color(0xFF0D0D13)
val XProFieldBorder = Color(0xFF353548)
val XProBtnBorder = Color(0xFF3C3C50)

/** Tema Verde do v41 (dot #10b981). */
@Suppress("MagicNumber") // hexadecimal de cor da identidade, como os demais tokens acima
val XProGreen = Color(0xFF10B981)

@Suppress("MagicNumber")
val XProGreenLight = Color(0xFFA7F3D0)

/**
 * Paleta COMPLETA de um tema (v2.3): trocar o tema muda o app INTEIRO —
 * fundo, painéis, cartões, bordas, textos e destaques — não só a cor
 * primária. As telas leem daqui (LocalXProPalette) ou do colorScheme,
 * que é montado a partir desta paleta.
 */
data class XProPalette(
    val background: Color,
    val bar: Color,
    val sideBg: Color,
    val surface: Color,
    val surfaceHigh: Color,
    val card: Color,
    val border: Color,
    val fieldBg: Color,
    val fieldBorder: Color,
    val primary: Color,
    val onPrimary: Color,
    val secondary: Color,
    val text: Color,
    val textDim: Color,
    val error: Color,
)

private val XPRO_PALETTE =
    XProPalette(
        background = XProBlack,
        bar = XProBar,
        sideBg = XProSideBg,
        surface = XProSurface,
        surfaceHigh = XProSurfaceHigh,
        card = XProCard,
        border = XProBorder,
        fieldBg = XProFieldBg,
        fieldBorder = XProFieldBorder,
        primary = XProRed,
        onPrimary = Color.White,
        secondary = XProChrome,
        text = Color.White,
        textDim = XProTextDim,
        error = XProRed,
    )

@Suppress("MagicNumber") // hexadecimais das paletas de tema, como os tokens acima
private fun paletteFor(theme: AppTheme): XProPalette =
    when (theme) {
        AppTheme.XPRO -> XPRO_PALETTE
        AppTheme.NETFLIX ->
            XProPalette(
                background = Color(0xFF000000),
                bar = Color(0xFF0A0A0A),
                sideBg = Color(0xFF050505),
                surface = Color(0xFF141414),
                surfaceHigh = Color(0xFF1F1F1F),
                card = Color(0xFF181818),
                border = Color(0xFF333333),
                fieldBg = Color(0xFF101010),
                fieldBorder = Color(0xFF404040),
                primary = Color(0xFFE50914),
                onPrimary = Color.White,
                secondary = Color(0xFFFFFFFF),
                text = Color.White,
                textDim = Color(0xFFB3B3B3),
                error = Color(0xFFE50914),
            )
        AppTheme.PRIME ->
            XProPalette(
                background = Color(0xFF0F171E),
                bar = Color(0xFF131E27),
                sideBg = Color(0xFF0C141B),
                surface = Color(0xFF1B2530),
                surfaceHigh = Color(0xFF232F3E),
                card = Color(0xFF1E2A37),
                border = Color(0xFF2E3D4E),
                fieldBg = Color(0xFF16202A),
                fieldBorder = Color(0xFF3A4D63),
                primary = Color(0xFF00A8E1),
                onPrimary = Color(0xFF04121C),
                secondary = Color(0xFF9BD8F0),
                text = Color.White,
                textDim = Color(0xFFA8B8C4),
                error = Color(0xFFFF6B6B),
            )
        AppTheme.DISNEY ->
            XProPalette(
                background = Color(0xFF040714),
                bar = Color(0xFF090B21),
                sideBg = Color(0xFF05081A),
                surface = Color(0xFF0E1330),
                surfaceHigh = Color(0xFF161D42),
                card = Color(0xFF121A3D),
                border = Color(0xFF26306B),
                fieldBg = Color(0xFF0A0F2A),
                fieldBorder = Color(0xFF33408A),
                primary = Color(0xFF4CC9F0),
                onPrimary = Color(0xFF03101E),
                secondary = Color(0xFFB8C6FF),
                text = Color.White,
                textDim = Color(0xFFA9B4D8),
                error = Color(0xFFFF6B81),
            )
        AppTheme.VERDE ->
            XProPalette(
                background = Color(0xFF04120C),
                bar = Color(0xFF071A12),
                sideBg = Color(0xFF05150E),
                surface = Color(0xFF0B2419),
                surfaceHigh = Color(0xFF103325),
                card = Color(0xFF0E2C1F),
                border = Color(0xFF1C4A36),
                fieldBg = Color(0xFF081D14),
                fieldBorder = Color(0xFF256047),
                primary = XProGreen,
                onPrimary = Color(0xFF03130C),
                secondary = XProGreenLight,
                text = Color.White,
                textDim = Color(0xFFA7C4B5),
                error = Color(0xFFFF6B6B),
            )
    }

/** Paleta do tema atual pras telas que desenham fora do Material. */
val LocalXProPalette = staticCompositionLocalOf { XPRO_PALETTE }

@Composable
fun XProTheme(
    theme: AppTheme = AppTheme.XPRO,
    accentArgb: Int? = null,
    content: @Composable () -> Unit,
) {
    val base = paletteFor(theme)
    // Cor de destaque escolhida pelo usuário sobrescreve só o primário;
    // o resto da paleta continua sendo a do tema.
    val palette = if (accentArgb != null) base.copy(primary = Color(accentArgb)) else base
    CompositionLocalProvider(LocalXProPalette provides palette) {
        MaterialTheme(
            colorScheme =
                darkColorScheme(
                    primary = palette.primary,
                    onPrimary = palette.onPrimary,
                    primaryContainer = palette.primary,
                    onPrimaryContainer = palette.onPrimary,
                    secondary = palette.secondary,
                    onSecondary = palette.background,
                    secondaryContainer = palette.surfaceHigh,
                    onSecondaryContainer = palette.text,
                    tertiary = palette.secondary,
                    onTertiary = palette.background,
                    background = palette.background,
                    onBackground = palette.text,
                    surface = palette.surface,
                    onSurface = palette.text,
                    surfaceVariant = palette.surfaceHigh,
                    onSurfaceVariant = palette.textDim,
                    surfaceContainer = palette.surface,
                    surfaceContainerHigh = palette.surfaceHigh,
                    surfaceContainerHighest = palette.card,
                    outline = palette.border,
                    outlineVariant = palette.fieldBorder,
                    error = palette.error,
                    onError = Color.White,
                ),
            content = content,
        )
    }
}
