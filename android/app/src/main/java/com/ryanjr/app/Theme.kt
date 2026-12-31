package com.ryanjr.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp

/**
 * One colour theme: a deep accent for the light page and a lighter one for the dark page.
 * Every text colour is picked to sit on its own background (on-colours are derived, never white-on-white).
 */
class Palette(val id: String, val label: String, val light: Color, val dark: Color)

val Palettes = listOf(
    Palette("sunset", "Sunset", Color(0xFFDB531F), Color(0xFFFF8A5C)),
    Palette("crimson", "Crimson", Color(0xFF9E1B32), Color(0xFFD93C56)),
    Palette("wine", "Wine", Color(0xFF6D1230), Color(0xFFC94A74)),
    Palette("rose", "Rose", Color(0xFFC2305A), Color(0xFFF0698C)),
    Palette("graphite", "Graphite", Color(0xFF3C3C43), Color(0xFFC8C8CE)),
    Palette("ocean", "Ocean", Color(0xFF1D5F8F), Color(0xFF5AA9E6)),
    Palette("liwoo", "Liwoo", Color(0xFF7A5230), Color(0xFFE6B45C)),
)

private val White = Color.White
private val Black = Color.Black

/** Pick black or white text for a given background, whichever reads better. */
private fun onColor(bg: Color): Color = if (bg.luminanceValue() > 0.42f) Color(0xFF1B1416) else White

private fun Color.luminanceValue(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue

private fun lightScheme(p: Palette): ColorScheme {
    val a = p.light
    val tint = { c: Color -> lerp(c, a, 0.035f) }
    val pc = lerp(a, White, 0.86f)
    val sc = lerp(a, White, 0.91f)
    val tc = lerp(Color(0xFFE0894F), White, 0.8f)
    return lightColorScheme(
        primary = a, onPrimary = onColor(a), primaryContainer = pc, onPrimaryContainer = lerp(a, Black, 0.7f),
        secondary = Color(0xFF5E5A60), onSecondary = White, secondaryContainer = sc, onSecondaryContainer = lerp(a, Black, 0.72f),
        tertiary = Color(0xFFB4532A), onTertiary = White, tertiaryContainer = tc, onTertiaryContainer = Color(0xFF3F1606),
        background = tint(Color(0xFFF6F5F7)), onBackground = Color(0xFF1B1719),
        surface = tint(Color(0xFFF6F5F7)), onSurface = Color(0xFF1B1719), surfaceVariant = tint(Color(0xFFEDEBEE)), onSurfaceVariant = Color(0xFF55505A),
        surfaceContainerLowest = White, surfaceContainerLow = tint(Color(0xFFFFFFFF)), surfaceContainer = tint(Color(0xFFFBFAFB)),
        surfaceContainerHigh = tint(Color(0xFFF2F0F3)), surfaceContainerHighest = tint(Color(0xFFEAE7EB)),
        outline = Color(0xFF857F89), outlineVariant = Color(0xFFDDD8DF), error = Color(0xFFC62828), onError = White,
    )
}

private fun darkScheme(p: Palette): ColorScheme {
    val a = p.dark
    val tint = { c: Color -> lerp(c, a, 0.06f) }
    return darkColorScheme(
        primary = a, onPrimary = onColor(a), primaryContainer = lerp(Color(0xFF1A1114), a, 0.38f), onPrimaryContainer = lerp(a, White, 0.78f),
        secondary = Color(0xFFCBC5CC), onSecondary = Color(0xFF2E2A30), secondaryContainer = lerp(Color(0xFF241A1D), a, 0.22f), onSecondaryContainer = lerp(a, White, 0.8f),
        tertiary = Color(0xFFFF9A6E), onTertiary = Color(0xFF3F1606), tertiaryContainer = Color(0xFF5A2B1D), onTertiaryContainer = Color(0xFFFFDBD0),
        background = tint(Color(0xFF131113)), onBackground = Color(0xFFEFEAEC),
        surface = tint(Color(0xFF131113)), onSurface = Color(0xFFEFEAEC), surfaceVariant = tint(Color(0xFF2C292D)), onSurfaceVariant = Color(0xFFBDB6BB),
        surfaceContainerLowest = tint(Color(0xFF0E0C0E)), surfaceContainerLow = tint(Color(0xFF1A171A)), surfaceContainer = tint(Color(0xFF1F1B1F)),
        surfaceContainerHigh = tint(Color(0xFF292529)), surfaceContainerHighest = tint(Color(0xFF342F34)),
        outline = Color(0xFF948D94), outlineVariant = Color(0xFF3E383E), error = Color(0xFFFF8A80), onError = Color(0xFF601410),
    )
}

val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(16.dp), small = RoundedCornerShape(20.dp), medium = RoundedCornerShape(24.dp),
    large = RoundedCornerShape(28.dp), extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = when (Prefs.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    // Fixed colours on purpose: the phone's own (dynamic) colours gave white text on light backgrounds on some phones
    val p = Palettes.firstOrNull { it.id == Prefs.palette } ?: Palettes[0]
    val scheme = remember(p, dark) { if (dark) darkScheme(p) else lightScheme(p) }
    MaterialTheme(colorScheme = scheme, shapes = AppShapes, content = content)
}
