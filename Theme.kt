package com.personal.spendtracker

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import java.util.Locale

object AppBrand {
    const val NAME = "KIRAKIRA"
    const val SINCE = "SINCE 2027"
    const val AUTHOR = "Made by Hilmans"
    const val CREATOR_NAME = "Hilmans"
}

enum class AppThemeMode {
    SYSTEM, LIGHT, DARK
}

/**
 * Reactive UI preferences for theme mode, privacy amount masking, and currency symbol.
 */
object ThemePreferences {
    private const val PREFS_NAME = "spend_ui_prefs"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_HIDE_AMOUNTS = "hide_amounts"
    private const val KEY_CURRENCY = "currency_symbol"

    var themeMode by mutableStateOf(AppThemeMode.LIGHT)
        private set

    var hideAmounts by mutableStateOf(false)
        private set

    var currencySymbol by mutableStateOf("RM")
        private set

    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedMode = prefs.getString(KEY_THEME_MODE, AppThemeMode.LIGHT.name) ?: AppThemeMode.LIGHT.name
        themeMode = runCatching { AppThemeMode.valueOf(savedMode) }.getOrDefault(AppThemeMode.LIGHT)
        hideAmounts = prefs.getBoolean(KEY_HIDE_AMOUNTS, false)
        currencySymbol = prefs.getString(KEY_CURRENCY, "RM") ?: "RM"
        initialized = true
    }

    fun setMode(context: Context, mode: AppThemeMode) {
        themeMode = mode
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME_MODE, mode.name)
            .apply()
    }

    fun toggleHideAmounts(context: Context) {
        val next = !hideAmounts
        hideAmounts = next
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_HIDE_AMOUNTS, next)
            .apply()
    }

    fun setCurrency(context: Context, symbol: String) {
        val clean = symbol.trim().ifBlank { "RM" }
        currencySymbol = clean
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CURRENCY, clean)
            .apply()
    }
}

// Brand & Fintech Colour Tokens
object BrandPalette {
    val DeepPurple = Color(0xFF5425B8)
    val VibrantPurple = Color(0xFF773BEE)
    val LogoIndigo = Color(0xFF2E0E70)
    val Lavender = Color(0xFFE9DFFF)
    val SoftLavenderSurface = Color(0xFFF1ECFC)

    val LightBackground = Color(0xFFF7F5FC)
    val LightSurface = Color(0xFFFFFFFF)
    val LightTextPrimary = Color(0xFF21163D)
    val LightTextSecondary = Color(0xFF817B91)
    val LightBorder = Color(0xFFE7E1F5)
    val LightDivider = Color(0xFFF0ECF9)
    val LightProgressTrack = Color(0xFFE8E2F6)

    val DarkBackground = Color(0xFF0F0B1A)
    val DarkSurface = Color(0xFF181328)
    val DarkSurfaceElevated = Color(0xFF211A36)
    val DarkPurplePrimary = Color(0xFF9E7BFF)
    val DarkPurpleSecondary = Color(0xFFB392FF)
    val DarkChartExpenseViolet = Color(0xFFA78BFA)
    val DarkLavenderContainer = Color(0xFF2D2052)
    val DarkTextPrimary = Color(0xFFF4F0FF)
    val DarkTextSecondary = Color(0xFFA8A0BD)
    val DarkBorder = Color(0xFF2C2346)
    val DarkDivider = Color(0xFF241C3A)
    val DarkChartGrid = Color(0xFF2F254D)
    val DarkProgressTrack = Color(0xFF322752)

    val Success = Color(0xFF22B573)
    val SuccessSoftLight = Color(0xFFE6F8EF)
    val SuccessSoftDark = Color(0xFF133326)

    val Warning = Color(0xFFF59E0B)
    val WarningSoftLight = Color(0xFFFEF3C7)
    val WarningSoftDark = Color(0xFF38280C)

    val Danger = Color(0xFFE5485D)
    val DangerSolidDark = Color(0xFFD9384E)
    val DangerSoftLight = Color(0xFFFCE8EB)
    val DangerSoftDark = Color(0xFF3B1720)
}

