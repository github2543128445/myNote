package app.mynote.transfer

import app.mynote.document.MediaKind
import app.mynote.document.NoteDocument
import app.mynote.document.ParagraphStyle
import app.mynote.document.TextBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * 迁移包路径清洗、扩展名映射与冲突摘要一致性测试。
 */
class MyNotePackageManagerTest {

    @Test
    fun sanitizePathSegmentRemovesIllegalCharsAndHandlesEmpty() {
        assertEquals("无标题笔记", MyNotePackageManager.sanitizePathSegment("   "))
        assertEquals("工作_项目_A", MyNotePackageManager.sanitizePathSegment("工作/项目:A"))
        assertEquals("多洛米蒂徒步", MyNotePackageManager.sanitizePathSegment("多洛米蒂徒步"))
    }

    @Test
    fun extensionResolutionCoversPhotoVideoAudio() {
        assertEquals(".png", MyNotePackageManager.extensionFromNameOrMime("pic.PNG", "image/png", MediaKind.PHOTO))
        assertEquals(".jpg", MyNotePackageManager.extensionFromNameOrMime("photo", "image/jpeg", MediaKind.PHOTO))
        assertEquals(".mp4", MyNotePackageManager.extensionFromNameOrMime("clip", "video/mp4", MediaKind.VIDEO))
        assertEquals(".m4a", MyNotePackageManager.extensionFromNameOrMime("voice", "audio/mp4", MediaKind.AUDIO))
    }

    @Test
    fun noteDigestChangesWhenSemanticContentChanges() {
        val doc1 = NoteDocument(blocks = listOf(TextBlock.plain("正文一", ParagraphStyle.PARAGRAPH, id = "b1")))
        val doc2 = NoteDocument(blocks = listOf(TextBlock.plain("正文二", ParagraphStyle.PARAGRAPH, id = "b1")))
        val n1 = PackageNotePayload("n1", null, "", 1, doc1, false, 100L, 100L)
        val n1DifferentTime = PackageNotePayload("n1", null, "", 1, doc1, false, 100L, 999L)
        val n2 = PackageNotePayload("n1", null, "", 1, doc2, false, 100L, 100L)
        assertEquals(
            MyNotePackageManager.computeNoteDigest(n1, emptyMap()),
            MyNotePackageManager.computeNoteDigest(n1DifferentTime, emptyMap()),
        )
        assertNotEquals(
            MyNotePackageManager.computeNoteDigest(n1, emptyMap()),
            MyNotePackageManager.computeNoteDigest(n2, emptyMap()),
        )
    }
}
