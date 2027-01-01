package dev.quill.journal.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp

private val Paper = lightColorScheme(
    primary = Color(0xFF165C55),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCBE8DD),
    onPrimaryContainer = Color(0xFF103F39),
    background = Color(0xFFFAF8F1),
    onBackground = Color(0xFF222F2C),
    surface = Color(0xFFFAF8F1),
    onSurface = Color(0xFF222F2C),
    surfaceContainer = Color(0xFFF2EFE6),
    surfaceContainerHigh = Color(0xFFF4F2E9),
    onSurfaceVariant = Color(0xFF546460),
    outlineVariant = Color(0xFFDADCD2),
)

private val Charcoal = darkColorScheme(
    primary = Color(0xFF99DAC9),
    onPrimary = Color(0xFF053B35),
    primaryContainer = Color(0xFF284D47),
    onPrimaryContainer = Color(0xFFC6F1E6),
    background = Color(0xFF171E1D),
    onBackground = Color(0xFFF6F1E5),
    surface = Color(0xFF171E1D),
    onSurface = Color(0xFFF6F1E5),
    surfaceContainer = Color(0xFF1D2725),
    surfaceContainerHigh = Color(0xFF24312E),
    onSurfaceVariant = Color(0xFFB6C8C1),
    outlineVariant = Color(0xFF354742),
)

private val type = Typography().run {
    copy(
        headlineLarge = headlineLarge.copy(fontFamily = FontFamily.Serif),
        headlineMedium = headlineMedium.copy(fontFamily = FontFamily.Serif),
        titleLarge = titleLarge.copy(fontFamily = FontFamily.Serif),
        bodyLarge = bodyLarge.copy(fontSize = 18.sp, lineHeight = 27.sp),
    )
}

@Composable
fun QuillTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Charcoal else Paper, typography = type, content = content)
}