/**
 * In-app KIRAKIRA brand badge rendering the minimalist speed-trail digital wallet mark
 * on the signature diagonal purple gradient.
 */
@Composable
fun KiraKiraLogoBadge(
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    cornerRadius: Dp = 13.dp,
    borderOnHero: Boolean = false
) {
    val colors = SpendTheme.colors
    val shape = RoundedCornerShape(cornerRadius)
    val borderColor = when {
        borderOnHero -> Color.White.copy(alpha = 0.24f)
        colors.isDark -> Color.White.copy(alpha = 0.14f)
        else -> BrandPalette.DeepPurple.copy(alpha = 0.18f)
    }

    Canvas(
        modifier = modifier
            .size(size)
            .clip(shape)
            .border(1.dp, borderColor, shape)
    ) {
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    BrandPalette.VibrantPurple,
                    BrandPalette.DeepPurple,
                    BrandPalette.LogoIndigo
                ),
                start = Offset(0f, this.size.height),
                end = Offset(this.size.width, 0f)
            )
        )

        val u = this.size.minDimension / 100f
        val sx = 2.5f * u
        val lavender = Color(0xFFDCC8FF)
        val trailLavender = Color(0xFFE4D5FF)

        val spinePath = Path().apply {
            moveTo(sx + 79.0f * u, 30.2f * u)
            cubicTo(
                sx + 79.0f * u, 26.8f * u,
                sx + 76.4f * u, 24.5f * u,
                sx + 72.8f * u, 24.5f * u
            )
            lineTo(sx + 40.5f * u, 24.5f * u)
            arcTo(
                rect = Rect(sx + 36.0f * u, 24.5f * u, sx + 45.0f * u, 33.5f * u),
                startAngleDegrees = 270f,
                sweepAngleDegrees = -180f,
                forceMoveTo = false
            )
            lineTo(sx + 74.5f * u, 33.5f * u)
        }
        drawPath(
            path = spinePath,
            color = Color.White,
            style = Stroke(width = 3.2f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        drawLine(
            color = lavender,
            start = Offset(sx + 41.5f * u, 29.0f * u),
            end = Offset(sx + 74.2f * u, 29.0f * u),
            strokeWidth = 3.1f * u,
            cap = StrokeCap.Round
        )

        drawLine(
            color = lavender,
            start = Offset(sx + 83.2f * u, 38.5f * u),
            end = Offset(sx + 83.2f * u, 47.0f * u),
            strokeWidth = 2.8f * u,
            cap = StrokeCap.Round
        )
        drawLine(
            color = lavender,
            start = Offset(sx + 83.2f * u, 64.0f * u),
            end = Offset(sx + 83.2f * u, 71.5f * u),
            strokeWidth = 2.8f * u,
            cap = StrokeCap.Round
        )

        val walletPath = Path().apply {
            moveTo(sx + 74.5f * u, 33.5f * u)
            arcTo(
                rect = Rect(sx + 68.5f * u, 33.5f * u, sx + 80.5f * u, 45.5f * u),
                startAngleDegrees = 270f,
                sweepAngleDegrees = 90f,
                forceMoveTo = false
            )
            lineTo(sx + 80.5f * u, 48.5f * u)
            lineTo(sx + 70.5f * u, 48.5f * u)
            arcTo(
                rect = Rect(sx + 63.5f * u, 48.5f * u, sx + 77.5f * u, 62.5f * u),
                startAngleDegrees = 270f,
                sweepAngleDegrees = -180f,
                forceMoveTo = false
            )
            lineTo(sx + 80.5f * u, 62.5f * u)
            lineTo(sx + 80.5f * u, 70.5f * u)
            arcTo(
                rect = Rect(sx + 68.5f * u, 64.5f * u, sx + 80.5f * u, 76.5f * u),
                startAngleDegrees = 0f,
                sweepAngleDegrees = 90f,
                forceMoveTo = false
            )
            lineTo(sx + 45.2f * u, 76.5f * u)
            arcTo(
                rect = Rect(sx + 43.2f * u, 72.5f * u, sx + 47.2f * u, 76.5f * u),
                startAngleDegrees = 90f,
                sweepAngleDegrees = 180f,
                forceMoveTo = false
            )
            arcTo(Rect(sx + 31.0f * u, 68.1f * u, sx + 35.4f * u, 72.5f * u), 90f, 180f, false)
            arcTo(Rect(sx + 41.25f * u, 63.85f * u, sx + 45.5f * u, 68.1f * u), 90f, -180f, false)
            arcTo(Rect(sx + 26.0f * u, 59.45f * u, sx + 30.4f * u, 63.85f * u), 90f, 180f, false)
            arcTo(Rect(sx + 36.25f * u, 55.20f * u, sx + 40.5f * u, 59.45f * u), 90f, -180f, false)
            arcTo(Rect(sx + 21.0f * u, 50.80f * u, sx + 25.4f * u, 55.20f * u), 90f, 180f, false)
            arcTo(Rect(sx + 40.75f * u, 46.55f * u, sx + 45.0f * u, 50.80f * u), 90f, -180f, false)
            arcTo(Rect(sx + 25.0f * u, 42.15f * u, sx + 29.4f * u, 46.55f * u), 90f, 180f, false)
            arcTo(Rect(sx + 40.75f * u, 37.90f * u, sx + 45.0f * u, 42.15f * u), 90f, -180f, false)
            arcTo(Rect(sx + 31.0f * u, 33.50f * u, sx + 35.4f * u, 37.90f * u), 90f, 180f, false)
            close()
        }
        drawPath(path = walletPath, color = Color.White)

        val pillStroke = 4.2f * u
        drawLine(trailLavender, Offset(sx + 22.5f * u, 35.70f * u), Offset(sx + 26.0f * u, 35.70f * u), pillStroke, StrokeCap.Round)
        drawLine(trailLavender, Offset(sx + 16.5f * u, 44.35f * u), Offset(sx + 20.0f * u, 44.35f * u), pillStroke, StrokeCap.Round)
        drawLine(trailLavender, Offset(sx + 12.0f * u, 53.00f * u), Offset(sx + 16.0f * u, 53.00f * u), pillStroke, StrokeCap.Round)
        drawLine(trailLavender, Offset(sx + 17.5f * u, 61.65f * u), Offset(sx + 21.0f * u, 61.65f * u), pillStroke, StrokeCap.Round)
        drawLine(trailLavender, Offset(sx + 22.5f * u, 70.30f * u), Offset(sx + 26.0f * u, 70.30f * u), pillStroke, StrokeCap.Round)

        drawRoundRect(
            color = lavender,
            topLeft = Offset(sx + 66.2f * u, 51.0f * u),
            size = Size(18.5f * u, 9.0f * u),
            cornerRadius = CornerRadius(4.5f * u, 4.5f * u)
        )
    }
}

