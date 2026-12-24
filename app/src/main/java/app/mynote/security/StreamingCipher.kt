package app.mynote.security

import com.google.crypto.tink.subtle.AesGcmHkdfStreaming
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.SeekableByteChannel
import java.nio.file.StandardOpenOption
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * 基于 Google Tink AesGcmHkdfStreaming 的流式认证加密器。
 * 支持任意大小文件的流式加解密及随机位置 SeekableByteChannel 解密（供 Media3 播放大视频/音频）。
 */
class StreamingAttachmentCipher(masterKey: ByteArray) {

    private val streaming = AesGcmHkdfStreaming(
        masterKey,
        "HmacSha256",
        32,
        SEGMENT_SIZE_BYTES,
        0,
    )

    fun newEncryptingStream(destination: OutputStream, associatedData: ByteArray): OutputStream =
        streaming.newEncryptingStream(destination, associatedData)

    fun newDecryptingStream(source: InputStream, associatedData: ByteArray): InputStream =
        streaming.newDecryptingStream(source, associatedData)

    /**
     * 打开支持随机跳转定位（seek）的解密通道，避免将整段大视频解密到磁盘或内存。
     */
    fun openSeekableDecryptingChannel(file: File, associatedData: ByteArray): SeekableByteChannel {
        val rawChannel = FileChannel.open(file.toPath(), StandardOpenOption.READ)
        return try {
            streaming.newSeekableDecryptingChannel(rawChannel, associatedData)
        } catch (e: Throwable) {
            rawChannel.close()
            throw e
        }
    }

    /**
     * 流式加密输入流到目标文件，同时计算原始字节 SHA-256 与长度。
     */
    fun encryptToFile(
        source: InputStream,
        destination: File,
        associatedData: ByteArray,
    ): StreamDigestResult {
        val digest = MessageDigest.getInstance("SHA-256")
        var totalBytes = 0L
        FileOutputStream(destination).use { rawOut ->
            val encOut = streaming.newEncryptingStream(NonClosingOutputStream(rawOut), associatedData)
            val buffer = ByteArray(IO_BUFFER_SIZE)
            while (true) {
                val read = source.read(buffer)
                if (read == -1) break
                if (read > 0) {
                    digest.update(buffer, 0, read)
                    encOut.write(buffer, 0, read)
                    totalBytes += read
                }
            }
            encOut.close()
            rawOut.flush()
            rawOut.fd.sync()
        }
        return StreamDigestResult(
            byteSize = totalBytes,
            sha256Hex = digest.digest().toHex(),
        )
    }

    /**
     * 流式解密文件至目标输出流。
     */
    fun decryptFileTo(
        source: File,
        destination: OutputStream,
        associatedData: ByteArray,
    ): Long {
        var total = 0L
        FileInputStream(source).use { rawIn ->
            streaming.newDecryptingStream(rawIn, associatedData).use { decIn ->
                val buffer = ByteArray(IO_BUFFER_SIZE)
                while (true) {
                    val read = decIn.read(buffer)
                    if (read == -1) break
                    destination.write(buffer, 0, read)
                    total += read
                }
            }
        }
        return total
    }

    fun decryptFileBytes(source: File, associatedData: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        decryptFileTo(source, out, associatedData)
        return out.toByteArray()
    }

    companion object {
        const val SEGMENT_SIZE_BYTES = 1024 * 1024 // 1 MiB
        private const val IO_BUFFER_SIZE = 64 * 1024
    }
}

data class StreamDigestResult(
    val byteSize: Long,
    val sha256Hex: String,
)

/**
 * 迁移包密码错误或文件损坏异常。
 */
class PackageCryptoException(message: String, cause: Throwable? = null) :
    GeneralSecurityException(message, cause)

/**
 * .mynote v1 密码加密信封（与 docs/mynote-format-v1.md 严格对应）。
 * 独立密码经 PBKDF2WithHmacSHA256 派生 256 位密钥，与设备 Keystore 完全无关。
 */
object PasswordEnvelope {
    val MAGIC: ByteArray = "MYNOTE01".toByteArray(Charsets.US_ASCII)
    const val FORMAT_VERSION: Byte = 1
    const val KDF_PBKDF2_SHA256: Byte = 1
    const val CIPHER_AES256_GCM_HKDF_1MB: Byte = 1
    const val DEFAULT_ITERATIONS: Int = 210_000
    const val MAX_ITERATIONS: Int = 1_000_000
    const val SALT_LENGTH: Int = 32
    const val HEADER_SIZE: Int = 8 + 1 + 1 + 4 + 1 + SALT_LENGTH + 1 // 48 bytes

    private val random = SecureRandom()

    fun isEncryptedEnvelope(file: File): Boolean {
        if (!file.exists() || file.length() < HEADER_SIZE) return false
        val magic = ByteArray(MAGIC.size)
        FileInputStream(file).use { input ->
            val read = input.read(magic)
            return read == MAGIC.size && magic.contentEquals(MAGIC)
        }
    }

