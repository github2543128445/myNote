package app.mynote.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 加密迁移包信封与 Tink 流式加解密单元测试。
 */
class StreamingCipherTest {

    @Test
    fun passwordEnvelopeRoundTripAndTamperDetection() {
        val dir = Files.createTempDirectory("mynote_crypto_test").toFile()
        try {
            val plain = File(dir, "plain.bin")
            val enc = File(dir, "pack.mynote")
            val dec = File(dir, "dec.bin")

            val payload = ByteArray(150_000) { (it * 31 % 251).toByte() }
            plain.writeBytes(payload)

            val pass = "TestPass#2026".toCharArray()
            PasswordEnvelope.encryptFile(plain, enc, pass, iterations = 10_000)
            assertTrue(PasswordEnvelope.isEncryptedEnvelope(enc))
            assertFalse(PasswordEnvelope.isEncryptedEnvelope(plain))

            // 正确密码解密后字节完全一致
            PasswordEnvelope.decryptFile(enc, dec, "TestPass#2026".toCharArray())
            assertArrayEquals(payload, dec.readBytes())

            // 错误密码拒绝解密且不残留半成品文件
            val wrongOut = File(dir, "wrong.bin")
            var wrongFailed = false
            try {
                PasswordEnvelope.decryptFile(enc, wrongOut, "WrongPass".toCharArray())
            } catch (_: PackageCryptoException) {
                wrongFailed = true
            }
            assertTrue(wrongFailed)
            assertFalse(wrongOut.exists())

            // 篡改密文任意字节拒绝解密
            val tampered = File(dir, "tampered.mynote")
            val encBytes = enc.readBytes()
            encBytes[encBytes.size - 10] = (encBytes[encBytes.size - 10].toInt() xor 0xFF).toByte()
            tampered.writeBytes(encBytes)

            val tamperedOut = File(dir, "tampered_out.bin")
            var tamperFailed = false
            try {
                PasswordEnvelope.decryptFile(tampered, tamperedOut, "TestPass#2026".toCharArray())
            } catch (_: PackageCryptoException) {
                tamperFailed = true
            }
            assertTrue(tamperFailed)
            assertFalse(tamperedOut.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun streamingAttachmentCipherSeekableChannelWorks() {
        val dir = Files.createTempDirectory("mynote_att_test").toFile()
        try {
            val masterKey = ByteArray(32) { (it + 7).toByte() }
            val cipher = StreamingAttachmentCipher(masterKey)
            val data = "Hello myNote 中文加密附件测试 🏔️ ".repeat(4000).toByteArray(Charsets.UTF_8)
            val aad = "MYNOTE_ATT_V1:test-1".toByteArray(Charsets.UTF_8)
            val encFile = File(dir, "att.enc")

            val result = cipher.encryptToFile(data.inputStream(), encFile, aad)
            assertTrue(result.byteSize == data.size.toLong())
            assertTrue(result.sha256Hex.length == 64)

            cipher.openSeekableDecryptingChannel(encFile, aad).use { ch ->
                assertTrue(ch.size() == data.size.toLong())
                val offset = 12345L
                ch.position(offset)
                val buf = java.nio.ByteBuffer.allocate(64)
                val read = ch.read(buf)
                assertTrue(read == 64)
                val expected = data.copyOfRange(offset.toInt(), offset.toInt() + 64)
                assertArrayEquals(expected, buf.array())
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