@Immutable
data class SpendExtendedColors(
    val isDark: Boolean,
    val brandPrimary: Color,
    val onBrandPrimary: Color,
    val brandSecondary: Color,
    val accentLavender: Color,
    val background: Color,
    val surfaceCard: Color,
    val surfaceSubtle: Color,
    val cardBorder: Color,
    val divider: Color,
    val progressTrack: Color,
    val chartGrid: Color,
    val chartExpenseBar: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val danger: Color,
    val dangerSolid: Color,
    val onDangerSolid: Color,
    val dangerContainer: Color,
    val heroGradientStart: Color,
    val heroGradientEnd: Color,
    val onHeroPrimary: Color,
    val onHeroSecondary: Color
) {
    val heroBrush: Brush
        get() = Brush.linearGradient(colors = listOf(heroGradientStart, heroGradientEnd))
}

@Immutable
data class CategoryVisual(
    val tint: Color,
    val container: Color
)

@Immutable
data class CategoryColorPreset(
    val hex: String,
    val label: String,
    val lightVisual: CategoryVisual,
    val darkVisual: CategoryVisual
) {
    fun visual(isDark: Boolean): CategoryVisual = if (isDark) darkVisual else lightVisual
}

@Immutable
data class SpendSpacing(
    val isCompactScreen: Boolean,
    val isExpandedScreen: Boolean,
    val screenHorizontal: Dp,
    val sectionGap: Dp,
    val cardPadding: Dp,
    val itemGap: Dp,
    val xs: Dp = 4.dp,
    val sm: Dp = 8.dp,
    val md: Dp = 12.dp,
    val lg: Dp = 16.dp,
    val xl: Dp = 24.dp
)

