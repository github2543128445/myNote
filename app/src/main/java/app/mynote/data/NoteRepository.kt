package app.mynote.data

import android.content.ContentValues
import app.mynote.document.DocumentJsonCodec
import app.mynote.document.MediaKind
import app.mynote.document.NoteDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File
import java.util.UUID

/**
 * 文件夹重名、循环移动等业务规则冲突异常。
 */
class RepositoryConstraintException(message: String) : RuntimeException(message)

/**
 * 加密笔记仓储：统一管理目录树、笔记、搜索投影、最近删除、附件引用计数与崩溃恢复日志。
 */
class NoteRepository(
    private val database: MyNoteDatabase,
    private val attachmentsDir: File,
    private val stagingDir: File,
) {
    private val writeMutex = Mutex()
    private val _changeVersion = MutableStateFlow(0L)
    val changeVersion: StateFlow<Long> = _changeVersion.asStateFlow()

    // 正在编辑撤销栈或正在导出的快照持有的附件 ID，防止被提前 GC 清理。
    private val pinnedAttachmentIds = mutableSetOf<String>()

    private fun notifyChanged() {
        _changeVersion.value = _changeVersion.value + 1
    }

    fun holdAttachmentRefs(ids: Collection<String>) {
        synchronized(pinnedAttachmentIds) {
            pinnedAttachmentIds.addAll(ids)
        }
    }

    fun releaseAttachmentRefs(ids: Collection<String>) {
        synchronized(pinnedAttachmentIds) {
            pinnedAttachmentIds.removeAll(ids.toSet())
        }
    }

    /**
     * 启动时恢复：清理未被引用的暂存/残留附件，并清理超过 30 天的最近删除条目。
     */
    suspend fun performMaintenance() = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            val db = database.writableDatabase
            purgeExpiredTrashLocked(db, System.currentTimeMillis())
            reconcileFilesLocked(db)
            notifyChanged()
        }
    }

    // ==================== 目录查询 ====================

    suspend fun getAllFolders(includeDeleted: Boolean = false): List<FolderEntity> =
        withContext(Dispatchers.IO) {
            val db = database.readableDatabase
            val where = if (includeDeleted) null else "deleted_at IS NULL"
            val result = mutableListOf<FolderEntity>()
            db.query("folders", null, where, null, null, null, "name COLLATE NOCASE ASC").use { c ->
                while (c.moveToNext()) {
                    result.add(c.toFolder())
                }
            }
            result
        }

    suspend fun getAllNotes(includeDeleted: Boolean = false): List<NoteEntity> =
        withContext(Dispatchers.IO) {
            val db = database.readableDatabase
            val where = if (includeDeleted) null else "deleted_at IS NULL"
            val result = mutableListOf<NoteEntity>()
            db.query("notes", null, where, null, null, null, "pinned DESC, updated_at DESC").use { c ->
                while (c.moveToNext()) {
                    result.add(c.toNote())
                }
            }
            result
        }

    suspend fun getFolder(id: String): FolderEntity? = withContext(Dispatchers.IO) {
        database.readableDatabase.query("folders", null, "id = ?", arrayOf(id), null, null, null)
            .use { c -> if (c.moveToFirst()) c.toFolder() else null }
    }

    suspend fun getNote(id: String): NoteEntity? = withContext(Dispatchers.IO) {
        database.readableDatabase.query("notes", null, "id = ?", arrayOf(id), null, null, null)
            .use { c -> if (c.moveToFirst()) c.toNote() else null }
    }

    suspend fun getAttachment(id: String): AttachmentEntity? = withContext(Dispatchers.IO) {
        database.readableDatabase.query("attachments", null, "id = ?", arrayOf(id), null, null, null)
            .use { c -> if (c.moveToFirst()) c.toAttachment() else null }
    }

    suspend fun getAttachments(ids: Collection<String>): List<AttachmentEntity> =
        withContext(Dispatchers.IO) {
            if (ids.isEmpty()) return@withContext emptyList()
            val unique = ids.distinct()
            val db = database.readableDatabase
            val result = mutableListOf<AttachmentEntity>()
            for (chunk in unique.chunked(200)) {
                val placeholders = chunk.joinToString(",") { "?" }
                db.query(
                    "attachments",
                    null,
                    "id IN ($placeholders)",
                    chunk.toTypedArray(),
                    null,
                    null,
                    null,
                ).use { c ->
                    while (c.moveToNext()) result.add(c.toAttachment())
                }
            }
            result
        }

    suspend fun getAllAttachments(): List<AttachmentEntity> = withContext(Dispatchers.IO) {
        val result = mutableListOf<AttachmentEntity>()
        database.readableDatabase.query("attachments", null, null, null, null, null, null).use { c ->
            while (c.moveToNext()) result.add(c.toAttachment())
        }
        result
    }

    suspend fun getImportRecords(): List<ImportRecordEntity> = withContext(Dispatchers.IO) {
        val result = mutableListOf<ImportRecordEntity>()
        database.readableDatabase.query("import_records", null, null, null, null, null, null).use { c ->
            while (c.moveToNext()) {
                result.add(
                    ImportRecordEntity(
                        sourceId = c.getString(c.getColumnIndexOrThrow("source_id")),
                        sourceDigest = c.getString(c.getColumnIndexOrThrow("source_digest")),
                        targetId = c.getString(c.getColumnIndexOrThrow("target_id")),
                        targetDigest = c.getString(c.getColumnIndexOrThrow("target_digest")),
                        importedAt = c.getLong(c.getColumnIndexOrThrow("imported_at")),
                    ),
                )
            }
        }
        result
    }

    /**
     * 加载指定目录下的直属文件夹（带子树有效笔记总数）与直属笔记。
     */
    suspend fun loadDirectoryContent(
        folderId: String?,
        sortField: SortField,
        ascending: Boolean,
    ): DirectorySnapshot = withContext(Dispatchers.IO) {
        val db = database.readableDatabase
        val allFolders = mutableListOf<FolderEntity>()
        db.query("folders", null, "deleted_at IS NULL", null, null, null, "name COLLATE NOCASE ASC").use { c ->
            while (c.moveToNext()) allFolders.add(c.toFolder())
        }
        val allNotes = mutableListOf<NoteEntity>()
        db.query("notes", null, "deleted_at IS NULL", null, null, null, null).use { c ->
            while (c.moveToNext()) allNotes.add(c.toNote())
        }

        val folderMap = allFolders.associateBy { it.id }
        val activeFolderIds = folderMap.keys
        val childFoldersMap = allFolders.groupBy { it.parentId }

        // 仅统计当前有效路径可达的有效笔记数，避免父目录被删后孤儿节点计入其他文件夹
        fun isFolderVisible(fid: String?): Boolean {
            var cur = fid
            val seen = mutableSetOf<String>()
            while (cur != null) {
                if (!seen.add(cur) || cur !in activeFolderIds) return false
                cur = folderMap[cur]?.parentId
            }
            return true
        }

        val visibleNotes = allNotes.filter { isFolderVisible(it.folderId) }
        val noteCountByFolder = visibleNotes.groupingBy { it.folderId }.eachCount()

        fun recursiveCount(fid: String, visited: MutableSet<String>): Int {
            if (!visited.add(fid)) return 0
            var total = noteCountByFolder[fid] ?: 0
            for (child in childFoldersMap[fid].orEmpty()) {
                total += recursiveCount(child.id, visited)
            }
            return total
        }

        val directFolders = allFolders
            .filter { it.parentId == folderId }
            .map {
                FolderItemUi(
                    folder = it,
                    totalNoteCount = recursiveCount(it.id, mutableSetOf()),
                    childFolderCount = childFoldersMap[it.id].orEmpty().size,
                )
            }

        val comparator = compareByDescending<NoteEntity> { it.pinned }.let { base ->
            if (sortField == SortField.MODIFIED) {
                if (ascending) base.thenBy { it.updatedAt } else base.thenByDescending { it.updatedAt }
            } else {
                if (ascending) base.thenBy { it.createdAt } else base.thenByDescending { it.createdAt }
            }
        }
        val directNotes = visibleNotes
            .filter { it.folderId == folderId }
            .sortedWith(comparator)
            .map { NoteItemUi(it, it.displayInfo()) }

        val breadcrumbs = buildBreadcrumbs(folderId, folderMap)
        DirectorySnapshot(
            breadcrumbs = breadcrumbs,
            folders = directFolders,
            notes = directNotes,
        )
    }

    /**
     * 在当前目录及其全部子目录中执行参数化子串检索（匹配文件夹名、独立标题、正文与表格）。
     */
    suspend fun search(
        rootFolderId: String?,
        query: String,
    ): SearchSnapshot = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        val db = database.readableDatabase
        val allFolders = mutableListOf<FolderEntity>()
        db.query("folders", null, "deleted_at IS NULL", null, null, null, "name COLLATE NOCASE ASC").use { c ->
            while (c.moveToNext()) allFolders.add(c.toFolder())
        }
        val folderMap = allFolders.associateBy { it.id }
        val allowedFolderIds: Set<String?> = if (rootFolderId == null) {
            allFolders.map { it.id }.toSet<String?>() + null
        } else {
            collectSubtreeIds(rootFolderId, allFolders).toSet<String?>()
        }

        if (trimmed.isEmpty()) {
            return@withContext SearchSnapshot(emptyList(), emptyList())
        }
        val needle = trimmed.lowercase()

        val matchedFolders = allFolders.filter { folder ->
            folder.id in allowedFolderIds &&
                folder.id != rootFolderId &&
                folder.name.lowercase().contains(needle)
        }.map { folder ->
            FolderItemUi(
                folder = folder,
                totalNoteCount = 0, // 搜索页动态回填或按需计算
                pathText = buildPathText(folder.parentId, folderMap),
            )
        }

        val allNotes = mutableListOf<NoteEntity>()
        db.query("notes", null, "deleted_at IS NULL", null, null, null, "pinned DESC, updated_at DESC").use { c ->
            while (c.moveToNext()) allNotes.add(c.toNote())
        }

        val matchedNotes = allNotes.filter { note ->
            note.folderId in allowedFolderIds &&
                (note.title.lowercase().contains(needle) ||
                    note.displayTitle.lowercase().contains(needle) ||
                    note.plainText.lowercase().contains(needle))
        }.map { note ->
            NoteItemUi(
                note = note,
                displayInfo = note.displayInfo(),
                pathText = buildPathText(note.folderId, folderMap),
            )
        }

        // 计算匹配文件夹的子树笔记数
        val countByFolder = allNotes.groupingBy { it.folderId }.eachCount()
        val childrenMap = allFolders.groupBy { it.parentId }
        fun countTree(fid: String, seen: MutableSet<String>): Int {
            if (!seen.add(fid)) return 0
            var total = countByFolder[fid] ?: 0
            childrenMap[fid].orEmpty().forEach { total += countTree(it.id, seen) }
            return total
        }
        val foldersWithCounts = matchedFolders.map {
            it.copy(
                totalNoteCount = countTree(it.folder.id, mutableSetOf()),
                childFolderCount = childrenMap[it.folder.id].orEmpty().size,
            )
        }

        SearchSnapshot(folders = foldersWithCounts, notes = matchedNotes)
    }

    /**
     * 读取最近删除顶层条目（已被随父目录删除的子项隐藏在父目录内，不重复展示）。
     */
    suspend fun loadTrashContent(): TrashSnapshot = withContext(Dispatchers.IO) {
        val db = database.readableDatabase
        val allFolders = mutableListOf<FolderEntity>()
        db.query("folders", null, null, null, null, null, "deleted_at DESC").use { c ->
            while (c.moveToNext()) allFolders.add(c.toFolder())
        }
        val allNotes = mutableListOf<NoteEntity>()
        db.query("notes", null, null, null, null, null, "deleted_at DESC").use { c ->
            while (c.moveToNext()) allNotes.add(c.toNote())
        }
        val deletedFolderIds = allFolders.filter { it.deletedAt != null }.map { it.id }.toSet()
        val folderMap = allFolders.associateBy { it.id }

        val topDeletedFolders = allFolders.filter { folder ->
            folder.deletedAt != null && (folder.parentId == null || folder.parentId !in deletedFolderIds)
        }.map { folder ->
            FolderItemUi(
                folder = folder,
                totalNoteCount = countNotesInDeletedSubtree(folder.id, allFolders, allNotes),
                childFolderCount = allFolders.count { it.parentId == folder.id && it.deletedAt != null },
                pathText = buildPathText(folder.parentId, folderMap),
            )
        }

        val topDeletedNotes = allNotes.filter { note ->
            note.deletedAt != null && (note.folderId == null || note.folderId !in deletedFolderIds)
        }.map { note ->
            NoteItemUi(
                note = note,
                displayInfo = note.displayInfo(),
                pathText = buildPathText(note.folderId, folderMap),
            )
        }

        TrashSnapshot(folders = topDeletedFolders, notes = topDeletedNotes)
    }

    // ==================== 目录写操作 ====================

    suspend fun createFolder(parentId: String?, rawName: String): FolderEntity =
        withContext(Dispatchers.IO) {
            val name = rawName.trim()
            if (name.isEmpty()) throw RepositoryConstraintException("文件夹名称不能为空")
            if (name.length > MAX_FOLDER_NAME_LENGTH) {
                throw RepositoryConstraintException("文件夹名称不能超过 $MAX_FOLDER_NAME_LENGTH 个字符")
            }
            writeMutex.withLock {
                val db = database.writableDatabase
                if (hasSiblingFolderNameLocked(db, parentId, name, excludeId = null)) {
                    throw RepositoryConstraintException("当前目录下已存在同名文件夹「$name」")
                }
                val now = System.currentTimeMillis()
                val entity = FolderEntity(
                    id = UUID.randomUUID().toString(),
                    parentId = parentId,
                    name = name,
                    createdAt = now,
                    updatedAt = now,
                )
                db.insertOrThrow("folders", null, entity.toValues())
                notifyChanged()
                entity
            }
        }

    suspend fun renameFolder(folderId: String, rawName: String) = withContext(Dispatchers.IO) {
        val name = rawName.trim()
        if (name.isEmpty()) throw RepositoryConstraintException("文件夹名称不能为空")
        if (name.length > MAX_FOLDER_NAME_LENGTH) {
            throw RepositoryConstraintException("文件夹名称不能超过 $MAX_FOLDER_NAME_LENGTH 个字符")
        }
        writeMutex.withLock {
            val db = database.writableDatabase
            val existing = queryFolderLocked(db, folderId)
                ?: throw RepositoryConstraintException("文件夹不存在")
            if (hasSiblingFolderNameLocked(db, existing.parentId, name, excludeId = folderId)) {
                throw RepositoryConstraintException("当前目录下已存在同名文件夹「$name」")
            }
            val values = ContentValues().apply {
                put("name", name)
                put("updated_at", System.currentTimeMillis())
            }
            db.update("folders", values, "id = ?", arrayOf(folderId))
            notifyChanged()
        }
    }

    /**
     * 批量移动文件夹与笔记。
     * - 自动折叠父子同时选中的情况，仅处理最上层。
     * - 校验目标有效、非自身及后代、无同层重名冲突。
     */
    suspend fun moveItems(
        folderIds: Collection<String>,
        noteIds: Collection<String>,
        targetFolderId: String?,
    ) = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            val db = database.writableDatabase
            db.beginTransaction()
            try {
                if (targetFolderId != null) {
                    val target = queryFolderLocked(db, targetFolderId)
                    if (target == null || target.deletedAt != null) {
                        throw RepositoryConstraintException("目标文件夹已不存在")
                    }
                }
                val allActiveFolders = queryAllFoldersLocked(db, includeDeleted = false)
                val folderMap = allActiveFolders.associateBy { it.id }

                val topFolderIds = foldTopLevelFolders(folderIds.toSet(), folderMap)
                for (fid in topFolderIds) {
                    val folder = folderMap[fid] ?: continue
                    if (fid == targetFolderId || isDescendant(targetFolderId, fid, folderMap)) {
                        throw RepositoryConstraintException("不能将文件夹移动到自身或子目录中")
                    }
                    if (folder.parentId != targetFolderId &&
                        hasSiblingFolderNameLocked(db, targetFolderId, folder.name, excludeId = fid)
                    ) {
                        throw RepositoryConstraintException("目标目录已存在同名文件夹「${folder.name}」")
                    }
                }

                val now = System.currentTimeMillis()
                for (fid in topFolderIds) {
                    val cv = ContentValues().apply {
                        if (targetFolderId == null) putNull("parent_id") else put("parent_id", targetFolderId)
                        put("updated_at", now)
                    }
                    db.update("folders", cv, "id = ?", arrayOf(fid))
                }

                for (nid in noteIds.toSet()) {
                    val note = queryNoteLocked(db, nid) ?: continue
                    if (note.deletedAt != null) continue
                    // 若所在父目录已被同时移动，则不再重复改写其 folderId
                    if (hasSelectedAncestor(note.folderId, topFolderIds, folderMap)) continue
                    val cv = ContentValues().apply {
                        if (targetFolderId == null) putNull("folder_id") else put("folder_id", targetFolderId)
                    }
                    db.update("notes", cv, "id = ?", arrayOf(nid))
                }
                db.setTransactionSuccessful()
                notifyChanged()
            } finally {
                db.endTransaction()
            }
        }
    }

    // ==================== 笔记写操作 ====================

    /**
     * 保存单篇笔记（带 revision 并发控制：旧异步写入不会覆盖新版本）。
     * 若为新建空白笔记则不入库；已有笔记不会因内容暂时为空而被静默删除。
     */
    suspend fun saveNote(
        id: String,
        folderId: String?,
        title: String,
        document: NoteDocument,
        pinned: Boolean,
        expectedMinRevision: Long,
        createdAt: Long,
        touchUpdatedAt: Boolean = true,
    ): NoteEntity? = withContext(Dispatchers.IO) {
        val normalizedDoc = document.normalized()
        val trimmedTitle = title.trim()
        writeMutex.withLock {
            val db = database.writableDatabase
            val existing = queryNoteLocked(db, id)
            if (existing == null && trimmedTitle.isEmpty() && normalizedDoc.isEffectivelyEmpty()) {
                return@withLock null
            }
            if (existing != null && expectedMinRevision < existing.revision) {
                // 丢弃过期的异步写入，防止旧版本覆盖新内容
                return@withLock existing
            }
            val now = System.currentTimeMillis()
            val displayInfo = normalizedDoc.deriveDisplayInfo(trimmedTitle)
            val entity = NoteEntity(
                id = id,
                folderId = existing?.folderId ?: folderId,
                title = trimmedTitle,
                documentVersion = normalizedDoc.version,
                document = normalizedDoc,
                displayTitle = displayInfo.displayTitle,
                summary = displayInfo.summary,
                plainText = normalizedDoc.extractSearchableText(),
                revision = (existing?.revision ?: 0L) + 1L,
                pinned = pinned,
                createdAt = existing?.createdAt ?: createdAt,
                updatedAt = if (touchUpdatedAt) now else (existing?.updatedAt ?: now),
                deletedAt = existing?.deletedAt,
            )

            db.beginTransaction()
            try {
                if (existing == null) {
                    db.insertOrThrow("notes", null, entity.toValues())
                } else {
                    db.update("notes", entity.toValues(), "id = ?", arrayOf(id))
                }
                syncNoteAttachmentsLocked(db, id, normalizedDoc.attachmentIds())
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            notifyChanged()
            entity
        }
    }

    suspend fun setNotePinned(noteId: String, pinned: Boolean) = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            val db = database.writableDatabase
            val cv = ContentValues().apply { put("pinned", if (pinned) 1 else 0) }
            db.update("notes", cv, "id = ?", arrayOf(noteId))
            notifyChanged()
        }
    }

    // ==================== 最近删除 / 恢复 / 彻底删除 ====================

    suspend fun moveToTrash(folderIds: Collection<String>, noteIds: Collection<String>) =
        withContext(Dispatchers.IO) {
            writeMutex.withLock {
                val db = database.writableDatabase
                val now = System.currentTimeMillis()
                db.beginTransaction()
                try {
                    val allFolders = queryAllFoldersLocked(db, includeDeleted = false)
                    val folderMap = allFolders.associateBy { it.id }
                    val topFolders = foldTopLevelFolders(folderIds.toSet(), folderMap)
                    val affectedFolderIds = mutableSetOf<String>()
                    for (fid in topFolders) {
                        affectedFolderIds.addAll(collectSubtreeIds(fid, allFolders))
                    }
                    for (fid in affectedFolderIds) {
                        val cv = ContentValues().apply { put("deleted_at", now) }
                        db.update("folders", cv, "id = ? AND deleted_at IS NULL", arrayOf(fid))
                    }
                    if (affectedFolderIds.isNotEmpty()) {
                        for (fid in affectedFolderIds) {
                            val cv = ContentValues().apply { put("deleted_at", now) }
                            db.update("notes", cv, "folder_id = ? AND deleted_at IS NULL", arrayOf(fid))
                        }
                    }
                    for (nid in noteIds.toSet()) {
                        val cv = ContentValues().apply { put("deleted_at", now) }
                        db.update("notes", cv, "id = ? AND deleted_at IS NULL", arrayOf(nid))
                    }
                    db.setTransactionSuccessful()
                    notifyChanged()
                } finally {
                    db.endTransaction()
                }
            }
        }

    /**
     * 恢复最近删除中的文件夹或笔记。
     * 原目录已不存在或仍在回收站时，恢复至根目录。
     * 仅恢复同一批次（deleted_at 相等或 >= 父目录 deleted_at）的子项，先前单独删除的子项保持在回收站。
     */
    suspend fun restoreFolder(folderId: String) = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            val db = database.writableDatabase
            db.beginTransaction()
            try {
                val allFolders = queryAllFoldersLocked(db, includeDeleted = true)
                val target = allFolders.firstOrNull { it.id == folderId } ?: return@withLock
                val deletedAt = target.deletedAt ?: return@withLock
                val parentActive = target.parentId != null &&
                    allFolders.any { it.id == target.parentId && it.deletedAt == null }
                val destParentId = if (parentActive) target.parentId else null
                if (hasSiblingFolderNameLocked(db, destParentId, target.name, excludeId = target.id)) {
                    throw RepositoryConstraintException("目标位置已存在同名文件夹「${target.name}」，请先重命名或移动冲突目录")
                }

                val subtreeFolders = collectSubtreeFolders(folderId, allFolders)
                for (f in subtreeFolders) {
                    if (f.id == folderId || (f.deletedAt != null && f.deletedAt == deletedAt)) {
                        val cv = ContentValues().apply {
                            putNull("deleted_at")
                            if (f.id == folderId) {
                                if (destParentId == null) putNull("parent_id") else put("parent_id", destParentId)
                            }
                        }
                        db.update("folders", cv, "id = ?", arrayOf(f.id))
                        val noteCv = ContentValues().apply { putNull("deleted_at") }
                        db.update("notes", noteCv, "folder_id = ? AND deleted_at = ?", arrayOf(f.id, deletedAt.toString()))
                    }
                }
                db.setTransactionSuccessful()
                notifyChanged()
            } finally {
                db.endTransaction()
            }
        }
    }

    suspend fun restoreNote(noteId: String) = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            val db = database.writableDatabase
            val note = queryNoteLocked(db, noteId) ?: return@withLock
            val parentActive = note.folderId != null &&
                queryFolderLocked(db, note.folderId)?.deletedAt == null
            val cv = ContentValues().apply {
                putNull("deleted_at")
                if (!parentActive) putNull("folder_id")
            }
            db.update("notes", cv, "id = ?", arrayOf(noteId))
            notifyChanged()
        }
    }

    suspend fun purgeFolder(folderId: String) = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            val db = database.writableDatabase
            val orphanStorageNames: List<String>
            db.beginTransaction()
            try {
                val allFolders = queryAllFoldersLocked(db, includeDeleted = true)
                val ids = collectSubtreeIds(folderId, allFolders)
                for (fid in ids) {
                    db.delete("notes", "folder_id = ?", arrayOf(fid))
                }
                for (fid in ids.reversed()) {
                    db.delete("folders", "id = ?", arrayOf(fid))
                }
                orphanStorageNames = collectUnreferencedAttachmentsLocked(db)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            deleteAttachmentFiles(orphanStorageNames)
            notifyChanged()
        }
    }

    suspend fun purgeNote(noteId: String) = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            val db = database.writableDatabase
            val orphanStorageNames: List<String>
            db.beginTransaction()
            try {
                db.delete("notes", "id = ?", arrayOf(noteId))
                orphanStorageNames = collectUnreferencedAttachmentsLocked(db)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            deleteAttachmentFiles(orphanStorageNames)
            notifyChanged()
        }
    }

    // ==================== 附件注册与文件一致性 ====================

    suspend fun recordPendingFileOp(storageName: String, opKind: String) =
        withContext(Dispatchers.IO) {
            writeMutex.withLock {
                val cv = ContentValues().apply {
                    put("storage_name", storageName)
                    put("op_kind", opKind)
                    put("created_at", System.currentTimeMillis())
                }
                database.writableDatabase.insertWithOnConflict(
                    "pending_file_ops",
                    null,
                    cv,
                    SQLiteDatabase.CONFLICT_REPLACE,
                )
            }
        }

    suspend fun registerAttachment(entity: AttachmentEntity) = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            val db = database.writableDatabase
            db.beginTransaction()
            try {
                db.insertWithOnConflict("attachments", null, entity.toValues(), SQLiteDatabase.CONFLICT_REPLACE)
                db.delete("pending_file_ops", "storage_name = ?", arrayOf(entity.storageName))
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    /**
     * 在单一数据库事务内批量提交导入的目录、笔记、附件元数据与导入记录。
     */
    suspend fun commitImportBatch(
        folders: List<FolderEntity>,
        notes: List<NoteEntity>,
        attachments: List<AttachmentEntity>,
        importRecords: List<ImportRecordEntity>,
    ) = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            val db = database.writableDatabase
            db.beginTransaction()
            try {
                for (att in attachments) {
                    db.insertWithOnConflict("attachments", null, att.toValues(), SQLiteDatabase.CONFLICT_IGNORE)
                    db.delete("pending_file_ops", "storage_name = ?", arrayOf(att.storageName))
                }
                for (folder in folders) {
                    db.insertWithOnConflict("folders", null, folder.toValues(), SQLiteDatabase.CONFLICT_REPLACE)
                }
                for (note in notes) {
                    db.insertWithOnConflict("notes", null, note.toValues(), SQLiteDatabase.CONFLICT_REPLACE)
                    syncNoteAttachmentsLocked(db, note.id, note.document.attachmentIds())
                }
                for (rec in importRecords) {
                    val cv = ContentValues().apply {
                        put("source_id", rec.sourceId)
                        put("source_digest", rec.sourceDigest)
                        put("target_id", rec.targetId)
                        put("target_digest", rec.targetDigest)
                        put("imported_at", rec.importedAt)
                    }
                    db.insertWithOnConflict("import_records", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.setTransactionSuccessful()
                notifyChanged()
            } finally {
                db.endTransaction()
            }
        }
    }

    /**
     * 计算导出范围：解析目录子树并去重，严格排除最近删除。
     */
    suspend fun resolveExportScope(
        folderIds: Collection<String>,
        noteIds: Collection<String>,
        exportAll: Boolean,
    ): ExportScopeData = withContext(Dispatchers.IO) {
        val db = database.readableDatabase
        val allFolders = queryAllFoldersLocked(db, includeDeleted = false)
        val allNotes = queryAllNotesLocked(db, includeDeleted = false)

        val folderSet: List<FolderEntity>
        val noteSet: List<NoteEntity>
        if (exportAll) {
            folderSet = allFolders
            noteSet = allNotes
        } else {
            val includedFolderIds = linkedSetOf<String>()
            for (fid in folderIds) {
                includedFolderIds.addAll(collectSubtreeIds(fid, allFolders))
            }
            folderSet = allFolders.filter { it.id in includedFolderIds }
            val explicitNotes = noteIds.toSet()
            noteSet = allNotes.filter { it.id in explicitNotes || it.folderId in includedFolderIds }
        }

        val attIds = noteSet.flatMap { it.document.attachmentIds() }.distinct()
        val attachments = if (attIds.isEmpty()) {
            emptyList()
        } else {
            val result = mutableListOf<AttachmentEntity>()
            for (chunk in attIds.chunked(200)) {
                val ph = chunk.joinToString(",") { "?" }
                db.query("attachments", null, "id IN ($ph)", chunk.toTypedArray(), null, null, null).use { c ->
                    while (c.moveToNext()) result.add(c.toAttachment())
                }
            }
            result
        }
        ExportScopeData(folderSet, noteSet, attachments)
    }

    // ==================== 内部辅助 ====================

    private fun purgeExpiredTrashLocked(db: SQLiteDatabase, nowMs: Long) {
        val cutoff = nowMs - TRASH_RETENTION_MS
        val orphanNames: List<String>
        db.beginTransaction()
        try {
            db.delete("notes", "deleted_at IS NOT NULL AND deleted_at < ?", arrayOf(cutoff.toString()))
            db.delete("folders", "deleted_at IS NOT NULL AND deleted_at < ?", arrayOf(cutoff.toString()))
            orphanNames = collectUnreferencedAttachmentsLocked(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        deleteAttachmentFiles(orphanNames)
    }

    private fun reconcileFilesLocked(db: SQLiteDatabase) {
        // 清理暂存目录中遗留的临时文件
        stagingDir.listFiles()?.forEach { file ->
            if (file.isFile && System.currentTimeMillis() - file.lastModified() > 60_000L) {
                file.delete()
            }
        }
        // 清理 pending_file_ops 中未被 attachments 表引用的文件
        val knownStorage = mutableSetOf<String>()
        db.query("attachments", arrayOf("storage_name"), null, null, null, null, null).use { c ->
            while (c.moveToNext()) knownStorage.add(c.getString(0))
        }
        val staleOps = mutableListOf<String>()
        db.query("pending_file_ops", arrayOf("storage_name"), null, null, null, null, null).use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0)
                if (name !in knownStorage) staleOps.add(name)
            }
        }
        for (name in staleOps) {
            File(attachmentsDir, name).delete()
            db.delete("pending_file_ops", "storage_name = ?", arrayOf(name))
        }
    }

    private fun syncNoteAttachmentsLocked(db: SQLiteDatabase, noteId: String, attachmentIds: List<String>) {
        db.delete("note_attachments", "note_id = ?", arrayOf(noteId))
        val counts = attachmentIds.groupingBy { it }.eachCount()
        for ((attId, count) in counts) {
            val cv = ContentValues().apply {
                put("note_id", noteId)
                put("attachment_id", attId)
                put("ref_count", count)
            }
            db.insert("note_attachments", null, cv)
        }
    }

    private fun collectUnreferencedAttachmentsLocked(db: SQLiteDatabase): List<String> {
        val held = synchronized(pinnedAttachmentIds) { pinnedAttachmentIds.toSet() }
        val orphans = mutableListOf<Pair<String, String>>()
        db.rawQuery(
            """
            SELECT a.id, a.storage_name FROM attachments a
            LEFT JOIN note_attachments na ON a.id = na.attachment_id
            WHERE na.attachment_id IS NULL
            """.trimIndent(),
            emptyArray(),
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                val name = c.getString(1)
                if (id !in held) {
                    orphans.add(id to name)
                }
            }
        }
        for ((id, _) in orphans) {
            db.delete("attachments", "id = ?", arrayOf(id))
        }
        return orphans.map { it.second }
    }

    private fun deleteAttachmentFiles(storageNames: List<String>) {
        for (name in storageNames) {
            File(attachmentsDir, name).delete()
        }
    }

    private fun hasSiblingFolderNameLocked(
        db: SQLiteDatabase,
        parentId: String?,
        name: String,
        excludeId: String?,
    ): Boolean {
        val where = buildString {
            append("deleted_at IS NULL AND lower(name) = lower(?) AND ")
            if (parentId == null) append("parent_id IS NULL") else append("parent_id = ?")
            if (excludeId != null) append(" AND id != ?")
        }
        val args = buildList {
            add(name)
            if (parentId != null) add(parentId)
            if (excludeId != null) add(excludeId)
        }.toTypedArray()
        db.query("folders", arrayOf("id"), where, args, null, null, null, "1").use { c ->
            return c.moveToFirst()
        }
    }

    private fun queryAllFoldersLocked(db: SQLiteDatabase, includeDeleted: Boolean): List<FolderEntity> {
        val where = if (includeDeleted) null else "deleted_at IS NULL"
        val list = mutableListOf<FolderEntity>()
        db.query("folders", null, where, null, null, null, null).use { c ->
            while (c.moveToNext()) list.add(c.toFolder())
        }
        return list
    }

    private fun queryAllNotesLocked(db: SQLiteDatabase, includeDeleted: Boolean): List<NoteEntity> {
        val where = if (includeDeleted) null else "deleted_at IS NULL"
        val list = mutableListOf<NoteEntity>()
        db.query("notes", null, where, null, null, null, null).use { c ->
            while (c.moveToNext()) list.add(c.toNote())
        }
        return list
    }

    private fun queryFolderLocked(db: SQLiteDatabase, id: String): FolderEntity? =
        db.query("folders", null, "id = ?", arrayOf(id), null, null, null)
            .use { c -> if (c.moveToFirst()) c.toFolder() else null }

    private fun queryNoteLocked(db: SQLiteDatabase, id: String): NoteEntity? =
        db.query("notes", null, "id = ?", arrayOf(id), null, null, null)
            .use { c -> if (c.moveToFirst()) c.toNote() else null }

    private fun buildBreadcrumbs(folderId: String?, folderMap: Map<String, FolderEntity>): List<BreadcrumbItem> {
        val chain = mutableListOf<BreadcrumbItem>()
        var cur = folderId
        val seen = mutableSetOf<String>()
        while (cur != null && seen.add(cur)) {
            val f = folderMap[cur] ?: break
            chain.add(0, BreadcrumbItem(f.id, f.name))
            cur = f.parentId
        }
        chain.add(0, BreadcrumbItem(null, "全部"))
        return chain
    }

    private fun buildPathText(folderId: String?, folderMap: Map<String, FolderEntity>): String =
        buildBreadcrumbs(folderId, folderMap).joinToString(" / ") { it.label }

    private fun collectSubtreeIds(rootId: String, allFolders: List<FolderEntity>): List<String> =
        collectSubtreeFolders(rootId, allFolders).map { it.id }

    private fun collectSubtreeFolders(rootId: String, allFolders: List<FolderEntity>): List<FolderEntity> {
        val byParent = allFolders.groupBy { it.parentId }
        val result = mutableListOf<FolderEntity>()
        val seen = mutableSetOf<String>()
        fun dfs(id: String) {
            if (!seen.add(id)) return
            val f = allFolders.firstOrNull { it.id == id } ?: return
            result.add(f)
            byParent[id].orEmpty().forEach { dfs(it.id) }
        }
        dfs(rootId)
        return result
    }

    private fun countNotesInDeletedSubtree(
        rootId: String,
        allFolders: List<FolderEntity>,
        allNotes: List<NoteEntity>,
    ): Int {
        val ids = collectSubtreeIds(rootId, allFolders).toSet()
        return allNotes.count { it.folderId in ids }
    }

    private fun foldTopLevelFolders(
        selected: Set<String>,
        folderMap: Map<String, FolderEntity>,
    ): Set<String> = selected.filterNot { fid ->
        hasSelectedAncestor(folderMap[fid]?.parentId, selected, folderMap)
    }.toSet()

    private fun hasSelectedAncestor(
        parentId: String?,
        selected: Set<String>,
        folderMap: Map<String, FolderEntity>,
    ): Boolean {
        var cur = parentId
        val seen = mutableSetOf<String>()
        while (cur != null && seen.add(cur)) {
            if (cur in selected) return true
            cur = folderMap[cur]?.parentId
        }
        return false
    }

    private fun isDescendant(
        candidateId: String?,
        ancestorId: String,
        folderMap: Map<String, FolderEntity>,
    ): Boolean {
        var cur = candidateId
        val seen = mutableSetOf<String>()
        while (cur != null && seen.add(cur)) {
            if (cur == ancestorId) return true
            cur = folderMap[cur]?.parentId
        }
        return false
    }

    private fun android.database.Cursor.toFolder(): FolderEntity = FolderEntity(
        id = getString(getColumnIndexOrThrow("id")),
        parentId = getColumnIndexOrThrow("parent_id").let { if (isNull(it)) null else getString(it) },
        name = getString(getColumnIndexOrThrow("name")),
        createdAt = getLong(getColumnIndexOrThrow("created_at")),
        updatedAt = getLong(getColumnIndexOrThrow("updated_at")),
        deletedAt = getColumnIndexOrThrow("deleted_at").let { if (isNull(it)) null else getLong(it) },
    )

    private fun android.database.Cursor.toNote(): NoteEntity {
        val json = getString(getColumnIndexOrThrow("document_json"))
        val doc = DocumentJsonCodec.decode(json)
        return NoteEntity(
            id = getString(getColumnIndexOrThrow("id")),
            folderId = getColumnIndexOrThrow("folder_id").let { if (isNull(it)) null else getString(it) },
            title = getString(getColumnIndexOrThrow("title")),
            documentVersion = getInt(getColumnIndexOrThrow("document_version")),
            document = doc,
            displayTitle = getString(getColumnIndexOrThrow("display_title")),
            summary = getString(getColumnIndexOrThrow("summary")),
            plainText = getString(getColumnIndexOrThrow("plain_text")),
            revision = getLong(getColumnIndexOrThrow("revision")),
            pinned = getInt(getColumnIndexOrThrow("pinned")) != 0,
            createdAt = getLong(getColumnIndexOrThrow("created_at")),
            updatedAt = getLong(getColumnIndexOrThrow("updated_at")),
            deletedAt = getColumnIndexOrThrow("deleted_at").let { if (isNull(it)) null else getLong(it) },
        )
    }

    private fun android.database.Cursor.toAttachment(): AttachmentEntity = AttachmentEntity(
        id = getString(getColumnIndexOrThrow("id")),
        kind = MediaKind.valueOf(getString(getColumnIndexOrThrow("kind"))),
        originalName = getString(getColumnIndexOrThrow("original_name")),
        mimeType = getString(getColumnIndexOrThrow("mime_type")),
        byteSize = getLong(getColumnIndexOrThrow("byte_size")),
        sha256 = getString(getColumnIndexOrThrow("sha256")),
        width = getInt(getColumnIndexOrThrow("width")),
        height = getInt(getColumnIndexOrThrow("height")),
        durationMs = getLong(getColumnIndexOrThrow("duration_ms")),
        storageName = getString(getColumnIndexOrThrow("storage_name")),
        createdAt = getLong(getColumnIndexOrThrow("created_at")),
    )

    private fun FolderEntity.toValues(): ContentValues = ContentValues().apply {
        put("id", id)
        if (parentId == null) putNull("parent_id") else put("parent_id", parentId)
        put("name", name)
        put("created_at", createdAt)
        put("updated_at", updatedAt)
        if (deletedAt == null) putNull("deleted_at") else put("deleted_at", deletedAt)
    }

    private fun NoteEntity.toValues(): ContentValues = ContentValues().apply {
        put("id", id)
        if (folderId == null) putNull("folder_id") else put("folder_id", folderId)
        put("title", title)
        put("document_version", documentVersion)
        put("document_json", DocumentJsonCodec.encode(document))
        put("display_title", displayTitle)
        put("summary", summary)
        put("plain_text", plainText)
        put("revision", revision)
        put("pinned", if (pinned) 1 else 0)
        put("created_at", createdAt)
        put("updated_at", updatedAt)
        if (deletedAt == null) putNull("deleted_at") else put("deleted_at", deletedAt)
    }

    private fun AttachmentEntity.toValues(): ContentValues = ContentValues().apply {
        put("id", id)
        put("kind", kind.name)
        put("original_name", originalName)
        put("mime_type", mimeType)
        put("byte_size", byteSize)
        put("sha256", sha256)
        put("width", width)
        put("height", height)
        put("duration_ms", durationMs)
        put("storage_name", storageName)
        put("created_at", createdAt)
    }

    companion object {
        const val MAX_FOLDER_NAME_LENGTH = 60
        const val TRASH_RETENTION_DAYS = 30L
        const val TRASH_RETENTION_MS = TRASH_RETENTION_DAYS * 24L * 60L * 60L * 1000L
    }
}

data class BreadcrumbItem(
    val folderId: String?,
    val label: String,
)

data class DirectorySnapshot(
    val breadcrumbs: List<BreadcrumbItem>,
    val folders: List<FolderItemUi>,
    val notes: List<NoteItemUi>,
)

data class SearchSnapshot(
    val folders: List<FolderItemUi>,
    val notes: List<NoteItemUi>,
)

data class TrashSnapshot(
    val folders: List<FolderItemUi>,
    val notes: List<NoteItemUi>,
)

data class ExportScopeData(
    val folders: List<FolderEntity>,
    val notes: List<NoteEntity>,
    val attachments: List<AttachmentEntity>,
)
