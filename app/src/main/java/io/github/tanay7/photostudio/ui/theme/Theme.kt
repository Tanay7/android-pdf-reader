package io.github.tanay7.photostudio.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** System, light or dark, as chosen in Settings. */
enum class ThemeMode(val label: String) { System("System default"), Light("Light"), Dark("Dark") }

val LocalDarkTheme = staticCompositionLocalOf { false }

private val Fallback = lightColorScheme(primary = Color(0xFF3E5BD8), secondary = Color(0xFF5B6386), tertiary = Color(0xFFB4436C))
private val FallbackDark = darkColorScheme(primary = Color(0xFFB7C4FF), secondary = Color(0xFFC3C5DD), tertiary = Color(0xFFFFB1C8))

private val AppTypography = Typography().let { t ->
    t.copy(
        // One UI's big, light screen titles.
        displaySmall = t.displaySmall.copy(fontWeight = FontWeight.Normal),
        headlineLarge = t.headlineLarge.copy(fontWeight = FontWeight.Normal, fontSize = 34.sp, lineHeight = 40.sp),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        labelSmall = t.labelSmall.copy(fontSize = 11.sp, letterSpacing = 0.2.sp),
    )
}

/** The gallery's theme: the wallpaper's colors (Material You), light or dark. */
@Composable
fun PhotoStudioTheme(mode: ThemeMode = ThemeMode.System, content: @Composable () -> Unit) {
    val dark = when (mode) { ThemeMode.System -> isSystemInDarkTheme(); ThemeMode.Light -> false; ThemeMode.Dark -> true }
    val context = LocalContext.current
    val scheme: ColorScheme = try {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } catch (_: Exception) {
        if (dark) FallbackDark else Fallback
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalDarkTheme provides dark) {
        MaterialTheme(colorScheme = scheme, typography = AppTypography, content = content)
    }
}

/** The editor is always dark, like Samsung's and Photoshop's: nothing competes with the photo. */
@Composable
fun EditorTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val base = try { dynamicDarkColorScheme(context) } catch (_: Exception) { FallbackDark }
    val scheme = base.copy(
        background = Color(0xFF000000), surface = Color(0xFF111214), surfaceContainer = Color(0xFF17181B),
        surfaceContainerHigh = Color(0xFF1F2024), surfaceContainerHighest = Color(0xFF292A2F),
        surfaceContainerLow = Color(0xFF131416), surfaceContainerLowest = Color(0xFF0B0B0C),
        onSurface = Color(0xFFECEDF2), onSurfaceVariant = Color(0xFFB8BAC4), outlineVariant = Color(0xFF3A3C44),
    )
    androidx.compose.runtime.CompositionLocalProvider(LocalDarkTheme provides true) {
        MaterialTheme(colorScheme = scheme, typography = AppTypography, content = content)
    }
}

val SmallLabel = TextStyle(fontSize = 11.sp, lineHeight = 13.sp)
