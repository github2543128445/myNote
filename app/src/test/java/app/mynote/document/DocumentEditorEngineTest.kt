package app.mynote.document

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 文档模型、选区格式归纳（design.md 第 4.2 节）与撤销重做核心单元测试。
 */
class DocumentEditorEngineTest {

    @Test
    fun titleFocusedDisablesEverything() {
        val doc = NoteDocument(blocks = listOf(TextBlock.plain("正文")))
        val state = DocumentEditorEngine.analyzeToolbarState(
            document = doc,
            selection = DocSelection.collapsed(0, 0),
            titleFocused = true,
        )
        assertTrue(state.titleFocused)
        assertFalse(state.headingEnabled)
        assertFalse(state.bodyFormatEnabled)
    }

    @Test
    fun singleHeadingDisablesFiveBodyControlsAndShowsPresetSize() {
        val doc = NoteDocument(blocks = listOf(TextBlock.plain("一级", ParagraphStyle.H1)))
        val state = DocumentEditorEngine.analyzeToolbarState(
            document = doc,
            selection = DocSelection.collapsed(0, 1),
            titleFocused = false,
        )
        assertTrue(state.onlyHeadings)
        assertTrue(state.headingEnabled)
        assertFalse(state.bodyFormatEnabled)
        assertEquals("H1", state.headingLabel)
        assertEquals(26, state.fontSizeSp)
        assertFalse(state.bold)
    }

    @Test
    fun multipleDifferentLevelHeadingsKeepHAndDisableFiveBodyControls() {
        val doc = NoteDocument(
            blocks = listOf(
                TextBlock.plain("一级标题", ParagraphStyle.H1),
                TextBlock.plain("二级标题", ParagraphStyle.H2),
            ),
        )
        val sel = DocSelection(DocPosition(0, 0), DocPosition(1, 2))
        val state = DocumentEditorEngine.analyzeToolbarState(doc, sel, titleFocused = false)
        assertTrue(state.onlyHeadings)
        assertFalse(state.bodyFormatEnabled)
        assertEquals("H", state.headingLabel)
        assertEquals(0, state.headingLevel)
        assertEquals(16, state.fontSizeSp)
    }

    @Test
    fun mixedSelectionSpecExampleFromDesignMd() {
        // 混选示例：一个 H2 和两段全部加粗的正文。两段字号不同且只有一段斜体。
        val h2 = TextBlock.plain("标题二", ParagraphStyle.H2)
        val body1 = TextBlock(
            style = ParagraphStyle.PARAGRAPH,
            runs = listOf(TextRun("第一段", InlineStyle(fontSizeSp = 18, bold = true, italic = true))),
        )
        val body2 = TextBlock(
            style = ParagraphStyle.PARAGRAPH,
            runs = listOf(TextRun("第二段", InlineStyle(fontSizeSp = 22, bold = true, italic = false))),
        )
        val doc = NoteDocument(blocks = listOf(h2, body1, body2))
        val sel = DocSelection(DocPosition(0, 0), DocPosition(2, 3))

        val state = DocumentEditorEngine.analyzeToolbarState(doc, sel, titleFocused = false)
        assertEquals("H", state.headingLabel)
        assertEquals(16, state.fontSizeSp)
        assertTrue(state.bold)
        assertFalse(state.italic)
        assertTrue(state.bodyFormatEnabled)
        assertTrue(state.mixedHeadingAndBody)

        // 把字号拖至 20 sp 后，仅正文选中部分变化，H2 仍为预设 22 sp 且无自定义 run 样式。
        val updated = DocumentEditorEngine.applyInlineStyle(doc, sel) { it.copy(fontSizeSp = 20) }
        val updatedH2 = updated.blocks[0] as TextBlock
        val updatedBody1 = updated.blocks[1] as TextBlock
        val updatedBody2 = updated.blocks[2] as TextBlock
        assertEquals(ParagraphStyle.H2, updatedH2.style)
        assertEquals(InlineStyle.Default, updatedH2.runs.single().style)
        assertEquals(20, updatedBody1.runs.single().style.fontSizeSp)
        assertEquals(20, updatedBody2.runs.single().style.fontSizeSp)

        // 主动选择 H3，覆盖的文字段落统一改为 H3 并清除自定义属性。
        val asH3 = DocumentEditorEngine.applyHeading(updated, sel, 3)
        asH3.blocks.forEach { block ->
            val tb = block as TextBlock
            assertEquals(ParagraphStyle.H3, tb.style)
            assertEquals(InlineStyle.Default, tb.runs.single().style)
        }
    }

    @Test
    fun mixedSelectionListTogglePreservesHeadings() {
        val doc = NoteDocument(
            blocks = listOf(
                TextBlock.plain("小节", ParagraphStyle.H2),
                TextBlock.plain("条目一"),
                TextBlock.plain("条目二"),
            ),
        )
        val sel = DocSelection(DocPosition(0, 0), DocPosition(2, 3))
        val withTasks = DocumentEditorEngine.toggleList(doc, sel, ParagraphStyle.TASK)
        assertEquals(ParagraphStyle.H2, (withTasks.blocks[0] as TextBlock).style)
        assertEquals(ParagraphStyle.TASK, (withTasks.blocks[1] as TextBlock).style)
        assertEquals(ParagraphStyle.TASK, (withTasks.blocks[2] as TextBlock).style)

        // 再次点击待办，批量取消
        val cleared = DocumentEditorEngine.toggleList(withTasks, sel, ParagraphStyle.TASK)
        assertEquals(ParagraphStyle.H2, (cleared.blocks[0] as TextBlock).style)
        assertEquals(ParagraphStyle.PARAGRAPH, (cleared.blocks[1] as TextBlock).style)
        assertEquals(ParagraphStyle.PARAGRAPH, (cleared.blocks[2] as TextBlock).style)
    }

