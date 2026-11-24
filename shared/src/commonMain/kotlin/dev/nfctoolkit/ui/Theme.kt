package dev.nfctoolkit.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Light = lightColorScheme(
    primary = Color(0xFF15803D),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3F5DE),
    onPrimaryContainer = Color(0xFF06331A),
    secondary = Color(0xFF4A6355),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCE8DF),
    onSecondaryContainer = Color(0xFF14261B),
    tertiary = Color(0xFF9A5B00),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE3BF),
    onTertiaryContainer = Color(0xFF331D00),
    error = Color(0xFFBA1A1A),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF6F8F5),
    onBackground = Color(0xFF161D18),
    surface = Color(0xFFF6F8F5),
    onSurface = Color(0xFF161D18),
    surfaceVariant = Color(0xFFDDE5DD),
    onSurfaceVariant = Color(0xFF414942),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF0F3EF),
    surfaceContainer = Color(0xFFEAEEE9),
    surfaceContainerHigh = Color(0xFFE4E9E3),
    surfaceContainerHighest = Color(0xFFDEE4DD),
    outline = Color(0xFF717971),
    outlineVariant = Color(0xFFC1C9C0),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF5EE08F),
    onPrimary = Color(0xFF00391B),
    primaryContainer = Color(0xFF0E5A2C),
    onPrimaryContainer = Color(0xFFC9F5D6),
    secondary = Color(0xFFB2CCBA),
    onSecondary = Color(0xFF1E352A),
    secondaryContainer = Color(0xFF344B3F),
    onSecondaryContainer = Color(0xFFCEE9D5),
    tertiary = Color(0xFFFFB95C),
    onTertiary = Color(0xFF482900),
    tertiaryContainer = Color(0xFF673D00),
    onTertiaryContainer = Color(0xFFFFDDB5),
    error = Color(0xFFFFB4AB),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0D120F),
    onBackground = Color(0xFFDDE4DD),
    surface = Color(0xFF0D120F),
    onSurface = Color(0xFFDDE4DD),
    surfaceVariant = Color(0xFF414942),
    onSurfaceVariant = Color(0xFFC1C9C0),
    surfaceContainerLowest = Color(0xFF080C09),
    surfaceContainerLow = Color(0xFF151B17),
    surfaceContainer = Color(0xFF19201B),
    surfaceContainerHigh = Color(0xFF232A25),
    surfaceContainerHighest = Color(0xFF2E352F),
    outline = Color(0xFF8B938A),
    outlineVariant = Color(0xFF414942),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(30.dp),
)

val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, letterSpacing = 0.2.sp)

@Composable
fun NfcTheme(content: @Composable () -> Unit) {
    val base = Typography()
    val typography = base.copy(
        headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        typography = typography,
        shapes = AppShapes,
        content = content,
    )
}
