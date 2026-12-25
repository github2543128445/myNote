package app.mynote.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import app.mynote.data.AttachmentEntity
import app.mynote.data.BreadcrumbItem
import app.mynote.data.FolderEntity
import app.mynote.data.FolderItemUi
import app.mynote.data.NoteEntity
import app.mynote.data.NoteItemUi
import app.mynote.data.RepositoryConstraintException
import app.mynote.data.SortField
import app.mynote.document.DocumentBlock
import app.mynote.document.DocumentEditorEngine
import app.mynote.document.MediaBlock
import app.mynote.document.MediaKind
import app.mynote.document.NoteDocument
import app.mynote.document.TableBlock
import app.mynote.document.TextBlock
import app.mynote.document.UndoRedoStack
import app.mynote.editor.groupDocumentSections
import app.mynote.security.LockState
import app.mynote.security.PackageCryptoException
import app.mynote.transfer.ExportFormat
import app.mynote.transfer.ExportResult
import app.mynote.transfer.ImportPlan
import app.mynote.ui.components.MyNoteToast
import app.mynote.ui.editor.EditorFocusRequest
import app.mynote.ui.editor.EditorScreen
import app.mynote.ui.home.HomeScreen
import app.mynote.ui.lock.LockScreenOverlay
import app.mynote.ui.lock.StorageErrorScreen
import app.mynote.ui.media.EncryptedMediaPlayerSheet
import app.mynote.ui.media.FullPhotoViewerOverlay
import app.mynote.ui.media.PrivateAudioRecorderSheet
import app.mynote.ui.media.PrivateCameraCaptureOverlay
import app.mynote.ui.settings.ConfirmTrashDialog
import app.mynote.ui.settings.ExportCompleteSheet
import app.mynote.ui.settings.ExportOptionsSheet
import app.mynote.ui.settings.FolderNameDialog
import app.mynote.ui.settings.ImportPasswordDialog
import app.mynote.ui.settings.ImportPreviewSheet
import app.mynote.ui.settings.MoveTargetSheet
import app.mynote.ui.settings.PrivacyInfoSheet
import app.mynote.ui.settings.SettingsSheet
import app.mynote.ui.theme.MyNoteTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * 编辑器草稿快照（支持撤销/重做与有序自动保存）。
 */
data class EditorDraftSnapshot(
    val title: String,
    val document: NoteDocument,
)

/**
 * 退出笔记后恢复列表位置的请求。
 * 未修改且排序索引未变时精确恢复进入前位置；已修改/新建/换位时滚到以该笔记为顶的新位置。
 */
private data class ExitRestoreRequest(
    val noteId: String,
    val wasModified: Boolean,
    val entryScrollIndex: Int,
    val entryScrollOffset: Int,
    val entryNoteListIndex: Int,
    val minReloadNonce: Long,
)

/**
 * 切换目录后恢复该目录滚动位置的请求（防止退出子文件夹时被 Compose 锚定到「笔记」分区头）。
 */
private data class FolderScrollRestoreRequest(
    val index: Int,
    val offset: Int,
    val minReloadNonce: Long,
)

/**
 * myNote 单 Activity 承载入口。
 * 继承 FragmentActivity 以接入 AndroidX BiometricPrompt。
 */
class MainActivity : FragmentActivity() {

    private lateinit var container: AppContainer
    private var suppressNextStopLock = false
    private var pendingAutoUnlock = false
    private var awaitFocusForAutoUnlock = false
    private val showManualLockUi = mutableStateOf(false)
    private val lockStatusMessageState = mutableStateOf<String?>(null)

    // 外部系统选择器挂起的结果回调（若应用已锁定，必须等解锁后再处理！）
    private var pendingMediaUriResult: Pair<Uri, MediaKind>? = null
    private var pendingImportUri: Uri? = null
    private var pendingSaveUri: Uri? = null
    private var pendingExportForSave: ExportResult? = null
    private var pendingCaptureAfterPermission: MediaKind? = null

    private val externalResultTick = mutableLongStateOf(0L)
    private var onPermissionGrantedAction: ((MediaKind) -> Unit)? = null
    private var onToastCallback: ((String) -> Unit)? = null

