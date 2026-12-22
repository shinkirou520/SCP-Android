package info.free.scp.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import info.free.scp.data.catalog.ObjectClass

internal val DayColors: ColorScheme = lightColorScheme(
    primary = Color(0xFF1B5E3A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFC6E9D1),
    onPrimaryContainer = Color(0xFF06301B),
    secondary = Color(0xFF2E7D32),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCFEBD2),
    onSecondaryContainer = Color(0xFF0F3A14),
    tertiary = Color(0xFF43A047),
    onTertiary = Color(0xFF0B2A10),
    tertiaryContainer = Color(0xFFD4F0D6),
    onTertiaryContainer = Color(0xFF0B2A10),
    background = Color(0xFFF3F6F4),
    onBackground = Color(0xFF1A1C1A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1A1C1A),
    surfaceVariant = Color(0xFFDDE5DF),
    onSurfaceVariant = Color(0xFF414942),
    outline = Color(0xFF717971),
    outlineVariant = Color(0xFFC1C9C2),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6FAF7),
    surfaceContainer = Color(0xFFEEF3EF),
    surfaceContainerHigh = Color(0xFFE8EEE9),
    surfaceContainerHighest = Color(0xFFE2E8E3),
    inverseSurface = Color(0xFF2F3631),
    inverseOnSurface = Color(0xFFEDF2EE),
    inversePrimary = Color(0xFF81C995),
)

internal val NightColors: ColorScheme = darkColorScheme(
    primary = Color(0xFF81C995),
    onPrimary = Color(0xFF0A2A16),
    primaryContainer = Color(0xFF1F5133),
    onPrimaryContainer = Color(0xFFC6EFD2),
    secondary = Color(0xFFA5D6A7),
    onSecondary = Color(0xFF10301A),
    secondaryContainer = Color(0xFF2C4A33),
    onSecondaryContainer = Color(0xFFD2EDD6),
    tertiary = Color(0xFF66BB6A),
    onTertiary = Color(0xFF0B2A10),
    tertiaryContainer = Color(0xFF2A5230),
    onTertiaryContainer = Color(0xFFCFF0D2),
    background = Color(0xFF0E1512),
    onBackground = Color(0xFFDDE5DF),
    surface = Color(0xFF17211B),
    onSurface = Color(0xFFDDE5DF),
    surfaceVariant = Color(0xFF2B3630),
    onSurfaceVariant = Color(0xFFBFC9C2),
    outline = Color(0xFF8A938C),
    outlineVariant = Color(0xFF3B4540),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    surfaceContainerLowest = Color(0xFF09100D),
    surfaceContainerLow = Color(0xFF141C17),
    surfaceContainer = Color(0xFF18211C),
    surfaceContainerHigh = Color(0xFF222B26),
    surfaceContainerHighest = Color(0xFF2D3631),
    inverseSurface = Color(0xFFDDE5DF),
    inverseOnSurface = Color(0xFF2B3630),
    inversePrimary = Color(0xFF1B5E3A),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

private val AppTypography = Typography().run {
    copy(
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 34.sp),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 28.sp),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = bodyLarge.copy(letterSpacing = 0.sp),
        bodyMedium = bodyMedium.copy(letterSpacing = 0.sp, lineHeight = 21.sp)
    )
}

/** 编号、统计数字用的等宽字。 */
val MonoStyle = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)

/** 项目等级色：日夜都用同一组中等明度的颜色，配白字。 */
fun ObjectClass.color(): Color = when (this) {
    ObjectClass.SAFE -> Color(0xFF26834A)
    ObjectClass.EUCLID -> Color(0xFFA06B00)
    ObjectClass.KETER -> Color(0xFFBF352E)
    ObjectClass.THAUMIEL -> Color(0xFF51606C)
    ObjectClass.APOLLYON -> Color(0xFF7C1F3E)
    ObjectClass.TICONDEROGA -> Color(0xFF2B6CA8)
    ObjectClass.ARCHON -> Color(0xFF6B52AE)
}

/** 日夜由系统配置决定；应用内的“日间/夜间”通过 UiModeManager 改的也是这份配置。 */
@Composable
fun AppTheme(
    dark: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colors = when {
        dynamicColor && dark -> dynamicDarkColorScheme(context)
        dynamicColor -> dynamicLightColorScheme(context)
        dark -> NightColors
        else -> DayColors
    }
    MaterialTheme(colorScheme = colors, typography = AppTypography, shapes = AppShapes, content = content)
}