object SpendRadius {
    val xs = 8.dp
    val sm = 12.dp
    val md = 14.dp
    val card = 18.dp
    val hero = 24.dp
    val pill = 999.dp
}

private val LightExtendedColors = SpendExtendedColors(
    isDark = false,
    brandPrimary = BrandPalette.DeepPurple,
    onBrandPrimary = Color.White,
    brandSecondary = BrandPalette.VibrantPurple,
    accentLavender = BrandPalette.Lavender,
    background = BrandPalette.LightBackground,
    surfaceCard = BrandPalette.LightSurface,
    surfaceSubtle = BrandPalette.SoftLavenderSurface,
    cardBorder = BrandPalette.LightBorder,
    divider = BrandPalette.LightDivider,
    progressTrack = BrandPalette.LightProgressTrack,
    chartGrid = BrandPalette.LightBorder,
    chartExpenseBar = BrandPalette.VibrantPurple,
    textPrimary = BrandPalette.LightTextPrimary,
    textSecondary = BrandPalette.LightTextSecondary,
    success = BrandPalette.Success,
    onSuccess = Color.White,
    successContainer = BrandPalette.SuccessSoftLight,
    warning = BrandPalette.Warning,
    warningContainer = BrandPalette.WarningSoftLight,
    danger = BrandPalette.Danger,
    dangerSolid = BrandPalette.Danger,
    onDangerSolid = Color.White,
    dangerContainer = BrandPalette.DangerSoftLight,
    heroGradientStart = BrandPalette.DeepPurple,
    heroGradientEnd = BrandPalette.VibrantPurple,
    onHeroPrimary = Color(0xFFFFFFFF),
    onHeroSecondary = Color(0xFFE9DFFF)
)

private val DarkExtendedColors = SpendExtendedColors(
    isDark = true,
    brandPrimary = BrandPalette.DarkPurplePrimary,
    onBrandPrimary = Color(0xFF1A0942),
    brandSecondary = BrandPalette.DarkPurpleSecondary,
    accentLavender = BrandPalette.DarkLavenderContainer,
    background = BrandPalette.DarkBackground,
    surfaceCard = BrandPalette.DarkSurface,
    surfaceSubtle = BrandPalette.DarkSurfaceElevated,
    cardBorder = BrandPalette.DarkBorder,
    divider = BrandPalette.DarkDivider,
    progressTrack = BrandPalette.DarkProgressTrack,
    chartGrid = BrandPalette.DarkChartGrid,
    chartExpenseBar = BrandPalette.DarkChartExpenseViolet,
    textPrimary = BrandPalette.DarkTextPrimary,
    textSecondary = BrandPalette.DarkTextSecondary,
    success = Color(0xFF34D399),
    onSuccess = Color(0xFF052E1C),
    successContainer = BrandPalette.SuccessSoftDark,
    warning = Color(0xFFFBBF24),
    warningContainer = BrandPalette.WarningSoftDark,
    danger = Color(0xFFF87171),
    dangerSolid = BrandPalette.DangerSolidDark,
    onDangerSolid = Color.White,
    dangerContainer = BrandPalette.DangerSoftDark,
    heroGradientStart = Color(0xFF3D1A8E),
    heroGradientEnd = Color(0xFF632CE0),
    onHeroPrimary = Color(0xFFFFFFFF),
    onHeroSecondary = Color(0xFFDCCBFF)
)

