package app.mynote.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import app.mynote.data.AttachmentEntity
import app.mynote.data.NoteRepository
import app.mynote.document.MediaKind
import app.mynote.security.StreamingAttachmentCipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel
import java.util.UUID

/**
 * 私有加密媒体存储。
 * - 所有原件和缩略图仅保存在应用私有目录，绝不写入系统相册或公共媒体库。
 * - 通过 Tink 流式认证加密落盘，支持先写暂存区再原子移入并登记数据库。
 * - 视频/音频播放通过自定义 SeekableByteChannel 直接解密流，无整段明文临时文件。
 */
class PrivateMediaStore(
    context: Context,
    private val cipher: StreamingAttachmentCipher,
    private val repository: NoteRepository,
) {
    private val appContext = context.applicationContext
    val attachmentsDir: File = File(appContext.filesDir, "attachments").apply { mkdirs() }
    val thumbnailsDir: File = File(appContext.filesDir, "thumbnails").apply { mkdirs() }
    val stagingDir: File = File(appContext.filesDir, "staging").apply { mkdirs() }
    val exportsDir: File = File(appContext.filesDir, "exports").apply { mkdirs() }

    /**
     * 从系统 URI（照片选择器 / 文档选择器）导入媒体，保留原始字节不重编码。
     */
    suspend fun importFromUri(uri: Uri, kind: MediaKind): AttachmentEntity = withContext(Dispatchers.IO) {
        val resolver = appContext.contentResolver
        val (displayName, mimeType) = queryUriMeta(uri, kind)
        val input = resolver.openInputStream(uri)
            ?: throw IllegalStateException("无法读取所选文件，请重试。")
        input.use { stream ->
            importFromStream(
                source = stream,
                kind = kind,
                originalName = displayName,
                mimeType = mimeType,
            )
        }
    }

    /**
     * 从本地私有临时采集文件导入媒体（拍照/录像/录音），入库成功后删除临时原文件。
     */
    suspend fun importAndDeleteTempFile(
        tempFile: File,
        kind: MediaKind,
        originalName: String,
        mimeType: String,
    ): AttachmentEntity = withContext(Dispatchers.IO) {
        try {
            tempFile.inputStream().use { stream ->
                importFromStream(
                    source = stream,
                    kind = kind,
                    originalName = originalName,
                    mimeType = mimeType,
                )
            }
        } finally {
            tempFile.delete()
        }
    }

    /**
     * 通用流式加密入库方法（同时用于导入 .mynote 附件，使用新机本地密钥重新加密）。
     */
    suspend fun importFromStream(
        source: InputStream,
        kind: MediaKind,
        originalName: String,
        mimeType: String,
        attachmentId: String = UUID.randomUUID().toString(),
        expectedSha256: String? = null,
    ): AttachmentEntity = withContext(Dispatchers.IO) {
        val storageName = "${UUID.randomUUID()}.enc"
        val stagingFile = File(stagingDir, "$storageName.part")
        val targetFile = File(attachmentsDir, storageName)
        val aad = attachmentAad(attachmentId)
        repository.recordPendingFileOp(storageName, "WRITE")
        try {
            val digest = cipher.encryptToFile(source, stagingFile, aad)
            if (expectedSha256 != null && !digest.sha256Hex.equals(expectedSha256, ignoreCase = true)) {
                throw IllegalStateException("附件校验摘要不匹配：$originalName")
            }
            if (!stagingFile.renameTo(targetFile)) {
                stagingFile.copyTo(targetFile, overwrite = true)
                stagingFile.delete()
            }
            val meta = extractMetadataAndThumbnail(targetFile, attachmentId, kind)
            val entity = AttachmentEntity(
                id = attachmentId,
                kind = kind,
                originalName = originalName.ifBlank { defaultNameFor(kind) },
                mimeType = mimeType.ifBlank { defaultMimeFor(kind) },
                byteSize = digest.byteSize,
                sha256 = digest.sha256Hex,
                width = meta.width,
                height = meta.height,
                durationMs = meta.durationMs,
                storageName = storageName,
                createdAt = System.currentTimeMillis(),
            )
            repository.registerAttachment(entity)
            entity
        } catch (e: Throwable) {
            stagingFile.delete()
            targetFile.delete()
            File(thumbnailsDir, "$attachmentId.thumb.enc").delete()
            throw e
        }
    }

    /**
     * 为 .mynote 导入暂存附件（写入文件与 pending 日志，但不提前提交数据库）。
     */
    fun stageEncryptedAttachmentFromStream(
        source: InputStream,
        attachmentId: String,
        expectedSha256: String,
    ): StagedAttachmentFile {
        val storageName = "${UUID.randomUUID()}.enc"
        val stagingFile = File(stagingDir, "$storageName.part")
        val targetFile = File(attachmentsDir, storageName)
        val aad = attachmentAad(attachmentId)
        return try {
            val digest = cipher.encryptToFile(source, stagingFile, aad)
            if (!digest.sha256Hex.equals(expectedSha256, ignoreCase = true)) {
                throw IllegalStateException("导入附件完整性校验失败：$attachmentId")
            }
            if (!stagingFile.renameTo(targetFile)) {
                stagingFile.copyTo(targetFile, overwrite = true)
                stagingFile.delete()
            }
            StagedAttachmentFile(
                attachmentId = attachmentId,
                storageName = storageName,
                byteSize = digest.byteSize,
                sha256 = digest.sha256Hex,
            )
        } catch (e: Throwable) {
            stagingFile.delete()
            targetFile.delete()
            throw e
        }
    }

    fun encryptedFileFor(attachment: AttachmentEntity): File =
        File(attachmentsDir, attachment.storageName)

    fun openDecryptingStream(attachment: AttachmentEntity): InputStream =
        cipher.newDecryptingStream(encryptedFileFor(attachment).inputStream(), attachmentAad(attachment.id))

    fun openSeekableChannel(attachment: AttachmentEntity): SeekableByteChannel =
        cipher.openSeekableDecryptingChannel(encryptedFileFor(attachment), attachmentAad(attachment.id))

    fun createTempCaptureFile(extension: String): File =
        File(stagingDir, "capture_${UUID.randomUUID()}.$extension")

    /**
     * 读取附件加密缩略图（若不存在则按需解码生成）。
     */
    suspend fun loadThumbnailBitmap(attachment: AttachmentEntity, maxEdgePx: Int = 512): Bitmap? =
        withContext(Dispatchers.IO) {
            val thumbFile = File(thumbnailsDir, "${attachment.id}.thumb.enc")
            val thumbAad = thumbnailAad(attachment.id)
            if (thumbFile.exists()) {
                runCatching {
                    val bytes = cipher.decryptFileBytes(thumbFile, thumbAad)
                    return@withContext BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }
            }
            val bitmap = when (attachment.kind) {
                MediaKind.PHOTO -> decodePhotoBitmap(attachment, maxEdgePx)
                MediaKind.VIDEO -> extractVideoFrame(attachment, maxEdgePx)
                MediaKind.AUDIO -> null
            } ?: return@withContext null

            runCatching {
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
                cipher.encryptToFile(ByteArrayInputStream(out.toByteArray()), thumbFile, thumbAad)
            }
            bitmap
        }

    /**
     * 解码等比例缩放后的图片原件（原件不压缩，仅在内存按显示尺寸下采样）。
     */
    suspend fun loadFullPhotoBitmap(attachment: AttachmentEntity, maxEdgePx: Int = 2048): Bitmap? =
        withContext(Dispatchers.IO) {
            if (attachment.kind != MediaKind.PHOTO) return@withContext null
            decodePhotoBitmap(attachment, maxEdgePx)
        }

    /**
     * 按笔记正文容器的目标宽度解码高清图片，避免竖长截图因仅按长边限幅被过度下采样而模糊。
     */
    suspend fun loadInlinePhotoBitmap(
        attachment: AttachmentEntity,
        targetWidthPx: Int,
        maxEdgePx: Int = MAX_INLINE_BITMAP_EDGE_PX,
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (attachment.kind != MediaKind.PHOTO) return@withContext null
        val file = encryptedFileFor(attachment)
        if (!file.exists()) return@withContext null
        runCatching {
            val bytes = cipher.decryptFileBytes(file, attachmentAad(attachment.id))
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

            val orientation = runCatching {
                ExifInterface(ByteArrayInputStream(bytes))
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
            val swapped = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
                orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
                orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
                orientation == ExifInterface.ORIENTATION_TRANSVERSE
            val effectiveWidth = if (swapped) bounds.outHeight else bounds.outWidth
            val effectiveHeight = if (swapped) bounds.outWidth else bounds.outHeight

            val sample = calculateDisplaySampleSize(
                width = effectiveWidth,
                height = effectiveHeight,
                targetWidthPx = targetWidthPx.coerceAtLeast(1),
                maxEdgePx = maxEdgePx,
                maxPixels = MAX_INLINE_BITMAP_PIXELS,
            )
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return@withContext null
            rotateBitmapIfNeeded(raw, orientation)
        }.getOrNull()
    }

    fun cleanupOldExports(maxAgeMs: Long = 24L * 60L * 60L * 1000L) {
        val now = System.currentTimeMillis()
        exportsDir.listFiles()?.forEach { file ->
            if (file.isFile && now - file.lastModified() > maxAgeMs) {
                file.delete()
            }
        }
    }

    private fun decodePhotoBitmap(attachment: AttachmentEntity, maxEdgePx: Int): Bitmap? {
        val file = encryptedFileFor(attachment)
        if (!file.exists()) return null
        return runCatching {
            val bytes = cipher.decryptFileBytes(file, attachmentAad(attachment.id))
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val sample = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxEdgePx)
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
            val orientation = runCatching {
                ExifInterface(ByteArrayInputStream(bytes))
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
            rotateBitmapIfNeeded(raw, orientation)
        }.getOrNull()
    }

    private fun extractVideoFrame(attachment: AttachmentEntity, maxEdgePx: Int): Bitmap? {
        val file = encryptedFileFor(attachment)
        if (!file.exists()) return null
        val retriever = MediaMetadataRetriever()
        val channel = runCatching { openSeekableChannel(attachment) }.getOrNull() ?: return null
        return try {
            retriever.setDataSource(ChannelMediaDataSource(channel, attachment.byteSize))
            val frame = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return null
            scaleDownIfNeeded(frame, maxEdgePx)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
            runCatching { channel.close() }
        }
    }

    private fun extractMetadataAndThumbnail(
        encryptedFile: File,
        attachmentId: String,
        kind: MediaKind,
    ): ExtractedMeta {
        return when (kind) {
            MediaKind.PHOTO -> {
                runCatching {
                    val bytes = cipher.decryptFileBytes(encryptedFile, attachmentAad(attachmentId))
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    val sample = calculateInSampleSize(opts.outWidth, opts.outHeight, 512)
                    val thumb = BitmapFactory.decodeByteArray(
                        bytes,
                        0,
                        bytes.size,
                        BitmapFactory.Options().apply { inSampleSize = sample },
                    )
                    if (thumb != null) {
                        val orientation = runCatching {
                            ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                                ExifInterface.TAG_ORIENTATION,
                                ExifInterface.ORIENTATION_NORMAL,
                            )
                        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
                        val rotated = rotateBitmapIfNeeded(thumb, orientation)
                        val out = ByteArrayOutputStream()
                        rotated.compress(Bitmap.CompressFormat.JPEG, 82, out)
                        cipher.encryptToFile(
                            ByteArrayInputStream(out.toByteArray()),
                            File(thumbnailsDir, "$attachmentId.thumb.enc"),
                            thumbnailAad(attachmentId),
                        )
                        return ExtractedMeta(width = rotated.width, height = rotated.height)
                    }
                    ExtractedMeta(width = opts.outWidth.coerceAtLeast(0), height = opts.outHeight.coerceAtLeast(0))
                }.getOrDefault(ExtractedMeta())
            }
            MediaKind.VIDEO, MediaKind.AUDIO -> {
                val retriever = MediaMetadataRetriever()
                val channel = runCatching {
                    cipher.openSeekableDecryptingChannel(encryptedFile, attachmentAad(attachmentId))
                }.getOrNull() ?: return ExtractedMeta()
                try {
                    val size = channel.size()
                    retriever.setDataSource(ChannelMediaDataSource(channel, size))
                    val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L
                    val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        ?.toIntOrNull() ?: 0
                    val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                        ?.toIntOrNull() ?: 0
                    if (kind == MediaKind.VIDEO) {
                        val frame = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        if (frame != null) {
                            val scaled = scaleDownIfNeeded(frame, 512)
                            val out = ByteArrayOutputStream()
                            scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
                            cipher.encryptToFile(
                                ByteArrayInputStream(out.toByteArray()),
                                File(thumbnailsDir, "$attachmentId.thumb.enc"),
                                thumbnailAad(attachmentId),
                            )
                        }
                    }
                    ExtractedMeta(width = w, height = h, durationMs = dur)
                } catch (_: Throwable) {
                    ExtractedMeta()
                } finally {
                    runCatching { retriever.release() }
                    runCatching { channel.close() }
                }
            }
        }
    }

    private fun queryUriMeta(uri: Uri, kind: MediaKind): Pair<String, String> {
        var name = ""
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) name = c.getString(0).orEmpty()
        }
        val mime = appContext.contentResolver.getType(uri) ?: defaultMimeFor(kind)
        return (name.ifBlank { defaultNameFor(kind) }) to mime
    }

    private fun calculateInSampleSize(width: Int, height: Int, maxEdge: Int): Int {
        var sample = 1
        val largest = maxOf(width, height)
        while (largest / sample > maxEdge) {
            sample *= 2
        }
        return sample.coerceAtLeast(1)
    }

    /**
     * 计算兼顾显示宽度与内存/纹理安全上限的 2 的幂次采样率。
     */
    private fun calculateDisplaySampleSize(
        width: Int,
        height: Int,
        targetWidthPx: Int,
        maxEdgePx: Int,
        maxPixels: Long,
    ): Int {
        var sample = 1
        while (width / (sample * 2) >= targetWidthPx) {
            sample *= 2
        }
        while (
            maxOf(width, height) / sample > maxEdgePx ||
            (width.toLong() / sample) * (height.toLong() / sample) > maxPixels
        ) {
            sample *= 2
        }
        return sample.coerceAtLeast(1)
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val largest = maxOf(bitmap.width, bitmap.height)
        if (largest <= maxEdge || largest <= 0) return bitmap
        val ratio = maxEdge.toFloat() / largest.toFloat()
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1),
            true,
        )
    }

    private fun rotateBitmapIfNeeded(bitmap: Bitmap, orientation: Int): Bitmap {
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return bitmap
        }
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun defaultNameFor(kind: MediaKind): String = when (kind) {
        MediaKind.PHOTO -> "图片.jpg"
        MediaKind.VIDEO -> "视频.mp4"
        MediaKind.AUDIO -> "录音.m4a"
    }

    private fun defaultMimeFor(kind: MediaKind): String = when (kind) {
        MediaKind.PHOTO -> "image/jpeg"
        MediaKind.VIDEO -> "video/mp4"
        MediaKind.AUDIO -> "audio/mp4"
    }

    private data class ExtractedMeta(
        val width: Int = 0,
        val height: Int = 0,
        val durationMs: Long = 0L,
    )

    companion object {
        private const val MAX_INLINE_BITMAP_EDGE_PX = 4096
        private const val MAX_INLINE_BITMAP_PIXELS = 16_000_000L

        fun attachmentAad(attachmentId: String): ByteArray =
            "MYNOTE_ATT_V1:$attachmentId".toByteArray(Charsets.UTF_8)

        fun thumbnailAad(attachmentId: String): ByteArray =
            "MYNOTE_THUMB_V1:$attachmentId".toByteArray(Charsets.UTF_8)
    }
}