    private val pickPhotoLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            pendingMediaUriResult = uri to MediaKind.PHOTO
            externalResultTick.longValue++
        }
    }

    private val pickVideoLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            pendingMediaUriResult = uri to MediaKind.VIDEO
            externalResultTick.longValue++
        }
    }

    private val pickAudioLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            pendingMediaUriResult = uri to MediaKind.AUDIO
            externalResultTick.longValue++
        }
    }

    private val openPackageLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            pendingImportUri = uri
            externalResultTick.longValue++
        }
    }

    private val createDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("*/*"),
    ) { uri ->
        if (uri != null) {
            pendingSaveUri = uri
            externalResultTick.longValue++
        }
    }

    private val requestCameraPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val kind = pendingCaptureAfterPermission
        pendingCaptureAfterPermission = null
        if (granted && kind != null) {
            onPermissionGrantedAction?.invoke(kind)
        } else if (!granted) {
            onToastCallback?.invoke("未授予相机权限，不影响纯文字笔记。")
        }
    }

    private val requestAudioPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val kind = pendingCaptureAfterPermission
        pendingCaptureAfterPermission = null
        if (granted && kind != null) {
            onPermissionGrantedAction?.invoke(kind)
        } else if (!granted) {
            onToastCallback?.invoke("未授予麦克风权限，不影响纯文字笔记。")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        container = (application as MyNoteApplication).container

        if (savedInstanceState != null) {
            pendingAutoUnlock = savedInstanceState.getBoolean(KEY_PENDING_AUTO_UNLOCK, false)
            showManualLockUi.value = savedInstanceState.getBoolean(KEY_SHOW_MANUAL_LOCK_UI, false)
            lockStatusMessageState.value = savedInstanceState.getString(KEY_LOCK_STATUS_MESSAGE)
        } else if (container.appLockManager.isEnabled) {
            pendingAutoUnlock = true
            showManualLockUi.value = false
            lockStatusMessageState.value = null
        }

        // API 33+ 禁止系统在最近任务截取内容预览，但允许解锁后用户主动截屏！
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setRecentsScreenshotEnabled(false)
        }

        enableEdgeToEdge()
        setContent {
            val prefs by container.preferences.state.collectAsState()
            val lockState by container.appLockManager.state.collectAsState()
            MyNoteTheme(themeMode = prefs.themeMode) {
                val err = container.startupError
                if (err != null || container.repository == null || container.mediaStore == null || container.packageManager == null) {
                    StorageErrorScreen(message = err ?: "本地存储未初始化。")
                } else {
                    MyNoteRootApp(
                        activity = this,
                        container = container,
                        lockState = lockState,
                        showManualLockUi = showManualLockUi.value,
                        lockStatusMessage = lockStatusMessageState.value,
                        onManualUnlockClick = { triggerUnlockPrompt() },
                        externalResultTick = externalResultTick.longValue,
                        consumePendingMedia = {
                            val item = pendingMediaUriResult
                            pendingMediaUriResult = null
                            item
                        },
                        consumePendingImportUri = {
                            val item = pendingImportUri
                            pendingImportUri = null
                            item
                        },
                        consumePendingSave = {
                            val uri = pendingSaveUri
                            val exp = pendingExportForSave
                            pendingSaveUri = null
                            pendingExportForSave = null
                            if (uri != null && exp != null) uri to exp else null
                        },
                        launchPickMedia = { kind -> launchMediaPicker(kind) },
                        launchCaptureMedia = { kind, onGranted ->
                            onPermissionGrantedAction = onGranted
                            checkPermissionAndCapture(kind)
                        },
                        launchOpenPackage = {
                            openPackageLauncher.launch(arrayOf("*/*"))
                        },
                        launchSaveExport = { exp ->
                            pendingExportForSave = exp
                            createDocumentLauncher.launch(exp.displayFileName)
                        },
                        launchShareExport = { exp -> shareExportFile(exp) },
                        registerToast = { onToastCallback = it },
                        authenticateLock = { title, subtitle, onSuccess, onFail ->
                            suppressNextStopLock = true
                            container.appLockManager.authenticate(
                                activity = this,
                                title = title,
                                subtitle = subtitle,
                                onSuccess = {
                                    suppressNextStopLock = false
                                    onSuccess()
                                },
                                onFailure = { msg, _ ->
                                    suppressNextStopLock = false
                                    onFail(msg)
                                },
                            )
                        },
                    )
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_PENDING_AUTO_UNLOCK, pendingAutoUnlock)
        outState.putBoolean(KEY_SHOW_MANUAL_LOCK_UI, showManualLockUi.value)
        outState.putString(KEY_LOCK_STATUS_MESSAGE, lockStatusMessageState.value)
    }

    override fun onResume() {
        super.onResume()
        if (pendingAutoUnlock) {
            window.decorView.post { tryAutoPromptUnlock() }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && awaitFocusForAutoUnlock && pendingAutoUnlock) {
            tryAutoPromptUnlock()
        }
    }

    override fun onStop() {
        super.onStop()
        // 真正进入后台立即上锁（忽略屏幕旋转等配置重建及系统验证弹窗自身）
        if (!isChangingConfigurations && !suppressNextStopLock && container.appLockManager.isEnabled) {
            container.appLockManager.lockImmediately()
            pendingAutoUnlock = true
            awaitFocusForAutoUnlock = false
            showManualLockUi.value = false
            lockStatusMessageState.value = null
        }
    }

    private fun tryAutoPromptUnlock() {
        if (!pendingAutoUnlock) return
        if (!container.appLockManager.isEnabled) {
            pendingAutoUnlock = false
            awaitFocusForAutoUnlock = false
            return
        }
        if (container.appLockManager.state.value != LockState.LOCKED) {
            return
        }
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            return
        }
        if (!window.decorView.hasWindowFocus()) {
            awaitFocusForAutoUnlock = true
            return
        }
        // 先消费自动唤起标记，防止全屏系统凭据页引发 onStop/onResume 导致死循环弹窗。
        pendingAutoUnlock = false
        awaitFocusForAutoUnlock = false
        showManualLockUi.value = false
        lockStatusMessageState.value = null
        triggerUnlockPrompt()
    }

    private fun triggerUnlockPrompt() {
        lockStatusMessageState.value = null
        suppressNextStopLock = true
        container.appLockManager.authenticate(
            activity = this,
            title = "解锁 myNote",
            subtitle = "请验证指纹或系统锁屏凭据",
            onSuccess = {
                suppressNextStopLock = false
                showManualLockUi.value = false
                lockStatusMessageState.value = null
            },
            onFailure = { msg, isSystemCanceled ->
                suppressNextStopLock = false
                // 切到后台/息屏导致的系统取消：下次回到前台重新自动唤起，不展示手动解锁页。
                if (isSystemCanceled && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    pendingAutoUnlock = true
                    showManualLockUi.value = false
                    lockStatusMessageState.value = null
                } else {
                    showManualLockUi.value = true
                    lockStatusMessageState.value = msg ?: "已取消验证，应用保持锁定。"
                }
            },
        )
    }

    companion object {
        private const val KEY_PENDING_AUTO_UNLOCK = "pending_auto_unlock"
        private const val KEY_SHOW_MANUAL_LOCK_UI = "show_manual_lock_ui"
        private const val KEY_LOCK_STATUS_MESSAGE = "lock_status_message"
    }

    private fun launchMediaPicker(kind: MediaKind) {
        when (kind) {
            MediaKind.PHOTO -> pickPhotoLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
            MediaKind.VIDEO -> pickVideoLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly),
            )
            MediaKind.AUDIO -> pickAudioLauncher.launch(arrayOf("audio/*"))
        }
    }

    private fun checkPermissionAndCapture(kind: MediaKind) {
        val (perm, launcher) = if (kind == MediaKind.AUDIO) {
            Manifest.permission.RECORD_AUDIO to requestAudioPermission
        } else {
            Manifest.permission.CAMERA to requestCameraPermission
        }
        if (ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) {
            onPermissionGrantedAction?.invoke(kind)
        } else {
            pendingCaptureAfterPermission = kind
            launcher.launch(perm)
        }
    }

    private fun shareExportFile(result: ExportResult) {
        val uri = FileProvider.getUriForFile(
            this,
            "$packageName.fileprovider",
            result.file,
        )
        val mime = if (result.format == ExportFormat.MARKDOWN_ZIP) "application/zip" else "application/octet-stream"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, result.displayFileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "分享 ${result.displayFileName}"))
    }
}