    @Test
    fun deriveDisplayInfoHandlesEmptyTitleAndMediaOnly() {
        val doc = NoteDocument(
            blocks = listOf(
                TextBlock.plain("第一行用作标题"),
                TextBlock.plain("第二行作为摘要"),
            ),
        )
        val info = doc.deriveDisplayInfo("")
        assertEquals("第一行用作标题", info.displayTitle)
        assertEquals("第二行作为摘要", info.summary)

        val mediaOnly = NoteDocument(
            blocks = listOf(MediaBlock(kind = MediaKind.PHOTO, attachmentId = "att-1")),
        )
        val mediaInfo = mediaOnly.deriveDisplayInfo("")
        assertEquals("无标题笔记", mediaInfo.displayTitle)
        assertEquals("图片", mediaInfo.summary)
    }

    @Test
    fun undoRedoCoalescesFontSizeSliderDrag() {
        val stack = UndoRedoStack(16)
        stack.push(17, coalesceKey = "font_size_drag")
        stack.push(18, coalesceKey = "font_size_drag")
        stack.push(24, coalesceKey = "font_size_drag")
        stack.breakCoalesce()
        assertEquals(24, stack.value)
        assertEquals(16, stack.undo())
        assertFalse(stack.canUndo)
        assertEquals(24, stack.redo())
    }

    @Test
    fun tableOperationsAndDeleteLastRowRemovesTable() {
        val table = TableBlock.create(rows = 1, cols = 2, id = "t1")
        var doc = NoteDocument(blocks = listOf(TextBlock.plain("前"), table, TextBlock.plain("后")))
        doc = DocumentEditorEngine.addTableRowAfter(doc, "t1", 0)
        assertEquals(2, (doc.blocks[1] as TableBlock).rowCount)
        doc = DocumentEditorEngine.addTableColumnAfter(doc, "t1", 1)
        assertEquals(3, (doc.blocks[1] as TableBlock).colCount)
        doc = DocumentEditorEngine.deleteTableRow(doc, "t1", 0)
        assertEquals(1, (doc.blocks[1] as TableBlock).rowCount)
        doc = DocumentEditorEngine.deleteTableRow(doc, "t1", 0)
        assertTrue(doc.blocks.none { it is TableBlock })
    }

    @Test
    fun findPrecedingRemovableBlockIdAndDeleteFocusTarget() {
        val t1 = TextBlock.plain("前文", id = "t1")
        val img = MediaBlock(id = "m1", kind = MediaKind.PHOTO, attachmentId = "att-1")
        val t2 = TextBlock.empty(id = "t2")
        val table = TableBlock.create(rows = 2, cols = 2, id = "tb1")
        val t3 = TextBlock.plain("后文", id = "t3")

        val doc = NoteDocument(blocks = listOf(t1, img, t2, table, t3))
        assertEquals(null, DocumentEditorEngine.findPrecedingRemovableBlockId(doc, "t1"))
        assertEquals("m1", DocumentEditorEngine.findPrecedingRemovableBlockId(doc, "t2"))
        assertEquals("tb1", DocumentEditorEngine.findPrecedingRemovableBlockId(doc, "t3"))

        // 删除中间图片：光标落回前一个文字块末尾
        val afterImgFocus = DocumentEditorEngine.findBlockDeleteFocusTarget(doc, "m1")
        assertEquals(BlockDeleteFocusTarget(blockId = "t1", atEnd = true), afterImgFocus)

        // 删除表格：光标落回 t2 末尾
        val afterTableFocus = DocumentEditorEngine.findBlockDeleteFocusTarget(doc, "tb1")
        assertEquals(BlockDeleteFocusTarget(blockId = "t2", atEnd = true), afterTableFocus)

        // 删除文档开头的媒体块：无前置文字块时落回后一个文字块开头
        val leadingMediaDoc = NoteDocument(blocks = listOf(img, t3))
        assertEquals("m1", DocumentEditorEngine.findPrecedingRemovableBlockId(leadingMediaDoc, "t3"))
        assertEquals(
            BlockDeleteFocusTarget(blockId = "t3", atEnd = false),
            DocumentEditorEngine.findBlockDeleteFocusTarget(leadingMediaDoc, "m1"),
        )

        // 连续媒体块：紧邻前一个仍是媒体块，删除后光标落回更前面的文字块末尾
        val vid = MediaBlock(id = "v1", kind = MediaKind.VIDEO, attachmentId = "att-2")
        val chainedDoc = NoteDocument(blocks = listOf(t1, img, vid, t3))
        assertEquals("v1", DocumentEditorEngine.findPrecedingRemovableBlockId(chainedDoc, "t3"))
        assertEquals(
            BlockDeleteFocusTarget(blockId = "t1", atEnd = true),
            DocumentEditorEngine.findBlockDeleteFocusTarget(chainedDoc, "v1"),
        )
    }

    @Test(expected = UnsupportedDocumentVersionException::class)
    fun unknownDocumentVersionThrowsExplicitly() {
        NoteDocument(version = 99)
    }
}
