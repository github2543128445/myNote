package app.mynote.ui.editor

import android.content.Context
import android.graphics.Bitmap
import android.view.KeyEvent
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.mynote.data.AttachmentEntity
import app.mynote.document.DEFAULT_FONT_SIZE_SP
import app.mynote.document.DocumentEditorEngine
import app.mynote.document.FormatToolbarState
import app.mynote.document.HEADING_1_SIZE_SP
import app.mynote.document.HEADING_2_SIZE_SP
import app.mynote.document.HEADING_3_SIZE_SP
import app.mynote.document.MAX_FONT_SIZE_SP
import app.mynote.document.MIN_FONT_SIZE_SP
import app.mynote.document.MediaBlock
import app.mynote.document.MediaKind
import app.mynote.document.NoteDocument
import app.mynote.document.ParagraphStyle
import app.mynote.document.TableBlock
import app.mynote.document.TextBlock
import app.mynote.editor.EditorSection
import app.mynote.editor.RichNoteEditText
import app.mynote.editor.groupDocumentSections
import app.mynote.media.PrivateMediaStore
import app.mynote.ui.components.MyNoteBottomSheet
import app.mynote.ui.components.MyNotePillButton
import app.mynote.ui.components.RoundIconButton
import app.mynote.ui.components.SheetActionRow
import app.mynote.ui.components.SheetDivider
import app.mynote.ui.components.formatDuration
import app.mynote.ui.components.formatNoteTimestamp
import app.mynote.ui.icons.MyNoteIcons
import app.mynote.ui.theme.MyNoteDimens
import app.mynote.ui.theme.MyNoteThemeTokens

private enum class ToolbarFlyout {
    NONE,
    HEADING,
    FONT_SIZE,
    INSERT,
    TABLE_TOOLS,
}

/**
 * 编辑器内的一次性光标聚焦请求（如插入或删除媒体/表格后定位到邻近段落）。
 */
data class EditorFocusRequest(
    val blockId: String,
    val atEnd: Boolean,
    val nonce: Long,
)

/**
 * 原生笔记编辑页（独立标题 + 连续 EditText 正文 + 内嵌媒体/表格 + 贴合输入法的悬浮格式栏）。
 */
