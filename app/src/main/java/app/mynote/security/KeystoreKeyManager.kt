package app.mynote.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 设备级密钥不可用异常（如密钥失效或损坏）。调用方须停止打开旧库，提示通过完整迁移包恢复。
 */
class KeyUnavailableException(message: String, cause: Throwable? = null) :
    RuntimeException(message, cause)

/**
 * 本机密钥材料：数据库加密密钥与附件流式加密主密钥。
 */
data class LocalKeyMaterial(
    val databaseKey: ByteArray,
    val attachmentMasterKey: ByteArray,
) {
    fun databasePassphrase(): ByteArray = databaseKey.toHexString().toByteArray(Charsets.UTF_8)

    private fun ByteArray.toHexString(): String = joinToString("") { "%02x".format(it) }
}

/**
 * Android Keystore 保护的本机密钥管理器。
 * 不将明文密钥写入 SharedPreferences、日志或备份规则允许的目录。
 */
class KeystoreKeyManager(context: Context) {

    private val appContext = context.applicationContext
    private val metaDir = File(appContext.filesDir, "keystore_meta").apply { mkdirs() }
    private val wrappedKeyFile = File(metaDir, "keys.v1.enc")
    private val secureRandom = SecureRandom()

    @Synchronized
    fun getOrCreateKeyMaterial(): LocalKeyMaterial {
        val dbExists = appContext.getDatabasePath("mynote_encrypted.db").exists()
        if (wrappedKeyFile.exists()) {
            return unwrapKeys()
        }
        if (dbExists) {
            throw KeyUnavailableException("检测到已有加密数据库，但本机密钥文件缺失。请勿覆盖数据，建议通过 .mynote 完整迁移包恢复。")
        }
        val dbKey = ByteArray(32).also(secureRandom::nextBytes)
        val attKey = ByteArray(32).also(secureRandom::nextBytes)
        wrapAndPersistKeys(dbKey, attKey)
        return LocalKeyMaterial(databaseKey = dbKey, attachmentMasterKey = attKey)
    }

    private fun unwrapKeys(): LocalKeyMaterial {
        try {
            val masterKey = getExistingKeystoreKey()
                ?: throw KeyUnavailableException("Android Keystore 根密钥丢失，无法解密本地数据。请从 .mynote 完整包恢复。")
            val blob = wrappedKeyFile.readBytes()
            if (blob.size < 1 + 12 + 64 + 16) {
                throw KeyUnavailableException("本机密钥文件已损坏。")
            }
            val version = blob[0].toInt()
            if (version != 1) {
                throw KeyUnavailableException("不支持的本机密钥文件版本：$version")
            }
            val iv = blob.copyOfRange(1, 13)
            val cipherText = blob.copyOfRange(13, blob.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, masterKey, GCMParameterSpec(128, iv))
            cipher.updateAAD(AAD)
            val plain = cipher.doFinal(cipherText)
            if (plain.size != 64) {
                throw KeyUnavailableException("解密后的密钥长度异常。")
            }
            return LocalKeyMaterial(
                databaseKey = plain.copyOfRange(0, 32),
                attachmentMasterKey = plain.copyOfRange(32, 64),
            )
        } catch (e: KeyUnavailableException) {
            throw e
        } catch (e: Exception) {
            throw KeyUnavailableException("无法解密本机密钥材料：${e.message}", e)
        }
    }

    private fun wrapAndPersistKeys(dbKey: ByteArray, attKey: ByteArray) {
        val masterKey = getOrCreateKeystoreKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, masterKey)
        cipher.updateAAD(AAD)
        val plain = ByteArray(64)
        System.arraycopy(dbKey, 0, plain, 0, 32)
        System.arraycopy(attKey, 0, plain, 32, 32)
        val encrypted = cipher.doFinal(plain)
        plain.fill(0)

        val iv = cipher.iv
        val output = ByteArray(1 + iv.size + encrypted.size)
        output[0] = 1
        System.arraycopy(iv, 0, output, 1, iv.size)
        System.arraycopy(encrypted, 0, output, 1 + iv.size, encrypted.size)

        val tmp = File(metaDir, "keys.v1.enc.tmp")
        tmp.writeBytes(output)
        if (!tmp.renameTo(wrappedKeyFile)) {
            wrappedKeyFile.writeBytes(output)
            tmp.delete()
        }
    }

    private fun getExistingKeystoreKey(): SecretKey? {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return ks.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun getOrCreateKeystoreKey(): SecretKey {
        getExistingKeystoreKey()?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "mynote_master_kek_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private val AAD = "MYNOTE_LOCAL_KEYS_V1".toByteArray(Charsets.UTF_8)
    }
}