    fun newEncryptingStream(
        destination: OutputStream,
        passphrase: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
    ): OutputStream {
        require(passphrase.isNotEmpty()) { "加密密码不能为空" }
        val safeIterations = iterations.coerceIn(10_000, MAX_ITERATIONS)
        val salt = ByteArray(SALT_LENGTH).also(random::nextBytes)
        val header = buildHeader(safeIterations, salt)
        destination.write(header)
        val derivedKey = deriveKey(passphrase, salt, safeIterations)
        val streaming = StreamingAttachmentCipher(derivedKey)
        return streaming.newEncryptingStream(destination, header)
    }

    fun newDecryptingStream(
        source: InputStream,
        passphrase: CharArray,
    ): InputStream {
        val header = ByteArray(HEADER_SIZE)
        var offset = 0
        while (offset < HEADER_SIZE) {
            val read = source.read(header, offset, HEADER_SIZE - offset)
            if (read == -1) throw PackageCryptoException("加密包头不完整或文件已损坏")
            offset += read
        }
        val parsed = parseHeader(header)
        val derivedKey = deriveKey(passphrase, parsed.salt, parsed.iterations)
        val streaming = StreamingAttachmentCipher(derivedKey)
        return try {
            streaming.newDecryptingStream(source, header)
        } catch (e: Exception) {
            throw PackageCryptoException("密码错误或加密包已损坏", e)
        }
    }

    fun encryptFile(
        plainSource: File,
        encryptedDest: File,
        passphrase: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
    ) {
        FileOutputStream(encryptedDest).use { rawOut ->
            val encOut = newEncryptingStream(NonClosingOutputStream(rawOut), passphrase, iterations)
            FileInputStream(plainSource).use { rawIn ->
                rawIn.copyTo(encOut, bufferSize = 64 * 1024)
            }
            encOut.close()
            rawOut.flush()
            rawOut.fd.sync()
        }
    }

    fun decryptFile(
        encryptedSource: File,
        plainDest: File,
        passphrase: CharArray,
    ) {
        try {
            FileInputStream(encryptedSource).use { rawIn ->
                newDecryptingStream(rawIn, passphrase).use { decIn ->
                    FileOutputStream(plainDest).use { rawOut ->
                        decIn.copyTo(rawOut, bufferSize = 64 * 1024)
                        rawOut.fd.sync()
                    }
                }
            }
        } catch (e: PackageCryptoException) {
            plainDest.delete()
            throw e
        } catch (e: Exception) {
            plainDest.delete()
            throw PackageCryptoException("密码错误或加密包完整性校验失败", e)
        }
    }

    private data class ParsedHeader(
        val iterations: Int,
        val salt: ByteArray,
    )

    private fun buildHeader(iterations: Int, salt: ByteArray): ByteArray {
        val buf = ByteBuffer.allocate(HEADER_SIZE)
        buf.put(MAGIC)
        buf.put(FORMAT_VERSION)
        buf.put(KDF_PBKDF2_SHA256)
        buf.putInt(iterations)
        buf.put(SALT_LENGTH.toByte())
        buf.put(salt)
        buf.put(CIPHER_AES256_GCM_HKDF_1MB)
        return buf.array()
    }

    private fun parseHeader(header: ByteArray): ParsedHeader {
        val buf = ByteBuffer.wrap(header)
        val magic = ByteArray(MAGIC.size)
        buf.get(magic)
        if (!magic.contentEquals(MAGIC)) {
            throw PackageCryptoException("不是有效的 myNote 加密包")
        }
        val version = buf.get()
        if (version != FORMAT_VERSION) {
            throw PackageCryptoException("不支持的加密包版本：$version")
        }
        val kdf = buf.get()
        if (kdf != KDF_PBKDF2_SHA256) {
            throw PackageCryptoException("不支持的密钥派生算法：$kdf")
        }
        val iterations = buf.int
        if (iterations !in 1..MAX_ITERATIONS) {
            throw PackageCryptoException("加密包 KDF 参数超出安全范围：$iterations")
        }
        val saltLen = buf.get().toInt() and 0xFF
        if (saltLen != SALT_LENGTH) {
            throw PackageCryptoException("加密包盐值长度异常：$saltLen")
        }
        val salt = ByteArray(SALT_LENGTH)
        buf.get(salt)
        val cipher = buf.get()
        if (cipher != CIPHER_AES256_GCM_HKDF_1MB) {
            throw PackageCryptoException("不支持的加密算法：$cipher")
        }
        return ParsedHeader(iterations = iterations, salt = salt)
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return try {
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}

/**
 * 阻止 Tink 加密流关闭底层 FileOutputStream，以便在关闭前执行 fd.sync() 落盘。
 */
internal class NonClosingOutputStream(out: OutputStream) : FilterOutputStream(out) {
    override fun write(b: ByteArray, off: Int, len: Int) {
        out.write(b, off, len)
    }

    override fun close() {
        flush()
    }
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
