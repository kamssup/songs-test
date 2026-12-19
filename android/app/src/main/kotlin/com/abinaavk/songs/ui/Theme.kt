@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.abinaavk.songs.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.abinaavk.songs.R

/** The website's "Echo" palette: paper, brown ink, radio orange, mustard and pine teal. */
@Immutable
data class Echo(
    val bg: Color,
    val panel: Color,
    val elev: Color,
    val elev2: Color,
    val text: Color,
    val muted: Color,
    val line: Color,
    val accent: Color,
    val mustard: Color,
    val mustardInk: Color,
    val teal: Color,
    val player: Color,
    val playerInk: Color,
    val playerMuted: Color,
    val playerTrack: Color,
    val onFeat: Color,
    val kicker: Color,
    val danger: Color,
    val ok: Color,
    val dark: Boolean,
)

val LightEcho = Echo(
    bg = Color(0xFFF3E7D3), panel = Color(0xFFFBF3E4), elev = Color(0xFFF1E3CB), elev2 = Color(0xFFE6D4B6),
    text = Color(0xFF3B2A20), muted = Color(0xFF6A5546), line = Color(0xFFE2D1B6), accent = Color(0xFFE2622B),
    mustard = Color(0xFFE9B44C), mustardInk = Color(0xFF3B2A20), teal = Color(0xFF2F6F6A),
    player = Color(0xFF3B2A20), playerInk = Color(0xFFF3E7D3), playerMuted = Color(0xFFD8C6AA), playerTrack = Color(0xFF5A4434),
    onFeat = Color(0xFFF8EFE0), kicker = Color(0xFFFDE7B5), danger = Color(0xFFB3261E), ok = Color(0xFF2C6B3A), dark = false,
)

val DarkEcho = LightEcho.copy(
    bg = Color(0xFF1C1511), panel = Color(0xFF261C16), elev = Color(0xFF30241C), elev2 = Color(0xFF3F3026),
    text = Color(0xFFF3E7D3), muted = Color(0xFFC6B198), line = Color(0x1FF3E7D3),
    player = Color(0xFF0F0A07), playerTrack = Color(0xFF3A2B21), danger = Color(0xFFFF8A7A), ok = Color(0xFF8FD19E), dark = true,
)

val LocalEcho = staticCompositionLocalOf { LightEcho }

private fun fraunces(w: Int) = Font(R.font.fraunces, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
private fun workSans(w: Int) = Font(R.font.worksans, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))

val Display = FontFamily(fraunces(400), fraunces(600), fraunces(700), fraunces(800))
val Body = FontFamily(workSans(400), workSans(500), workSans(600), workSans(700))

private fun typography(): Typography {
    val base = Typography()
    fun TextStyle.body() = copy(fontFamily = Body)
    fun TextStyle.display() = copy(fontFamily = Display, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp)
    return Typography(
        displayLarge = base.displayLarge.display(), displayMedium = base.displayMedium.display(), displaySmall = base.displaySmall.display(),
        headlineLarge = base.headlineLarge.display(), headlineMedium = base.headlineMedium.display(), headlineSmall = base.headlineSmall.display(),
        titleLarge = base.titleLarge.display(), titleMedium = base.titleMedium.body().copy(fontWeight = FontWeight.SemiBold),
        titleSmall = base.titleSmall.body().copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = base.bodyLarge.body(), bodyMedium = base.bodyMedium.body(), bodySmall = base.bodySmall.body(),
        labelLarge = base.labelLarge.body().copy(fontWeight = FontWeight.SemiBold), labelMedium = base.labelMedium.body(), labelSmall = base.labelSmall.body(),
    )
}

@Composable
fun SongsTheme(theme: String, content: @Composable () -> Unit) {
    val dark = when (theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val e = if (dark) DarkEcho else LightEcho
    val scheme = if (dark) darkColorScheme(
        primary = e.accent, onPrimary = Color(0xFF1F150F), secondary = e.mustard, onSecondary = e.mustardInk, tertiary = e.teal,
        background = e.bg, onBackground = e.text, surface = e.panel, onSurface = e.text, surfaceVariant = e.elev, onSurfaceVariant = e.muted,
        surfaceContainer = e.panel, surfaceContainerHigh = e.elev, surfaceContainerHighest = e.elev2, surfaceContainerLow = e.panel,
        outline = e.line, outlineVariant = e.line, error = e.danger,
    ) else lightColorScheme(
        primary = e.accent, onPrimary = Color(0xFF1F150F), secondary = e.mustard, onSecondary = e.mustardInk, tertiary = e.teal,
        background = e.bg, onBackground = e.text, surface = e.panel, onSurface = e.text, surfaceVariant = e.elev, onSurfaceVariant = e.muted,
        surfaceContainer = e.panel, surfaceContainerHigh = e.elev, surfaceContainerHighest = e.elev2, surfaceContainerLow = e.panel,
        outline = e.line, outlineVariant = e.line, error = e.danger,
    )
    CompositionLocalProvider(LocalEcho provides e) {
        MaterialTheme(colorScheme = scheme, typography = typography(), content = content)
    }
}

/** A stable colour for a cover with no art, like the website's hashColor. */
fun hashColor(key: String): Color {
    val palette = listOf(0xFF2F6F6A, 0xFF9B4F86, 0xFFC2452D, 0xFF4B67C4, 0xFFB58630, 0xFF2B6F96, 0xFF963D2B, 0xFF5B7F3A)
    return Color(palette[(key.hashCode() and 0x7fffffff) % palette.size])
}

fun parseColor(hex: String?): Color? = runCatching {
    val h = hex?.removePrefix("#") ?: return null
    if (h.length != 6) return null
    Color(0xFF000000 or h.toLong(16))
}.getOrNull()
