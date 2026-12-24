package app.mynote.transfer

import app.mynote.data.AttachmentEntity
import app.mynote.data.ExportScopeData
import app.mynote.data.FolderEntity
import app.mynote.data.ImportRecordEntity
import app.mynote.data.NoteEntity
import app.mynote.data.NoteRepository
import app.mynote.document.CURRENT_DOCUMENT_VERSION
import app.mynote.document.DocumentJsonCodec
import app.mynote.document.MediaBlock
import app.mynote.document.MediaKind
import app.mynote.document.NoteDocument
import app.mynote.document.ParagraphStyle
import app.mynote.document.StrictJson
import app.mynote.document.TableBlock
import app.mynote.document.TextBlock
import app.mynote.document.UnsupportedDocumentVersionException
import app.mynote.media.PrivateMediaStore
import app.mynote.security.PackageCryptoException
import app.mynote.security.PasswordEnvelope
import app.mynote.security.toHex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

const val MYNOTE_PACKAGE_FORMAT_VERSION = 1

enum class ExportFormat {
    MYNOTE_FULL,
    MARKDOWN_ZIP,
}

data class ExportResult(
    val file: File,
    val format: ExportFormat,
    val encrypted: Boolean,
    val noteCount: Int,
    val folderCount: Int,
    val attachmentCount: Int,
    val displayFileName: String,
)

data class PackageFolderPayload(
    val id: String,
    val parentId: String?,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
)

data class PackageNotePayload(
    val id: String,
    val folderId: String?,
    val title: String,
    val documentVersion: Int,
    val document: NoteDocument,
    val pinned: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
)

data class PackageAttachmentPayload(
    val id: String,
    val kind: MediaKind,
    val originalName: String,
    val mimeType: String,
    val size: Long,
    val sha256: String,
    val width: Int,
    val height: Int,
    val durationMs: Long,
)

data class ParsedPackageData(
    val workingZipFile: File,
    val formatVersion: Int,
    val scope: String,
    val folders: List<PackageFolderPayload>,
    val notes: List<PackageNotePayload>,
    val attachments: List<PackageAttachmentPayload>,
    val tempFilesToClean: List<File>,
) {
    fun cleanup() {
        tempFilesToClean.forEach { it.delete() }
    }
}

data class ConflictEntry(
    val id: String,
    val label: String,
    val isFolder: Boolean,
    val reason: String,
)

data class ImportPlan(
    val parsed: ParsedPackageData,
    val freshFolders: List<PackageFolderPayload>,
    val freshNotes: List<PackageNotePayload>,
    val skippedCount: Int,
    val conflicts: List<ConflictEntry>,
    val conflictFolders: List<PackageFolderPayload>,
    val conflictNotes: List<PackageNotePayload>,
)

data class ImportCommitResult(
    val addedFolders: Int,
    val addedNotes: Int,
    val skipped: Int,
    val conflictCopies: Int,
)

/**
 * 迁移包导出 / 导入 / Markdown ZIP 核心管理器。
 * 严格遵循 docs/mynote-format-v1.md：
 * - 无明文整包残留（加密导出直接将 ZIP 流式写入 PasswordEnvelope）。
 * - 导入前完整校验路径、版本、摘要、引用及环路，确认前不改本机数据。
 * - 支持冲突默认「保留两个版本」与重复导入去重。
 */
