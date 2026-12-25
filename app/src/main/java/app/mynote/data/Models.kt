package app.mynote.data

import app.mynote.document.MediaKind
import app.mynote.document.NoteDocument
import app.mynote.document.NoteDisplayInfo

/**
 * 目录实体。parentId 为 null 表示根目录「全部笔记」。
 */
data class FolderEntity(
    val id: String,
    val parentId: String?,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
)

/**
 * 笔记实体。title 允许为空（不回填正文首行），displayTitle 与 summary 为加密库内派生检索投影。
 */
data class NoteEntity(
    val id: String,
    val folderId: String?,
    val title: String,
    val documentVersion: Int,
    val document: NoteDocument,
    val displayTitle: String,
    val summary: String,
    val plainText: String,
    val revision: Long,
    val pinned: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
) {
    fun displayInfo(): NoteDisplayInfo = document.deriveDisplayInfo(title)
}

/**
 * 附件元数据实体。原件通过 Tink 流式加密保存于私有目录 attachments/<storageName>。
 */
data class AttachmentEntity(
    val id: String,
    val kind: MediaKind,
    val originalName: String,
    val mimeType: String,
    val byteSize: Long,
    val sha256: String,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val storageName: String,
    val createdAt: Long,
)

/**
 * 导入记录实体，用于识别已保留的冲突副本，避免重复导入同一包再次生成副本。
 */
data class ImportRecordEntity(
    val sourceId: String,
    val sourceDigest: String,
    val targetId: String,
    val targetDigest: String,
    val importedAt: Long,
)

/**
 * 排序字段：修改时间 / 创建时间。
 */
enum class SortField {
    MODIFIED,
    CREATED,
}

/**
 * 文件夹卡片展示模型，包含整棵子树的有效笔记计数与直属子文件夹计数。
 */
data class FolderItemUi(
    val folder: FolderEntity,
    val totalNoteCount: Int,
    val childFolderCount: Int = 0,
    val pathText: String = "",
)

/**
 * 笔记卡片展示模型。
 */
data class NoteItemUi(
    val note: NoteEntity,
    val displayInfo: NoteDisplayInfo,
    val pathText: String = "",
)
