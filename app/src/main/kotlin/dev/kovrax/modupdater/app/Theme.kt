package dev.kovrax.modupdater.app

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The app's look. This is the only file allowed to contain hex colours (BRAIN.md → Conventions).
 * UI code reads colours from [MaterialTheme.colorScheme] or [AppTheme.colors].
 */
object Palette {
    val Background = Color(0xFF0B1426)
    val Surface = Color(0xFF14223D)
    val SurfaceRaised = Color(0xFF1C2D4E)
    val Accent = Color(0xFF3D7BFF)
    val Text = Color(0xFFF2F5FA)
    val TextSecondary = Color(0xFF9AA8C2)
    val Good = Color(0xFF34C77B)
    val Warn = Color(0xFFF5B544)
    val Bad = Color(0xFFFF5C5C)
    val Outline = Color(0xFF263A60)
}

/** Status colours Material 3 has no slot for. */
@Immutable
data class StatusColors(
    val good: Color,
    val warn: Color,
    val bad: Color,
    val textSecondary: Color,
)

private val statusColors = StatusColors(
    good = Palette.Good,
    warn = Palette.Warn,
    bad = Palette.Bad,
    textSecondary = Palette.TextSecondary,
)

private val LocalStatusColors = staticCompositionLocalOf { statusColors }

internal val colorScheme = darkColorScheme(
    primary = Palette.Accent,
    onPrimary = Palette.Text,
    primaryContainer = Palette.Accent,
    onPrimaryContainer = Palette.Text,
    secondary = Palette.TextSecondary,
    onSecondary = Palette.Background,
    background = Palette.Background,
    onBackground = Palette.Text,
    surface = Palette.Surface,
    onSurface = Palette.Text,
    surfaceVariant = Palette.SurfaceRaised,
    onSurfaceVariant = Palette.TextSecondary,
    surfaceContainer = Palette.Surface,
    surfaceContainerHigh = Palette.SurfaceRaised,
    error = Palette.Bad,
    onError = Palette.Text,
    outline = Palette.Outline,
    outlineVariant = Palette.Outline,
)

/** Shape and motion constants from BRAIN.md → Design. */
object Design {
    val CardRadius = 12.dp
    val CardShape = RoundedCornerShape(CardRadius)
    const val MotionMillis = 200
    val EaseOut = CubicBezierEasing(0.0f, 0.0f, 0.2f, 1.0f)

    /** The default animation: 200 ms ease-out. */
    fun <T> motion(): FiniteAnimationSpec<T> = tween(MotionMillis, easing = EaseOut)
}

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = Design.CardShape,
    large = Design.CardShape,
    extraLarge = RoundedCornerShape(16.dp),
)

private val interWeights = listOf(
    "Regular" to FontWeight.Normal,
    "Medium" to FontWeight.Medium,
    "SemiBold" to FontWeight.SemiBold,
    "Bold" to FontWeight.Bold,
)

/** Inter from `resources/font/`, or the system font if the files aren't there. */
internal fun loadInter(): FontFamily {
    val fonts = interWeights.mapNotNull { (name, weight) ->
        val path = "font/Inter-$name.ttf"
        val bytes = Theme::class.java.classLoader.getResourceAsStream(path)?.use { it.readBytes() }
        bytes?.let { Font(identity = path, data = it, weight = weight) }
    }
    return if (fonts.isEmpty()) FontFamily.Default else FontFamily(fonts)
}

private fun typography(family: FontFamily): Typography {
    fun style(size: Int, weight: FontWeight, line: Int, tracking: Double = 0.0) = TextStyle(
        fontFamily = family,
        fontWeight = weight,
        fontSize = size.sp,
        lineHeight = line.sp,
        letterSpacing = tracking.sp,
    )
    return Typography(
        displaySmall = style(32, FontWeight.Bold, 40, -0.5),
        headlineMedium = style(26, FontWeight.Bold, 32, -0.4),
        headlineSmall = style(22, FontWeight.SemiBold, 28, -0.3),
        titleLarge = style(18, FontWeight.SemiBold, 24, -0.2),
        titleMedium = style(15, FontWeight.SemiBold, 20, -0.1),
        titleSmall = style(13, FontWeight.SemiBold, 18),
        bodyLarge = style(15, FontWeight.Normal, 22),
        bodyMedium = style(13, FontWeight.Normal, 19),
        bodySmall = style(12, FontWeight.Normal, 16),
        labelLarge = style(13, FontWeight.Medium, 18),
        labelMedium = style(12, FontWeight.Medium, 16),
        labelSmall = style(11, FontWeight.Medium, 14, 0.2),
    )
}

private object Theme

object AppTheme {
    val colors: StatusColors
        @Composable get() = LocalStatusColors.current
}

private val interFamily by lazy { loadInter() }

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = colorScheme,
        typography = typography(interFamily),
        shapes = shapes,
    ) {
        CompositionLocalProvider(
            LocalStatusColors provides statusColors,
            content = content,
        )
    }
}