private val LightMaterialScheme = lightColorScheme(
    primary = BrandPalette.DeepPurple,
    onPrimary = Color.White,
    primaryContainer = BrandPalette.Lavender,
    onPrimaryContainer = BrandPalette.LightTextPrimary,
    inversePrimary = BrandPalette.DarkPurplePrimary,
    secondary = BrandPalette.VibrantPurple,
    onSecondary = Color.White,
    secondaryContainer = BrandPalette.Lavender,
    onSecondaryContainer = BrandPalette.DeepPurple,
    tertiary = BrandPalette.Success,
    onTertiary = Color.White,
    tertiaryContainer = BrandPalette.SuccessSoftLight,
    onTertiaryContainer = Color(0xFF0E5A38),
    background = BrandPalette.LightBackground,
    onBackground = BrandPalette.LightTextPrimary,
    surface = BrandPalette.LightSurface,
    onSurface = BrandPalette.LightTextPrimary,
    surfaceVariant = BrandPalette.SoftLavenderSurface,
    onSurfaceVariant = BrandPalette.LightTextSecondary,
    surfaceTint = Color.Transparent,
    inverseSurface = BrandPalette.LightTextPrimary,
    inverseOnSurface = Color.White,
    error = BrandPalette.Danger,
    onError = Color.White,
    errorContainer = BrandPalette.DangerSoftLight,
    onErrorContainer = Color(0xFF7D1827),
    outline = BrandPalette.LightBorder,
    outlineVariant = BrandPalette.LightDivider,
    surfaceBright = BrandPalette.LightSurface,
    surfaceDim = Color(0xFFEDE8F7),
    surfaceContainerLowest = BrandPalette.LightSurface,
    surfaceContainerLow = BrandPalette.LightSurface,
    surfaceContainer = BrandPalette.SoftLavenderSurface,
    surfaceContainerHigh = BrandPalette.LightSurface,
    surfaceContainerHighest = BrandPalette.LightSurface
)

private val DarkMaterialScheme = darkColorScheme(
    primary = BrandPalette.DarkPurplePrimary,
    onPrimary = Color(0xFF1A0942),
    primaryContainer = BrandPalette.DarkLavenderContainer,
    onPrimaryContainer = BrandPalette.Lavender,
    inversePrimary = BrandPalette.DeepPurple,
    secondary = BrandPalette.DarkPurpleSecondary,
    onSecondary = Color(0xFF1A0942),
    secondaryContainer = BrandPalette.DarkLavenderContainer,
    onSecondaryContainer = Color(0xFFE9DFFF),
    tertiary = Color(0xFF34D399),
    onTertiary = Color(0xFF052E1C),
    tertiaryContainer = BrandPalette.SuccessSoftDark,
    onTertiaryContainer = Color(0xFFA7F3D0),
    background = BrandPalette.DarkBackground,
    onBackground = BrandPalette.DarkTextPrimary,
    surface = BrandPalette.DarkSurface,
    onSurface = BrandPalette.DarkTextPrimary,
    surfaceVariant = BrandPalette.DarkSurfaceElevated,
    onSurfaceVariant = BrandPalette.DarkTextSecondary,
    surfaceTint = Color.Transparent,
    inverseSurface = BrandPalette.DarkTextPrimary,
    inverseOnSurface = BrandPalette.DarkBackground,
    error = Color(0xFFF87171),
    onError = Color(0xFF450A11),
    errorContainer = BrandPalette.DangerSoftDark,
    onErrorContainer = Color(0xFFFECDD3),
    outline = BrandPalette.DarkBorder,
    outlineVariant = BrandPalette.DarkDivider,
    surfaceBright = Color(0xFF282040),
    surfaceDim = Color(0xFF0B0814),
    surfaceContainerLowest = Color(0xFF0B0814),
    surfaceContainerLow = BrandPalette.DarkSurface,
    surfaceContainer = BrandPalette.DarkSurfaceElevated,
    surfaceContainerHigh = BrandPalette.DarkSurfaceElevated,
    surfaceContainerHighest = BrandPalette.DarkSurface
)

val SpendShapes = Shapes(
    extraSmall = RoundedCornerShape(SpendRadius.xs),
    small = RoundedCornerShape(SpendRadius.sm),
    medium = RoundedCornerShape(SpendRadius.md),
    large = RoundedCornerShape(SpendRadius.card),
    extraLarge = RoundedCornerShape(SpendRadius.hero)
)

val SpendTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 40.sp,
        lineHeight = 46.sp,
        letterSpacing = (-0.8).sp,
        fontFeatureSettings = "tnum"
    ),
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.5).sp,
        fontFeatureSettings = "tnum"
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.3).sp,
        fontFeatureSettings = "tnum"
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontFeatureSettings = "tnum"
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        fontFeatureSettings = "tnum"
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 19.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.1.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.2.sp
    )
)

