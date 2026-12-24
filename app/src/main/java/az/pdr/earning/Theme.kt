package az.pdr.earning

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

data class Palette(
    val bg: Color, val card: Color, val ink: Color, val sub: Color, val line: Color, val edge: Color,
    val chip: Color, val band: Color, val tint: Color, val red: Color, val money: Color,
    val warn: Color, val warnInk: Color,
    val green: Color = Color(0xFF00B862), val onGreen: Color = Color(0xFF06130B), val amber: Color = Color(0xFFF2B71F)
)

private val Light = Palette(
    Color(0xFFF4F2EB), Color.White, Color(0xFF151515), Color(0xFF55534D), Color(0xFFE4E3DE), Color(0xFFCBCAC5),
    Color(0xFFE4E2DA), Color(0xFFF4F2EC), Color(0xFFF8F7F3), Color(0xFFC9371F), Color(0xFF00703C),
    Color(0xFFFCF0D0), Color(0xFF7A5300)
)

private val Dark = Palette(
    Color(0xFF131311), Color(0xFF1D1D1A), Color(0xFFF3F0E9), Color(0xFFAEABA2), Color(0xFF33322D), Color(0xFF4C4B45),
    Color(0xFF2B2A26), Color(0xFF121210), Color(0xFF232320), Color(0xFFF47C62), Color(0xFF35D68A),
    Color(0xFF3B3118), Color(0xFFF2C54A)
)

val LocalPalette = staticCompositionLocalOf { Light }

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val p = if (dark) Dark else Light
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = p.ink, onPrimary = p.bg, background = p.bg, onBackground = p.ink,
        surface = p.bg, onSurface = p.ink, onSurfaceVariant = p.sub, outline = p.edge, error = p.red
    )
    CompositionLocalProvider(LocalPalette provides p, LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
