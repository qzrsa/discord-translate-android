package io.github.qzrsa.dctranslate.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val Blurple = Color(0xFF5865F2)
private val BlurpleDark = Color(0xFF4752C4)
private val BlurpleLight = Color(0xFF8B93FF)

private val LightColors = lightColorScheme(
    primary = Blurple,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE5E7FF),
    onPrimaryContainer = Color(0xFF1B1F52),
    secondary = Color(0xFF5C6270),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE7E9F0),
    onSecondaryContainer = Color(0xFF191C22),
    background = Color(0xFFF5F6FA),
    onBackground = Color(0xFF15171C),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF15171C),
    surfaceVariant = Color(0xFFEDEFF6),
    onSurfaceVariant = Color(0xFF5B6070),
    outline = Color(0xFFD5D9E4),
    outlineVariant = Color(0xFFE6E9F1),
    error = Color(0xFFD93B3B),
    onError = Color.White,
    errorContainer = Color(0xFFFFE7E7),
    onErrorContainer = Color(0xFF5C1010),
)

private val DarkColors = darkColorScheme(
    primary = BlurpleLight,
    onPrimary = Color(0xFF10122B),
    primaryContainer = Color(0xFF2B3270),
    onPrimaryContainer = Color(0xFFE2E4FF),
    secondary = Color(0xFFB9BECD),
    onSecondary = Color(0xFF1B1E26),
    secondaryContainer = Color(0xFF2A2E3A),
    onSecondaryContainer = Color(0xFFE3E6EF),
    background = Color(0xFF0E0F13),
    onBackground = Color(0xFFE9EBF2),
    surface = Color(0xFF16181F),
    onSurface = Color(0xFFE9EBF2),
    surfaceVariant = Color(0xFF20232E),
    onSurfaceVariant = Color(0xFFA8AEC0),
    outline = Color(0xFF343949),
    outlineVariant = Color(0xFF262A36),
    error = Color(0xFFFF7A7A),
    onError = Color(0xFF3A0808),
    errorContainer = Color(0xFF43191B),
    onErrorContainer = Color(0xFFFFD9D9),
)

private val AppTypography = Typography().let { base ->
    base.copy(
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp, letterSpacing = 0.1.sp),
        labelSmall = base.labelSmall.copy(fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp),
    )
}

@Composable
fun DCTranslateTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = AppTypography,
        content = content,
    )
}

/** 主题外的固定色，供胶囊/状态点等使用。 */
object BrandColors {
    val Blurple = Color(0xFF5865F2)
    val Green = Color(0xFF2FA96B)
    val Amber = Color(0xFFE0A33E)
    val Red = Color(0xFFD93B3B)
    val Blue = Color(0xFF4C8DF6)
}
