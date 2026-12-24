package app.mynote.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * myNote 已确认方案 C 配色表（浅色 / 深色）。
 * 数值与 design.md 第 2 节和 myNote.html 保持一致。
 */
@Immutable
data class MyNoteColors(
    val isDark: Boolean,
    val surface: Color,
    val paper: Color,
    val ink: Color,
    val gray: Color,
    val soft: Color,
    val field: Color,
    val line: Color,
    val active: Color,
    val yellow: Color,
    val gold: Color,
    val orange: Color,
    val tint: Color,
    val danger: Color,
    val onYellow: Color,
    val onDanger: Color,
    val scrim: Color,
    val softScrim: Color,
)

val LightMyNoteColors = MyNoteColors(
    isDark = false,
    surface = Color(0xFFF3F4F6),
    paper = Color(0xFFFFFFFF),
    ink = Color(0xFF1A1B1D),
    gray = Color(0xFF71757C),
    soft = Color(0xFF51555D),
    field = Color(0xFFF1F2F4),
    line = Color(0xFFE7E8EB),
    active = Color(0xFFE8E9EB),
    yellow = Color(0xFFFFCF36),
    gold = Color(0xFF956200),
    orange = Color(0xFFEDA900),
    tint = Color(0xFFFFF4CF),
    danger = Color(0xFFCD3838),
    onYellow = Color(0xFF2B2000),
    onDanger = Color(0xFFFFFFFF),
    scrim = Color(0x2E080B12),
    softScrim = Color(0x0A080B12),
)

val DarkMyNoteColors = MyNoteColors(
    isDark = true,
    surface = Color(0xFF101112),
    paper = Color(0xFF222325),
    ink = Color(0xFFF7F7F7),
    gray = Color(0xFFAAAEB6),
    soft = Color(0xFFD0D2D6),
    field = Color(0xFF323336),
    line = Color(0xFF3C3D40),
    active = Color(0xFF494B50),
    yellow = Color(0xFFFFCF36),
    gold = Color(0xFFFFD35A),
    orange = Color(0xFFEDA900),
    tint = Color(0xFF473813),
    danger = Color(0xFFFF8484),
    onYellow = Color(0xFF2B2000),
    onDanger = Color(0xFF222325),
    scrim = Color(0x66000000),
    softScrim = Color(0x22000000),
)

val LocalMyNoteColors = staticCompositionLocalOf { LightMyNoteColors }
