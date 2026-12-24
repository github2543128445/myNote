package app.mynote.app

import android.app.Application
import app.mynote.BuildConfig
import app.mynote.data.AppPreferences
import app.mynote.data.MyNoteDatabase
import app.mynote.data.NoteRepository
import app.mynote.media.PrivateMediaStore
import app.mynote.security.AppLockManager
import app.mynote.security.KeyUnavailableException
import app.mynote.security.KeystoreKeyManager
import app.mynote.security.StreamingAttachmentCipher
import app.mynote.transfer.MyNotePackageManager
import java.io.File

/**
 * 应用级依赖容器。
 * 若本机密钥失效，记录 [startupError] 并阻止打开数据库，避免静默覆盖旧数据。
 */
class AppContainer(application: Application) {
    val preferences = AppPreferences(application)
    val appLockManager = AppLockManager(
        context = application,
        initiallyEnabled = preferences.state.value.appLockEnabled,
    )

    val startupError: String?
    val repository: NoteRepository?
    val mediaStore: PrivateMediaStore?
    val packageManager: MyNotePackageManager?

    init {
        var error: String? = null
        var repo: NoteRepository? = null
        var media: PrivateMediaStore? = null
        var pkg: MyNotePackageManager? = null
        try {
            val keyManager = KeystoreKeyManager(application)
            val keyMaterial = keyManager.getOrCreateKeyMaterial()
            val db = MyNoteDatabase(application, keyMaterial.databasePassphrase())
            val attDir = File(application.filesDir, "attachments").apply { mkdirs() }
            val stagingDir = File(application.filesDir, "staging").apply { mkdirs() }
            val cipher = StreamingAttachmentCipher(keyMaterial.attachmentMasterKey)
            val r = NoteRepository(db, attDir, stagingDir)
            val m = PrivateMediaStore(application, cipher, r)
            val p = MyNotePackageManager(r, m, BuildConfig.VERSION_NAME)
            repo = r
            media = m
            pkg = p
        } catch (e: KeyUnavailableException) {
            error = e.message ?: "本机加密密钥不可用，无法打开本地笔记。"
        } catch (e: Throwable) {
            error = "初始化加密存储失败：${e.message ?: e::class.java.simpleName}"
        }
        startupError = error
        repository = repo
        mediaStore = media
        packageManager = pkg
    }
}

/**
 * myNote Application 入口。
 */
class MyNoteApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
