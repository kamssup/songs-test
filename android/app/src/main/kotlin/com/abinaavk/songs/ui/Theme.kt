@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.abinaavk.songs.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.abinaavk.songs.R

/**
 * The Songs palette: black, graphite and white. Neutral greys for every surface and line, and white [Accent] for
 * everything that is "on": the play button, selected pills, switches, downloads. The heart is red ([LikeRed]). Dark
 * only. The song is the only colour: the song playing (its row, the lyrics line) and the pages, the mini player and
 * the player take their colour from the cover art ([rememberNowColor] for the song playing or last played).
 * ([mustard] and [teal] are older names kept so call sites read the same; they are the accent too.)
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
    /** The accent as a brush, for places that took the old gradient. */
    val brand: Brush get() = SolidColor(mustard)
}

/** The accent (white), and the ink that reads on it. */
val Accent = Color(0xFFFFFFFF)
val AccentInk = Color(0xFF0E0E10)

val DarkEcho = Echo(
    bg = Color(0xFF0E0E10), panel = Color(0xFF17171A), elev = Color(0xFF212125), elev2 = Color(0xFF2C2C31),
    text = Color(0xFFF4F4F5), muted = Color(0xFFA1A1A8), line = Color(0x1FFFFFFF), accent = Accent,
    mustard = Accent, mustardInk = AccentInk, teal = Accent,
    player = Color(0xFF0B0B0C), playerInk = Color(0xFFF4F4F5), playerMuted = Color(0xFFB4B4BB), playerTrack = Color(0x40FFFFFF),
    onFeat = Color(0xFFFFFFFF), kicker = Accent, danger = Color(0xFFFF6B6B), ok = Accent, dark = true,
)

/** There is no light theme any more; kept as a name so older code still compiles. */
val LightEcho = DarkEcho

val LocalEcho = staticCompositionLocalOf { DarkEcho }

/** Liked songs: a red heart, the same as the website. */
val LikeRed = Color(0xFFFF3B5C)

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
    // Dark only (the theme setting is gone; [theme] is ignored).
    val dark = true
    val e = DarkEcho
    val scheme = darkColorScheme(
        primary = e.mustard, onPrimary = e.mustardInk, secondary = e.accent, onSecondary = e.mustardInk, tertiary = e.teal,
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
    // Graphite shades only: songs without covers stay apart from each other without adding colours.
    val palette = listOf(0xFF3A3A40, 0xFF44444B, 0xFF34343A, 0xFF4C4C53, 0xFF3F3F46, 0xFF48484F)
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

/** The old dot pattern is gone (plain surfaces read cleaner); kept as a no-op brush for its callers. */
@androidx.compose.runtime.Composable
fun themeDots(): androidx.compose.ui.graphics.Brush = SolidColor(Color.Transparent)
