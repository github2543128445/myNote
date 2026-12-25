package app.mynote.ui.home

import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.activity.compose.BackHandler
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mynote.data.AttachmentEntity
import app.mynote.data.BreadcrumbItem
import app.mynote.data.FolderItemUi
import app.mynote.data.NoteItemUi
import app.mynote.data.SortField
import app.mynote.media.PrivateMediaStore
import app.mynote.ui.components.FolderGlyph
import app.mynote.ui.components.MyNoteBottomSheet
import app.mynote.ui.components.MyNotePillButton
import app.mynote.ui.components.RoundIconButton
import app.mynote.ui.components.SheetActionRow
import app.mynote.ui.components.SheetDivider
import app.mynote.ui.components.buildHighlightedText
import app.mynote.ui.components.formatNoteTimestamp
import app.mynote.ui.icons.MyNoteIcons
import app.mynote.ui.theme.MyNoteDimens
import app.mynote.ui.theme.MyNoteThemeTokens
import kotlin.math.roundToInt

/**
 * 首页 / 文件夹浏览 / 搜索 / 最近删除 主界面。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    breadcrumbs: List<BreadcrumbItem>,
    folders: List<FolderItemUi>,
    notes: List<NoteItemUi>,
    thumbnailCache: Map<String, AttachmentEntity>,
    mediaStore: PrivateMediaStore?,
    isTrashMode: Boolean,
    searchQuery: String?,
    isGrid: Boolean,
    sortField: SortField,
    sortAscending: Boolean,
    selecting: Boolean,
    selectedFolderIds: Set<String>,
    selectedNoteIds: Set<String>,
    onBackClick: () -> Unit,
    onNavigateFolder: (String?) -> Unit,
    onOpenNote: (String) -> Unit,
    onCreateNote: () -> Unit,
    onCreateFolder: () -> Unit,
    onSearchToggle: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSearchClear: () -> Unit,
    onToggleSelectMode: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onToggleFolderSelection: (String) -> Unit,
    onToggleNoteSelection: (String) -> Unit,
    onEnterSelectionWithFolder: (String) -> Unit,
    onEnterSelectionWithNote: (String) -> Unit,
    onDragDropMove: (sourceIsFolder: Boolean, sourceId: String, targetFolderId: String) -> Unit,
    onMoveSelected: () -> Unit,
    onRenameSelectedFolder: () -> Unit,
    onRenameCurrentFolder: (folderId: String, rawName: String, onSuccess: () -> Unit, onError: (String) -> Unit) -> Unit,
    onExportSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
    onOpenImport: () -> Unit,
    onExportAll: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenSettings: () -> Unit,
    onSetGrid: (Boolean) -> Unit,
    onToggleSort: (SortField) -> Unit,
    onRestoreFolder: (String) -> Unit,
    onRestoreNote: (String) -> Unit,
    onPurgeFolder: (String) -> Unit,
    onPurgeNote: (String) -> Unit,
    listState: LazyListState = rememberLazyListState(),
) {
    val colors = MyNoteThemeTokens.colors
    val haptic = LocalHapticFeedback.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var showMoreMenu by remember { mutableStateOf(false) }
    var showFilterSheet by remember { mutableStateOf(false) }
    var activeTrashFolder by remember { mutableStateOf<FolderItemUi?>(null) }
    var activeTrashNote by remember { mutableStateOf<NoteItemUi?>(null) }

    // 顶部文件夹标题就地编辑状态
    var editingCurrentTitle by remember { mutableStateOf(false) }
    var editingTitleValue by remember { mutableStateOf(TextFieldValue("")) }
    var editingTitleError by remember { mutableStateOf<String?>(null) }
    val titleFocusRequester = remember { FocusRequester() }

    // 拖放状态：记录当前屏幕中各个文件夹卡片的全局矩形区域
    val folderDropBounds = remember { mutableStateMapOf<String, Rect>() }
    var dragSource by remember { mutableStateOf<Triple<Boolean, String, String>?>(null) } // (isFolder, id, label)
    var dragPointerRoot by remember { mutableStateOf(Offset.Zero) }
    var hoveredDropFolderId by remember { mutableStateOf<String?>(null) }

    val selectedCount = selectedFolderIds.size + selectedNoteIds.size
    val canRenameSelectedFolder = selectedFolderIds.size == 1 && selectedNoteIds.isEmpty()
    val totalVisibleCount = folders.size + notes.size
    val allSelected = totalVisibleCount > 0 && selectedCount == totalVisibleCount
    val currentFolderCrumb = if (!isTrashMode && breadcrumbs.size > 1) breadcrumbs.last() else null
    val canRenameCurrentFolder = !isTrashMode && searchQuery == null && !selecting && currentFolderCrumb?.folderId != null
    val currentTitle = when {
        isTrashMode -> "最近删除"
        breadcrumbs.size <= 1 -> "全部笔记"
        else -> breadcrumbs.last().label
    }

    fun cancelTitleEditing() {
        editingCurrentTitle = false
        editingTitleError = null
        keyboardController?.hide()
    }

    fun submitTitleEditing() {
        val folderId = currentFolderCrumb?.folderId ?: return
        onRenameCurrentFolder(
            folderId,
            editingTitleValue.text,
            {
                editingCurrentTitle = false
                editingTitleError = null
                keyboardController?.hide()
            },
            { msg -> editingTitleError = msg },
        )
    }

    LaunchedEffect(currentFolderCrumb?.folderId, isTrashMode, searchQuery, selecting) {
        if (editingCurrentTitle) {
            editingCurrentTitle = false
            editingTitleError = null
        }
    }

    LaunchedEffect(editingCurrentTitle) {
        if (editingCurrentTitle) {
            titleFocusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    BackHandler(enabled = editingCurrentTitle) {
        cancelTitleEditing()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.surface),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            // 顶部栏
            when {
                selecting -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RoundIconButton(
                            icon = MyNoteIcons.Close,
                            contentDescription = "取消选择",
                            onClick = onToggleSelectMode,
                            elevated = false,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "已选 $selectedCount 项",
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.ink,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = if (allSelected) "取消全选" else "全选",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.gold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(onClick = onToggleSelectAll)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                }
                searchQuery != null -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RoundIconButton(
                            icon = MyNoteIcons.ArrowLeft,
                            contentDescription = "退出搜索",
                            onClick = onSearchToggle,
                            elevated = false,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clip(RoundedCornerShape(25.dp))
                                .background(colors.paper)
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = MyNoteIcons.Search,
                                contentDescription = null,
                                tint = colors.gray,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Box(modifier = Modifier.weight(1f)) {
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        text = if (breadcrumbs.size <= 1) "搜索全部笔记…" else "搜索「${breadcrumbs.last().label}」…",
                                        color = colors.gray,
                                        fontSize = 15.sp,
                                    )
                                }
                                BasicTextField(
                                    value = searchQuery,
                                    onValueChange = onSearchQueryChange,
                                    singleLine = true,
                                    textStyle = TextStyle(color = colors.ink, fontSize = 15.sp),
                                    cursorBrush = SolidColor(colors.orange),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            if (searchQuery.isNotEmpty()) {
                                RoundIconButton(
                                    icon = MyNoteIcons.Close,
                                    contentDescription = "清空关键词",
                                    onClick = onSearchClear,
                                    elevated = false,
                                    size = 30.dp,
                                    iconSize = 16.dp,
                                    tint = colors.gray,
                                )
                            }
                        }
                    }
                }
                else -> {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (isTrashMode || breadcrumbs.size > 1) {
                                RoundIconButton(
                                    icon = MyNoteIcons.ArrowLeft,
                                    contentDescription = "返回上一级",
                                    onClick = {
                                        if (editingCurrentTitle) cancelTitleEditing() else onBackClick()
                                    },
                                    elevated = false,
                                    size = 40.dp,
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            if (editingCurrentTitle && canRenameCurrentFolder) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(colors.paper)
                                        .border(1.5.dp, colors.orange.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    if (editingTitleValue.text.isEmpty()) {
                                        Text(
                                            text = "输入文件夹名称（最多 60 字）",
                                            color = colors.gray,
                                            fontSize = 16.sp,
                                        )
                                    }
                                    BasicTextField(
                                        value = editingTitleValue,
                                        onValueChange = { next ->
                                            if (next.text.length <= 60) {
                                                editingTitleValue = next
                                                editingTitleError = null
                                            }
                                        },
                                        singleLine = true,
                                        textStyle = TextStyle(
                                            color = colors.ink,
                                            fontSize = 21.sp,
                                            fontWeight = FontWeight.Bold,
                                        ),
                                        cursorBrush = SolidColor(colors.orange),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                        keyboardActions = KeyboardActions(onDone = { submitTitleEditing() }),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRequester(titleFocusRequester),
                                    )
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                RoundIconButton(
                                    icon = MyNoteIcons.Close,
                                    contentDescription = "取消重命名",
                                    onClick = { cancelTitleEditing() },
                                    elevated = false,
                                    size = 38.dp,
                                    tint = colors.gray,
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                RoundIconButton(
                                    icon = MyNoteIcons.Check,
                                    contentDescription = "确认重命名",
                                    onClick = { submitTitleEditing() },
                                    elevated = false,
                                    size = 38.dp,
                                    tint = colors.gold,
                                )
                            } else {
                                Text(
                                    text = currentTitle,
                                    fontSize = MyNoteDimens.HomeTitleSize,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.ink,
                                    letterSpacing = (-0.7).sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .then(
                                            if (canRenameCurrentFolder) {
                                                Modifier.combinedClickable(
                                                    onClick = {},
                                                    onLongClick = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        editingTitleError = null
                                                        editingTitleValue = TextFieldValue(
                                                            text = currentTitle,
                                                            selection = TextRange(0, currentTitle.length),
                                                        )
                                                        editingCurrentTitle = true
                                                    },
                                                )
                                            } else {
                                                Modifier
                                            },
                                        ),
                                )
                                if (!isTrashMode) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    RoundIconButton(
                                        icon = MyNoteIcons.Search,
                                        contentDescription = "搜索",
                                        onClick = onSearchToggle,
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    RoundIconButton(
                                        icon = MyNoteIcons.MoreVertical,
                                        contentDescription = "更多",
                                        onClick = { showMoreMenu = true },
                                    )
                                }
                            }
                        }
                        if (editingCurrentTitle && !editingTitleError.isNullOrBlank()) {
                            Text(
                                text = editingTitleError!!,
                                color = colors.danger,
                                fontSize = 13.sp,
                                modifier = Modifier
                                    .padding(horizontal = 24.dp)
                                    .padding(bottom = 8.dp),
                            )
                        }
                    }
                }
            }

            // 文件夹面包屑路径栏（可点击跳转，长路径优先滚动至末尾当前目录）
            if (!isTrashMode && searchQuery == null && breadcrumbs.size > 1) {
                val scrollState = rememberScrollState()
                LaunchedEffect(breadcrumbs) {
                    scrollState.scrollTo(scrollState.maxValue)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(scrollState)
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    breadcrumbs.forEachIndexed { idx, crumb ->
                        val isLast = idx == breadcrumbs.lastIndex
                        Text(
                            text = crumb.label,
                            fontSize = 14.sp,
                            fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isLast) colors.ink else colors.gray,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = !isLast) { onNavigateFolder(crumb.folderId) }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                        if (!isLast) {
                            Icon(
                                imageVector = MyNoteIcons.ChevronRight,
                                contentDescription = null,
                                tint = colors.gray,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }

            // 主内容滚动区
            if (folders.isEmpty() && notes.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(bottom = 80.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = when {
                            isTrashMode -> MyNoteIcons.Trash
                            searchQuery != null -> MyNoteIcons.Search
                            else -> MyNoteIcons.SquarePen
                        },
                        contentDescription = null,
                        tint = colors.orange,
                        modifier = Modifier.size(40.dp),
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = when {
                            isTrashMode -> "最近删除为空"
                            searchQuery != null -> "没有找到相关笔记"
                            else -> "这里还没有笔记"
                        },
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                    )
                    if (!isTrashMode) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (searchQuery != null) "换个关键词试试" else "点按右下角的 ＋ 开始记录",
                            fontSize = 14.sp,
                            color = colors.gray,
                        )
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(
                        start = MyNoteDimens.ScreenHorizontalPadding,
                        end = MyNoteDimens.ScreenHorizontalPadding,
                        bottom = 120.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(MyNoteDimens.CardSpacing),
                ) {
                    // 两列文件夹网格
                    if (folders.isNotEmpty()) {
                        val rows = folders.chunked(2)
                        items(
                            count = rows.size,
                            key = { rowIdx -> "folder_row_${rows[rowIdx].first().folder.id}" },
                        ) { rowIdx ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(IntrinsicSize.Min),
                                horizontalArrangement = Arrangement.spacedBy(MyNoteDimens.CardSpacing),
                            ) {
                                for (item in rows[rowIdx]) {
                                    val isSelected = item.folder.id in selectedFolderIds
                                    val isDropTarget = hoveredDropFolderId == item.folder.id &&
                                        !(dragSource?.first == true && dragSource?.second == item.folder.id)
                                    FolderCard(
                                        item = item,
                                        searchQuery = searchQuery.orEmpty(),
                                        selecting = selecting,
                                        selected = isSelected,
                                        dropHighlight = isDropTarget,
                                        allowDrag = !isTrashMode && !selecting && searchQuery == null,
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .onGloballyPositioned { coords ->
                                                folderDropBounds[item.folder.id] = coords.boundsInRoot()
                                            },
                                        onClick = {
                                            when {
                                                isTrashMode -> activeTrashFolder = item
                                                selecting -> onToggleFolderSelection(item.folder.id)
                                                else -> onNavigateFolder(item.folder.id)
                                            }
                                        },
                                        onLongPressStart = { rootPos ->
                                            if (isTrashMode) {
                                                activeTrashFolder = item
                                            } else {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                dragSource = Triple(true, item.folder.id, item.folder.name)
                                                dragPointerRoot = rootPos
                                            }
                                        },
                                        onDrag = { delta ->
                                            dragPointerRoot += delta
                                            hoveredDropFolderId = findDropFolder(folderDropBounds, dragPointerRoot, item.folder.id)
                                        },
                                        onDragEnd = {
                                            val target = hoveredDropFolderId
                                            val src = dragSource
                                            dragSource = null
                                            hoveredDropFolderId = null
                                            if (src != null && target != null && !(src.first && src.second == target)) {
                                                onDragDropMove(true, src.second, target)
                                            } else if (src != null && !selecting) {
                                                onEnterSelectionWithFolder(src.second)
                                            }
                                        },
                                        onDragCancel = {
                                            dragSource = null
                                            hoveredDropFolderId = null
                                        },
                                    )
                                }
                                if (rows[rowIdx].size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }

                    // 笔记分区标题与筛选按钮
                    item(key = "notes_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = if (folders.isNotEmpty()) 10.dp else 0.dp, start = 4.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    text = "笔记",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.ink,
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "${notes.size}",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.gray,
                                )
                            }
                            if (isTrashMode) {
                                Text(
                                    text = "保留 30 天",
                                    fontSize = 13.sp,
                                    color = colors.gray,
                                )
                            } else {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { showFilterSheet = true }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(text = "筛选", fontSize = 14.sp, color = colors.soft, fontWeight = FontWeight.Medium)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Icon(
                                        imageVector = MyNoteIcons.Filter,
                                        contentDescription = "筛选",
                                        tint = colors.soft,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }

                    // 笔记列表或两列宫格
                    if (isGrid && !isTrashMode) {
                        val noteRows = notes.chunked(2)
                        items(noteRows.size) { rowIdx ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(MyNoteDimens.CardSpacing),
                            ) {
                                for (item in noteRows[rowIdx]) {
                                    NoteCard(
                                        item = item,
                                        isGrid = true,
                                        searchQuery = searchQuery.orEmpty(),
                                        showPath = searchQuery != null,
                                        selecting = selecting,
                                        selected = item.note.id in selectedNoteIds,
                                        thumbnailAttachment = item.displayInfo.firstMedia?.let { thumbnailCache[it.attachmentId] },
                                        mediaStore = mediaStore,
                                        allowDrag = !selecting && searchQuery == null,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            if (selecting) onToggleNoteSelection(item.note.id)
                                            else onOpenNote(item.note.id)
                                        },
                                        onLongPressStart = { rootPos ->
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            dragSource = Triple(false, item.note.id, item.displayInfo.displayTitle)
                                            dragPointerRoot = rootPos
                                        },
                                        onDrag = { delta ->
                                            dragPointerRoot += delta
                                            hoveredDropFolderId = findDropFolder(folderDropBounds, dragPointerRoot, null)
                                        },
                                        onDragEnd = {
                                            val target = hoveredDropFolderId
                                            val src = dragSource
                                            dragSource = null
                                            hoveredDropFolderId = null
                                            if (src != null && target != null) {
                                                onDragDropMove(false, src.second, target)
                                            } else if (src != null && !selecting) {
                                                onEnterSelectionWithNote(src.second)
                                            }
                                        },
                                        onDragCancel = {
                                            dragSource = null
                                            hoveredDropFolderId = null
                                        },
                                    )
                                }
                                if (noteRows[rowIdx].size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    } else {
                        items(notes.size, key = { notes[it].note.id }) { idx ->
                            val item = notes[idx]
                            NoteCard(
                                item = item,
                                isGrid = false,
                                searchQuery = searchQuery.orEmpty(),
                                showPath = searchQuery != null || isTrashMode,
                                selecting = selecting,
                                selected = item.note.id in selectedNoteIds,
                                thumbnailAttachment = item.displayInfo.firstMedia?.let { thumbnailCache[it.attachmentId] },
                                mediaStore = mediaStore,
                                allowDrag = !isTrashMode && !selecting && searchQuery == null,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    when {
                                        isTrashMode -> activeTrashNote = item
                                        selecting -> onToggleNoteSelection(item.note.id)
                                        else -> onOpenNote(item.note.id)
                                    }
                                },
                                onLongPressStart = { rootPos ->
                                    if (isTrashMode) {
                                        activeTrashNote = item
                                    } else {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        dragSource = Triple(false, item.note.id, item.displayInfo.displayTitle)
                                        dragPointerRoot = rootPos
                                    }
                                },
                                onDrag = { delta ->
                                    dragPointerRoot += delta
                                    hoveredDropFolderId = findDropFolder(folderDropBounds, dragPointerRoot, null)
                                },
                                onDragEnd = {
                                    val target = hoveredDropFolderId
                                    val src = dragSource
                                    dragSource = null
                                    hoveredDropFolderId = null
                                    if (src != null && target != null) {
                                        onDragDropMove(false, src.second, target)
                                    } else if (src != null && !selecting) {
                                        onEnterSelectionWithNote(src.second)
                                    }
                                },
                                onDragCancel = {
                                    dragSource = null
                                    hoveredDropFolderId = null
                                },
                            )
                        }
                    }
                }
            }
        }

        // 底部渐隐遮罩
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(72.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, colors.surface.copy(alpha = 0.94f)),
                    ),
                ),
        )

        // 拖拽浮动幽灵卡片
        dragSource?.let { (_, _, label) ->
            Surface(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (dragPointerRoot.x - 160).roundToInt(),
                            (dragPointerRoot.y - 160).roundToInt(),
                        )
                    }
                    .widthIn(max = 200.dp),
                shape = RoundedCornerShape(15.dp),
                color = colors.paper,
                shadowElevation = 10.dp,
            ) {
                Text(
                    text = label,
                    color = colors.ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                )
            }
        }

        // 多选底部操作栏
        if (selecting) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 18.dp),
                shape = RoundedCornerShape(24.dp),
                color = colors.paper,
                shadowElevation = 10.dp,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    if (canRenameSelectedFolder) {
                        BottomActionChip(MyNoteIcons.PenLine, "重命名", enabled = true, onClick = onRenameSelectedFolder)
                    }
                    BottomActionChip(MyNoteIcons.FolderInput, "移动", enabled = selectedCount > 0, onClick = onMoveSelected)
                    BottomActionChip(MyNoteIcons.Export, "导出", enabled = selectedCount > 0, onClick = onExportSelected)
                    BottomActionChip(MyNoteIcons.Trash, "删除", enabled = selectedCount > 0, tint = colors.danger, onClick = onDeleteSelected)
                }
            }
        } else if (!isTrashMode && searchQuery == null) {
            // 右下角黄色新建悬浮按钮（点按建笔记，长按建文件夹）
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 21.dp, bottom = 26.dp)
                    .size(MyNoteDimens.FabSize)
                    .shadow(elevation = 8.dp, shape = CircleShape, ambientColor = Color(0x40A57B14), spotColor = Color(0x40A57B14))
                    .clip(CircleShape)
                    .background(colors.yellow)
                    .combinedClickable(
                        onClick = onCreateNote,
                        onLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onCreateFolder()
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MyNoteIcons.Plus,
                    contentDescription = "新建笔记，长按新建文件夹",
                    tint = Color(0xFF272108),
                    modifier = Modifier.size(28.dp),
                )
            }
        }

        // 「更多」下拉菜单（使用完全不透明的 paper 背景，杜绝原型里的半透明穿透问题）
        if (showMoreMenu) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.softScrim)
                    .clickable { showMoreMenu = false },
            ) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(top = 62.dp, end = 17.dp)
                        .width(196.dp)
                        .clickable(enabled = false) {},
                    shape = RoundedCornerShape(22.dp),
                    color = colors.paper,
                    shadowElevation = 12.dp,
                ) {
                    Column(modifier = Modifier.padding(vertical = 7.dp, horizontal = 4.dp)) {
                        SheetActionRow(MyNoteIcons.SelectAll, "选择", onClick = { showMoreMenu = false; onToggleSelectMode() })
                        SheetActionRow(MyNoteIcons.FolderPlus, "新建文件夹", onClick = { showMoreMenu = false; onCreateFolder() })
                        SheetDivider()
                        SheetActionRow(MyNoteIcons.Import, "导入", onClick = { showMoreMenu = false; onOpenImport() })
                        SheetActionRow(MyNoteIcons.Export, "导出全部", onClick = { showMoreMenu = false; onExportAll() })
                        SheetActionRow(MyNoteIcons.Trash, "最近删除", onClick = { showMoreMenu = false; onOpenTrash() })
                        SheetDivider()
                        SheetActionRow(MyNoteIcons.Settings, "设置", onClick = { showMoreMenu = false; onOpenSettings() })
                    }
                }
            }
        }

        // 筛选 / 排序底部抽屉
        if (showFilterSheet) {
            MyNoteBottomSheet(
                title = "视图与排序",
                onDismiss = { showFilterSheet = false },
            ) {
                Text("视图", fontSize = 13.sp, color = colors.gray, modifier = Modifier.padding(start = 6.dp, bottom = 6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(15.dp))
                        .background(colors.field)
                        .padding(4.dp),
                ) {
                    SegmentTab("列表视图", selected = !isGrid, modifier = Modifier.weight(1f)) { onSetGrid(false) }
                    SegmentTab("宫格视图", selected = isGrid, modifier = Modifier.weight(1f)) { onSetGrid(true) }
                }
                Spacer(modifier = Modifier.height(14.dp))
                Text("排序（再次点击切换升降序）", fontSize = 13.sp, color = colors.gray, modifier = Modifier.padding(start = 6.dp, bottom = 6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(15.dp))
                        .background(colors.field)
                        .padding(4.dp),
                ) {
                    val modArrow = if (sortField == SortField.MODIFIED) if (sortAscending) " ↑" else " ↓" else ""
                    val creArrow = if (sortField == SortField.CREATED) if (sortAscending) " ↑" else " ↓" else ""
                    SegmentTab("修改时间$modArrow", selected = sortField == SortField.MODIFIED, modifier = Modifier.weight(1f)) {
                        onToggleSort(SortField.MODIFIED)
                    }
                    SegmentTab("创建时间$creArrow", selected = sortField == SortField.CREATED, modifier = Modifier.weight(1f)) {
                        onToggleSort(SortField.CREATED)
                    }
                }
            }
        }

        // 最近删除操作抽屉
        activeTrashFolder?.let { folderItem ->
            MyNoteBottomSheet(
                title = folderItem.folder.name,
                onDismiss = { activeTrashFolder = null },
            ) {
                Text(
                    text = "包含 ${folderItem.totalNoteCount} 条笔记。恢复时将优先回到原目录。",
                    fontSize = 14.sp,
                    color = colors.soft,
                )
                Spacer(modifier = Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MyNotePillButton(
                        text = "恢复文件夹",
                        onClick = {
                            val id = folderItem.folder.id
                            activeTrashFolder = null
                            onRestoreFolder(id)
                        },
                        modifier = Modifier.weight(1f),
                    )
                    MyNotePillButton(
                        text = "彻底删除",
                        onClick = {
                            val id = folderItem.folder.id
                            activeTrashFolder = null
                            onPurgeFolder(id)
                        },
                        backgroundColor = colors.danger,
                        contentColor = colors.onDanger,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        activeTrashNote?.let { noteItem ->
            MyNoteBottomSheet(
                title = noteItem.displayInfo.displayTitle,
                onDismiss = { activeTrashNote = null },
            ) {
                Text(
                    text = "恢复时将优先回到原目录；彻底删除后无法找回。",
                    fontSize = 14.sp,
                    color = colors.soft,
                )
                Spacer(modifier = Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MyNotePillButton(
                        text = "恢复笔记",
                        onClick = {
                            val id = noteItem.note.id
                            activeTrashNote = null
                            onRestoreNote(id)
                        },
                        modifier = Modifier.weight(1f),
                    )
                    MyNotePillButton(
                        text = "彻底删除",
                        onClick = {
                            val id = noteItem.note.id
                            activeTrashNote = null
                            onPurgeNote(id)
                        },
                        backgroundColor = colors.danger,
                        contentColor = colors.onDanger,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun SegmentTab(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    Box(
        modifier = modifier
            .height(42.dp)
            .let { if (selected) it.shadow(2.dp, RoundedCornerShape(12.dp)) else it }
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) colors.paper else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = colors.ink,
        )
    }
}

@Composable
private fun BottomActionChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    tint: Color = MyNoteThemeTokens.colors.ink,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (enabled) tint else tint.copy(alpha = 0.28f),
            modifier = Modifier.size(21.dp),
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            fontSize = 13.sp,
            color = if (enabled) tint else tint.copy(alpha = 0.28f),
        )
    }
}

@Composable
private fun FolderCard(
    item: FolderItemUi,
    searchQuery: String,
    selecting: Boolean,
    selected: Boolean,
    dropHighlight: Boolean,
    allowDrag: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongPressStart: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    var cardBounds by remember { mutableStateOf(Rect.Zero) }
    val bgColor = if (selected || dropHighlight) colors.tint else colors.paper
    val borderMod = if (selected || dropHighlight) {
        Modifier.border(2.dp, colors.yellow, RoundedCornerShape(MyNoteDimens.CardRadius))
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .onGloballyPositioned { cardBounds = it.boundsInRoot() }
            .clip(RoundedCornerShape(MyNoteDimens.CardRadius))
            .then(borderMod)
            .background(bgColor)
            .clickable(onClick = onClick)
            .let { mod ->
                if (!allowDrag) mod
                else mod.pointerInput(item.folder.id) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { offset -> onLongPressStart(cardBounds.topLeft + offset) },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            onDrag(dragAmount)
                        },
                        onDragEnd = onDragEnd,
                        onDragCancel = onDragCancel,
                    )
                }
            }
            .padding(horizontal = 14.dp, vertical = 13.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FolderGlyph(size = 38.dp)
            Spacer(modifier = Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = buildHighlightedText(item.folder.name, searchQuery),
                    fontSize = MyNoteDimens.FolderTitleSize,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                if (item.childFolderCount > 0) {
                    Text(
                        text = "${item.childFolderCount} 个子文件夹",
                        fontSize = 12.sp,
                        lineHeight = 15.sp,
                        color = colors.gray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = "${item.totalNoteCount} 条笔记",
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    color = colors.gray,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selecting) {
            SelectionBadge(
                selected = selected,
                modifier = Modifier.align(Alignment.TopEnd).offset(x = 5.dp, y = (-6).dp),
            )
        }
    }
}

@Composable
private fun NoteCard(
    item: NoteItemUi,
    isGrid: Boolean,
    searchQuery: String,
    showPath: Boolean,
    selecting: Boolean,
    selected: Boolean,
    thumbnailAttachment: AttachmentEntity?,
    mediaStore: PrivateMediaStore?,
    allowDrag: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongPressStart: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    var cardBounds by remember { mutableStateOf(Rect.Zero) }
    var thumbBitmap by remember(thumbnailAttachment?.id) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(thumbnailAttachment?.id) {
        if (thumbnailAttachment != null && mediaStore != null) {
            thumbBitmap = mediaStore.loadThumbnailBitmap(thumbnailAttachment, maxEdgePx = 320)
        }
    }

    val bgColor = if (selected) colors.tint else colors.paper
    val borderMod = if (selected) {
        Modifier.border(2.dp, colors.yellow, RoundedCornerShape(MyNoteDimens.CardRadius))
    } else {
        Modifier
    }
    val stampText = if (showPath) item.pathText else formatNoteTimestamp(item.note.updatedAt)
    val showTodos = item.displayInfo.todos.isNotEmpty() && thumbBitmap == null && searchQuery.isBlank()

    Box(
        modifier = modifier
            .onGloballyPositioned { cardBounds = it.boundsInRoot() }
            .clip(RoundedCornerShape(MyNoteDimens.CardRadius))
            .then(borderMod)
            .background(bgColor)
            .clickable(onClick = onClick)
            .let { mod ->
                if (!allowDrag) mod
                else mod.pointerInput(item.note.id) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { offset -> onLongPressStart(cardBounds.topLeft + offset) },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            onDrag(dragAmount)
                        },
                        onDragEnd = onDragEnd,
                        onDragCancel = onDragCancel,
                    )
                }
            }
            .padding(if (isGrid) 14.dp else 16.dp),
    ) {
        if (isGrid) {
            Column(modifier = Modifier.fillMaxWidth()) {
                thumbBitmap?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(98.dp)
                            .clip(RoundedCornerShape(13.dp)),
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = buildHighlightedText(item.displayInfo.displayTitle, searchQuery),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (item.note.pinned) {
                        Spacer(modifier = Modifier.width(5.dp))
                        Icon(
                            imageVector = MyNoteIcons.Pin,
                            contentDescription = "已置顶",
                            tint = colors.orange,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(5.dp))
                if (showTodos) {
                    TodoPreviewLines(item.displayInfo.todos.take(2))
                } else if (item.displayInfo.summary.isNotEmpty()) {
                    Text(
                        text = buildHighlightedText(item.displayInfo.summary, searchQuery),
                        fontSize = MyNoteDimens.SummarySize,
                        color = colors.soft,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 20.sp,
                    )
                }
                Spacer(modifier = Modifier.height(9.dp))
                Text(
                    text = stampText,
                    fontSize = MyNoteDimens.TimestampSize,
                    color = colors.gray,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (selecting) {
                SelectionBadge(selected = selected, modifier = Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp))
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selecting) {
                    SelectionBadge(selected = selected)
                    Spacer(modifier = Modifier.width(12.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = buildHighlightedText(item.displayInfo.displayTitle, searchQuery),
                            fontSize = MyNoteDimens.CardTitleSize,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (item.note.pinned) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = MyNoteIcons.Pin,
                                contentDescription = "已置顶",
                                tint = colors.orange,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    if (showTodos) {
                        TodoPreviewLines(item.displayInfo.todos.take(2))
                    } else if (item.displayInfo.summary.isNotEmpty()) {
                        Text(
                            text = buildHighlightedText(item.displayInfo.summary, searchQuery),
                            fontSize = MyNoteDimens.SummarySize,
                            color = colors.soft,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stampText,
                        fontSize = MyNoteDimens.TimestampSize,
                        color = colors.gray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                thumbBitmap?.let { bmp ->
                    Spacer(modifier = Modifier.width(12.dp))
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(width = 84.dp, height = 80.dp)
                            .clip(RoundedCornerShape(13.dp)),
                    )
                }
            }
        }
    }
}

@Composable
private fun TodoPreviewLines(todos: List<app.mynote.document.TodoPreview>) {
    val colors = MyNoteThemeTokens.colors
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        for (todo in todos) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(15.dp)
                        .clip(CircleShape)
                        .background(if (todo.checked) colors.yellow else Color.Transparent)
                        .let { mod ->
                            if (todo.checked) mod
                            else mod.border(1.4.dp, colors.gray, CircleShape)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (todo.checked) {
                        Icon(
                            imageVector = MyNoteIcons.Check,
                            contentDescription = "已完成",
                            tint = Color(0xFF29210A),
                            modifier = Modifier.size(10.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = todo.text.ifBlank { "待办事项" },
                    fontSize = 14.sp,
                    color = if (todo.checked) colors.gray else colors.soft,
                    textDecoration = if (todo.checked) TextDecoration.LineThrough else TextDecoration.None,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SelectionBadge(selected: Boolean, modifier: Modifier = Modifier) {
    val colors = MyNoteThemeTokens.colors
    Box(
        modifier = modifier
            .size(20.dp)
            .clip(CircleShape)
            .background(if (selected) colors.yellow else colors.paper)
            .let { mod ->
                if (selected) mod else mod.border(1.5.dp, colors.gray, CircleShape)
            },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                imageVector = MyNoteIcons.Check,
                contentDescription = "已选中",
                tint = Color(0xFF222222),
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

private fun findDropFolder(
    bounds: Map<String, Rect>,
    pointerRoot: Offset,
    excludeId: String?,
): String? = bounds.entries.firstOrNull { (id, rect) ->
    id != excludeId && rect.contains(pointerRoot)
}?.key