class MyNotePackageManager(
    private val repository: NoteRepository,
    private val mediaStore: PrivateMediaStore,
    private val appVersion: String,
) {

    // ==================== 导出 ====================

    suspend fun exportFullPackage(
        scopeData: ExportScopeData,
        scopeLabel: String,
        passphrase: CharArray?,
    ): ExportResult = withContext(Dispatchers.IO) {
        val stamp = System.currentTimeMillis()
        val ext = ".mynote"
        val outFile = File(mediaStore.exportsDir, "myNote_export_${UUID.randomUUID()}$ext")
        val tmpFile = File(mediaStore.stagingDir, "export_${UUID.randomUUID()}.tmp")
        val attIds = scopeData.attachments.map { it.id }
        repository.holdAttachmentRefs(attIds)
        try {
            FileOutputStream(tmpFile).use { rawOut ->
                val wrappedRaw = app.mynote.security.NonClosingOutputStream(rawOut)
                val targetOut = if (passphrase != null && passphrase.isNotEmpty()) {
                    PasswordEnvelope.newEncryptingStream(BufferedOutputStream(wrappedRaw), passphrase)
                } else {
                    BufferedOutputStream(wrappedRaw)
                }
                ZipOutputStream(targetOut).use { zip ->
                    writeMyNoteZipEntries(zip, scopeData, scopeLabel, appVersion)
                    zip.finish()
                }
                rawOut.flush()
                rawOut.fd.sync()
            }
            if (!tmpFile.renameTo(outFile)) {
                tmpFile.copyTo(outFile, overwrite = true)
                tmpFile.delete()
            }
            val displayName = if (scopeData.notes.size == 1 && scopeData.folders.isEmpty()) {
                val safe = sanitizePathSegment(scopeData.notes.first().displayTitle)
                "$safe.mynote"
            } else {
                "myNote-${stamp / 1000}.mynote"
            }
            ExportResult(
                file = outFile,
                format = ExportFormat.MYNOTE_FULL,
                encrypted = passphrase != null && passphrase.isNotEmpty(),
                noteCount = scopeData.notes.size,
                folderCount = scopeData.folders.size,
                attachmentCount = scopeData.attachments.size,
                displayFileName = displayName,
            )
        } catch (e: Throwable) {
            tmpFile.delete()
            outFile.delete()
            throw e
        } finally {
            repository.releaseAttachmentRefs(attIds)
        }
    }

    suspend fun exportMarkdownZip(scopeData: ExportScopeData): ExportResult =
        withContext(Dispatchers.IO) {
            val stamp = System.currentTimeMillis()
            val outFile = File(mediaStore.exportsDir, "myNote_md_${UUID.randomUUID()}.zip")
            val tmpFile = File(mediaStore.stagingDir, "md_${UUID.randomUUID()}.tmp")
            val attIds = scopeData.attachments.map { it.id }
            repository.holdAttachmentRefs(attIds)
            try {
                val folderMap = scopeData.folders.associateBy { it.id }
                val attMap = scopeData.attachments.associateBy { it.id }
                val usedFolderPaths = mutableMapOf<String, String>()

                fun folderDirPath(folderId: String?): String {
                    if (folderId == null) return ""
                    usedFolderPaths[folderId]?.let { return it }
                    val folder = folderMap[folderId] ?: return ""
                    val parent = folderDirPath(folder.parentId)
                    val seg = sanitizePathSegment(folder.name)
                    val full = if (parent.isEmpty()) seg else "$parent/$seg"
                    usedFolderPaths[folderId] = full
                    return full
                }

                FileOutputStream(tmpFile).use { rawOut ->
                    ZipOutputStream(BufferedOutputStream(app.mynote.security.NonClosingOutputStream(rawOut))).use { zip ->
                        // 写入空目录占位
                        for (folder in scopeData.folders) {
                            val dir = folderDirPath(folder.id)
                            if (dir.isNotEmpty()) {
                                zip.putNextEntry(ZipEntry("$dir/"))
                                zip.closeEntry()
                            }
                        }

                        val writtenAttachments = mutableSetOf<String>()
                        val usedNotePaths = mutableSetOf<String>()

                        for (note in scopeData.notes) {
                            val dir = folderDirPath(note.folderId)
                            val baseName = sanitizePathSegment(note.displayTitle)
                            var candidate = if (dir.isEmpty()) "$baseName.md" else "$dir/$baseName.md"
                            var suffix = 2
                            while (!usedNotePaths.add(candidate.lowercase())) {
                                candidate = if (dir.isEmpty()) "$baseName ($suffix).md" else "$dir/$baseName ($suffix).md"
                                suffix++
                            }
                            val depth = candidate.count { it == '/' }
                            val relPrefix = "../".repeat(depth) + "attachments/"

                            val mdText = renderMarkdown(note, attMap, relPrefix)
                            zip.putNextEntry(ZipEntry(candidate))
                            zip.write(mdText.toByteArray(Charsets.UTF_8))
                            zip.closeEntry()

                            for (attId in note.document.attachmentIds()) {
                                val att = attMap[attId] ?: continue
                                if (!writtenAttachments.add(attId)) continue
                                val ext = extensionFromNameOrMime(att.originalName, att.mimeType, att.kind)
                                val entryName = "attachments/${att.id}$ext"
                                zip.putNextEntry(ZipEntry(entryName))
                                mediaStore.openDecryptingStream(att).use { input ->
                                    input.copyTo(zip, bufferSize = 64 * 1024)
                                }
                                zip.closeEntry()
                            }
                        }
                        zip.finish()
                    }
                    rawOut.fd.sync()
                }
                if (!tmpFile.renameTo(outFile)) {
                    tmpFile.copyTo(outFile, overwrite = true)
                    tmpFile.delete()
                }
                ExportResult(
                    file = outFile,
                    format = ExportFormat.MARKDOWN_ZIP,
                    encrypted = false,
                    noteCount = scopeData.notes.size,
                    folderCount = scopeData.folders.size,
                    attachmentCount = scopeData.attachments.size,
                    displayFileName = "myNote-Markdown-${stamp / 1000}.zip",
                )
            } catch (e: Throwable) {
                tmpFile.delete()
                outFile.delete()
                throw e
            } finally {
                repository.releaseAttachmentRefs(attIds)
            }
        }

    // ==================== 导入 ====================

    fun copyUriToStaging(input: InputStream): File {
        val dest = File(mediaStore.stagingDir, "import_${UUID.randomUUID()}.mynote")
        FileOutputStream(dest).use { out ->
            input.copyTo(out, bufferSize = 64 * 1024)
            out.fd.sync()
        }
        return dest
    }

    fun isEncryptedPackage(file: File): Boolean = PasswordEnvelope.isEncryptedEnvelope(file)

    /**
     * 解析并严格校验 .mynote 完整包（加密包先按独立密码流式解密到私有暂存区）。
     * 校验失败抛出明确异常，绝不修改本机数据库。
     */
    suspend fun inspectAndPlanImport(
        sourcePackageFile: File,
        passphrase: CharArray? = null,
    ): ImportPlan = withContext(Dispatchers.IO) {
        val tempFiles = mutableListOf<File>()
        val zipFileOnDisk = if (PasswordEnvelope.isEncryptedEnvelope(sourcePackageFile)) {
            if (passphrase == null || passphrase.isEmpty()) {
                throw PackageCryptoException("该迁移包已加密，请输入导出时设置的独立密码。")
            }
            val decrypted = File(mediaStore.stagingDir, "dec_${UUID.randomUUID()}.zip")
            tempFiles.add(decrypted)
            PasswordEnvelope.decryptFile(sourcePackageFile, decrypted, passphrase)
            decrypted
        } else {
            sourcePackageFile
        }

        val parsed = try {
            parseAndValidateZip(zipFileOnDisk, tempFiles)
        } catch (e: Throwable) {
            tempFiles.forEach { it.delete() }
            throw e
        }

        try {
            buildImportPlan(parsed)
        } catch (e: Throwable) {
            parsed.cleanup()
            throw e
        }
    }

    /**
     * 用户确认后执行导入：先使用新机本地密钥加密暂存所有所需附件，再在单一数据库事务中写入。
     */
    suspend fun commitImport(
        plan: ImportPlan,
        keepBothVersions: Boolean,
    ): ImportCommitResult = withContext(Dispatchers.IO) {
        val existingFolderIds = repository.getAllFolders(includeDeleted = false).map { it.id }.toSet()
        val existingAttachments = repository.getAllAttachments().associateBy { it.id }
        val now = System.currentTimeMillis()

        val foldersToCommit = mutableListOf<FolderEntity>()
        val notesToCommit = mutableListOf<NoteEntity>()
        val importRecords = mutableListOf<ImportRecordEntity>()

        // 1. 构建新 ID 映射（保留两个版本时重写冲突子树的父子关系）
        val conflictFolderIdMap = if (keepBothVersions) {
            plan.conflictFolders.associate { it.id to UUID.randomUUID().toString() }
        } else {
            emptyMap()
        }
        val conflictNoteIdMap = if (keepBothVersions) {
            plan.conflictNotes.associate { it.id to UUID.randomUUID().toString() }
        } else {
            emptyMap()
        }

        val incomingFolderIds = plan.parsed.folders.map { it.id }.toSet()

        fun resolveParent(rawParentId: String?, isConflictCopy: Boolean): String? {
            if (rawParentId == null) return null
            if (isConflictCopy) {
                conflictFolderIdMap[rawParentId]?.let { return it }
            }
            if (rawParentId in incomingFolderIds || rawParentId in existingFolderIds) return rawParentId
            return null
        }

        for (f in plan.freshFolders) {
            foldersToCommit.add(
                FolderEntity(
                    id = f.id,
                    parentId = resolveParent(f.parentId, isConflictCopy = false),
                    name = f.name,
                    createdAt = f.createdAt,
                    updatedAt = f.updatedAt,
                ),
            )
        }
        for (n in plan.freshNotes) {
            val info = n.document.deriveDisplayInfo(n.title)
            notesToCommit.add(
                NoteEntity(
                    id = n.id,
                    folderId = resolveParent(n.folderId, isConflictCopy = false),
                    title = n.title,
                    documentVersion = n.documentVersion,
                    document = n.document,
                    displayTitle = info.displayTitle,
                    summary = info.summary,
                    plainText = n.document.extractSearchableText(),
                    revision = 1L,
                    pinned = n.pinned,
                    createdAt = n.createdAt,
                    updatedAt = n.updatedAt,
                ),
            )
        }

        if (keepBothVersions) {
            for (f in plan.conflictFolders) {
                val newId = conflictFolderIdMap.getValue(f.id)
                val digest = computeFolderDigest(f)
                foldersToCommit.add(
                    FolderEntity(
                        id = newId,
                        parentId = resolveParent(f.parentId, isConflictCopy = true),
                        name = "${f.name}（导入）",
                        createdAt = f.createdAt,
                        updatedAt = f.updatedAt,
                    ),
                )
                importRecords.add(
                    ImportRecordEntity(
                        sourceId = f.id,
                        sourceDigest = digest,
                        targetId = newId,
                        targetDigest = digest,
                        importedAt = now,
                    ),
                )
            }
            for (n in plan.conflictNotes) {
                val newId = conflictNoteIdMap.getValue(n.id)
                val digest = computeNoteDigest(n, plan.parsed.attachments.associateBy { it.id })
                val newTitle = if (n.title.isNotBlank()) {
                    "${n.title}（导入）"
                } else {
                    "${n.document.deriveDisplayInfo(n.title).displayTitle}（导入）"
                }
                val info = n.document.deriveDisplayInfo(newTitle)
                notesToCommit.add(
                    NoteEntity(
                        id = newId,
                        folderId = resolveParent(n.folderId, isConflictCopy = true),
                        title = newTitle,
                        documentVersion = n.documentVersion,
                        document = n.document,
                        displayTitle = info.displayTitle,
                        summary = info.summary,
                        plainText = n.document.extractSearchableText(),
                        revision = 1L,
                        pinned = n.pinned,
                        createdAt = n.createdAt,
                        updatedAt = n.updatedAt,
                    ),
                )
                importRecords.add(
                    ImportRecordEntity(
                        sourceId = n.id,
                        sourceDigest = digest,
                        targetId = newId,
                        targetDigest = digest,
                        importedAt = now,
                    ),
                )
            }
        }

        // 2. 暂存并重新用新机本地密钥加密所需附件
        val neededAttIds = notesToCommit.flatMap { it.document.attachmentIds() }.distinct()
        val attPayloadMap = plan.parsed.attachments.associateBy { it.id }
        val newAttachments = mutableListOf<AttachmentEntity>()

        ZipFile(plan.parsed.workingZipFile).use { zip ->
            for (attId in neededAttIds) {
                if (attId in existingAttachments) continue
                val payload = attPayloadMap[attId]
                    ?: throw IllegalStateException("迁移包缺少附件元数据：$attId")
                val entry = zip.getEntry("attachments/$attId")
                    ?: throw IllegalStateException("迁移包缺少附件内容：$attId")
                val staged = zip.getInputStream(entry).use { input ->
                    mediaStore.stageEncryptedAttachmentFromStream(input, attId, payload.sha256)
                }
                repository.recordPendingFileOp(staged.storageName, "IMPORT")
                newAttachments.add(
                    AttachmentEntity(
                        id = attId,
                        kind = payload.kind,
                        originalName = payload.originalName,
                        mimeType = payload.mimeType,
                        byteSize = staged.byteSize,
                        sha256 = staged.sha256,
                        width = payload.width,
                        height = payload.height,
                        durationMs = payload.durationMs,
                        storageName = staged.storageName,
                        createdAt = now,
                    ),
                )
            }
        }

        // 3. 单一数据库事务提交
        repository.commitImportBatch(
            folders = foldersToCommit,
            notes = notesToCommit,
            attachments = newAttachments,
            importRecords = importRecords,
        )

        ImportCommitResult(
            addedFolders = foldersToCommit.size,
            addedNotes = notesToCommit.size,
            skipped = plan.skippedCount,
            conflictCopies = if (keepBothVersions) plan.conflicts.size else 0,
        )
    }

    // ==================== 内部实现 ====================

    private fun parseAndValidateZip(zipFileOnDisk: File, tempFiles: MutableList<File>): ParsedPackageData {
        ZipFile(zipFileOnDisk).use { zip ->
            val seenNames = mutableSetOf<String>()
            var entryCount = 0
            val entriesEnum = zip.entries()
            while (entriesEnum.hasMoreElements()) {
                val entry = entriesEnum.nextElement()
                entryCount++
                if (entryCount > MAX_ZIP_ENTRIES) {
                    throw IllegalArgumentException("迁移包条目数量超出安全上限")
                }
                val name = entry.name
                if (name.startsWith("/") || name.contains("..") || name.contains("\\")) {
                    throw IllegalArgumentException("迁移包包含非法路径：$name")
                }
                if (!seenNames.add(name)) {
                    throw IllegalArgumentException("迁移包包含重复条目：$name")
                }
            }

            val manifestEntry = zip.getEntry("manifest.json")
                ?: throw IllegalArgumentException("迁移包缺少 manifest.json")
            val manifest = StrictJson.parseObject(zip.getInputStream(manifestEntry).bufferedReader().use { it.readText() })
            val formatVersion = (manifest["formatVersion"] as? Number)?.toInt()
                ?: throw IllegalArgumentException("manifest.json 缺少 formatVersion")
            if (formatVersion > MYNOTE_PACKAGE_FORMAT_VERSION) {
                throw UnsupportedDocumentVersionException(formatVersion)
            }
            val scope = (manifest["scope"] as? String) ?: "all"

            // 校验 manifest 声明的各文件摘要
            val declaredEntries = manifest["entries"] as? List<*> ?: emptyList<Any?>()
            for (raw in declaredEntries) {
                val obj = raw as? Map<*, *> ?: continue
                val path = obj["path"] as? String ?: continue
                val expectedSha = obj["sha256"] as? String ?: continue
                val entry = zip.getEntry(path)
                    ?: throw IllegalArgumentException("迁移包缺少声明的文件：$path")
                val actualSha = sha256OfStream(zip.getInputStream(entry))
                if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                    throw IllegalArgumentException("迁移包文件校验失败（已损坏）：$path")
                }
            }

            val foldersEntry = zip.getEntry("folders.json")
                ?: throw IllegalArgumentException("迁移包缺少 folders.json")
            val foldersJson = StrictJson.parseObject(zip.getInputStream(foldersEntry).bufferedReader().use { it.readText() })
            val folders = (foldersJson["folders"] as? List<*>)?.map { raw ->
                val obj = raw as Map<*, *>
                PackageFolderPayload(
                    id = obj["id"] as String,
                    parentId = obj["parentId"] as? String,
                    name = obj["name"] as String,
                    createdAt = (obj["createdAt"] as Number).toLong(),
                    updatedAt = (obj["updatedAt"] as Number).toLong(),
                )
            }.orEmpty()

            // 检测包内目录环路
            val folderMap = folders.associateBy { it.id }
            for (f in folders) {
                val seen = mutableSetOf(f.id)
                var cur = f.parentId
                while (cur != null) {
                    if (!seen.add(cur)) throw IllegalArgumentException("迁移包目录存在循环引用：${f.name}")
                    cur = folderMap[cur]?.parentId
                }
            }

            val attIndexEntry = zip.getEntry("attachments/index.json")
                ?: throw IllegalArgumentException("迁移包缺少 attachments/index.json")
            val attIndexJson = StrictJson.parseObject(zip.getInputStream(attIndexEntry).bufferedReader().use { it.readText() })
            val attachments = (attIndexJson["attachments"] as? List<*>)?.map { raw ->
                val obj = raw as Map<*, *>
                PackageAttachmentPayload(
                    id = obj["id"] as String,
                    kind = MediaKind.valueOf((obj["kind"] as String).uppercase()),
                    originalName = (obj["originalName"] as? String).orEmpty(),
                    mimeType = (obj["mimeType"] as? String).orEmpty(),
                    size = (obj["size"] as Number).toLong(),
                    sha256 = obj["sha256"] as String,
                    width = (obj["width"] as? Number)?.toInt() ?: 0,
                    height = (obj["height"] as? Number)?.toInt() ?: 0,
                    durationMs = (obj["durationMs"] as? Number)?.toLong() ?: 0L,
                )
            }.orEmpty()

            val attIdSet = attachments.map { it.id }.toSet()
            for (att in attachments) {
                if (zip.getEntry("attachments/${att.id}") == null) {
                    throw IllegalArgumentException("迁移包缺少附件文件：${att.originalName}")
                }
            }

            val notes = mutableListOf<PackageNotePayload>()
            val allEntries = zip.entries()
            while (allEntries.hasMoreElements()) {
                val entry = allEntries.nextElement()
                if (!entry.name.startsWith("notes/") || !entry.name.endsWith(".json")) continue
                val noteObj = StrictJson.parseObject(zip.getInputStream(entry).bufferedReader().use { it.readText() })
                val docVersion = (noteObj["documentVersion"] as? Number)?.toInt() ?: CURRENT_DOCUMENT_VERSION
                if (docVersion > CURRENT_DOCUMENT_VERSION) {
                    throw UnsupportedDocumentVersionException(docVersion)
                }
                val docJson = StrictJson.stringify(noteObj["document"])
                val document = DocumentJsonCodec.decode(docJson)
                for (attId in document.attachmentIds()) {
                    if (attId !in attIdSet) {
                        throw IllegalArgumentException("笔记引用了不存在的附件：$attId")
                    }
                }
                notes.add(
                    PackageNotePayload(
                        id = noteObj["id"] as String,
                        folderId = noteObj["folderId"] as? String,
                        title = (noteObj["title"] as? String).orEmpty(),
                        documentVersion = docVersion,
                        document = document,
                        pinned = (noteObj["pinned"] as? Boolean) ?: false,
                        createdAt = (noteObj["createdAt"] as Number).toLong(),
                        updatedAt = (noteObj["updatedAt"] as Number).toLong(),
                    ),
                )
            }

            return ParsedPackageData(
                workingZipFile = zipFileOnDisk,
                formatVersion = formatVersion,
                scope = scope,
                folders = folders,
                notes = notes,
                attachments = attachments,
                tempFilesToClean = tempFiles,
            )
        }
    }

    private suspend fun buildImportPlan(parsed: ParsedPackageData): ImportPlan {
        val localFolders = repository.getAllFolders(includeDeleted = true).associateBy { it.id }
        val localNotes = repository.getAllNotes(includeDeleted = true).associateBy { it.id }
        val localAtts = repository.getAllAttachments().associateBy { it.id }
        val importRecords = repository.getImportRecords()
            .associateBy { it.sourceId to it.sourceDigest }
        val pkgAttMap = parsed.attachments.associateBy { it.id }

        val freshFolders = mutableListOf<PackageFolderPayload>()
        val conflictFolders = mutableListOf<PackageFolderPayload>()
        val freshNotes = mutableListOf<PackageNotePayload>()
        val conflictNotes = mutableListOf<PackageNotePayload>()
        val conflicts = mutableListOf<ConflictEntry>()
        var skipped = 0

        for (f in parsed.folders) {
            val local = localFolders[f.id]
            val digest = computeFolderDigest(f)
            if (local == null) {
                freshFolders.add(f)
            } else if (local.deletedAt == null && local.name == f.name && local.parentId == f.parentId) {
                skipped++
            } else if ((f.id to digest) in importRecords) {
                skipped++
            } else {
                conflictFolders.add(f)
                conflicts.add(
                    ConflictEntry(
                        id = f.id,
                        label = f.name,
                        isFolder = true,
                        reason = if (local.deletedAt != null) "本机同标识文件夹在最近删除中" else "名称或位置不同",
                    ),
                )
            }
        }

        for (n in parsed.notes) {
            val local = localNotes[n.id]
            val pkgDigest = computeNoteDigest(n, pkgAttMap)
            if (local == null) {
                freshNotes.add(n)
            } else {
                val localDigest = computeNoteDigest(
                    PackageNotePayload(
                        id = local.id,
                        folderId = local.folderId,
                        title = local.title,
                        documentVersion = local.documentVersion,
                        document = local.document,
                        pinned = local.pinned,
                        createdAt = local.createdAt,
                        updatedAt = local.updatedAt,
                    ),
                    localAtts.mapValues { (_, v) ->
                        PackageAttachmentPayload(
                            id = v.id,
                            kind = v.kind,
                            originalName = v.originalName,
                            mimeType = v.mimeType,
                            size = v.byteSize,
                            sha256 = v.sha256,
                            width = v.width,
                            height = v.height,
                            durationMs = v.durationMs,
                        )
                    },
                )
                if (local.deletedAt == null && localDigest == pkgDigest) {
                    skipped++
                } else if ((n.id to pkgDigest) in importRecords) {
                    skipped++
                } else {
                    val label = n.document.deriveDisplayInfo(n.title).displayTitle
                    conflictNotes.add(n)
                    conflicts.add(
                        ConflictEntry(
                            id = n.id,
                            label = label,
                            isFolder = false,
                            reason = if (local.deletedAt != null) "本机同标识笔记在最近删除中" else "内容或位置不同",
                        ),
                    )
                }
            }
        }

        return ImportPlan(
            parsed = parsed,
            freshFolders = freshFolders,
            freshNotes = freshNotes,
            skippedCount = skipped,
            conflicts = conflicts,
            conflictFolders = conflictFolders,
            conflictNotes = conflictNotes,
        )
    }

    private fun writeMyNoteZipEntries(
        zip: ZipOutputStream,
        scopeData: ExportScopeData,
        scopeLabel: String,
        appVersion: String,
    ) {
        val manifestEntries = mutableListOf<Map<String, Any?>>()

        fun putBytesWithManifest(path: String, bytes: ByteArray) {
            val sha = sha256OfBytes(bytes)
            zip.putNextEntry(ZipEntry(path))
            zip.write(bytes)
            zip.closeEntry()
            manifestEntries.add(
                linkedMapOf("path" to path, "size" to bytes.size.toLong(), "sha256" to sha),
            )
        }

        val foldersObj = linkedMapOf(
            "folders" to scopeData.folders.map { f ->
                linkedMapOf<String, Any?>(
                    "id" to f.id,
                    "parentId" to f.parentId,
                    "name" to f.name,
                    "createdAt" to f.createdAt,
                    "updatedAt" to f.updatedAt,
                )
            },
        )
        putBytesWithManifest("folders.json", StrictJson.stringify(foldersObj).toByteArray(Charsets.UTF_8))

        for (n in scopeData.notes) {
            val docObj = StrictJson.parseObject(DocumentJsonCodec.encode(n.document))
            val noteObj = linkedMapOf<String, Any?>(
                "id" to n.id,
                "folderId" to n.folderId,
                "title" to n.title,
                "documentVersion" to n.documentVersion,
                "document" to docObj,
                "pinned" to n.pinned,
                "createdAt" to n.createdAt,
                "updatedAt" to n.updatedAt,
            )
            putBytesWithManifest("notes/${n.id}.json", StrictJson.stringify(noteObj).toByteArray(Charsets.UTF_8))
        }

        val attIndexObj = linkedMapOf(
            "attachments" to scopeData.attachments.map { a ->
                linkedMapOf<String, Any?>(
                    "id" to a.id,
                    "kind" to a.kind.name.lowercase(),
                    "originalName" to a.originalName,
                    "mimeType" to a.mimeType,
                    "size" to a.byteSize,
                    "sha256" to a.sha256,
                    "width" to a.width,
                    "height" to a.height,
                    "durationMs" to a.durationMs,
                )
            },
        )
        putBytesWithManifest("attachments/index.json", StrictJson.stringify(attIndexObj).toByteArray(Charsets.UTF_8))

        for (att in scopeData.attachments) {
            val entryPath = "attachments/${att.id}"
            zip.putNextEntry(ZipEntry(entryPath))
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            mediaStore.openDecryptingStream(att).use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read == -1) break
                    digest.update(buf, 0, read)
                    zip.write(buf, 0, read)
                    written += read
                }
            }
            zip.closeEntry()
            manifestEntries.add(
                linkedMapOf("path" to entryPath, "size" to written, "sha256" to digest.digest().toHex()),
            )
        }

        val manifestObj = linkedMapOf<String, Any?>(
            "formatVersion" to MYNOTE_PACKAGE_FORMAT_VERSION,
            "appVersion" to appVersion,
            "scope" to scopeLabel,
            "exportedAt" to System.currentTimeMillis(),
            "folderCount" to scopeData.folders.size,
            "noteCount" to scopeData.notes.size,
            "attachmentCount" to scopeData.attachments.size,
            "entries" to manifestEntries,
        )
        val manifestBytes = StrictJson.stringify(manifestObj).toByteArray(Charsets.UTF_8)
        zip.putNextEntry(ZipEntry("manifest.json"))
        zip.write(manifestBytes)
        zip.closeEntry()
    }

    private fun renderMarkdown(
        note: NoteEntity,
        attMap: Map<String, AttachmentEntity>,
        relPrefix: String,
    ): String = buildString {
        if (note.title.isNotBlank()) {
            append("# ").append(note.title).append("\n\n")
        }
        for (block in note.document.blocks) {
            when (block) {
                is TextBlock -> {
                    val content = buildString {
                        for (run in block.runs) {
                            var seg = run.text
                            if (seg.isEmpty()) continue
                            if (!block.style.isHeading) {
                                if (run.style.bold && run.style.italic) seg = "***$seg***"
                                else if (run.style.bold) seg = "**$seg**"
                                else if (run.style.italic) seg = "*$seg*"
                            }
                            append(seg)
                        }
                    }
                    when (block.style) {
                        ParagraphStyle.H1 -> append("# ").append(content).append("\n\n")
                        ParagraphStyle.H2 -> append("## ").append(content).append("\n\n")
                        ParagraphStyle.H3 -> append("### ").append(content).append("\n\n")
                        ParagraphStyle.BULLET -> append("- ").append(content).append("\n")
                        ParagraphStyle.TASK -> append(if (block.checked) "- [x] " else "- [ ] ").append(content).append("\n")
                        ParagraphStyle.PARAGRAPH -> append(content).append("\n\n")
                    }
                }
                is MediaBlock -> {
                    val att = attMap[block.attachmentId]
                    val ext = if (att != null) extensionFromNameOrMime(att.originalName, att.mimeType, att.kind) else ""
                    val path = "$relPrefix${block.attachmentId}$ext"
                    when (block.kind) {
                        MediaKind.PHOTO -> append("![").append(block.fileName.ifBlank { "图片" }).append("](").append(path).append(")\n\n")
                        MediaKind.VIDEO -> append("[视频：").append(block.fileName.ifBlank { "视频" }).append("](").append(path).append(")\n\n")
                        MediaKind.AUDIO -> append("[音频：").append(block.fileName.ifBlank { "音频" }).append("](").append(path).append(")\n\n")
                    }
                }
                is TableBlock -> {
                    block.rows.forEachIndexed { rIdx, row ->
                        append("| ")
                        append(row.joinToString(" | ") { it.plainText.replace("\n", " ").replace("|", "\\|") })
                        append(" |\n")
                        if (rIdx == 0) {
                            append("| ")
                            append(row.joinToString(" | ") { "---" })
                            append(" |\n")
                        }
                    }
                    append("\n")
                }
            }
        }
    }

    companion object {
        private const val MAX_ZIP_ENTRIES = 50_000

        fun computeFolderDigest(f: PackageFolderPayload): String =
            sha256OfBytes("${f.parentId.orEmpty()}\u0000${f.name}".toByteArray(Charsets.UTF_8))

        fun computeNoteDigest(
            n: PackageNotePayload,
            attMap: Map<String, PackageAttachmentPayload>,
        ): String {
            val attDigests = n.document.attachmentIds().distinct().sorted()
                .joinToString(",") { "$it:${attMap[it]?.sha256.orEmpty()}" }
            val canonical = buildString {
                append(n.folderId.orEmpty()).append('\u0000')
                append(n.title).append('\u0000')
                append(if (n.pinned) "1" else "0").append('\u0000')
                append(DocumentJsonCodec.encode(n.document)).append('\u0000')
                append(attDigests)
            }
            return sha256OfBytes(canonical.toByteArray(Charsets.UTF_8))
        }

        fun sha256OfBytes(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

        fun sha256OfStream(input: InputStream): String {
            val digest = MessageDigest.getInstance("SHA-256")
            input.use { stream ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val read = stream.read(buf)
                    if (read == -1) break
                    digest.update(buf, 0, read)
                }
            }
            return digest.digest().toHex()
        }

        fun sanitizePathSegment(raw: String): String {
            val cleaned = raw.trim()
                .replace(Regex("[/\\\\:*?\"<>|\\p{Cntrl}]"), "_")
                .trim('.', ' ')
                .take(60)
            return cleaned.ifEmpty { "无标题笔记" }
        }

        fun extensionFromNameOrMime(name: String, mime: String, kind: MediaKind): String {
            val dot = name.lastIndexOf('.')
            if (dot in 1 until name.length - 1) {
                val ext = name.substring(dot).lowercase()
                if (ext.length <= 6 && ext.all { it == '.' || it.isLetterOrDigit() }) return ext
            }
            return when {
                mime.contains("png") -> ".png"
                mime.contains("webp") -> ".webp"
                mime.contains("gif") -> ".gif"
                mime.contains("jpeg") || mime.contains("jpg") -> ".jpg"
                mime.contains("mp4") -> if (kind == MediaKind.AUDIO) ".m4a" else ".mp4"
                mime.contains("webm") -> ".webm"
                mime.contains("mpeg") -> ".mp3"
                mime.contains("ogg") -> ".ogg"
                kind == MediaKind.PHOTO -> ".jpg"
                kind == MediaKind.VIDEO -> ".mp4"
                else -> ".m4a"
            }
        }
    }
}
