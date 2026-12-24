package app.mynote.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/**
 * myNote 设计规范常量（圆角、间距、字号）。
 */
object MyNoteDimens {
    val ScreenHorizontalPadding = 16.dp
    val CardSpacing = 11.dp
    val CardRadius = 21.dp
    val FabSize = 62.dp
    val ToolbarHeight = 55.dp
    val ToolbarHorizontalMargin = 12.dp
    val CollapsedBallSize = 54.dp

    val HomeTitleSize = 30.sp
    val NoteTitleSize = 27.sp
    val CardTitleSize = 17.sp
    val FolderTitleSize = 16.sp
    val BodyDefaultSize = 16.sp
    val SummarySize = 14.sp
    val TimestampSize = 12.sp

    val Heading1Size = 26.sp
    val Heading2Size = 22.sp
    val Heading3Size = 19.sp
}

/**
 * 主题模式选项：跟随系统、浅色、深色。
 */
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

@Composable
fun MyNoteTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val myNoteColors = if (darkTheme) DarkMyNoteColors else LightMyNoteColors
    val materialColors = if (darkTheme) {
        darkColorScheme(
            primary = myNoteColors.yellow,
            onPrimary = myNoteColors.onYellow,
            background = myNoteColors.surface,
            onBackground = myNoteColors.ink,
            surface = myNoteColors.paper,
            onSurface = myNoteColors.ink,
            surfaceVariant = myNoteColors.field,
            onSurfaceVariant = myNoteColors.gray,
            error = myNoteColors.danger,
            onError = myNoteColors.onDanger,
            outline = myNoteColors.line,
        )
    } else {
        lightColorScheme(
            primary = myNoteColors.yellow,
            onPrimary = myNoteColors.onYellow,
            background = myNoteColors.surface,
            onBackground = myNoteColors.ink,
            surface = myNoteColors.paper,
            onSurface = myNoteColors.ink,
            surfaceVariant = myNoteColors.field,
            onSurfaceVariant = myNoteColors.gray,
            error = myNoteColors.danger,
            onError = myNoteColors.onDanger,
            outline = myNoteColors.line,
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    CompositionLocalProvider(LocalMyNoteColors provides myNoteColors) {
        MaterialTheme(
            colorScheme = materialColors,
            content = content,
        )
    }
}

object MyNoteThemeTokens {
    val colors: MyNoteColors
        @Composable
        @ReadOnlyComposable
        get() = LocalMyNoteColors.current
}
