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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.abinaavk.songs.R

/**
 * The Songs palette, "Afterglow": a deep indigo night (dark) or a lavender-white day (light), with an ultraviolet
 * brand colour (the [mustard] slot, kept for the play button, switches and selected chips), a coral pop for hearts
 * and the song playing ([accent]) and mint for downloads ([teal]). Pages also take colour from the cover art.
 */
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
) {
    /** The brand gradient: ultraviolet into coral, for the play button and selected chips. */
    val brand: Brush get() = Brush.linearGradient(listOf(mustard, accent))
}

val DarkEcho = Echo(
    bg = Color(0xFF100E1F), panel = Color(0xFF18152B), elev = Color(0xFF221E3A), elev2 = Color(0xFF2E2950),
    text = Color(0xFFF7F5FF), muted = Color(0xFFABA5C8), line = Color(0x1FF7F5FF), accent = Color(0xFFFF5E7E),
    mustard = Color(0xFF8B6CFF), mustardInk = Color(0xFFFFFFFF), teal = Color(0xFF2BD9A8),
    player = Color(0xFF0B0918), playerInk = Color(0xFFF7F5FF), playerMuted = Color(0xFFC9C3E6), playerTrack = Color(0x4DF7F5FF),
    onFeat = Color(0xFFFFFFFF), kicker = Color(0xFFFFD66B), danger = Color(0xFFFF7A85), ok = Color(0xFF4ADE9F), dark = true,
)

val LightEcho = DarkEcho.copy(
    bg = Color(0xFFF6F4FF), panel = Color(0xFFFFFFFF), elev = Color(0xFFEDE9FC), elev2 = Color(0xFFDFD9F7),
    text = Color(0xFF17142B), muted = Color(0xFF5E5878), line = Color(0x1A17142B), accent = Color(0xFFF0386B),
    mustard = Color(0xFF6A4CF5), teal = Color(0xFF0FA37F),
    player = Color(0xFF17142B), danger = Color(0xFFC62839), ok = Color(0xFF13804F), dark = false,
)

val LocalEcho = staticCompositionLocalOf { DarkEcho }

/** Liked songs: a red heart everywhere, the same as the website. */
val LikeRed = Color(0xFFFF3B4F)

private fun fraunces(w: Int) = Font(R.font.fraunces, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
private fun workSans(w: Int) = Font(R.font.worksans, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))

val Display = FontFamily(fraunces(400), fraunces(600), fraunces(700), fraunces(800))
val Body = FontFamily(workSans(400), workSans(500), workSans(600), workSans(700), workSans(800))

/** Clean sans headings (Work Sans) like most music apps; Fraunces stays for the Songs wordmark. */
private fun typography(): Typography {
    val base = Typography()
    fun TextStyle.body() = copy(fontFamily = Body)
    fun TextStyle.heading() = copy(fontFamily = Body, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp)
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
        primary = e.mustard, onPrimary = Color.White, secondary = e.accent, onSecondary = Color.White, tertiary = e.teal,
        background = e.bg, onBackground = e.text, surface = e.panel, onSurface = e.text, surfaceVariant = e.elev, onSurfaceVariant = e.muted,
        surfaceContainer = e.panel, surfaceContainerHigh = e.elev, surfaceContainerHighest = e.elev2, surfaceContainerLow = e.panel,
        outline = e.line, outlineVariant = e.line, error = e.danger,
    ) else lightColorScheme(
        primary = e.mustard, onPrimary = Color.White, secondary = e.accent, onSecondary = Color.White, tertiary = e.teal,
        background = e.bg, onBackground = e.text, surface = e.panel, onSurface = e.text, surfaceVariant = e.elev, onSurfaceVariant = e.muted,
        surfaceContainer = e.panel, surfaceContainerHigh = e.elev, surfaceContainerHighest = e.elev2, surfaceContainerLow = e.panel,
        outline = e.line, outlineVariant = e.line, error = e.danger,
    )
    // The status and navigation bar icons follow this app's theme, not the phone's: with the phone dark and Songs
    // set to Light, the icons were white on a light screen. The full player (always dark) turns them white itself.
    val view = androidx.compose.ui.platform.LocalView.current
    // keyed on the theme only, and set before the player's own effect (children's effects run after their parent's)
    if (!view.isInEditMode) androidx.compose.runtime.DisposableEffect(dark) { view.context.findActivity()?.lightSystemBars(!dark); onDispose { } }
    CompositionLocalProvider(LocalEcho provides e, LocalDarkTheme provides dark) {
        MaterialTheme(colorScheme = scheme, typography = TYPOGRAPHY, content = content)
    }
}

/** Whether the app is showing its dark theme (the setting, or the phone's when it follows the phone). */
val LocalDarkTheme = staticCompositionLocalOf { true }

/** The activity behind a view's context (Compose may wrap it). */
tailrec fun android.content.Context.findActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Dark icons on the status and navigation bars when what's behind them is light. */
fun android.app.Activity.lightSystemBars(light: Boolean) {
    androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).run {
        isAppearanceLightStatusBars = light
        isAppearanceLightNavigationBars = light
    }
}

/** A stable colour for a cover with no art, like the website's hashColor. */
fun hashColor(key: String): Color {
    // Bright, distinct hues, so songs without covers still look lively and different from each other.
    val palette = listOf(0xFF7C5CFF, 0xFFFF5E7E, 0xFFFF9F1C, 0xFF14C79A, 0xFF3D8BFF, 0xFFD946EF, 0xFFFF6B3D, 0xFF6BCB3A, 0xFF00B8D9, 0xFFE8456B)
    return Color(palette[(key.hashCode() and 0x7fffffff) % palette.size])
}

fun parseColor(hex: String?): Color? = runCatching {
    val h = hex?.removePrefix("#") ?: return null
    if (h.length != 6) return null
    Color(0xFF000000 or h.toLong(16))
}.getOrNull()

/** The fine dot pattern of the website (dots 6 dp apart), drawn from one small repeated tile, for any background. */
@androidx.compose.runtime.Composable
fun rememberDots(color: Color): androidx.compose.ui.graphics.Brush {
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    return androidx.compose.runtime.remember(density, color) {
        val step = (6 * density).toInt().coerceAtLeast(4)
        val tile = androidx.compose.ui.graphics.ImageBitmap(step, step)
        val canvas = androidx.compose.ui.graphics.Canvas(tile)
        val paint = androidx.compose.ui.graphics.Paint().apply { this.color = color; isAntiAlias = true }
        canvas.drawCircle(androidx.compose.ui.geometry.Offset(step / 2f, step / 2f), density, paint)
        androidx.compose.ui.graphics.ShaderBrush(androidx.compose.ui.graphics.ImageShader(tile,
            androidx.compose.ui.graphics.TileMode.Repeated, androidx.compose.ui.graphics.TileMode.Repeated))
    }
}

/** The dot pattern in the theme's colour: light dots on the dark theme, dark dots on the light one. */
@androidx.compose.runtime.Composable
fun themeDots(): androidx.compose.ui.graphics.Brush {
    val e = LocalEcho.current
    return rememberDots(if (e.dark) Color.White.copy(alpha = 0.05f) else Color(0xFF17142B).copy(alpha = 0.06f))
}

