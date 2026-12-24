package app.mynote.ui.theme

import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P0 主题与设计规范基础校验。
 */
class ThemeTokensTest {
    @Test
    fun colorPaletteMatchesSpec() {
        assertFalse(LightMyNoteColors.isDark)
        assertTrue(DarkMyNoteColors.isDark)
        assertEquals(LightMyNoteColors.yellow, DarkMyNoteColors.yellow)
        assertEquals(0xFFF3F4F6.toInt(), LightMyNoteColors.surface.toArgb())
        assertEquals(0xFFFFFFFF.toInt(), LightMyNoteColors.paper.toArgb())
        assertEquals(0xFF101112.toInt(), DarkMyNoteColors.surface.toArgb())
        assertEquals(0xFF222325.toInt(), DarkMyNoteColors.paper.toArgb())
        assertEquals(0xFFFFCF36.toInt(), LightMyNoteColors.yellow.toArgb())
        assertEquals(26f, MyNoteDimens.Heading1Size.value)
        assertEquals(22f, MyNoteDimens.Heading2Size.value)
        assertEquals(19f, MyNoteDimens.Heading3Size.value)
        assertEquals(16f, MyNoteDimens.BodyDefaultSize.value)
    }
}