@Composable
private fun MyNoteRootApp(
    activity: MainActivity,
    container: AppContainer,
    lockState: LockState,
    showManualLockUi: Boolean,
    lockStatusMessage: String?,
    onManualUnlockClick: () -> Unit,
    externalResultTick: Long,
    consumePendingMedia: () -> Pair<Uri, MediaKind>?,
    consumePendingImportUri: () -> Uri?,
    consumePendingSave: () -> Pair<Uri, ExportResult>?,
    launchPickMedia: (MediaKind) -> Unit,
    launchCaptureMedia: (MediaKind, (MediaKind) -> Unit) -> Unit,
    launchOpenPackage: () -> Unit,
    launchSaveExport: (ExportResult) -> Unit,
    launchShareExport: (ExportResult) -> Unit,
    registerToast: ((String) -> Unit) -> Unit,
    authenticateLock: (String, String, () -> Unit, (String?) -> Unit) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val repository = container.repository!!
    val mediaStore = container.mediaStore!!
    val packageManager = container.packageManager!!
    val prefs by container.preferences.state.collectAsState()
    val changeVersion by repository.changeVersion.collectAsState()

    val isLocked = lockState == LockState.LOCKED || lockState == LockState.AUTHENTICATING

    // Toast 提示
    var toastMsg by remember { mutableStateOf<String?>(null) }
    var toastNonce by remember { mutableLongStateOf(0L) }
    fun showToast(msg: String) {
        toastMsg = msg
        toastNonce++
    }
    LaunchedEffect(Unit) { registerToast(::showToast) }
    LaunchedEffect(toastNonce) {
        if (toastMsg != null) {
            delay(2200L)
            toastMsg = null
        }
    }

    // 启动维护（清理过期回收站与残留暂存文件）
    LaunchedEffect(Unit) {
        repository.performMaintenance()
        mediaStore.cleanupOldExports()
    }

    // 导航与列表状态（按目录记录滚动位置，避免进出子文件夹时跳到「笔记」分区头）
    val homeListState = rememberLazyListState()
    val folderScrollPositions = remember { mutableMapOf<String, Pair<Int, Int>>() }
    var pendingFolderScrollRestore by remember { mutableStateOf<FolderScrollRestoreRequest?>(null) }
    var homeReloadNonce by remember { mutableLongStateOf(0L) }
    var entryScrollIndex by remember { mutableLongStateOf(0L) }
    var entryScrollOffset by remember { mutableLongStateOf(0L) }
    var entryNoteListIndex by remember { mutableLongStateOf(-1L) }
    var noteModifiedDuringSession by remember { mutableStateOf(false) }
    var pendingExitRestore by remember { mutableStateOf<ExitRestoreRequest?>(null) }

    var currentFolderId by remember { mutableStateOf<String?>(null) }

    fun navigateToFolder(targetFolderId: String?) {
        val currentKey = currentFolderId ?: "__root__"
        folderScrollPositions[currentKey] =
            homeListState.firstVisibleItemIndex to homeListState.firstVisibleItemScrollOffset
        val targetKey = targetFolderId ?: "__root__"
        val saved = folderScrollPositions[targetKey] ?: (0 to 0)
        pendingFolderScrollRestore = FolderScrollRestoreRequest(
            index = saved.first,
            offset = saved.second,
            minReloadNonce = homeReloadNonce + 1,
        )
        currentFolderId = targetFolderId
    }
    var isTrashMode by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf<String?>(null) }
    var breadcrumbs by remember { mutableStateOf(listOf(BreadcrumbItem(null, "全部"))) }
    var folders by remember { mutableStateOf<List<FolderItemUi>>(emptyList()) }
    var notes by remember { mutableStateOf<List<NoteItemUi>>(emptyList()) }
    val attachmentsCache = remember { mutableStateMapOf<String, AttachmentEntity>() }

    // 多选状态
    var selecting by remember { mutableStateOf(false) }
    var selectedFolderIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedNoteIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    // 编辑器状态
    var editingNoteId by remember { mutableStateOf<String?>(null) }
    var editingIsNew by remember { mutableStateOf(false) }
    var editingPinned by remember { mutableStateOf(false) }
    var editingCreatedAt by remember { mutableLongStateOf(0L) }
    var editingUpdatedAt by remember { mutableLongStateOf(0L) }
    var editingRevision by remember { mutableLongStateOf(0L) }
    var draftDirty by remember { mutableStateOf(false) }
    var draftTitle by remember { mutableStateOf("") }
    var draftDocument by remember { mutableStateOf(NoteDocument.empty()) }
    var saveErrorMessage by remember { mutableStateOf<String?>(null) }
    var undoStack by remember { mutableStateOf(UndoRedoStack(EditorDraftSnapshot("", NoteDocument.empty()))) }
    var undoTick by remember { mutableLongStateOf(0L) }
    var focusRequestNonce by remember { mutableLongStateOf(0L) }
    var pendingFocusRequest by remember { mutableStateOf<EditorFocusRequest?>(null) }

    // 弹层与采集/预览状态
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var folderDialogError by remember { mutableStateOf<String?>(null) }
    var renamingFolder by remember { mutableStateOf<FolderEntity?>(null) }
    var renameFolderDialogError by remember { mutableStateOf<String?>(null) }
    var showTrashConfirm by remember { mutableStateOf(false) }
    var showMoveSheet by remember { mutableStateOf(false) }
    var moveTargetFolderId by remember { mutableStateOf<String?>(null) }
    var moveBreadcrumbs by remember { mutableStateOf(listOf(BreadcrumbItem(null, "全部"))) }
    var moveChildFolders by remember { mutableStateOf<List<FolderEntity>>(emptyList()) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showPrivacySheet by remember { mutableStateOf(false) }

    var pendingInsertAfterBlockId by remember { mutableStateOf<String?>(null) }
    var captureOverlayKind by remember { mutableStateOf<MediaKind?>(null) }
    var previewAttachment by remember { mutableStateOf<AttachmentEntity?>(null) }

    // 导出与导入状态
    var exportScopeTitle by remember { mutableStateOf("导出全部") }
    var exportScopeData by remember { mutableStateOf<app.mynote.data.ExportScopeData?>(null) }
    var isExporting by remember { mutableStateOf(false) }
    var exportResult by remember { mutableStateOf<ExportResult?>(null) }

    var stagedImportFile by remember { mutableStateOf<File?>(null) }
    var showImportPasswordDialog by remember { mutableStateOf(false) }
    var importPasswordError by remember { mutableStateOf<String?>(null) }
    var importPlan by remember { mutableStateOf<ImportPlan?>(null) }
    var isImporting by remember { mutableStateOf(false) }

    // 刷新首页数据
    LaunchedEffect(currentFolderId, isTrashMode, searchQuery, prefs.sortField, prefs.sortAscending, changeVersion) {
        when {
            isTrashMode -> {
                val snap = repository.loadTrashContent()
                folders = snap.folders
                notes = snap.notes
            }
            searchQuery != null -> {
                val snap = repository.search(currentFolderId, searchQuery.orEmpty())
                folders = snap.folders
                notes = snap.notes
            }
            else -> {
                val snap = repository.loadDirectoryContent(currentFolderId, prefs.sortField, prefs.sortAscending)
                breadcrumbs = snap.breadcrumbs
                folders = snap.folders
                notes = snap.notes
            }
        }
        val mediaIds = notes.mapNotNull { it.displayInfo.firstMedia?.attachmentId }.distinct()
        val missing = mediaIds.filter { it !in attachmentsCache }
        if (missing.isNotEmpty()) {
            repository.getAttachments(missing).forEach { attachmentsCache[it.id] = it }
        }
        homeReloadNonce++
    }

    // 退出编辑页回到列表后，等待最新排序数据就绪，再恢复位置或滚至以该笔记为顶的新位置
    LaunchedEffect(editingNoteId, homeReloadNonce, pendingExitRestore) {
        if (editingNoteId != null) return@LaunchedEffect
        val req = pendingExitRestore ?: return@LaunchedEffect
        if (homeReloadNonce < req.minReloadNonce) return@LaunchedEffect
        if (folders.isEmpty() && notes.isEmpty()) {
            pendingExitRestore = null
            return@LaunchedEffect
        }
        val newListIdx = notes.indexOfFirst { it.note.id == req.noteId }
        val shouldRestoreExact = (!req.wasModified && newListIdx == req.entryNoteListIndex) || newListIdx < 0
        if (shouldRestoreExact) {
            homeListState.scrollToItem(req.entryScrollIndex, req.entryScrollOffset)
        } else {
            val folderRows = if (folders.isNotEmpty()) (folders.size + 1) / 2 else 0
            val headerOffset = 1
            val noteRowOffset = if (prefs.isGrid && !isTrashMode) newListIdx / 2 else newListIdx
            val targetItemIdx = folderRows + headerOffset + noteRowOffset
            homeListState.scrollToItem(targetItemIdx, 0)
        }
        pendingExitRestore = null
    }

    // 切换目录加载完成后恢复目标目录自身滚动位置（根目录/上级目录回到进入文件夹前的位置）
    LaunchedEffect(homeReloadNonce, pendingFolderScrollRestore) {
        val req = pendingFolderScrollRestore ?: return@LaunchedEffect
        if (homeReloadNonce < req.minReloadNonce) return@LaunchedEffect
        if (folders.isNotEmpty() || notes.isNotEmpty()) {
            homeListState.scrollToItem(req.index, req.offset)
        }
        pendingFolderScrollRestore = null
    }

    // 刷新移动目标目录
    LaunchedEffect(showMoveSheet, moveTargetFolderId, changeVersion) {
        if (!showMoveSheet) return@LaunchedEffect
        val snap = repository.loadDirectoryContent(moveTargetFolderId, SortField.MODIFIED, false)
        moveBreadcrumbs = snap.breadcrumbs
        moveChildFolders = snap.folders.map { it.folder }.filter { it.id !in selectedFolderIds }
    }

    // 保存当前笔记的有序写入函数
    suspend fun flushCurrentDraft(touchUpdatedAt: Boolean = true): Boolean {
        val nid = editingNoteId ?: return true
        val targetRev = editingRevision
        return try {
            val saved = repository.saveNote(
                id = nid,
                folderId = currentFolderId,
                title = draftTitle,
                document = draftDocument,
                pinned = editingPinned,
                expectedMinRevision = targetRev,
                createdAt = editingCreatedAt,
                touchUpdatedAt = touchUpdatedAt,
            )
            if (saved != null) {
                editingRevision = saved.revision
                editingUpdatedAt = saved.updatedAt
                editingIsNew = false
            }
            draftDirty = false
            saveErrorMessage = null
            true
        } catch (e: Throwable) {
            saveErrorMessage = e.message ?: "磁盘写入失败"
            false
        }
    }

    // 自动防抖保存（仅在内容实际变更时触发，绝不因打开/选字/滚动改写时间）
    LaunchedEffect(editingNoteId, draftTitle, draftDocument, draftDirty) {
        if (editingNoteId != null && draftDirty) {
            delay(600L)
            flushCurrentDraft(touchUpdatedAt = true)
        }
    }

    fun pushDraftSnapshot(newTitle: String, newDoc: NoteDocument, coalesceKey: String? = null) {
        draftTitle = newTitle
        draftDocument = newDoc
        draftDirty = true
        noteModifiedDuringSession = true
        undoStack.push(EditorDraftSnapshot(newTitle, newDoc), coalesceKey)
        undoTick++
    }

    fun insertMediaAttachment(att: AttachmentEntity) {
        attachmentsCache[att.id] = att
        val afterId = pendingInsertAfterBlockId
        val afterIdx = draftDocument.blocks.indexOfFirst { it.id == afterId }
            .takeIf { it >= 0 } ?: draftDocument.blocks.lastIndex
        val mediaBlock = MediaBlock(
            kind = att.kind,
            attachmentId = att.id,
            fileName = att.originalName,
            mimeType = att.mimeType,
            durationMs = att.durationMs,
            width = att.width,
            height = att.height,
        )
        val (updatedDoc, nextTextIdx) = DocumentEditorEngine.insertBlockAfter(draftDocument, afterIdx, mediaBlock)
        pushDraftSnapshot(draftTitle, updatedDoc)
        updatedDoc.blocks.getOrNull(nextTextIdx)?.id?.let { nextId ->
            focusRequestNonce++
            pendingFocusRequest = EditorFocusRequest(blockId = nextId, atEnd = false, nonce = focusRequestNonce)
        }
        showToast("已插入${when (att.kind) { MediaKind.PHOTO -> "图片"; MediaKind.VIDEO -> "视频"; MediaKind.AUDIO -> "音频" }}")
    }

    // 处理外部系统选择器返回结果（仅在未锁定时执行！）
    LaunchedEffect(externalResultTick, isLocked) {
        if (isLocked) return@LaunchedEffect
        consumePendingMedia()?.let { (uri, kind) ->
            scope.launch {
                runCatching { mediaStore.importFromUri(uri, kind) }
                    .onSuccess { insertMediaAttachment(it) }
                    .onFailure { showToast("导入附件失败：${it.message ?: "请重试"}") }
            }
        }
        consumePendingImportUri()?.let { uri ->
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        val input = activity.contentResolver.openInputStream(uri)
                            ?: throw IllegalStateException("无法读取所选文件")
                        input.use { packageManager.copyUriToStaging(it) }
                    }
                }.onSuccess { file ->
                    stagedImportFile?.delete()
                    stagedImportFile = file
                    if (packageManager.isEncryptedPackage(file)) {
                        importPasswordError = null
                        showImportPasswordDialog = true
                    } else {
                        runCatching { packageManager.inspectAndPlanImport(file, null) }
                            .onSuccess { importPlan = it }
                            .onFailure {
                                file.delete()
                                stagedImportFile = null
                                showToast("无法读取迁移包：${it.message ?: "文件已损坏"}")
                            }
                    }
                }.onFailure {
                    showToast("读取迁移包失败：${it.message ?: "请重试"}")
                }
            }
        }
        consumePendingSave()?.let { (uri, exp) ->
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        val out = activity.contentResolver.openOutputStream(uri)
                            ?: throw IllegalStateException("目标位置拒绝写入")
                        out.use { exp.file.inputStream().use { input -> input.copyTo(it) } }
                    }
                }.onSuccess {
                    showToast("已保存到本机：${exp.displayFileName}")
                }.onFailure {
                    showToast("保存失败：${it.message ?: "请检查剩余空间"}")
                }
            }
        }
    }

    fun openNoteById(noteId: String) {
        // 先记录进入前的滚动位置与列表序号，退出时据此精准恢复或定位新位置
        entryScrollIndex = homeListState.firstVisibleItemIndex.toLong()
        entryScrollOffset = homeListState.firstVisibleItemScrollOffset.toLong()
        entryNoteListIndex = notes.indexOfFirst { it.note.id == noteId }.toLong()
        noteModifiedDuringSession = false
        scope.launch {
            val entity = repository.getNote(noteId) ?: return@launch
            val attIds = entity.document.attachmentIds()
            if (attIds.isNotEmpty()) {
                repository.getAttachments(attIds).forEach { attachmentsCache[it.id] = it }
            }
            editingNoteId = entity.id
            editingIsNew = false
            editingPinned = entity.pinned
            editingCreatedAt = entity.createdAt
            editingUpdatedAt = entity.updatedAt
            editingRevision = entity.revision
            draftTitle = entity.title
            draftDocument = entity.document
            draftDirty = false
            saveErrorMessage = null
            undoStack = UndoRedoStack(EditorDraftSnapshot(entity.title, entity.document))
            undoTick++
            pendingFocusRequest = null
        }
    }

    fun startNewNote() {
        entryScrollIndex = homeListState.firstVisibleItemIndex.toLong()
        entryScrollOffset = homeListState.firstVisibleItemScrollOffset.toLong()
        entryNoteListIndex = -1L
        noteModifiedDuringSession = false
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val emptyDoc = NoteDocument.empty()
        editingNoteId = id
        editingIsNew = true
        editingPinned = false
        editingCreatedAt = now
        editingUpdatedAt = now
        editingRevision = 0L
        draftTitle = ""
        draftDocument = emptyDoc
        draftDirty = false
        saveErrorMessage = null
        undoStack = UndoRedoStack(EditorDraftSnapshot("", emptyDoc))
        undoTick++
        pendingFocusRequest = null
    }

    fun leaveEditor() {
        scope.launch {
            val exitingId = editingNoteId
            val wasDirty = draftDirty
            val wasModified = noteModifiedDuringSession
            if (draftDirty) {
                val ok = flushCurrentDraft(touchUpdatedAt = true)
                if (!ok) {
                    showToast("保存失败，请重试后再退出")
                    return@launch
                }
            }
            if (exitingId != null) {
                pendingExitRestore = ExitRestoreRequest(
                    noteId = exitingId,
                    wasModified = wasModified,
                    entryScrollIndex = entryScrollIndex.toInt(),
                    entryScrollOffset = entryScrollOffset.toInt(),
                    entryNoteListIndex = entryNoteListIndex.toInt(),
                    minReloadNonce = if (wasDirty) homeReloadNonce + 1 else homeReloadNonce,
                )
            }
            editingNoteId = null
        }
    }

    fun prepareExport(titleLabel: String, folderIds: Collection<String>, noteIds: Collection<String>, exportAll: Boolean) {
        scope.launch {
            if (editingNoteId != null && draftDirty) {
                if (!flushCurrentDraft(touchUpdatedAt = true)) {
                    showToast("当前笔记尚未保存成功，暂不能导出")
                    return@launch
                }
            }
            val data = repository.resolveExportScope(folderIds, noteIds, exportAll)
            exportScopeTitle = titleLabel
            exportScopeData = data
        }
    }

    fun handleBackPress() {
        when {
            isLocked -> Unit
            previewAttachment != null -> previewAttachment = null
            captureOverlayKind != null -> captureOverlayKind = null
            showPrivacySheet -> showPrivacySheet = false
            showSettingsSheet -> showSettingsSheet = false
            importPlan != null -> { importPlan?.parsed?.cleanup(); importPlan = null; stagedImportFile?.delete(); stagedImportFile = null }
            showImportPasswordDialog -> { showImportPasswordDialog = false; stagedImportFile?.delete(); stagedImportFile = null }
            exportResult != null -> exportResult = null
            exportScopeData != null -> exportScopeData = null
            showMoveSheet -> showMoveSheet = false
            showTrashConfirm -> showTrashConfirm = false
            showCreateFolderDialog -> showCreateFolderDialog = false
            renamingFolder != null -> {
                renamingFolder = null
                renameFolderDialogError = null
            }
            editingNoteId != null -> leaveEditor()
            selecting -> {
                selecting = false
                selectedFolderIds = emptySet()
                selectedNoteIds = emptySet()
            }
            isTrashMode -> {
                isTrashMode = false
                val saved = folderScrollPositions[currentFolderId ?: "__root__"] ?: (0 to 0)
                pendingFolderScrollRestore = FolderScrollRestoreRequest(
                    index = saved.first,
                    offset = saved.second,
                    minReloadNonce = homeReloadNonce + 1,
                )
            }
            searchQuery != null -> searchQuery = null
            currentFolderId != null -> {
                val parentIdx = (breadcrumbs.size - 2).coerceAtLeast(0)
                navigateToFolder(breadcrumbs.getOrNull(parentIdx)?.folderId)
            }
        }
    }

    BackHandler(
        enabled = isLocked || previewAttachment != null || captureOverlayKind != null ||
            showPrivacySheet || showSettingsSheet || importPlan != null ||
            showImportPasswordDialog || exportResult != null || exportScopeData != null ||
            showMoveSheet || showTrashConfirm || showCreateFolderDialog || renamingFolder != null ||
            editingNoteId != null || selecting || isTrashMode || searchQuery != null ||
            currentFolderId != null,
    ) { handleBackPress() }

    Box(modifier = Modifier.fillMaxSize()) {
        if (editingNoteId != null) {
            // undoTick 用于触发 Compose 重组以刷新撤销/重做按钮状态
            val canUndo = remember(undoTick) { undoStack.canUndo }
            val canRedo = remember(undoTick) { undoStack.canRedo }
            EditorScreen(
                noteId = editingNoteId!!,
                title = draftTitle,
                document = draftDocument,
                pinned = editingPinned,
                updatedAt = editingUpdatedAt,
                isNewBlankNote = editingIsNew,
                canUndo = canUndo,
                canRedo = canRedo,
                saveErrorMessage = saveErrorMessage,
                attachmentsMap = attachmentsCache,
                mediaStore = mediaStore,
                onBack = ::leaveEditor,
                onTitleChange = { newTitle ->
                    pushDraftSnapshot(newTitle, draftDocument, coalesceKey = "title_typing")
                },
                onReplaceTextSection = { sectionKey, newBlocks, coalesceKey ->
                    val sections = groupDocumentSections(draftDocument.blocks)
                    val rebuilt = mutableListOf<DocumentBlock>()
                    for (sec in sections) {
                        if (sec is app.mynote.editor.EditorSection.TextGroup && sec.key == sectionKey) {
                            rebuilt.addAll(newBlocks)
                        } else {
                            when (sec) {
                                is app.mynote.editor.EditorSection.TextGroup -> rebuilt.addAll(sec.blocks)
                                is app.mynote.editor.EditorSection.MediaItem -> rebuilt.add(sec.block)
                                is app.mynote.editor.EditorSection.TableItem -> rebuilt.add(sec.block)
                            }
                        }
                    }
                    pushDraftSnapshot(draftTitle, draftDocument.copy(blocks = rebuilt), coalesceKey = coalesceKey)
                },
                onUndo = {
                    undoStack.undo()?.let { snap ->
                        draftTitle = snap.title
                        draftDocument = snap.document
                        draftDirty = true
                        undoTick++
                    }
                },
                onRedo = {
                    undoStack.redo()?.let { snap ->
                        draftTitle = snap.title
                        draftDocument = snap.document
                        draftDirty = true
                        undoTick++
                    }
                },
                onRetrySave = {
                    scope.launch { flushCurrentDraft(touchUpdatedAt = true) }
                },
                onTogglePin = {
                    editingPinned = !editingPinned
                    noteModifiedDuringSession = true
                    val nid = editingNoteId ?: return@EditorScreen
                    scope.launch {
                        if (!editingIsNew) repository.setNotePinned(nid, editingPinned)
                        showToast(if (editingPinned) "已置顶" else "已取消置顶")
                    }
                },
                onMoveNote = {
                    scope.launch {
                        if (!flushCurrentDraft(touchUpdatedAt = false) || editingIsNew) {
                            showToast("当前笔记为空")
                            return@launch
                        }
                        selectedFolderIds = emptySet()
                        selectedNoteIds = setOf(editingNoteId!!)
                        moveTargetFolderId = null
                        showMoveSheet = true
                    }
                },
                onExportNote = {
                    val nid = editingNoteId ?: return@EditorScreen
                    prepareExport("导出当前笔记", emptyList(), listOf(nid), exportAll = false)
                },
                onDeleteNote = {
                    scope.launch {
                        if (draftDirty && !flushCurrentDraft(touchUpdatedAt = false)) return@launch
                        if (editingIsNew) {
                            editingNoteId = null
                            return@launch
                        }
                        selectedFolderIds = emptySet()
                        selectedNoteIds = setOf(editingNoteId!!)
                        showTrashConfirm = true
                    }
                },
                onFontSizeDragEnd = { undoStack.breakCoalesce() },
                onUpdateTableCell = { tableId, row, col, text ->
                    pushDraftSnapshot(
                        draftTitle,
                        DocumentEditorEngine.updateTableCell(draftDocument, tableId, row, col, text),
                        coalesceKey = "cell_${tableId}_${row}_$col",
                    )
                },
                onAddTableRowAfter = { tableId, row ->
                    pushDraftSnapshot(draftTitle, DocumentEditorEngine.addTableRowAfter(draftDocument, tableId, row))
                },
                onAddTableColumnAfter = { tableId, col ->
                    pushDraftSnapshot(draftTitle, DocumentEditorEngine.addTableColumnAfter(draftDocument, tableId, col))
                },
                onDeleteTableRow = { tableId, row ->
                    pushDraftSnapshot(draftTitle, DocumentEditorEngine.deleteTableRow(draftDocument, tableId, row))
                },
                onDeleteTableColumn = { tableId, col ->
                    pushDraftSnapshot(draftTitle, DocumentEditorEngine.deleteTableColumn(draftDocument, tableId, col))
                },
                onDeleteTable = { tableId ->
                    val target = DocumentEditorEngine.findBlockDeleteFocusTarget(draftDocument, tableId)
                    val updated = DocumentEditorEngine.deleteBlock(draftDocument, tableId)
                    pushDraftSnapshot(draftTitle, updated)
                    target?.let {
                        focusRequestNonce++
                        pendingFocusRequest = EditorFocusRequest(blockId = it.blockId, atEnd = it.atEnd, nonce = focusRequestNonce)
                    }
                },
                onDeleteBlock = { blockId ->
                    val target = DocumentEditorEngine.findBlockDeleteFocusTarget(draftDocument, blockId)
                    val updated = DocumentEditorEngine.deleteBlock(draftDocument, blockId)
                    pushDraftSnapshot(draftTitle, updated)
                    target?.let {
                        focusRequestNonce++
                        pendingFocusRequest = EditorFocusRequest(blockId = it.blockId, atEnd = it.atEnd, nonce = focusRequestNonce)
                    }
                },
                focusRequest = pendingFocusRequest,
                onFocusRequestConsumed = { nonce ->
                    if (pendingFocusRequest?.nonce == nonce) {
                        pendingFocusRequest = null
                    }
                },
                onInsertTable = { afterId, rows, cols ->
                    val afterIdx = draftDocument.blocks.indexOfFirst { it.id == afterId }
                        .takeIf { it >= 0 } ?: draftDocument.blocks.lastIndex
                    val table = TableBlock.create(rows, cols)
                    val (updated, nextTextIdx) = DocumentEditorEngine.insertBlockAfter(draftDocument, afterIdx, table)
                    pushDraftSnapshot(draftTitle, updated)
                    updated.blocks.getOrNull(nextTextIdx)?.id?.let { nextId ->
                        focusRequestNonce++
                        pendingFocusRequest = EditorFocusRequest(blockId = nextId, atEnd = false, nonce = focusRequestNonce)
                    }
                },
                onRequestPickMedia = { kind, afterId ->
                    pendingInsertAfterBlockId = afterId
                    launchPickMedia(kind)
                },
                onRequestCaptureMedia = { kind, afterId ->
                    pendingInsertAfterBlockId = afterId
                    launchCaptureMedia(kind) { grantedKind ->
                        captureOverlayKind = grantedKind
                    }
                },
                onPreviewMedia = { att -> previewAttachment = att },
            )
        } else {
            HomeScreen(
                listState = homeListState,
                breadcrumbs = breadcrumbs,
                folders = folders,
                notes = notes,
                thumbnailCache = attachmentsCache,
                mediaStore = mediaStore,
                isTrashMode = isTrashMode,
                searchQuery = searchQuery,
                isGrid = prefs.isGrid,
                sortField = prefs.sortField,
                sortAscending = prefs.sortAscending,
                selecting = selecting,
                selectedFolderIds = selectedFolderIds,
                selectedNoteIds = selectedNoteIds,
                onBackClick = ::handleBackPress,
                onNavigateFolder = ::navigateToFolder,
                onOpenNote = ::openNoteById,
                onCreateNote = ::startNewNote,
                onCreateFolder = {
                    folderDialogError = null
                    showCreateFolderDialog = true
                },
                onSearchToggle = {
                    searchQuery = if (searchQuery == null) "" else null
                },
                onSearchQueryChange = { searchQuery = it },
                onSearchClear = { searchQuery = "" },
                onToggleSelectMode = {
                    selecting = !selecting
                    selectedFolderIds = emptySet()
                    selectedNoteIds = emptySet()
                },
                onToggleSelectAll = {
                    val allF = folders.map { it.folder.id }.toSet()
                    val allN = notes.map { it.note.id }.toSet()
                    val isAll = selectedFolderIds.size == allF.size && selectedNoteIds.size == allN.size && allF.size + allN.size > 0
                    if (isAll) {
                        selectedFolderIds = emptySet()
                        selectedNoteIds = emptySet()
                    } else {
                        selectedFolderIds = allF
                        selectedNoteIds = allN
                    }
                },
                onToggleFolderSelection = { id ->
                    selectedFolderIds = if (id in selectedFolderIds) selectedFolderIds - id else selectedFolderIds + id
                },
                onToggleNoteSelection = { id ->
                    selectedNoteIds = if (id in selectedNoteIds) selectedNoteIds - id else selectedNoteIds + id
                },
                onEnterSelectionWithFolder = { id ->
                    selecting = true
                    selectedFolderIds = setOf(id)
                    selectedNoteIds = emptySet()
                },
                onEnterSelectionWithNote = { id ->
                    selecting = true
                    selectedFolderIds = emptySet()
                    selectedNoteIds = setOf(id)
                },
                onDragDropMove = { isFolder, srcId, targetFolderId ->
                    scope.launch {
                        runCatching {
                            repository.moveItems(
                                folderIds = if (isFolder) listOf(srcId) else emptyList(),
                                noteIds = if (isFolder) emptyList() else listOf(srcId),
                                targetFolderId = targetFolderId,
                            )
                        }.onSuccess {
                            val name = folders.firstOrNull { it.folder.id == targetFolderId }?.folder?.name ?: "目标目录"
                            showToast("已移动到「$name」")
                        }.onFailure {
                            showToast(it.message ?: "无法移动到该目录")
                        }
                    }
                },
                onMoveSelected = {
                    moveTargetFolderId = null
                    showMoveSheet = true
                },
                onRenameSelectedFolder = {
                    val fid = selectedFolderIds.singleOrNull() ?: return@HomeScreen
                    val target = folders.firstOrNull { it.folder.id == fid }?.folder ?: return@HomeScreen
                    renameFolderDialogError = null
                    renamingFolder = target
                },
                onRenameCurrentFolder = { folderId, rawName, onSuccess, onError ->
                    scope.launch {
                        try {
                            repository.renameFolder(folderId, rawName)
                            onSuccess()
                            showToast("已重命名为「${rawName.trim()}」")
                        } catch (e: RepositoryConstraintException) {
                            onError(e.message ?: "重命名失败")
                        }
                    }
                },
                onExportSelected = {
                    prepareExport("导出所选", selectedFolderIds, selectedNoteIds, exportAll = false)
                },
                onDeleteSelected = {
                    showTrashConfirm = true
                },
                onOpenImport = { launchOpenPackage() },
                onExportAll = {
                    prepareExport("导出全部", emptyList(), emptyList(), exportAll = true)
                },
                onOpenTrash = {
                    val currentKey = currentFolderId ?: "__root__"
                    folderScrollPositions[currentKey] =
                        homeListState.firstVisibleItemIndex to homeListState.firstVisibleItemScrollOffset
                    isTrashMode = true
                },
                onOpenSettings = { showSettingsSheet = true },
                onSetGrid = { container.preferences.setGrid(it) },
                onToggleSort = { container.preferences.toggleSort(it) },
                onRestoreFolder = { fid ->
                    scope.launch {
                        runCatching { repository.restoreFolder(fid) }
                            .onSuccess { showToast("已恢复文件夹") }
                            .onFailure { showToast(it.message ?: "恢复失败") }
                    }
                },
                onRestoreNote = { nid ->
                    scope.launch {
                        repository.restoreNote(nid)
                        showToast("已恢复笔记")
                    }
                },
                onPurgeFolder = { fid ->
                    scope.launch {
                        repository.purgeFolder(fid)
                        showToast("已彻底删除")
                    }
                },
                onPurgeNote = { nid ->
                    scope.launch {
                        repository.purgeNote(nid)
                        showToast("已彻底删除")
                    }
                },
            )
        }

        // 弹层：新建文件夹
        if (showCreateFolderDialog) {
            FolderNameDialog(
                title = "新建文件夹",
                errorMessage = folderDialogError,
                onConfirm = { rawName ->
                    scope.launch {
                        try {
                            repository.createFolder(currentFolderId, rawName)
                            showCreateFolderDialog = false
                            folderDialogError = null
                        } catch (e: RepositoryConstraintException) {
                            folderDialogError = e.message
                        }
                    }
                },
                onDismiss = { showCreateFolderDialog = false },
            )
        }

        // 弹层：重命名文件夹
        renamingFolder?.let { target ->
            FolderNameDialog(
                title = "重命名文件夹",
                initialName = target.name,
                errorMessage = renameFolderDialogError,
                onConfirm = { rawName ->
                    scope.launch {
                        try {
                            repository.renameFolder(target.id, rawName)
                            renamingFolder = null
                            renameFolderDialogError = null
                            selecting = false
                            selectedFolderIds = emptySet()
                            selectedNoteIds = emptySet()
                            showToast("已重命名为「${rawName.trim()}」")
                        } catch (e: RepositoryConstraintException) {
                            renameFolderDialogError = e.message
                        }
                    }
                },
                onDismiss = {
                    renamingFolder = null
                    renameFolderDialogError = null
                },
            )
        }

        // 弹层：移入最近删除确认
        if (showTrashConfirm) {
            ConfirmTrashDialog(
                count = selectedFolderIds.size + selectedNoteIds.size,
                hasFolders = selectedFolderIds.isNotEmpty(),
                onConfirm = {
                    showTrashConfirm = false
                    scope.launch {
                        repository.moveToTrash(selectedFolderIds, selectedNoteIds)
                        selectedFolderIds = emptySet()
                        selectedNoteIds = emptySet()
                        selecting = false
                        editingNoteId = null
                        showToast("已移至最近删除")
                    }
                },
                onDismiss = { showTrashConfirm = false },
            )
        }

        // 弹层：移动目标路径
        if (showMoveSheet) {
            MoveTargetSheet(
                breadcrumbs = moveBreadcrumbs,
                childFolders = moveChildFolders,
                onNavigate = { fid -> moveTargetFolderId = fid },
                onConfirmMove = {
                    scope.launch {
                        runCatching {
                            repository.moveItems(selectedFolderIds, selectedNoteIds, moveTargetFolderId)
                        }.onSuccess {
                            val label = moveBreadcrumbs.lastOrNull()?.label ?: "全部"
                            showMoveSheet = false
                            selecting = false
                            selectedFolderIds = emptySet()
                            selectedNoteIds = emptySet()
                            showToast("已移动到「$label」")
                        }.onFailure {
                            showToast(it.message ?: "移动失败")
                        }
                    }
                },
                onDismiss = { showMoveSheet = false },
            )
        }

        // 弹层：设置与隐私
        if (showSettingsSheet) {
            SettingsSheet(
                themeMode = prefs.themeMode,
                appLockEnabled = prefs.appLockEnabled,
                onSetThemeMode = { container.preferences.setThemeMode(it) },
                onToggleAppLock = { enable ->
                    if (!container.appLockManager.canAuthenticate()) {
                        showToast(container.appLockManager.unavailableReason())
                    } else {
                        authenticateLock(
                            if (enable) "开启应用锁" else "关闭应用锁",
                            "请验证指纹或系统锁屏凭据",
                            {
                                container.appLockManager.setEnabledAfterAuth(enable)
                                container.preferences.setAppLockEnabled(enable)
                                showToast(if (enable) "已开启应用锁" else "已关闭应用锁")
                            },
                            { err -> if (err != null) showToast(err) },
                        )
                    }
                },
                onOpenPrivacy = {
                    showSettingsSheet = false
                    showPrivacySheet = true
                },
                onDismiss = { showSettingsSheet = false },
            )
        }

        if (showPrivacySheet) {
            PrivacyInfoSheet(onDismiss = { showPrivacySheet = false })
        }

        // 弹层：导出选项 & 导出完成
        exportScopeData?.let { data ->
            ExportOptionsSheet(
                title = exportScopeTitle,
                noteCount = data.notes.size,
                folderCount = data.folders.size,
                attachmentCount = data.attachments.size,
                isExporting = isExporting,
                onExport = { fmt, pass ->
                    isExporting = true
                    scope.launch {
                        runCatching {
                            when (fmt) {
                                ExportFormat.MYNOTE_FULL -> packageManager.exportFullPackage(
                                    scopeData = data,
                                    scopeLabel = if (exportScopeTitle == "导出全部") "all" else "selection",
                                    passphrase = pass,
                                )
                                ExportFormat.MARKDOWN_ZIP -> packageManager.exportMarkdownZip(data)
                            }
                        }.onSuccess { result ->
                            exportScopeData = null
                            exportResult = result
                        }.onFailure {
                            showToast("导出失败：${it.message ?: "请检查剩余空间"}")
                        }
                        isExporting = false
                    }
                },
                onDismiss = { exportScopeData = null },
            )
        }

        exportResult?.let { res ->
            ExportCompleteSheet(
                result = res,
                onSaveToDevice = { launchSaveExport(res) },
                onShare = { launchShareExport(res) },
                onDismiss = { exportResult = null },
            )
        }

        // 弹层：导入加密包密码 & 导入预览
        if (showImportPasswordDialog) {
            ImportPasswordDialog(
                errorMessage = importPasswordError,
                onUnlock = { pass ->
                    val file = stagedImportFile ?: return@ImportPasswordDialog
                    scope.launch {
                        runCatching { packageManager.inspectAndPlanImport(file, pass) }
                            .onSuccess { plan ->
                                showImportPasswordDialog = false
                                importPasswordError = null
                                importPlan = plan
                            }
                            .onFailure { err ->
                                importPasswordError = when (err) {
                                    is PackageCryptoException -> "密码错误或迁移包已损坏"
                                    else -> err.message ?: "无法解锁迁移包"
                                }
                            }
                    }
                },
                onDismiss = {
                    showImportPasswordDialog = false
                    stagedImportFile?.delete()
                    stagedImportFile = null
                },
            )
        }

        importPlan?.let { plan ->
            ImportPreviewSheet(
                plan = plan,
                isImporting = isImporting,
                onConfirmImport = { keepBoth ->
                    isImporting = true
                    scope.launch {
                        runCatching { packageManager.commitImport(plan, keepBoth) }
                            .onSuccess { res ->
                                plan.parsed.cleanup()
                                importPlan = null
                                stagedImportFile?.delete()
                                stagedImportFile = null
                                currentFolderId = null
                                searchQuery = null
                                selecting = false
                                showToast("导入完成：新增 ${res.addedNotes} 条笔记、${res.addedFolders} 个文件夹，跳过 ${res.skipped} 项")
                            }
                            .onFailure { err ->
                                showToast("导入失败：${err.message ?: "本机数据未被修改"}")
                            }
                        isImporting = false
                    }
                },
                onDismiss = {
                    plan.parsed.cleanup()
                    importPlan = null
                    stagedImportFile?.delete()
                    stagedImportFile = null
                },
            )
        }

        // 私有相机/录音采集浮层
        captureOverlayKind?.let { kind ->
            if (kind == MediaKind.AUDIO) {
                PrivateAudioRecorderSheet(
                    mediaStore = mediaStore,
                    onCaptured = { file, name, mime ->
                        captureOverlayKind = null
                        scope.launch {
                            runCatching { mediaStore.importAndDeleteTempFile(file, MediaKind.AUDIO, name, mime) }
                                .onSuccess { insertMediaAttachment(it) }
                                .onFailure { showToast("录音入库失败：${it.message}") }
                        }
                    },
                    onDismiss = { captureOverlayKind = null },
                )
            } else {
                PrivateCameraCaptureOverlay(
                    isVideo = kind == MediaKind.VIDEO,
                    mediaStore = mediaStore,
                    onCaptured = { file, name, mime ->
                        captureOverlayKind = null
                        scope.launch {
                            runCatching { mediaStore.importAndDeleteTempFile(file, kind, name, mime) }
                                .onSuccess { insertMediaAttachment(it) }
                                .onFailure { showToast("媒体入库失败：${it.message}") }
                        }
                    },
                    onDismiss = { captureOverlayKind = null },
                )
            }
        }

        // 媒体预览与加密流播放
        previewAttachment?.let { att ->
            if (att.kind == MediaKind.PHOTO) {
                FullPhotoViewerOverlay(
                    attachment = att,
                    mediaStore = mediaStore,
                    onDismiss = { previewAttachment = null },
                )
            } else {
                EncryptedMediaPlayerSheet(
                    attachment = att,
                    mediaStore = mediaStore,
                    isLocked = isLocked,
                    onDismiss = { previewAttachment = null },
                )
            }
        }

        // 最外层隐私锁屏遮罩（高于所有内容与弹层，后台返回绝不闪现正文！）
        if (isLocked) {
            LockScreenOverlay(
                showManualPrompt = showManualLockUi,
                statusMessage = lockStatusMessage,
                onUnlockClick = onManualUnlockClick,
            )
        }

        // Toast
        MyNoteToast(
            message = toastMsg,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 104.dp, start = 20.dp, end = 20.dp),
        )
    }
}
