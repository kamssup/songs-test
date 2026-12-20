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
    bg = Color(0xFF121010), panel = Color(0xFF1D1917), elev = Color(0xFF2A2522), elev2 = Color(0xFF39322D),
    text = Color(0xFFF6F0E6), muted = Color(0xFFB2A797), line = Color(0x1FF6F0E6),
    player = Color(0xFF0C0A09), playerTrack = Color(0x4DF6F0E6), danger = Color(0xFFFF8A7A), ok = Color(0xFF8FD19E), dark = true,
)

val LocalEcho = staticCompositionLocalOf { LightEcho }

private fun fraunces(w: Int) = Font(R.font.fraunces, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
private fun workSans(w: Int) = Font(R.font.worksans, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))

val Display = FontFamily(fraunces(400), fraunces(600), fraunces(700), fraunces(800))
val Body = FontFamily(workSans(400), workSans(500), workSans(600), workSans(700))

/** Clean sans headings (Work Sans) like most music apps; Fraunces stays for the Songs wordmark. */
private fun typography(): Typography {
    val base = Typography()
    fun TextStyle.body() = copy(fontFamily = Body)
    fun TextStyle.heading() = copy(fontFamily = Body, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp)
    return Typography(
        displayLarge = base.displayLarge.heading(), displayMedium = base.displayMedium.heading(), displaySmall = base.displaySmall.heading(),
        headlineLarge = base.headlineLarge.heading(), headlineMedium = base.headlineMedium.heading().copy(fontSize = 26.sp),
        headlineSmall = base.headlineSmall.heading().copy(fontSize = 22.sp),
        titleLarge = base.titleLarge.heading().copy(fontSize = 20.sp), titleMedium = base.titleMedium.body().copy(fontWeight = FontWeight.SemiBold),
        titleSmall = base.titleSmall.body().copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
        bodyLarge = base.bodyLarge.body(), bodyMedium = base.bodyMedium.body(), bodySmall = base.bodySmall.body().copy(fontSize = 13.sp),
        labelLarge = base.labelLarge.body().copy(fontWeight = FontWeight.SemiBold), labelMedium = base.labelMedium.body(), labelSmall = base.labelSmall.body(),
    )
}

private val TYPOGRAPHY by lazy { typography() }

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
        MaterialTheme(colorScheme = scheme, typography = TYPOGRAPHY, content = content)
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
