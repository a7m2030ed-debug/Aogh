package app.rafeeq.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import app.rafeeq.R
import app.rafeeq.core.DayTimes
import java.time.ZonedDateTime

val Plex = FontFamily(
    Font(R.font.plex_regular, FontWeight.Normal),
    Font(R.font.plex_medium, FontWeight.Medium),
    Font(R.font.plex_bold, FontWeight.Bold),
)
val Amiri = FontFamily(Font(R.font.amiri_regular))

private val Light = lightColorScheme(
    primary = Color(0xFF24577F), onPrimary = Color.White,
    primaryContainer = Color(0xFFD9E7F2), onPrimaryContainer = Color(0xFF12344F),
    secondary = Color(0xFF9A6412), secondaryContainer = Color(0xFFFBECCB), onSecondaryContainer = Color(0xFF4A2E00),
    background = Color(0xFFF2F5F8), onBackground = Color(0xFF16202E),
    surface = Color(0xFFF2F5F8), onSurface = Color(0xFF16202E),
    surfaceVariant = Color(0xFFE4EAF0), onSurfaceVariant = Color(0xFF53606F),
    surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerLow = Color.White,
    surfaceContainerHighest = Color(0xFFE4EAF0), surfaceContainerLowest = Color.White,
    outline = Color(0xFFB8C3CE), outlineVariant = Color(0xFFDCE3EA),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF93C0E4), onPrimary = Color(0xFF0B2A42),
    primaryContainer = Color(0xFF1E3D57), onPrimaryContainer = Color(0xFFD3E6F6),
    secondary = Color(0xFFF0C36A), secondaryContainer = Color(0xFF493610), onSecondaryContainer = Color(0xFFFCE7BB),
    background = Color(0xFF0C131F), onBackground = Color(0xFFE6ECF3),
    surface = Color(0xFF0C131F), onSurface = Color(0xFFE6ECF3),
    surfaceVariant = Color(0xFF202B3B), onSurfaceVariant = Color(0xFFA3B0BF),
    surfaceContainer = Color(0xFF151E2C), surfaceContainerHigh = Color(0xFF1B2636), surfaceContainerLow = Color(0xFF151E2C),
    surfaceContainerHighest = Color(0xFF263345), surfaceContainerLowest = Color(0xFF0C131F),
    outline = Color(0xFF4A5A6D), outlineVariant = Color(0xFF263345),
)

private fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = Plex, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight)

private val Type = Typography(
    displaySmall = style(34, 46, FontWeight.Bold),
    headlineMedium = style(26, 38, FontWeight.Bold),
    headlineSmall = style(22, 34, FontWeight.Bold),
    titleLarge = style(19, 30, FontWeight.Bold),
    titleMedium = style(16, 26, FontWeight.Medium),
    titleSmall = style(14, 22, FontWeight.Medium),
    bodyLarge = style(16, 27),
    bodyMedium = style(14, 24),
    bodySmall = style(13, 21),
    labelLarge = style(15, 24, FontWeight.Medium),
    labelMedium = style(13, 20, FontWeight.Medium),
    labelSmall = style(12, 18, FontWeight.Medium),
)

@Composable
fun RafeeqTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Type) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, content = content)
    }
}

/** لون السماء في هذه اللحظة. كل الدرجات داكنة بما يكفي لقراءة الأبيض فوقها. */
enum class Sky(val colors: List<Color>) {
    NIGHT(listOf(Color(0xFF0B1228), Color(0xFF253A66))),
    DAWN(listOf(Color(0xFF1D2B57), Color(0xFFA15C6B))),
    MORNING(listOf(Color(0xFF1F5E8C), Color(0xFF3F86A8))),
    NOON(listOf(Color(0xFF17679A), Color(0xFF2E7FA6))),
    AFTERNOON(listOf(Color(0xFF2F6088), Color(0xFF6B7389), Color(0xFFA9683C))),
    SUNSET(listOf(Color(0xFF35245A), Color(0xFF7F3A62), Color(0xFFBA5A3C)));

    companion object {
        fun at(now: ZonedDateTime, t: DayTimes): Sky = when {
            now < t.fajr -> NIGHT
            now < t.sunrise.plusMinutes(15) -> DAWN
            now < t.dhuhr.minusMinutes(30) -> MORNING
            now < t.asr -> NOON
            now < t.maghrib.minusMinutes(30) -> AFTERNOON
            now < t.isha.minusMinutes(20) -> SUNSET
            else -> NIGHT
        }
    }
}