object CategoryPalette {
    val Presets: List<CategoryColorPreset> = listOf(
        CategoryColorPreset(
            hex = "#5425B8",
            label = "Royal Purple",
            lightVisual = CategoryVisual(Color(0xFF5425B8), Color(0xFFF0ECF9)),
            darkVisual = CategoryVisual(Color(0xFFA78BFA), Color(0xFF241C3A))
        ),
        CategoryColorPreset(
            hex = "#773BEE",
            label = "Vibrant Violet",
            lightVisual = CategoryVisual(Color(0xFF773BEE), Color(0xFFE9DFFF)),
            darkVisual = CategoryVisual(Color(0xFFB392FF), Color(0xFF2D2052))
        ),
        CategoryColorPreset(
            hex = "#EA580C",
            label = "Sunset Orange",
            lightVisual = CategoryVisual(Color(0xFFEA580C), Color(0xFFFFEDD5)),
            darkVisual = CategoryVisual(Color(0xFFFB923C), Color(0xFF3B2110))
        ),
        CategoryColorPreset(
            hex = "#2563EB",
            label = "Ocean Blue",
            lightVisual = CategoryVisual(Color(0xFF2563EB), Color(0xFFDBEAFE)),
            darkVisual = CategoryVisual(Color(0xFF60A5FA), Color(0xFF152744))
        ),
        CategoryColorPreset(
            hex = "#16A34A",
            label = "Emerald Green",
            lightVisual = CategoryVisual(Color(0xFF16A34A), Color(0xFFDCFCE7)),
            darkVisual = CategoryVisual(Color(0xFF4ADE80), Color(0xFF123123))
        ),
        CategoryColorPreset(
            hex = "#D97706",
            label = "Golden Amber",
            lightVisual = CategoryVisual(Color(0xFFD97706), Color(0xFFFEF3C7)),
            darkVisual = CategoryVisual(Color(0xFFFBBF24), Color(0xFF38280C))
        ),
        CategoryColorPreset(
            hex = "#DB2777",
            label = "Berry Pink",
            lightVisual = CategoryVisual(Color(0xFFDB2777), Color(0xFFFCE7F3)),
            darkVisual = CategoryVisual(Color(0xFFF472B6), Color(0xFF3B152B))
        ),
        CategoryColorPreset(
            hex = "#E11D48",
            label = "Crimson Rose",
            lightVisual = CategoryVisual(Color(0xFFE11D48), Color(0xFFFFE4E6)),
            darkVisual = CategoryVisual(Color(0xFFFB7185), Color(0xFF3B1622))
        ),
        CategoryColorPreset(
            hex = "#0D9488",
            label = "Lagoon Teal",
            lightVisual = CategoryVisual(Color(0xFF0D9488), Color(0xFFCCFBF1)),
            darkVisual = CategoryVisual(Color(0xFF2DD4BF), Color(0xFF113232))
        ),
        CategoryColorPreset(
            hex = "#4F46E5",
            label = "Indigo",
            lightVisual = CategoryVisual(Color(0xFF4F46E5), Color(0xFFE0E7FF)),
            darkVisual = CategoryVisual(Color(0xFF818CF8), Color(0xFF1C2047))
        ),
        CategoryColorPreset(
            hex = "#0284C7",
            label = "Sky Cyan",
            lightVisual = CategoryVisual(Color(0xFF0284C7), Color(0xFFE0F2FE)),
            darkVisual = CategoryVisual(Color(0xFF38BDF8), Color(0xFF112A3E))
        ),
        CategoryColorPreset(
            hex = "#475569",
            label = "Cool Slate",
            lightVisual = CategoryVisual(Color(0xFF475569), Color(0xFFF1F5F9)),
            darkVisual = CategoryVisual(Color(0xFF94A3B8), Color(0xFF1E293B))
        )
    )

    private val presetByHex = Presets.associateBy { it.hex.uppercase(Locale.US) }