@Composable
fun EditorScreen(
    noteId: String,
    title: String,
    document: NoteDocument,
    pinned: Boolean,
    updatedAt: Long,
    isNewBlankNote: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    saveErrorMessage: String?,
    attachmentsMap: Map<String, AttachmentEntity>,
    mediaStore: PrivateMediaStore?,
    onBack: () -> Unit,
    onTitleChange: (String) -> Unit,
    onReplaceTextSection: (sectionKey: String, newBlocks: List<TextBlock>, coalesceKey: String?) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onRetrySave: () -> Unit,
    onTogglePin: () -> Unit,
    onMoveNote: () -> Unit,
    onExportNote: () -> Unit,
    onDeleteNote: () -> Unit,
    onFontSizeDragEnd: () -> Unit,
    onUpdateTableCell: (tableId: String, row: Int, col: Int, newText: String) -> Unit,
    onAddTableRowAfter: (tableId: String, row: Int) -> Unit,
    onAddTableColumnAfter: (tableId: String, col: Int) -> Unit,
    onDeleteTableRow: (tableId: String, row: Int) -> Unit,
    onDeleteTableColumn: (tableId: String, col: Int) -> Unit,
    onDeleteTable: (tableId: String) -> Unit,
    onDeleteBlock: (blockId: String) -> Unit,
    focusRequest: EditorFocusRequest?,
    onFocusRequestConsumed: (Long) -> Unit,
    onInsertTable: (afterSectionBlockId: String?, rows: Int, cols: Int) -> Unit,
    onRequestPickMedia: (MediaKind, afterSectionBlockId: String?) -> Unit,
    onRequestCaptureMedia: (MediaKind, afterSectionBlockId: String?) -> Unit,
    onPreviewMedia: (AttachmentEntity) -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    val keyboardController = LocalSoftwareKeyboardController.current
    val hostView = LocalView.current
    val density = LocalDensity.current
    val isImeVisible = WindowInsets.ime.getBottom(density) > 0
    val scrollState = rememberScrollState()

    var folded by remember { mutableStateOf(false) }
    var flyout by remember { mutableStateOf(ToolbarFlyout.NONE) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var mediaSourceKind by remember { mutableStateOf<MediaKind?>(null) }
    var showTablePicker by remember { mutableStateOf(false) }
    var tableInitRows by remember { mutableIntStateOf(3) }
    var tableInitCols by remember { mutableIntStateOf(3) }

    var titleFocused by remember { mutableStateOf(false) }
    var activeEditorRef by remember { mutableStateOf<RichNoteEditText?>(null) }
    val editorRefs = remember(noteId) { mutableStateMapOf<String, RichNoteEditText>() }
    var activeSectionBlockId by remember { mutableStateOf<String?>(null) }
    var activeTableCell by remember { mutableStateOf<Triple<String, Int, Int>?>(null) } // (tableId, row, col)
    var selectedBlockId by remember(noteId) { mutableStateOf<String?>(null) }
    var toolbarState by remember { mutableStateOf(FormatToolbarState()) }
    var initialBodyFocusDone by remember(noteId) { mutableStateOf(false) }

    // 返回键优先取消已选中的图片/视频/音频/表格
    BackHandler(enabled = selectedBlockId != null) {
        selectedBlockId = null
    }

    // 退出编辑页时彻底清除原生选区手柄与临时高亮，杜绝手柄残留在首页左上角
    DisposableEffect(noteId) {
        onDispose {
            activeEditorRef?.releaseSelectionOnExit()
            editorRefs.clear()
        }
    }

    fun showSystemKeyboard() {
        val target = activeEditorRef
        if (target != null) {
            target.requestFocus()
            target.post {
                val imm = target.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(target, InputMethodManager.SHOW_IMPLICIT)
                keyboardController?.show()
            }
        } else {
            keyboardController?.show()
        }
    }

    fun hideSystemKeyboard() {
        keyboardController?.hide()
        val imm = hostView.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        val token = activeEditorRef?.windowToken ?: hostView.windowToken
        imm?.hideSoftInputFromWindow(token, 0)
    }

    val effectiveToolbar = if (titleFocused) {
        toolbarState.copy(titleFocused = true, bodyFocused = false)
    } else {
        toolbarState.copy(titleFocused = false)
    }

    // 切入纯标题选区时自动关闭字号滑块弹层
    LaunchedEffect(effectiveToolbar.onlyHeadings) {
        if (effectiveToolbar.onlyHeadings && flyout == ToolbarFlyout.FONT_SIZE) {
            flyout = ToolbarFlyout.NONE
        }
    }

    val sections = remember(document) { groupDocumentSections(document.blocks) }

    // 若已选中的非文字块因撤销/外部变更不再存在，自动清空选中状态
    LaunchedEffect(document, selectedBlockId) {
        val selId = selectedBlockId ?: return@LaunchedEffect
        if (document.blocks.none { it.id == selId }) {
            selectedBlockId = null
        }
    }

    // 插入/删除非文字块后，等待最新段落挂载并把光标精准落到目标块开头或末尾
    LaunchedEffect(focusRequest?.nonce, sections) {
        val req = focusRequest ?: return@LaunchedEffect
        val targetGroup = sections.filterIsInstance<EditorSection.TextGroup>()
            .firstOrNull { grp -> grp.blocks.any { it.id == req.blockId } }
            ?: return@LaunchedEffect
        val targetView = editorRefs[targetGroup.key] ?: return@LaunchedEffect
        targetView.post {
            if (targetView.focusBlock(req.blockId, req.atEnd)) {
                titleFocused = false
                activeTableCell = null
                activeEditorRef = targetView
                activeSectionBlockId = req.blockId
                onFocusRequestConsumed(req.nonce)
            }
        }
    }
    val wordCount = remember(document) { document.wordCount() }
    val metaText = "${formatNoteTimestamp(updatedAt)}　·　$wordCount 字"
    val editPalette = remember(colors) {
        RichNoteEditText.Palette(
            ink = colors.ink.toArgb(),
            gray = colors.gray.toArgb(),
            yellow = colors.yellow.toArgb(),
            checkMark = Color(0xFF302911).toArgb(),
            selectionHighlight = Color(0x59FFCF36).toArgb(),
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.paper),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding(),
        ) {
            // 顶部编辑栏
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RoundIconButton(
                    icon = MyNoteIcons.ArrowLeft,
                    contentDescription = "返回并保存",
                    onClick = {
                        flyout = ToolbarFlyout.NONE
                        activeEditorRef?.releaseSelectionOnExit()
                        hideSystemKeyboard()
                        onBack()
                    },
                    elevated = false,
                )
                Spacer(modifier = Modifier.weight(1f))
                RoundIconButton(
                    icon = MyNoteIcons.Undo,
                    contentDescription = "撤销",
                    enabled = canUndo,
                    onClick = {
                        selectedBlockId = null
                        activeEditorRef?.endFormatSession()
                        onUndo()
                    },
                    elevated = false,
                )
                RoundIconButton(
                    icon = MyNoteIcons.Redo,
                    contentDescription = "重做",
                    enabled = canRedo,
                    onClick = {
                        selectedBlockId = null
                        activeEditorRef?.endFormatSession()
                        onRedo()
                    },
                    elevated = false,
                )
                RoundIconButton(
                    icon = if (isImeVisible) MyNoteIcons.KeyboardOff else MyNoteIcons.Keyboard,
                    contentDescription = if (isImeVisible) "收起键盘" else "展开键盘",
                    onClick = {
                        flyout = ToolbarFlyout.NONE
                        if (isImeVisible) {
                            activeEditorRef?.endFormatSession()
                            hideSystemKeyboard()
                        } else {
                            showSystemKeyboard()
                        }
                    },
                    elevated = false,
                )
                RoundIconButton(
                    icon = MyNoteIcons.MoreVertical,
                    contentDescription = "笔记菜单",
                    onClick = {
                        flyout = ToolbarFlyout.NONE
                        showMoreMenu = true
                    },
                    elevated = false,
                )
            }

            // 保存失败明确提示与重试
            if (!saveErrorMessage.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.danger.copy(alpha = 0.14f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "保存失败：$saveErrorMessage",
                        color = colors.danger,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "重试",
                        color = colors.danger,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onRetrySave)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            // 可滚动文档正文区（点击空白区域时退出持续格式编辑会话与浮层）
            val blankTapSource = remember { MutableInteractionSource() }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clickable(
                        interactionSource = blankTapSource,
                        indication = null,
                    ) {
                        flyout = ToolbarFlyout.NONE
                        selectedBlockId = null
                        if (!titleFocused && activeTableCell == null) {
                            activeEditorRef?.clearSelectionAndMoveToEnd()
                        }
                    }
                    .verticalScroll(scrollState)
                    .padding(horizontal = 22.dp)
                    .padding(top = 6.dp, bottom = 120.dp),
            ) {
                // 独立标题栏（可留空，回车进入正文）
                Box(modifier = Modifier.fillMaxWidth()) {
                    if (title.isEmpty()) {
                        Text(
                            text = "标题",
                            fontSize = MyNoteDimens.NoteTitleSize,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.gray.copy(alpha = 0.72f),
                        )
                    }
                    BasicTextField(
                        value = title,
                        onValueChange = { onTitleChange(it.replace("\n", "")) },
                        textStyle = TextStyle(
                            color = colors.ink,
                            fontSize = MyNoteDimens.NoteTitleSize,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 36.sp,
                            letterSpacing = (-0.5).sp,
                        ),
                        cursorBrush = SolidColor(colors.orange),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        keyboardActions = KeyboardActions(
                            onNext = {
                                titleFocused = false
                                showSystemKeyboard()
                            },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { fs ->
                                titleFocused = fs.isFocused
                                if (fs.isFocused) {
                                    flyout = ToolbarFlyout.NONE
                                    selectedBlockId = null
                                    activeTableCell = null
                                    activeEditorRef?.endFormatSession()
                                }
                            },
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = metaText,
                    fontSize = 12.sp,
                    color = colors.gray,
                )
                Spacer(modifier = Modifier.height(18.dp))

                // 连续正文段 + 内嵌媒体 + 内嵌表格（显式 key 避免删插非文字块时复用错位）
                sections.forEachIndexed { secIdx, section ->
                    when (section) {
                        is EditorSection.TextGroup -> {
                            key(section.key) {
                                val showHint = secIdx == 0 && sections.size == 1 &&
                                    section.blocks.size == 1 && section.blocks.first().plainText.isEmpty()
                                val precedingRemovableBlockId = DocumentEditorEngine.findPrecedingRemovableBlockId(
                                    document = document,
                                    textBlockId = section.blocks.first().id,
                                )
                                val isPrecedingSelected = precedingRemovableBlockId != null &&
                                    selectedBlockId == precedingRemovableBlockId

                                DisposableEffect(section.key) {
                                    onDispose {
                                        val removed = editorRefs.remove(section.key)
                                        if (activeEditorRef === removed) {
                                            activeEditorRef = null
                                        }
                                    }
                                }

                                AndroidView(
                                    factory = { ctx ->
                                        RichNoteEditText(ctx).apply {
                                            editorRefs[section.key] = this
                                            applyPalette(editPalette)
                                            hint = if (showHint) "开始记录…" else ""
                                            minHeight = (if (secIdx == sections.lastIndex) 260 else 28) * ctx.resources.displayMetrics.density.toInt()
                                            bindBlocks(section.blocks, force = true)
                                            if (secIdx == 0) {
                                                activeEditorRef = this
                                                activeSectionBlockId = section.blocks.lastOrNull()?.id
                                                if (isNewBlankNote && !initialBodyFocusDone) {
                                                    initialBodyFocusDone = true
                                                    post {
                                                        requestFocus()
                                                        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                                                        imm?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
                                                        keyboardController?.show()
                                                    }
                                                }
                                            }
                                        }
                                    },
                                    update = { view ->
                                        editorRefs[section.key] = view
                                        view.applyPalette(editPalette)
                                        view.hint = if (showHint) "开始记录…" else ""
                                        val desiredMinPx = (if (secIdx == sections.lastIndex) 260 else 28) *
                                            view.resources.displayMetrics.density.toInt()
                                        if (view.minimumHeight != desiredMinPx) {
                                            view.minimumHeight = desiredMinPx
                                        }
                                        view.onFocusedCallback = {
                                            titleFocused = false
                                            activeTableCell = null
                                            activeEditorRef = view
                                            activeSectionBlockId = section.blocks.lastOrNull()?.id
                                        }
                                        view.onSelectionFormatChanged = { state, _ ->
                                            if (activeEditorRef === view && !titleFocused) {
                                                toolbarState = state
                                            }
                                        }
                                        view.onBlocksChanged = { newBlocks, coalesceKey ->
                                            onReplaceTextSection(section.key, newBlocks, coalesceKey)
                                            activeSectionBlockId = newBlocks.lastOrNull()?.id
                                        }
                                        view.onClearBlockSelection = {
                                            if (selectedBlockId != null) {
                                                selectedBlockId = null
                                            }
                                        }
                                        view.onBackspaceAtStart = {
                                            val targetId = precedingRemovableBlockId
                                            if (targetId == null) {
                                                false
                                            } else if (selectedBlockId == targetId) {
                                                selectedBlockId = null
                                                onDeleteBlock(targetId)
                                                true
                                            } else {
                                                view.endFormatSession()
                                                selectedBlockId = targetId
                                                activeEditorRef = view
                                                activeSectionBlockId = section.blocks.first().id
                                                true
                                            }
                                        }
                                        view.bindBlocks(section.blocks, force = false)
                                        view.hasSelectedBlock = isPrecedingSelected
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                        is EditorSection.MediaItem -> {
                            key(section.block.id) {
                                Spacer(modifier = Modifier.height(10.dp))
                                InlineMediaCard(
                                    block = section.block,
                                    attachment = attachmentsMap[section.block.attachmentId],
                                    mediaStore = mediaStore,
                                    selected = selectedBlockId == section.block.id,
                                    onClick = {
                                        selectedBlockId = null
                                        attachmentsMap[section.block.attachmentId]?.let(onPreviewMedia)
                                    },
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                            }
                        }
                        is EditorSection.TableItem -> {
                            key(section.block.id) {
                                Spacer(modifier = Modifier.height(10.dp))
                                InlineEditableTable(
                                    table = section.block,
                                    activeCell = activeTableCell,
                                    selected = selectedBlockId == section.block.id,
                                    onCellFocused = { row, col ->
                                        titleFocused = false
                                        selectedBlockId = null
                                        activeEditorRef?.endFormatSession()
                                        activeEditorRef = null
                                        activeTableCell = Triple(section.block.id, row, col)
                                        activeSectionBlockId = section.block.id
                                        flyout = ToolbarFlyout.NONE
                                    },
                                    onCellTextChange = { row, col, text ->
                                        onUpdateTableCell(section.block.id, row, col, text)
                                    },
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                            }
                        }
                    }
                }
            }

            // 表格操作提示胶囊（光标在表格内时出现）
            if (activeTableCell != null && !titleFocused) {
                Box(
                    modifier = Modifier
                        .padding(start = 18.dp, bottom = 6.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(colors.tint)
                        .clickable {
                            flyout = if (flyout == ToolbarFlyout.TABLE_TOOLS) ToolbarFlyout.NONE else ToolbarFlyout.TABLE_TOOLS
                        }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = "编辑表格",
                        color = colors.gold,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            // 悬浮格式栏及向上展开的子菜单
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = MyNoteDimens.ToolbarHorizontalMargin)
                    .padding(bottom = 12.dp),
            ) {
                Column {
                    // 子菜单（一次只开一个，位于工具栏上方）
                    when (flyout) {
                        ToolbarFlyout.HEADING -> HeadingFlyout(
                            currentLevel = effectiveToolbar.headingLevel,
                            onSelect = { lvl ->
                                flyout = ToolbarFlyout.NONE
                                activeEditorRef?.applyHeading(lvl)
                            },
                        )
                        ToolbarFlyout.FONT_SIZE -> FontSizeFlyout(
                            currentSp = effectiveToolbar.fontSizeSp,
                            onChange = { sp ->
                                activeEditorRef?.setFontSize(sp, coalesceKey = "font_size_drag")
                            },
                            onFinish = {
                                onFontSizeDragEnd()
                            },
                        )
                        ToolbarFlyout.INSERT -> InsertFlyout(
                            onPick = { kind ->
                                flyout = ToolbarFlyout.NONE
                                if (kind == null) {
                                    tableInitRows = 3
                                    tableInitCols = 3
                                    showTablePicker = true
                                } else {
                                    mediaSourceKind = kind
                                }
                            },
                        )
                        ToolbarFlyout.TABLE_TOOLS -> activeTableCell?.let { (tid, row, col) ->
                            TableToolsFlyout(
                                onAddRow = { flyout = ToolbarFlyout.NONE; onAddTableRowAfter(tid, row) },
                                onAddCol = { flyout = ToolbarFlyout.NONE; onAddTableColumnAfter(tid, col) },
                                onDeleteRow = { flyout = ToolbarFlyout.NONE; onDeleteTableRow(tid, row); activeTableCell = null },
                                onDeleteCol = { flyout = ToolbarFlyout.NONE; onDeleteTableColumn(tid, col); activeTableCell = null },
                                onDeleteTable = { flyout = ToolbarFlyout.NONE; onDeleteTable(tid); activeTableCell = null },
                            )
                        }
                        ToolbarFlyout.NONE -> Unit
                    }

                    if (flyout != ToolbarFlyout.NONE) {
                        Spacer(modifier = Modifier.height(9.dp))
                    }

                    // 悬浮工具栏本体 / 收起态左下角悬浮球
                    if (folded) {
                        Surface(
                            modifier = Modifier
                                .size(MyNoteDimens.CollapsedBallSize)
                                .shadow(8.dp, CircleShape)
                                .clip(CircleShape)
                                .clickable { folded = false },
                            shape = CircleShape,
                            color = colors.paper,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = MyNoteIcons.PenLine,
                                    contentDescription = "展开格式栏",
                                    tint = colors.ink,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    } else {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(MyNoteDimens.ToolbarHeight)
                                .shadow(8.dp, RoundedCornerShape(29.dp))
                                .border(1.dp, colors.line, RoundedCornerShape(29.dp)),
                            shape = RoundedCornerShape(29.dp),
                            color = colors.paper,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                // 1. 收起
                                FormatToolButton(
                                    modifier = Modifier.weight(1f),
                                    enabled = true,
                                    active = false,
                                    onClick = {
                                        flyout = ToolbarFlyout.NONE
                                        activeEditorRef?.endFormatSession()
                                        folded = true
                                    },
                                ) {
                                    Icon(
                                        imageVector = MyNoteIcons.ChevronLeft,
                                        contentDescription = "收起格式栏",
                                        tint = colors.gray,
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                                // 2. 标题 H / H1~H3
                                FormatToolButton(
                                    modifier = Modifier.weight(1f),
                                    enabled = effectiveToolbar.headingEnabled,
                                    active = effectiveToolbar.headingLevel in 1..3,
                                    onClick = {
                                        val opening = flyout != ToolbarFlyout.HEADING
                                        if (opening) activeEditorRef?.beginFormatSession()
                                        flyout = if (opening) ToolbarFlyout.HEADING else ToolbarFlyout.NONE
                                    },
                                ) {
                                    Text(
                                        text = effectiveToolbar.headingLabel,
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.ink,
                                        maxLines = 1,
                                    )
                                }
                                // 3. 字号（设计铁律：字号按钮在任何模式下均无激活底纹！）
                                FormatToolButton(
                                    modifier = Modifier.weight(1.55f),
                                    enabled = effectiveToolbar.bodyFormatEnabled,
                                    active = false,
                                    onClick = {
                                        val opening = flyout != ToolbarFlyout.FONT_SIZE
                                        if (opening) activeEditorRef?.beginFormatSession()
                                        flyout = if (opening) ToolbarFlyout.FONT_SIZE else ToolbarFlyout.NONE
                                    },
                                ) {
                                    val visualSp = effectiveToolbar.fontSizeSp.coerceIn(12, 24).sp
                                    Text(
                                        text = "字号",
                                        fontSize = visualSp,
                                        color = colors.ink,
                                        maxLines = 1,
                                        letterSpacing = (-0.6).sp,
                                    )
                                }
                                // 4. 斜体 I
                                FormatToolButton(
                                    modifier = Modifier.weight(1f),
                                    enabled = effectiveToolbar.bodyFormatEnabled,
                                    active = effectiveToolbar.italic && effectiveToolbar.bodyFormatEnabled,
                                    onClick = {
                                        flyout = ToolbarFlyout.NONE
                                        activeEditorRef?.toggleItalic()
                                    },
                                ) {
                                    Text(
                                        text = "I",
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontStyle = FontStyle.Italic,
                                        color = colors.ink,
                                    )
                                }
                                // 5. 加粗 B
                                FormatToolButton(
                                    modifier = Modifier.weight(1f),
                                    enabled = effectiveToolbar.bodyFormatEnabled,
                                    active = effectiveToolbar.bold && effectiveToolbar.bodyFormatEnabled,
                                    onClick = {
                                        flyout = ToolbarFlyout.NONE
                                        activeEditorRef?.toggleBold()
                                    },
                                ) {
                                    Text(
                                        text = "B",
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = colors.ink,
                                    )
                                }
                                // 6. 圆点列表
                                FormatToolButton(
                                    modifier = Modifier.weight(1f),
                                    enabled = effectiveToolbar.bodyFormatEnabled,
                                    active = effectiveToolbar.bullet && effectiveToolbar.bodyFormatEnabled,
                                    onClick = {
                                        flyout = ToolbarFlyout.NONE
                                        activeEditorRef?.toggleList(ParagraphStyle.BULLET)
                                    },
                                ) {
                                    Text(
                                        text = "•",
                                        fontSize = 24.sp,
                                        color = colors.ink,
                                    )
                                }
                                // 7. 待办列表
                                FormatToolButton(
                                    modifier = Modifier.weight(1f),
                                    enabled = effectiveToolbar.bodyFormatEnabled,
                                    active = effectiveToolbar.task && effectiveToolbar.bodyFormatEnabled,
                                    onClick = {
                                        flyout = ToolbarFlyout.NONE
                                        activeEditorRef?.toggleList(ParagraphStyle.TASK)
                                    },
                                ) {
                                    Icon(
                                        imageVector = MyNoteIcons.Circle,
                                        contentDescription = "待办列表",
                                        tint = colors.ink,
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                                // 8. 插入 ＋（黄色圆形主按钮）
                                Box(
                                    modifier = Modifier
                                        .size(39.dp)
                                        .clip(CircleShape)
                                        .background(colors.yellow)
                                        .clickable {
                                            flyout = if (flyout == ToolbarFlyout.INSERT) ToolbarFlyout.NONE else ToolbarFlyout.INSERT
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = MyNoteIcons.Plus,
                                        contentDescription = "插入",
                                        tint = Color(0xFF231E12),
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 编辑页「更多」下拉菜单（完全不透明 paper 背景）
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
                        .padding(top = 56.dp, end = 16.dp)
                        .width(184.dp)
                        .clickable(enabled = false) {},
                    shape = RoundedCornerShape(22.dp),
                    color = colors.paper,
                    shadowElevation = 12.dp,
                ) {
                    Column(modifier = Modifier.padding(vertical = 7.dp, horizontal = 4.dp)) {
                        SheetActionRow(
                            icon = MyNoteIcons.Pin,
                            title = if (pinned) "取消置顶" else "置顶",
                            onClick = { showMoreMenu = false; onTogglePin() },
                        )
                        SheetActionRow(
                            icon = MyNoteIcons.FolderInput,
                            title = "移动",
                            onClick = { showMoreMenu = false; onMoveNote() },
                        )
                        SheetActionRow(
                            icon = MyNoteIcons.Export,
                            title = "导出",
                            onClick = { showMoreMenu = false; onExportNote() },
                        )
                        SheetDivider()
                        SheetActionRow(
                            icon = MyNoteIcons.Trash,
                            title = "删除",
                            tint = colors.danger,
                            onClick = { showMoreMenu = false; onDeleteNote() },
                        )
                    }
                }
            }
        }

        // 媒体来源选择（系统选取 / 现场采集）
        mediaSourceKind?.let { kind ->
            val (label, pickLabel, captureLabel, captureIcon) = when (kind) {
                MediaKind.PHOTO -> listOf("图片", "从相册选择（保留原图）", "现场拍照", MyNoteIcons.Camera)
                MediaKind.VIDEO -> listOf("视频", "选择本地视频（保留原件）", "现场录像", MyNoteIcons.Film)
                MediaKind.AUDIO -> listOf("音频", "选择本地音频（保留原件）", "现场录音", MyNoteIcons.Mic)
            }
            MyNoteBottomSheet(
                title = "插入$label",
                onDismiss = { mediaSourceKind = null },
            ) {
                SheetActionRow(
                    icon = MyNoteIcons.Image,
                    title = pickLabel as String,
                    onClick = {
                        mediaSourceKind = null
                        onRequestPickMedia(kind, activeSectionBlockId)
                    },
                )
                SheetActionRow(
                    icon = captureIcon as androidx.compose.ui.graphics.vector.ImageVector,
                    title = captureLabel as String,
                    onClick = {
                        mediaSourceKind = null
                        onRequestCaptureMedia(kind, activeSectionBlockId)
                    },
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "附件将加密复制至应用私有目录，不会写入系统相册。",
                    fontSize = 13.sp,
                    color = colors.gray,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
        }

        // 插入表格维度选择器（默认 3×3，行 1~20，列 1~8）
        if (showTablePicker) {
            MyNoteBottomSheet(
                title = "插入表格",
                onDismiss = { showTablePicker = false },
            ) {
                CounterRow("行数", tableInitRows, 1, 20) { tableInitRows = it }
                Spacer(modifier = Modifier.height(10.dp))
                CounterRow("列数", tableInitCols, 1, 8) { tableInitCols = it }
                Spacer(modifier = Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MyNotePillButton(
                        text = "取消",
                        onClick = { showTablePicker = false },
                        backgroundColor = colors.field,
                        contentColor = colors.ink,
                        modifier = Modifier.weight(1f),
                    )
                    MyNotePillButton(
                        text = "插入",
                        onClick = {
                            showTablePicker = false
                            onInsertTable(activeSectionBlockId, tableInitRows, tableInitCols)
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun FormatToolButton(
    modifier: Modifier = Modifier,
    enabled: Boolean,
    active: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    Box(
        modifier = modifier
            .height(40.dp)
            .alpha(if (enabled) 1f else 0.28f)
            .clip(RoundedCornerShape(13.dp))
            .background(if (active && enabled) colors.active else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun HeadingFlyout(
    currentLevel: Int,
    onSelect: (Int) -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(21.dp),
        color = colors.paper,
        shadowElevation = 10.dp,
        modifier = Modifier.width(196.dp),
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            listOf(
                1 to ("标题" to HEADING_1_SIZE_SP),
                2 to ("标题" to HEADING_2_SIZE_SP),
                3 to ("标题" to HEADING_3_SIZE_SP),
                0 to ("非标题" to DEFAULT_FONT_SIZE_SP),
            ).forEach { (level, pair) ->
                val (label, sizeSp) = pair
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelect(level) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = label,
                        fontSize = sizeSp.sp,
                        fontWeight = if (level > 0) FontWeight.Bold else FontWeight.Normal,
                        color = colors.ink,
                        modifier = Modifier.weight(1f),
                    )
                    if (level == currentLevel) {
                        Icon(
                            imageVector = MyNoteIcons.Check,
                            contentDescription = "已选中",
                            tint = colors.gold,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FontSizeFlyout(
    currentSp: Int,
    onChange: (Int) -> Unit,
    onFinish: () -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    var isDragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableIntStateOf(currentSp.coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP)) }
    val displaySp = if (isDragging) dragValue else currentSp.coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP)

    Surface(
        shape = RoundedCornerShape(21.dp),
        color = colors.paper,
        shadowElevation = 10.dp,
        modifier = Modifier.fillMaxWidth(0.86f),
    ) {
        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("$MIN_FONT_SIZE_SP", fontSize = 13.sp, color = colors.gray)
                Text(
                    text = "$displaySp sp",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.ink,
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Text("$MAX_FONT_SIZE_SP", fontSize = 13.sp, color = colors.gray)
            }
            Slider(
                value = displaySp.toFloat(),
                onValueChange = {
                    val v = it.toInt().coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP)
                    if (!isDragging) {
                        isDragging = true
                        dragValue = v
                        onChange(v)
                    } else if (v != dragValue) {
                        dragValue = v
                        onChange(v)
                    }
                },
                onValueChangeFinished = {
                    isDragging = false
                    onFinish()
                },
                valueRange = MIN_FONT_SIZE_SP.toFloat()..MAX_FONT_SIZE_SP.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = colors.orange,
                    activeTrackColor = colors.orange,
                    inactiveTrackColor = colors.line,
                ),
            )
        }
    }
}

@Composable
private fun InsertFlyout(onPick: (MediaKind?) -> Unit) {
    val colors = MyNoteThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(21.dp),
        color = colors.paper,
        shadowElevation = 10.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            listOf(
                Triple(MyNoteIcons.Image, "图片", MediaKind.PHOTO),
                Triple(MyNoteIcons.Film, "视频", MediaKind.VIDEO),
                Triple(MyNoteIcons.Mic, "音频", MediaKind.AUDIO),
                Triple(MyNoteIcons.Table, "表格", null),
            ).forEach { (icon, label, kind) ->
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onPick(kind) }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(imageVector = icon, contentDescription = label, tint = colors.ink, modifier = Modifier.size(23.dp))
                    Spacer(modifier = Modifier.height(5.dp))
                    Text(text = label, fontSize = 13.sp, color = colors.ink)
                }
            }
        }
    }
}

@Composable
private fun TableToolsFlyout(
    onAddRow: () -> Unit,
    onAddCol: () -> Unit,
    onDeleteRow: () -> Unit,
    onDeleteCol: () -> Unit,
    onDeleteTable: () -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(21.dp),
        color = colors.paper,
        shadowElevation = 10.dp,
        modifier = Modifier.fillMaxWidth(0.9f),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TableToolChip("下方加行", Modifier.weight(1f), onAddRow)
                TableToolChip("右侧加列", Modifier.weight(1f), onAddCol)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TableToolChip("删除行", Modifier.weight(1f), onDeleteRow)
                TableToolChip("删除列", Modifier.weight(1f), onDeleteCol)
            }
            TableToolChip("删除表格", Modifier.fillMaxWidth(), onDeleteTable, textColor = colors.danger)
        }
    }
}

@Composable
private fun TableToolChip(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    textColor: Color = MyNoteThemeTokens.colors.ink,
) {
    val colors = MyNoteThemeTokens.colors
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(colors.field)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, fontSize = 14.sp, color = textColor, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun CounterRow(
    label: String,
    value: Int,
    min: Int,
    max: Int,
    onChange: (Int) -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, fontSize = 16.sp, color = colors.ink, modifier = Modifier.weight(1f))
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .background(colors.field)
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundIconButton(
                icon = MyNoteIcons.Minus,
                contentDescription = "减少$label",
                enabled = value > min,
                onClick = { onChange((value - 1).coerceAtLeast(min)) },
                elevated = false,
                size = 36.dp,
                iconSize = 16.dp,
            )
            Text(
                text = "$value",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = colors.ink,
                modifier = Modifier.padding(horizontal = 14.dp),
            )
            RoundIconButton(
                icon = MyNoteIcons.Plus,
                contentDescription = "增加$label",
                enabled = value < max,
                onClick = { onChange((value + 1).coerceAtMost(max)) },
                elevated = false,
                size = 36.dp,
                iconSize = 16.dp,
            )
        }
    }
}

@Composable
private fun InlineMediaCard(
    block: MediaBlock,
    attachment: AttachmentEntity?,
    mediaStore: PrivateMediaStore?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    val density = LocalDensity.current
    val shape = RoundedCornerShape(15.dp)

    when (block.kind) {
        MediaKind.PHOTO -> {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(colors.field)
                    .then(
                        if (selected) Modifier.border(3.dp, colors.yellow, shape) else Modifier,
                    )
                    .clickable(onClick = onClick),
            ) {
                val targetWidthPx = with(density) { maxWidth.roundToPx() }
                var bitmap by remember(attachment?.id) { mutableStateOf<Bitmap?>(null) }
                LaunchedEffect(attachment?.id, targetWidthPx) {
                    if (attachment != null && mediaStore != null && targetWidthPx > 0) {
                        bitmap = mediaStore.loadInlinePhotoBitmap(attachment, targetWidthPx = targetWidthPx)
                    }
                }

                val bmp = bitmap
                if (bmp != null) {
                    val ratio = (bmp.width.toFloat() / bmp.height.coerceAtLeast(1)).coerceIn(0.6f, 2.2f)
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = block.fileName.ifBlank { "笔记图片" },
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().aspectRatio(ratio),
                    )
                } else {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(160.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(text = "图片", color = colors.gray, fontSize = 14.sp)
                    }
                }
                if (selected) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(colors.yellow.copy(alpha = 0.2f)),
                    )
                }
            }
        }
        MediaKind.VIDEO -> {
            var bitmap by remember(attachment?.id) { mutableStateOf<Bitmap?>(null) }
            LaunchedEffect(attachment?.id) {
                if (attachment != null && mediaStore != null) {
                    bitmap = mediaStore.loadThumbnailBitmap(attachment, maxEdgePx = 1024)
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(shape)
                    .background(Color(0xFF1F2024))
                    .then(
                        if (selected) Modifier.border(3.dp, colors.yellow, shape) else Modifier,
                    )
                    .clickable(onClick = onClick),
                contentAlignment = Alignment.Center,
            ) {
                bitmap?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = block.fileName.ifBlank { "视频封面" },
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (selected) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(colors.yellow.copy(alpha = 0.2f)),
                    )
                }
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(Color(0x9E151517)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(imageVector = MyNoteIcons.Play, contentDescription = "播放视频", tint = Color.White, modifier = Modifier.size(26.dp))
                }
                val dur = attachment?.durationMs ?: block.durationMs
                if (dur > 0) {
                    Text(
                        text = formatDuration(dur),
                        color = Color.White,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(10.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0x99000000))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
            }
        }
        MediaKind.AUDIO -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(if (selected) colors.tint else colors.field)
                    .then(
                        if (selected) Modifier.border(2.5.dp, colors.yellow, shape) else Modifier,
                    )
                    .clickable(onClick = onClick)
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(36.dp).clip(CircleShape).background(colors.yellow),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(imageVector = MyNoteIcons.Play, contentDescription = "播放音频", tint = Color(0xFF231E12), modifier = Modifier.size(18.dp))
                }
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = attachment?.originalName ?: block.fileName.ifBlank { "语音备忘录" },
                    fontSize = 14.sp,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = formatDuration(attachment?.durationMs ?: block.durationMs),
                    fontSize = 12.sp,
                    color = colors.gray,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Icon(imageVector = MyNoteIcons.Mic, contentDescription = null, tint = colors.gray, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun InlineEditableTable(
    table: TableBlock,
    activeCell: Triple<String, Int, Int>?,
    selected: Boolean,
    onCellFocused: (Int, Int) -> Unit,
    onCellTextChange: (Int, Int, String) -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    val shape = RoundedCornerShape(4.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) colors.yellow.copy(alpha = 0.14f) else Color.Transparent, shape)
            .border(if (selected) 2.5.dp else 1.dp, if (selected) colors.yellow else colors.gray, shape),
    ) {
        table.rows.forEachIndexed { rIdx, row ->
            Row(modifier = Modifier.fillMaxWidth()) {
                row.forEachIndexed { cIdx, cell ->
                    val isSelected = activeCell?.let { it.first == table.id && it.second == rIdx && it.third == cIdx } == true
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .border(0.5.dp, colors.gray)
                            .background(if (isSelected) colors.tint else Color.Transparent)
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                    ) {
                        BasicTextField(
                            value = cell.plainText,
                            onValueChange = { onCellTextChange(rIdx, cIdx, it) },
                            textStyle = TextStyle(
                                color = colors.ink,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                            ),
                            cursorBrush = SolidColor(colors.orange),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { fs ->
                                    if (fs.isFocused) onCellFocused(rIdx, cIdx)
                                },
                        )
                    }
                }
            }
        }
    }
}
