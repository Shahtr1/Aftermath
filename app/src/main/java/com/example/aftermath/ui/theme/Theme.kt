package com.example.aftermath.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Ink = Color(0xFF101010)
val Surface = Color(0xFF1A1A1A)
val Muted = Color(0xFFA5A5A5)
val Signal = Color(0xFFFF6767)
val SignalTrack = Color(0xFF763739)
internal val SpendingHeatColors = listOf(
    Color(0xFF282828), Color(0xFFFFE4DC), Color(0xFFEC7376), Color(0xFFA13848)
)
internal val SpendingHeatLabels = listOf("No spending", "Low", "Medium", "High")
val Line = Color(0xFF303030)
internal val AppCredit = Color(0xFFB9D8C0)
internal val AppDebit = Color(0xFFEFB2BA)

internal fun spendingHeatContentColor(level: Int, lightColor: Color): Color =
    if (level in 1..2) Ink else lightColor

private val colors = darkColorScheme(
    primary = Color(0xFFF2F2F2), onPrimary = Ink, background = Ink, surface = Surface,
    onBackground = Color(0xFFF2F2F2), onSurface = Color(0xFFF2F2F2), onSurfaceVariant = Muted,
    surfaceVariant = Color(0xFF252626), outline = Color(0xFF686C69), outlineVariant = Line, error = Signal, onError = Ink,
    errorContainer = Color(0xFF43292A), onErrorContainer = Color(0xFFF6D8D9),
    surfaceContainerLow = Surface, surfaceContainer = Color(0xFF202120), surfaceContainerHigh = Color(0xFF242524),
    surfaceContainerHighest = Color(0xFF2B2D2B), secondary = AppCredit,
    secondaryContainer = Color(0xFF29372F), onSecondaryContainer = Color(0xFFDBEBDF)
)

@Composable
fun AftermathTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = colors,
        shapes = Shapes(
            small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp),
            large = RoundedCornerShape(20.dp), extraLarge = RoundedCornerShape(26.dp)
        ),
        typography = Typography(
            displayLarge = TextStyle(fontSize = 51.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
            headlineMedium = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold),
            titleLarge = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
            titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Medium),
            bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
            bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
            labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, letterSpacing = .35.sp)
        ),
        content = content
    )
}