    private val defaultHexByName = mapOf(
        "food" to "#EA580C",
        "transport" to "#2563EB",
        "shopping" to "#773BEE",
        "groceries" to "#16A34A",
        "bills" to "#D97706",
        "entertainment" to "#DB2777",
        "healthcare" to "#E11D48",
        "other" to "#5425B8"
    )

    private val incomeLight = CategoryVisual(Color(0xFF22B573), Color(0xFFE6F8EF))
    private val incomeDark = CategoryVisual(Color(0xFF34D399), Color(0xFF133326))

    private val fallbackHexes = listOf("#0D9488", "#4F46E5", "#773BEE", "#0284C7")

    @Volatile
    private var customColorHexMap: Map<String, String> = emptyMap()

    var styleRevision by mutableStateOf(0L)
        private set

    fun syncCustomColors(customMap: Map<String, String>) {
        if (customColorHexMap == customMap) return
        customColorHexMap = customMap
        if (Looper.myLooper() == Looper.getMainLooper()) {
            styleRevision = System.currentTimeMillis()
        } else {
            Handler(Looper.getMainLooper()).post {
                styleRevision = System.currentTimeMillis()
            }
        }
    }

    fun visualForHex(hex: String, isDark: Boolean): CategoryVisual? {
        val clean = hex.trim().uppercase(Locale.US)
        if (clean.isBlank()) return null
        presetByHex[clean]?.let { return it.visual(isDark) }
        return runCatching {
            val parsed = Color(android.graphics.Color.parseColor(clean))
            val bg = if (isDark) parsed.copy(alpha = 0.24f) else parsed.copy(alpha = 0.14f)
            CategoryVisual(tint = parsed, container = bg)
        }.getOrNull()
    }

    fun defaultHexFor(categoryName: String): String {
        val key = categoryName.trim().lowercase(Locale.US)
        customColorHexMap[key]?.takeIf { it.isNotBlank() }?.let { return it.uppercase(Locale.US) }
        defaultHexByName[key]?.let { return it }
        val idx = (key.hashCode() and 0x7FFFFFFF) % fallbackHexes.size
        return fallbackHexes[idx]
    }

    fun resolve(categoryName: String, isDark: Boolean, explicitHex: String = ""): CategoryVisual {
        @Suppress("UNUSED_VARIABLE")
        val rev = styleRevision

        if (explicitHex.isNotBlank()) {
            visualForHex(explicitHex, isDark)?.let { return it }
        }

        val key = categoryName.trim().lowercase(Locale.US)
        customColorHexMap[key]?.let { savedHex ->
            visualForHex(savedHex, isDark)?.let { return it }
        }

        if (key == "income" || key == "salary" || key == "bonus" || key == "freelance") {
            return if (isDark) incomeDark else incomeLight
        }

        defaultHexByName[key]?.let { defHex ->
            presetByHex[defHex]?.let { return it.visual(isDark) }
        }

        val idx = (key.hashCode() and 0x7FFFFFFF) % fallbackHexes.size
        return presetByHex.getValue(fallbackHexes[idx]).visual(isDark)
    }
}

private val LocalSpendColors = staticCompositionLocalOf { LightExtendedColors }
private val LocalSpendSpacing = staticCompositionLocalOf {
    SpendSpacing(
        isCompactScreen = false,
        isExpandedScreen = false,
        screenHorizontal = 16.dp,
        sectionGap = 16.dp,
        cardPadding = 16.dp,
        itemGap = 10.dp
    )
}

object SpendTheme {
    val colors: SpendExtendedColors
        @Composable
        @ReadOnlyComposable
        get() = LocalSpendColors.current

    val spacing: SpendSpacing
        @Composable
        @ReadOnlyComposable
        get() = LocalSpendSpacing.current
}

private tailrec fun Context.findActivityWindow(): Window? = when (this) {
    is Activity -> window
    is ContextWrapper -> baseContext.findActivityWindow()
    else -> null
}

private fun resolveComposeWindow(view: View): Window? {
    var parent = view.parent
    while (parent != null) {
        if (parent is DialogWindowProvider) {
            return parent.window
        }
        parent = parent.parent
    }
    return view.context.findActivityWindow()
}

