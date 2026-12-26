package az.pdr.earning

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class ThemeMode(val key: String, val label: String) {
    SYSTEM("system", "حسب النظام"),
    LIGHT("light", "فاتح"),
    DARK("dark", "داكن");

    companion object {
        fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

data class Palette(
    val bg: Color,
    val card: Color,
    val ink: Color,
    val sub: Color,
    val line: Color,
    val edge: Color,
    val chip: Color,
    val band: Color,
    val tint: Color,
    val red: Color,
    val money: Color,
    val warn: Color,
    val warnInk: Color,
    val green: Color,
    val onGreen: Color,
    val amber: Color,
    val disabledBg: Color,
    val disabledInk: Color,
    val accent: Color = ink,
    val onAccent: Color = bg,
    val accentSoft: Color = chip,
    val accentText: Color = ink
)

private val Light = Palette(
    bg = Color(0xFFF4F2EB),
    card = Color(0xFFFFFFFF),
    ink = Color(0xFF151515),
    sub = Color(0xFF52504A),
    line = Color(0xFFE3E1DA),
    edge = Color(0xFFC8C6BE),
    chip = Color(0xFFE4E2DA),
    band = Color(0xFFEEECE4),
    tint = Color(0xFFF7F5EE),
    red = Color(0xFFB82E18),
    money = Color(0xFF006B38),
    warn = Color(0xFFFCF0D0),
    warnInk = Color(0xFF6B4600),
    green = Color(0xFF00B862),
    onGreen = Color(0xFF07190F),
    amber = Color(0xFFD99800),
    disabledBg = Color(0xFFE9E7E0),
    disabledInk = Color(0xFF5F5D56)
)

private val Dark = Palette(
    bg = Color(0xFF121210),
    card = Color(0xFF1C1C19),
    ink = Color(0xFFF3F0E9),
    sub = Color(0xFFB6B2A8),
    line = Color(0xFF31302B),
    edge = Color(0xFF504E47),
    chip = Color(0xFF2C2B27),
    band = Color(0xFF171714),
    tint = Color(0xFF22221E),
    red = Color(0xFFFF8C73),
    money = Color(0xFF4CE095),
    warn = Color(0xFF3A2F15),
    warnInk = Color(0xFFF7CF5B),
    green = Color(0xFF22C978),
    onGreen = Color(0xFF061A0F),
    amber = Color(0xFFF2BF38),
    disabledBg = Color(0xFF252420),
    disabledInk = Color(0xFF8F8B82)
)

val LocalPalette = staticCompositionLocalOf { Light }
val LocalMotionLevel = staticCompositionLocalOf { MotionLevel.FULL }
val LocalHapticsEnabled = staticCompositionLocalOf { true }

val DefaultAppFont = FontFamily(
    Font(R.font.ibm_plex_sans_arabic, FontWeight.Normal)
)

// Backed by Compose state so custom font changes immediately propagate to all AppType usages
private var activeAppFontState by mutableStateOf<FontFamily>(DefaultAppFont)
val AppFont: FontFamily
    get() = activeAppFontState

fun TextStyle.tabular(): TextStyle = copy(
    fontFamily = AppFont,
    fontFeatureSettings = "tnum"
)

object AppType {
    val Display: TextStyle
        get() = TextStyle(
            fontFamily = AppFont,
            fontWeight = FontWeight.Bold,
            fontSize = 38.sp,
            lineHeight = 46.sp,
            fontFeatureSettings = "tnum"
        )
    val Title: TextStyle
        get() = TextStyle(
            fontFamily = AppFont,
            fontWeight = FontWeight.Bold,
            fontSize = 24.sp,
            lineHeight = 32.sp
        )
    val Section: TextStyle
        get() = TextStyle(
            fontFamily = AppFont,
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp,
            lineHeight = 22.sp
        )
    val Body: TextStyle
        get() = TextStyle(
            fontFamily = AppFont,
            fontWeight = FontWeight.Normal,
            fontSize = 14.sp,
            lineHeight = 20.sp
        )
    val Label: TextStyle
        get() = TextStyle(
            fontFamily = AppFont,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = 16.sp
        )
    val Numeral: TextStyle
        get() = TextStyle(
            fontFamily = AppFont,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontFeatureSettings = "tnum"
        )
}

private fun buildTypography(): Typography = Typography(
    displayLarge = AppType.Display,
    titleLarge = AppType.Title,
    titleMedium = AppType.Section,
    bodyLarge = AppType.Body.copy(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = AppType.Body,
    bodySmall = AppType.Label,
    labelLarge = AppType.Body.copy(fontWeight = FontWeight.Bold),
    labelMedium = AppType.Label,
    labelSmall = AppType.Label.copy(fontSize = 11.sp, lineHeight = 14.sp)
)

object IconPaths {
    const val Settings = "M4 8h9M17 8h3M4 16h3M11 16h9M15 6v4M9 14v4"
    const val Check = "M5 12.5l4.5 4.5L19 7.5"
    const val Search = "M11 4a7 7 0 1 0 0 14a7 7 0 0 0 0-14zM20 20l-4.2-4.2"
    const val Close = "M6 6l12 12M18 6L6 18"
    const val Edit = "M4 20h4l10.5-10.5a2 2 0 0 0-3-3L5 17v3zM14 6l4 4"
    const val Trash = "M4 7h16M9 7V5a1 1 0 0 1 1-1h4a1 1 0 0 1 1 1v2M7 7l1 12a1 1 0 0 0 1 1h6a1 1 0 0 0 1-1l1-12"
    const val Restore = "M4 10a8 8 0 1 1 2.3 5.7M4 4v6h6"
    const val Back = "M9 6l6 6-6 6"
    const val PrevDay = "M9 6l6 6-6 6"
    const val NextDay = "M15 6l-6 6 6 6"
    const val Today = "M6 3h12v18H6zM9 8h6M9 12h6M9 16h4"
    const val Calendar = "M4 6h16v15H4zM4 10h16M8 3v4M16 3v4"
    const val Chart = "M5 20v-7M12 20V5M19 20v-10M3 20h18"
    const val Archive = "M3 4h18v4H3zM5 8v12h14V8M10 12h4"
    const val More = "M6 12h.01M12 12h.01M18 12h.01"
    const val Plus = "M12 5v14M5 12h14"
    const val Warning = "M12 4l9 16H3L12 4zM12 10v4M12 17h.01"
    const val Upload = "M12 16V4M7 9l5-5 5 5M4 20h16"
    const val Wifi = "M5 12.5a10 10 0 0 1 14 0M8.5 16a5 5 0 0 1 7 0M12 19.5h.01"
    const val Bell = "M6 16v-5a6 6 0 1 1 12 0v5l2 2H4l2-2zM10 20a2 2 0 0 0 4 0"
    const val EmptyBox = "M3 8l9-4 9 4-9 4-9-4zM3 8v8l9 4 9-4V8M12 12v8"
    const val ChevronStart = "M15 6l-6 6 6 6"
    const val Home = "M3 11l9-7 9 7M5 10v10h14V10M10 20v-5h4v5"
    const val Share = "M18 5a3 3 0 1 0 0 6a3 3 0 0 0 0-6zM6 9a3 3 0 1 0 0 6a3 3 0 0 0 0-6zM18 13a3 3 0 1 0 0 6a3 3 0 0 0 0-6zM8.6 10.6l6.8-3.2M8.6 13.4l6.8 3.2"
    const val Copy = "M9 9h10v10H9zM5 15H4V4h11v1"
    const val FileDoc = "M14 3H6a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9zM14 3v6h6M8 13h8M8 17h5"
    const val Eye = "M2 12s4-7 10-7s10 7 10 7s-4 7-10 7S2 12 2 12zM12 9a3 3 0 1 0 0 6a3 3 0 0 0 0-6z"
    const val EyeOff = "M3 3l18 18M10.6 10.6a2 2 0 0 0 2.8 2.8M6.5 6.5C4.2 8 2 12 2 12s4 7 10 7c2 0 3.8-.7 5.3-1.8M9.9 5.2A9.8 9.8 0 0 1 12 5c6 0 10 7 10 7a16.7 16.7 0 0 1-2.8 3.7"
    const val Lock = "M5 11h14v10H5zM8 11V7a4 4 0 0 1 8 0v4M12 15v2"
    const val Shield = "M12 3l8 3v6c0 5-3.5 8.5-8 10c-4.5-1.5-8-5-8-10V6zM9 12l2 2 4-4"
    const val Fingerprint = "M12 11v4M9 11a3 3 0 0 1 6 0v2M6 12a6 6 0 0 1 12 0v3M4 9a8 8 0 0 1 16 0M12 18c0 1.5-.5 2.5-1 3"
    const val Backspace = "M21 6H9l-6 6 6 6h12zM12 9l6 6M18 9l-6 6"
    const val Save = "M5 3h11l3 3v15H5zM8 3v6h8V3M8 21v-6h8v6"
    const val Palette = "M12 3a9 9 0 0 0 0 18c1.1 0 2-.9 2-2c0-.5-.2-1-.5-1.3c-.3-.3-.5-.8-.5-1.2c0-1.1.9-2 2-2h2.4A3.6 3.6 0 0 0 21 10.9C21 6.5 17 3 12 3zM7.5 11.5h.01M9.5 7.5h.01M14.5 7.5h.01M16.5 11.5h.01"
    const val Sliders = "M4 6h10M18 6h2M16 4v4M4 12h4M12 12h8M10 10v4M4 18h12M20 18h0M18 16v4"
    const val Info = "M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18zM12 10v6M12 7h.01"
    const val Briefcase = "M3 7h18v12H3zM8 7V5a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2M3 12h18"
    const val Tag = "M4 4h7l9 9-7 7-9-9V4zM8.5 8.5h.01"
}

@Composable
fun rememberLightHaptic(): () -> Unit {
    val enabled = LocalHapticsEnabled.current
    val haptic = LocalHapticFeedback.current
    return remember(enabled, haptic) {
        {
            if (enabled) {
                runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
            }
        }
    }
}

@Composable
fun AppTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    accentMode: AccentMode = AccentMode.WARM_PAPER,
    accentColorHex: String = AppColorPalette.DEFAULT_HEX,
    fontScalePct: Int = FontScaleUtils.DEFAULT_PCT,
    customFontFamily: FontFamily? = null,
    motionLevel: MotionLevel = MotionLevel.FULL,
    hapticsEnabled: Boolean = true,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val targetFont = customFontFamily ?: DefaultAppFont
    SideEffect { activeAppFontState = targetFont }

    val base = if (dark) Dark else Light
    val p = remember(dark, accentMode, accentColorHex, context) {
        when (accentMode) {
            AccentMode.WARM_PAPER -> base.copy(
                accent = base.ink,
                onAccent = base.bg,
                accentSoft = base.chip,
                accentText = base.ink
            )
            AccentMode.DYNAMIC -> {
                val dyn = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                val rawArgb = dyn.primary.toArgb()
                val onRaw = AppColorPalette.bestOnColor(rawArgb)
                val readableText = AppColorPalette.ensureReadableAccent(rawArgb, base.card.toArgb(), dark)
                val softArgb = AppColorPalette.mixRgb(base.card.toArgb(), rawArgb, if (dark) 0.22 else 0.14)
                base.copy(
                    green = Color(rawArgb),
                    onGreen = Color(onRaw),
                    accent = Color(rawArgb),
                    onAccent = Color(onRaw),
                    accentSoft = Color(softArgb),
                    accentText = Color(readableText)
                )
            }
            AccentMode.PALETTE, AccentMode.CUSTOM -> {
                val rawArgb = AppColorPalette.parseHexColor(accentColorHex)
                    ?: AppColorPalette.parseHexColor(AppColorPalette.DEFAULT_HEX)!!
                val onRaw = AppColorPalette.bestOnColor(rawArgb)
                val readableText = AppColorPalette.ensureReadableAccent(rawArgb, base.card.toArgb(), dark)
                val softArgb = AppColorPalette.mixRgb(base.card.toArgb(), rawArgb, if (dark) 0.22 else 0.13)
                base.copy(
                    green = Color(rawArgb),
                    onGreen = Color(onRaw),
                    accent = Color(rawArgb),
                    onAccent = Color(onRaw),
                    accentSoft = Color(softArgb),
                    accentText = Color(readableText)
                )
            }
        }
    }

    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = p.accent,
        onPrimary = p.onAccent,
        primaryContainer = p.accentSoft,
        onPrimaryContainer = p.accentText,
        secondary = p.green,
        onSecondary = p.onGreen,
        background = p.bg,
        onBackground = p.ink,
        surface = p.card,
        onSurface = p.ink,
        surfaceVariant = p.chip,
        onSurfaceVariant = p.sub,
        outline = p.edge,
        outlineVariant = p.line,
        error = p.red
    )

    val baseDensity = LocalDensity.current
    val scaledDensity = remember(baseDensity, fontScalePct) {
        Density(
            density = baseDensity.density,
            fontScale = baseDensity.fontScale * FontScaleUtils.toMultiplier(fontScalePct)
        )
    }

    val typography = remember(targetFont) { buildTypography() }

    CompositionLocalProvider(
        LocalPalette provides p,
        LocalLayoutDirection provides LayoutDirection.Rtl,
        LocalDensity provides scaledDensity,
        LocalMotionLevel provides motionLevel,
        LocalHapticsEnabled provides hapticsEnabled
    ) {
        MaterialTheme(colorScheme = scheme, typography = typography, content = content)
    }
}

@Composable
internal fun Glyph(
    data: String,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    color: Color = LocalContentColor.current,
    strokeWidth: Float = 2f
) {
    val path = remember(data) { PathParser().parsePathString(data).toPath() }
    Canvas(modifier.size(size)) {
        scale(this.size.width / 24f, Offset.Zero) {
            drawPath(path, color, style = Stroke(strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