data class StagedAttachmentFile(
    val attachmentId: String,
    val storageName: String,
    val byteSize: Long,
    val sha256: String,
)

/**
 * 供 MediaMetadataRetriever 使用的 SeekableByteChannel 适配器（无整文件明文副本）。
 */
private class ChannelMediaDataSource(
    private val channel: SeekableByteChannel,
    private val totalSize: Long,
) : MediaDataSource() {

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= totalSize) return -1
        channel.position(position)
        val bb = ByteBuffer.wrap(buffer, offset, size)
        return channel.read(bb)
    }

    override fun getSize(): Long = totalSize

    override fun close() {
        channel.close()
    }
}

/**
 * 供 Media3 ExoPlayer 使用的加密流式 DataSource，支持拖动进度条随机定位，无明文落盘。
 */
@UnstableApi
class EncryptedAttachmentDataSource(
    private val mediaStore: PrivateMediaStore,
    private val attachment: AttachmentEntity,
) : BaseDataSource(/* isNetwork = */ false) {

    private var channel: SeekableByteChannel? = null
    private var bytesRemaining: Long = C.LENGTH_UNSET.toLong()
    private var currentUri: Uri? = null
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        currentUri = dataSpec.uri
        transferInitializing(dataSpec)
        val ch = mediaStore.openSeekableChannel(attachment)
        channel = ch
        val totalSize = ch.size()
        if (dataSpec.position > totalSize) {
            throw java.io.EOFException("请求偏移超出附件长度")
        }
        ch.position(dataSpec.position)
        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            dataSpec.length
        } else {
            totalSize - dataSpec.position
        }
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val ch = channel ?: return C.RESULT_END_OF_INPUT
        val toRead = if (bytesRemaining == C.LENGTH_UNSET.toLong()) {
            length
        } else {
            minOf(length.toLong(), bytesRemaining).toInt()
        }
        val bb = ByteBuffer.wrap(buffer, offset, toRead)
        val read = ch.read(bb)
        if (read <= 0) return C.RESULT_END_OF_INPUT
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            bytesRemaining -= read
        }
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        currentUri = null
        try {
            channel?.close()
        } finally {
            channel = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }
}