@Composable
fun SyncSystemBars(
    statusBarColor: Color? = null,
    navigationBarColor: Color? = null
) {
    val colors = SpendTheme.colors
    val resolvedStatus = statusBarColor ?: colors.background
    val resolvedNav = navigationBarColor ?: colors.surfaceCard
    val useDark = colors.isDark
    val view = LocalView.current

    if (!view.isInEditMode) {
        SideEffect {
            val window = resolveComposeWindow(view) ?: return@SideEffect
            runCatching {
                window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                @Suppress("DEPRECATION")
                window.statusBarColor = resolvedStatus.toArgb()
                @Suppress("DEPRECATION")
                window.navigationBarColor = resolvedNav.toArgb()
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !useDark
                controller.isAppearanceLightNavigationBars = !useDark
            }
        }
    }
}

@Composable
fun SpendTrackerTheme(
    themeMode: AppThemeMode = ThemePreferences.themeMode,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        AppThemeMode.SYSTEM -> systemDark
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
    }

    val materialScheme = if (useDark) DarkMaterialScheme else LightMaterialScheme
    val extendedColors = if (useDark) DarkExtendedColors else LightExtendedColors

    val config = LocalConfiguration.current
    val widthDp = config.screenWidthDp
    val responsiveSpacing = remember(widthDp) {
        when {
            widthDp < 360 -> SpendSpacing(
                isCompactScreen = true,
                isExpandedScreen = false,
                screenHorizontal = 14.dp,
                sectionGap = 14.dp,
                cardPadding = 14.dp,
                itemGap = 8.dp
            )
            widthDp >= 600 -> SpendSpacing(
                isCompactScreen = false,
                isExpandedScreen = true,
                screenHorizontal = 24.dp,
                sectionGap = 20.dp,
                cardPadding = 20.dp,
                itemGap = 12.dp
            )
            else -> SpendSpacing(
                isCompactScreen = false,
                isExpandedScreen = false,
                screenHorizontal = 16.dp,
                sectionGap = 16.dp,
                cardPadding = 16.dp,
                itemGap = 10.dp
            )
        }
    }

    CompositionLocalProvider(
        LocalSpendColors provides extendedColors,
        LocalSpendSpacing provides responsiveSpacing
    ) {
        SyncSystemBars(
            statusBarColor = extendedColors.background,
            navigationBarColor = extendedColors.surfaceCard
        )
        MaterialTheme(
            colorScheme = materialScheme,
            typography = SpendTypography,
            shapes = SpendShapes,
            content = content
        )
    }
}

@Composable
fun FintechSurfaceCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(SpendTheme.spacing.cardPadding),
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = SpendTheme.colors
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(SpendRadius.card),
        color = colors.surfaceCard,
        border = BorderStroke(1.dp, colors.cardBorder),
        shadowElevation = if (colors.isDark) 0.dp else 1.dp
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content
        )
    }
}

@Composable
fun FintechHeroCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(20.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = SpendTheme.colors
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(SpendRadius.hero),
        color = Color.Transparent,
        border = if (colors.isDark) BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)) else null,
        shadowElevation = if (colors.isDark) 0.dp else 4.dp
    ) {
        Column(
            modifier = Modifier
                .background(colors.heroBrush)
                .padding(contentPadding),
            content = content
        )
    }
}

@Composable
fun FintechStatusPill(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onHeroBackground: Boolean = false
) {
    val colors = SpendTheme.colors
    val dotColor = if (active) colors.success else colors.danger
    val bgColor = when {
        onHeroBackground -> Color.White.copy(alpha = 0.16f)
        active -> colors.successContainer
        else -> colors.dangerContainer
    }
    val textColor = when {
        onHeroBackground -> colors.onHeroPrimary
        active -> colors.success
        else -> colors.danger
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(SpendRadius.pill),
        color = bgColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = label,
                color = textColor,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

fun formatCurrencyAmount(
    amount: Double,
    masked: Boolean = ThemePreferences.hideAmounts,
    currency: String = ThemePreferences.currencySymbol
): String {
    return if (masked) "$currency ••••" else String.format(Locale.US, "%s %.2f", currency, amount)
}
