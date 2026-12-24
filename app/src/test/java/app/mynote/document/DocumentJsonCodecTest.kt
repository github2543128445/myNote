package app.mynote.document

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * NoteDocument JSON 编解码往返测试，覆盖中文、emoji、空标题、待办、媒体与表格。
 */
class DocumentJsonCodecTest {

    @Test
    fun roundTripPreservesSemanticStructureAndUnicode() {
        val original = NoteDocument(
            blocks = listOf(
                TextBlock.plain("第一天 · 湖畔 🏔️", ParagraphStyle.H2, id = "b1"),
                TextBlock(
                    id = "b2",
                    style = ParagraphStyle.PARAGRAPH,
                    runs = listOf(
                        TextRun("清晨 "),
                        TextRun("6:30", InlineStyle(fontSizeSp = 20, bold = true, italic = true)),
                        TextRun(" 出发，带\"引号\"与\\反斜杠\n换行"),
                    ),
                ),
                TextBlock.plain("防水徒步鞋", ParagraphStyle.TASK, checked = true, id = "b3"),
                TextBlock.plain("冲锋衣", ParagraphStyle.TASK, checked = false, id = "b4"),
                TextBlock.plain("单级圆点", ParagraphStyle.BULLET, id = "b5"),
                TextBlock.empty(id = "b6"),
                MediaBlock(
                    id = "b7",
                    kind = MediaKind.PHOTO,
                    attachmentId = "att-uuid-1",
                    fileName = "lake.jpg",
                    mimeType = "image/jpeg",
                    width = 1920,
                    height = 1080,
                ),
                TableBlock(
                    id = "b8",
                    rows = listOf(
                        listOf(TableCell.plain("项目"), TableCell.plain("数量")),
                        listOf(TableCell.plain("水"), TableCell.plain("")),
                    ),
                ),
            ),
        )

        val encoded = DocumentJsonCodec.encode(original)
        val decoded = DocumentJsonCodec.decode(encoded)
        assertEquals(original.normalized(), decoded)
    }

    @Test(expected = UnsupportedDocumentVersionException::class)
    fun decodeRejectsHigherVersion() {
        DocumentJsonCodec.decode("""{"version":2,"blocks":[]}""")
    }
}
