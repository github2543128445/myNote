package app.mynote.editor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Editable
import android.text.Layout
import android.text.Selection
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.util.AttributeSet
import android.util.TypedValue
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.widget.EditText
import app.mynote.document.DEFAULT_FONT_SIZE_SP
import app.mynote.document.DocPosition
import app.mynote.document.DocSelection
import app.mynote.document.DocumentBlock
import app.mynote.document.DocumentEditorEngine
import app.mynote.document.FormatToolbarState
import app.mynote.document.InlineStyle
import app.mynote.document.MAX_FONT_SIZE_SP
import app.mynote.document.MIN_FONT_SIZE_SP
import app.mynote.document.NoteDocument
import app.mynote.document.ParagraphStyle
import app.mynote.document.TextBlock
import app.mynote.document.TextRun
import app.mynote.document.mergeRuns
import app.mynote.document.newBlockId
import kotlin.math.roundToInt

/**
 * 段落级元数据 Span，绑定稳定 blockId、段落样式和待办勾选状态。
 * 随 EditText 内部换行/删除自动维护，便于将 Editable 无损映射回语义 TextBlock 列表。
 */
class ParagraphMetaSpan(
    val blockId: String,
    val style: ParagraphStyle,
    val checked: Boolean = false,
)

/**
 * 圆点列表自定义绘制 Span（单级实心圆）。
 */
class BulletDotLeadingSpan(
    private val marginPx: Int,
    private val dotRadiusPx: Float,
    private val color: Int,
) : LeadingMarginSpan {
    override fun getLeadingMargin(first: Boolean): Int = marginPx

    override fun drawLeadingMargin(
        c: Canvas,
        p: Paint,
        x: Int,
        dir: Int,
        top: Int,
        baseline: Int,
        bottom: Int,
        text: CharSequence,
        start: Int,
        end: Int,
        first: Boolean,
        layout: Layout?,
    ) {
        if (!first) return
        val oldColor = p.color
        val oldStyle = p.style
        p.color = color
        p.style = Paint.Style.FILL
        val cx = x + dir * (marginPx * 0.45f)
        val cy = (top + baseline) * 0.52f + dotRadiusPx * 0.6f
        c.drawCircle(cx, cy, dotRadiusPx, p)
        p.color = oldColor
        p.style = oldStyle
    }
}

/**
 * 待办列表自定义绘制 Span（空心圆 / 备忘录黄实心打勾圆）。
 */
class TaskCheckboxLeadingSpan(
    val blockId: String,
    val checked: Boolean,
    private val marginPx: Int,
    private val radiusPx: Float,
    private val strokeColor: Int,
    private val yellowFillColor: Int,
    private val checkMarkColor: Int,
    private val strokeWidthPx: Float,
) : LeadingMarginSpan {
    override fun getLeadingMargin(first: Boolean): Int = marginPx

    override fun drawLeadingMargin(
        c: Canvas,
        p: Paint,
        x: Int,
        dir: Int,
        top: Int,
        baseline: Int,
        bottom: Int,
        text: CharSequence,
        start: Int,
        end: Int,
        first: Boolean,
        layout: Layout?,
    ) {
        if (!first) return
        val oldColor = p.color
        val oldStyle = p.style
        val oldStroke = p.strokeWidth
        val oldCap = p.strokeCap
        val oldJoin = p.strokeJoin

        val cx = x + dir * (radiusPx + strokeWidthPx * 1.2f)
        val cy = baseline - radiusPx * 0.7f

        if (checked) {
            p.style = Paint.Style.FILL
            p.color = yellowFillColor
            c.drawCircle(cx, cy, radiusPx, p)

            p.style = Paint.Style.STROKE
            p.color = checkMarkColor
            p.strokeWidth = strokeWidthPx * 1.25f
            p.strokeCap = Paint.Cap.ROUND
            p.strokeJoin = Paint.Join.ROUND
            val r = radiusPx
            c.drawLine(cx - r * 0.42f, cy + r * 0.02f, cx - r * 0.12f, cy + r * 0.34f, p)
            c.drawLine(cx - r * 0.12f, cy + r * 0.34f, cx + r * 0.44f, cy - r * 0.30f, p)
        } else {
            p.style = Paint.Style.STROKE
            p.color = strokeColor
            p.strokeWidth = strokeWidthPx
            c.drawCircle(cx, cy, radiusPx, p)
        }

        p.color = oldColor
        p.style = oldStyle
        p.strokeWidth = oldStroke
        p.strokeCap = oldCap
        p.strokeJoin = oldJoin
    }
}

/**
 * 原生跨段落富文本编辑控件（直接继承 EditText，零 WebView）。
 * 重点保证：
 * - 中文拼音组合输入（composing spans）期间绝不重建 text 或打断候选词。
 * - 独立管理段落样式（H1~H3、圆点、待办）与行内样式（字号 12~32 sp、粗体、斜体）。
 * - 严格实现 design.md 第 4.2 节的纯标题禁用与标题/正文混选规则。
 * - 支持直接点击待办圆圈切换勾选状态。
 */
class RichNoteEditText @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : EditText(context, attrs) {

    data class Palette(
        val ink: Int,
        val gray: Int,
        val yellow: Int,
        val checkMark: Int,
        val selectionHighlight: Int,
    )

    private var palette = Palette(
        ink = 0xFF1A1B1D.toInt(),
        gray = 0xFF71757C.toInt(),
        yellow = 0xFFFFCF36.toInt(),
        checkMark = 0xFF302911.toInt(),
        selectionHighlight = 0x59FFCF36,
    )

    private var initialized = false
    private var suppressWatcher = false
    private var insideFormatCommand = false
    private var formatLockActive = false
    // 记录持续格式编辑期间的选区（保留选区方向），防止 OEM/输入法在修改 Span 或拖动滑块时丢失选区。
    private var retainedSelection: Pair<Int, Int>? = null
    private var lastRenderedKey: Int = 0
    private var pendingStyle: InlineStyle = InlineStyle.Default
    private var paragraphIds: MutableList<String> = mutableListOf()
    private var blockStyles: MutableList<ParagraphStyle> = mutableListOf()
    private var blockChecked: MutableList<Boolean> = mutableListOf()

    var onBlocksChanged: ((List<TextBlock>, String?) -> Unit)? = null
    var onSelectionFormatChanged: ((FormatToolbarState, InlineStyle) -> Unit)? = null
    var onFocusedCallback: (() -> Unit)? = null
    var onBackspaceAtStart: (() -> Boolean)? = null
    var onClearBlockSelection: (() -> Unit)? = null
    var hasSelectedBlock: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (!formatLockActive) {
                isCursorVisible = !value
            }
            invalidate()
        }

    private val density = context.resources.displayMetrics.density
    private val bulletMarginPx = (24 * density).roundToInt()
    private val taskMarginPx = (32 * density).roundToInt()
    private val taskRadiusPx = 10.5f * density
    private val bulletRadiusPx = 3.2f * density
    private val strokeWidthPx = 1.6f * density

    init {
        background = null
        setPadding(0, 0, 0, 0)
        setLineSpacing(4f * density, 1.38f)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, DEFAULT_FONT_SIZE_SP.toFloat())
        highlightColor = palette.selectionHighlight
        includeFontPadding = true
        setHorizontallyScrolling(false)
        setGravity(android.view.Gravity.TOP or android.view.Gravity.START)

        addTextChangedListener(object : TextWatcher {
            private var beforeText: String = ""
            private var changeStart = 0
            private var beforeCount = 0
            private var afterCount = 0

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                if (suppressWatcher || s == null) return
                beforeText = s.toString()
                changeStart = start
                beforeCount = count
                afterCount = after
            }

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

            override fun afterTextChanged(s: Editable?) {
                if (suppressWatcher || s == null) return
                // 用户开始实际输入/删除文字时，结束持续格式选区锁定。
                if (!insideFormatCommand && formatLockActive) {
                    endFormatSession()
                }
                if (!insideFormatCommand && hasSelectedBlock && afterCount > 0) {
                    onClearBlockSelection?.invoke()
                }
                val composingStart = BaseInputConnection.getComposingSpanStart(s)
                val composingEnd = BaseInputConnection.getComposingSpanEnd(s)
                val isComposing = composingStart != -1 && composingEnd != -1

                handleParagraphStructureSync(beforeText, s, changeStart, beforeCount, afterCount)

                if (!isComposing) {
                    applyVisualSpansForTyping(s, changeStart, afterCount)
                    reapplyParagraphSpans(s)
                    emitBlocksChanged(coalesceKey = if (afterCount > 0 && !s.substring(changeStart, (changeStart + afterCount).coerceAtMost(s.length)).contains('\n')) "typing" else null)
                }
                emitToolbarState()
            }
        })

        setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) onFocusedCallback?.invoke()
            emitToolbarState()
        }
        initialized = true
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val base = super.onCreateInputConnection(outAttrs) ?: return null
        return object : InputConnectionWrapper(base, true) {
            private var consumeNextDelUp = false

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_DEL) {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        if (handleBackspaceAction()) {
                            consumeNextDelUp = true
                            return true
                        }
                        consumeNextDelUp = false
                    } else if (event.action == KeyEvent.ACTION_UP && consumeNextDelUp) {
                        consumeNextDelUp = false
                        return true
                    }
                }
                return super.sendKeyEvent(event)
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                if (beforeLength > 0 && afterLength == 0 && handleBackspaceAction()) {
                    return true
                }
                return super.deleteSurroundingText(beforeLength, afterLength)
            }

            override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
                if (beforeLength > 0 && afterLength == 0 && handleBackspaceAction()) {
                    return true
                }
                return super.deleteSurroundingTextInCodePoints(beforeLength, afterLength)
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DEL && handleBackspaceAction()) {
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        if (!initialized || suppressWatcher || insideFormatCommand || text == null) return
        val len = text?.length ?: 0
        val s = selStart.coerceIn(0, len)
        val e = selEnd.coerceIn(0, len)
        if (hasSelectedBlock && (s != e || s != 0)) {
            onClearBlockSelection?.invoke()
        }
        if (s != e) {
            retainedSelection = s to e
            if (formatLockActive) {
                syncRetainedHighlightSpan(text)
            }
            emitToolbarState()
            return
        }
        // 在持续格式编辑会话中，忽略工具栏/系统菜单关闭导致的瞬时选区塌陷，保留用户选中文字。
        if (formatLockActive && retainedSelection != null) {
            syncRetainedHighlightSpan(text)
            emitToolbarState()
            return
        }
        retainedSelection = null
        syncPendingStyleFromCaret(s, e)
        emitToolbarState()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            if (formatLockActive) {
                // 用户主动点击编辑区（空白处/其他位置/重新选字），退出持续格式编辑会话。
                endFormatSession()
            }
            if (hasSelectedBlock) {
                onClearBlockSelection?.invoke()
            }
        }
        if (event.action == MotionEvent.ACTION_UP) {
            val toggled = tryToggleTaskAtTouch(event.x, event.y)
            if (toggled) {
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    /**
     * 开启持续格式编辑会话：
     * 锁定当前非空选区后，主动关闭系统易抖动/易错位的浮动选区手柄，
     * 改用与 Span 同步重绘的统一黄色高亮，确保连续改格式与拖动字号全程稳定美观。
     */
    fun beginFormatSession() {
        val ed = text ?: return
        val liveStart = selectionStart.coerceIn(0, ed.length)
        val liveEnd = selectionEnd.coerceIn(0, ed.length)
        val targetRange = when {
            liveStart != liveEnd -> liveStart to liveEnd
            retainedSelection != null -> {
                val (rs, re) = retainedSelection!!
                val cs = rs.coerceIn(0, ed.length)
                val ce = re.coerceIn(0, ed.length)
                if (cs != ce) cs to ce else null
            }
            else -> null
        } ?: return

        retainedSelection = targetRange
        val alreadyLocked = formatLockActive
        formatLockActive = true
        if (!alreadyLocked || liveStart != liveEnd) {
            suppressWatcher = true
            insideFormatCommand = true
            try {
                // 将原生选区收至端点并隐藏光标，立即关闭 OEM 浮动圆点手柄与复制菜单；
                // 同时保留有效 InputConnection 锚点，并用自绘黄色背景高亮标出被格式化的文字。
                val anchorEnd = maxOf(targetRange.first, targetRange.second).coerceIn(0, ed.length)
                Selection.setSelection(ed, anchorEnd, anchorEnd)
                isCursorVisible = false
                syncRetainedHighlightSpan(ed)
            } finally {
                insideFormatCommand = false
                suppressWatcher = false
            }
        }
    }

    /**
     * 结束持续格式编辑会话，清除临时高亮遮罩并恢复光标可见。
     */
    fun endFormatSession() {
        val hadLock = formatLockActive || retainedSelection != null
        formatLockActive = false
        clearRetainedHighlightSpan(text)
        isCursorVisible = true
        val ed = text
        if (ed != null && selectionStart == selectionEnd) {
            retainedSelection = null
        }
        if (hadLock && ed != null) {
            emitToolbarState()
        }
    }

    /**
     * 页面销毁/退出编辑器前彻底释放选区与系统手柄弹窗，杜绝手柄泄漏到首页。
     */
    fun releaseSelectionOnExit() {
        formatLockActive = false
        retainedSelection = null
        val ed = text
        clearRetainedHighlightSpan(ed)
        if (ed != null) {
            suppressWatcher = true
            insideFormatCommand = true
            try {
                Selection.removeSelection(ed)
            } finally {
                insideFormatCommand = false
                suppressWatcher = false
            }
        }
        isCursorVisible = true
        clearFocus()
    }

    /**
     * 将焦点与光标精确移动到指定段落块的开头或末尾。
     */
    fun focusBlock(blockId: String, atEnd: Boolean): Boolean {
        val ed = text ?: return false
        val idx = paragraphIds.indexOf(blockId)
        if (idx < 0) return false
        val ranges = splitLineRanges(ed.toString())
        val range = ranges.getOrNull(idx) ?: return false
        val targetOffset = (if (atEnd) range.last else range.first).coerceIn(0, ed.length)
        requestFocus()
        isCursorVisible = !hasSelectedBlock && !formatLockActive
        Selection.setSelection(ed, targetOffset, targetOffset)
        syncPendingStyleFromCaret(targetOffset, targetOffset)
        emitToolbarState()
        return true
    }

    /**
     * 在当前仍处于锁定格式选区时将光标移至末尾并退出锁定（点击空白区域时调用）。
     */
    fun clearSelectionAndMoveToEnd() {
        endFormatSession()
        retainedSelection = null
        val ed = text ?: return
        isCursorVisible = true
        requestFocus()
        Selection.setSelection(ed, ed.length, ed.length)
        syncPendingStyleFromCaret(ed.length, ed.length)
        emitToolbarState()
    }

    fun applyPalette(newPalette: Palette) {
        if (palette == newPalette) return
        palette = newPalette
        setTextColor(palette.ink)
        setHintTextColor(palette.gray and 0x00FFFFFF or 0xBF000000.toInt())
        highlightColor = palette.selectionHighlight
        text?.let { ed ->
            suppressWatcher = true
            reapplyParagraphSpans(ed)
            suppressWatcher = false
        }
    }

    /**
     * 从文档块列表同步内容到 EditText（避免在内容完全相同或组合输入中重建）。
     */
    fun bindBlocks(blocks: List<TextBlock>, force: Boolean = false) {
        val safeBlocks = blocks.ifEmpty { listOf(TextBlock.empty()) }
        val newKey = safeBlocks.hashCode()
        val editable = text
        val isComposing = editable != null &&
            BaseInputConnection.getComposingSpanStart(editable) != -1 &&
            BaseInputConnection.getComposingSpanEnd(editable) != -1
        if (!force && (newKey == lastRenderedKey || isComposing)) {
            return
        }

        val prevStart = selectionStart.coerceAtLeast(0)
        val prevEnd = selectionEnd.coerceAtLeast(0)
        val hadFocus = hasFocus()

        suppressWatcher = true
        try {
            paragraphIds = safeBlocks.map { it.id }.toMutableList()
            blockStyles = safeBlocks.map { it.style }.toMutableList()
            blockChecked = safeBlocks.map { it.checked }.toMutableList()

            val ssb = SpannableStringBuilder()
            safeBlocks.forEachIndexed { idx, block ->
                if (idx > 0) ssb.append('\n')
                val pStart = ssb.length
                for (run in block.runs) {
                    if (run.text.isEmpty()) continue
                    val rStart = ssb.length
                    ssb.append(run.text)
                    val rEnd = ssb.length
                    if (!block.style.isHeading) {
                        applyInlineSpansToRange(ssb, rStart, rEnd, run.style)
                    }
                }
                val pEnd = ssb.length
                if (block.style.isHeading && pEnd > pStart) {
                    applyHeadingSpans(ssb, pStart, pEnd, block.style)
                }
            }
            reapplyParagraphSpans(ssb)
            setText(ssb, BufferType.EDITABLE)
            val newLen = text?.length ?: 0
            setSelection(prevStart.coerceAtMost(newLen), prevEnd.coerceAtMost(newLen))
            if (hadFocus && !hasFocus()) requestFocus()
            lastRenderedKey = newKey
        } finally {
            suppressWatcher = false
        }
        emitToolbarState()
    }

    /**
     * 将当前 Editable 导出为规范化的 TextBlock 列表。
     */
    fun extractBlocks(): List<TextBlock> {
        val ed = text ?: return listOf(TextBlock.empty())
        ensureMetadataCount(ed)
        val rawText = ed.toString()
        val lines = splitLineRanges(rawText)
        return lines.mapIndexed { idx, range ->
            val id = paragraphIds.getOrElse(idx) { newBlockId() }
            val style = blockStyles.getOrElse(idx) { ParagraphStyle.PARAGRAPH }
            val checked = blockChecked.getOrElse(idx) { false }
            val runs = if (style.isHeading) {
                listOf(TextRun(rawText.substring(range.first, range.last)))
            } else {
                extractRunsInRange(ed, range.first, range.last)
            }
            TextBlock(id = id, style = style, runs = runs, checked = if (style == ParagraphStyle.TASK) checked else false)
                .normalized()
        }
    }

    fun getCurrentToolbarState(): FormatToolbarState {
        val ed = text ?: return FormatToolbarState()
        val blocks = extractBlocks()
        val doc = NoteDocument(blocks = blocks)
        val (selA, selB) = activeSelectionRange(ed)
        val sel = toDocSelection(ed, selA, selB)
        return DocumentEditorEngine.analyzeToolbarState(
            document = doc,
            selection = sel,
            titleFocused = false,
            pendingStyle = pendingStyle,
        )
    }

    // ==================== 外部格式化命令（工具栏 & 快捷键共用） ====================

    fun applyHeading(level: Int) {
        val ed = text ?: return
        beginFormatSession()
        finishComposingIfNeeded()
        val (selA, selB) = activeSelectionRange(ed)
        val sel = toDocSelection(ed, selA, selB)
        val targetStyle = ParagraphStyle.fromHeadingLevel(level)
        val startIdx = sel.start.blockIndex.coerceIn(0, blockStyles.lastIndex)
        val endIdx = sel.end.blockIndex.coerceIn(startIdx, blockStyles.lastIndex)

        withPreservedSelection(ed, selA, selB) {
            val ranges = splitLineRanges(ed.toString())
            for (idx in startIdx..endIdx) {
                blockStyles[idx] = targetStyle
                blockChecked[idx] = false
                if (targetStyle.isHeading && idx in ranges.indices) {
                    val r = ranges[idx]
                    clearInlineSpansInRange(ed, r.first, r.last)
                }
            }
            reapplyParagraphSpans(ed)
            if (targetStyle == ParagraphStyle.PARAGRAPH) {
                pendingStyle = InlineStyle.Default
            }
        }
        emitBlocksChanged(coalesceKey = null)
        emitToolbarState()
    }

    fun setFontSize(sizeSp: Int, coalesceKey: String? = "font_size_drag") {
        val clamped = sizeSp.coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP)
        beginFormatSession()
        val state = getCurrentToolbarState()
        if (state.onlyHeadings) return
        val ed = text ?: return
        val (selA, selB) = activeSelectionRange(ed)
        val start = minOf(selA, selB)
        val end = maxOf(selA, selB)
        if (start == end) {
            pendingStyle = pendingStyle.copy(fontSizeSp = clamped)
            emitToolbarState()
            return
        }
        withPreservedSelection(ed, selA, selB) {
            applyInlineCommandToBodyRanges(ed, start, end) { it.copy(fontSizeSp = clamped) }
        }
        emitBlocksChanged(coalesceKey = coalesceKey)
        emitToolbarState()
    }

    fun toggleBold() {
        beginFormatSession()
        val state = getCurrentToolbarState()
        if (state.onlyHeadings) return
        val target = !state.bold
        val ed = text ?: return
        val (selA, selB) = activeSelectionRange(ed)
        val start = minOf(selA, selB)
        val end = maxOf(selA, selB)
        if (start == end) {
            pendingStyle = pendingStyle.copy(bold = target)
            emitToolbarState()
            return
        }
        withPreservedSelection(ed, selA, selB) {
            applyInlineCommandToBodyRanges(ed, start, end) { it.copy(bold = target) }
        }
        emitBlocksChanged(coalesceKey = null)
        emitToolbarState()
    }

    fun toggleItalic() {
        beginFormatSession()
        val state = getCurrentToolbarState()
        if (state.onlyHeadings) return
        val target = !state.italic
        val ed = text ?: return
        val (selA, selB) = activeSelectionRange(ed)
        val start = minOf(selA, selB)
        val end = maxOf(selA, selB)
        if (start == end) {
            pendingStyle = pendingStyle.copy(italic = target)
            emitToolbarState()
            return
        }
        withPreservedSelection(ed, selA, selB) {
            applyInlineCommandToBodyRanges(ed, start, end) { it.copy(italic = target) }
        }
        emitBlocksChanged(coalesceKey = null)
        emitToolbarState()
    }

    fun toggleList(targetList: ParagraphStyle) {
        beginFormatSession()
        val state = getCurrentToolbarState()
        if (state.onlyHeadings) return
        val ed = text ?: return
        val (selA, selB) = activeSelectionRange(ed)
        val sel = toDocSelection(ed, selA, selB)
        val startIdx = sel.start.blockIndex.coerceIn(0, blockStyles.lastIndex)
        val endIdx = sel.end.blockIndex.coerceIn(startIdx, blockStyles.lastIndex)
        val bodyIndices = (startIdx..endIdx).filter { !blockStyles[it].isHeading }
        if (bodyIndices.isEmpty()) return
        val allAlreadyTarget = bodyIndices.all { blockStyles[it] == targetList }
        val newStyle = if (allAlreadyTarget) ParagraphStyle.PARAGRAPH else targetList

        withPreservedSelection(ed, selA, selB) {
            for (idx in bodyIndices) {
                blockStyles[idx] = newStyle
                if (newStyle != ParagraphStyle.TASK) {
                    blockChecked[idx] = false
                }
            }
            reapplyParagraphSpans(ed)
        }
        emitBlocksChanged(coalesceKey = null)
        emitToolbarState()
    }

    // ==================== 内部辅助 ====================

    private fun finishComposingIfNeeded() {
        text?.let { BaseInputConnection.removeComposingSpans(it) }
    }

    private fun emitBlocksChanged(coalesceKey: String?) {
        val blocks = extractBlocks()
        lastRenderedKey = blocks.hashCode()
        onBlocksChanged?.invoke(blocks, coalesceKey)
    }

    private fun emitToolbarState() {
        onSelectionFormatChanged?.invoke(getCurrentToolbarState(), pendingStyle)
    }

    private fun ensureMetadataCount(ed: Editable) {
        val lineCount = splitLineRanges(ed.toString()).size
        while (paragraphIds.size < lineCount) paragraphIds.add(newBlockId())
        while (blockStyles.size < lineCount) blockStyles.add(ParagraphStyle.PARAGRAPH)
        while (blockChecked.size < lineCount) blockChecked.add(false)
        while (paragraphIds.size > lineCount) paragraphIds.removeAt(paragraphIds.lastIndex)
        while (blockStyles.size > lineCount) blockStyles.removeAt(blockStyles.lastIndex)
        while (blockChecked.size > lineCount) blockChecked.removeAt(blockChecked.lastIndex)
    }

    private fun handleParagraphStructureSync(
        beforeText: String,
        after: Editable,
        start: Int,
        beforeCount: Int,
        afterCount: Int,
    ) {
        val afterStr = after.toString()
        val beforeLines = splitLineRanges(beforeText)
        val afterLines = splitLineRanges(afterStr)
        if (beforeLines.size == afterLines.size) {
            ensureMetadataCount(after)
            return
        }

        val lineIdx = lineIndexForOffset(beforeText, start).coerceIn(0, (blockStyles.size - 1).coerceAtLeast(0))
        val delta = afterLines.size - beforeLines.size

        if (delta > 0) {
            // 回车换行：检测列表续行 / 空列表项退出 / 标题末尾换行变正文
            val currentStyle = blockStyles.getOrElse(lineIdx) { ParagraphStyle.PARAGRAPH }
            val beforeLineRange = beforeLines.getOrElse(lineIdx) { 0..0 }
            val beforeLineText = beforeText.substring(beforeLineRange.first, beforeLineRange.last)
            val isSingleEnter = delta == 1 && afterCount == 1 && afterStr.getOrNull(start) == '\n'

            if (isSingleEnter && currentStyle.isList && beforeLineText.isEmpty()) {
                // 空列表项按回车：退出列表，不新增列表行
                suppressWatcher = true
                after.delete(start, start + 1)
                blockStyles[lineIdx] = ParagraphStyle.PARAGRAPH
                blockChecked[lineIdx] = false
                setSelection(start.coerceAtMost(after.length))
                suppressWatcher = false
                return
            }

            repeat(delta) { step ->
                val insertIdx = (lineIdx + 1 + step).coerceIn(0, paragraphIds.size)
                val nextStyle = when {
                    isSingleEnter && currentStyle.isList -> currentStyle
                    isSingleEnter && currentStyle.isHeading -> {
                        val atEndOfHeading = start >= beforeLineRange.last
                        if (atEndOfHeading) ParagraphStyle.PARAGRAPH else currentStyle
                    }
                    else -> ParagraphStyle.PARAGRAPH
                }
                paragraphIds.add(insertIdx, newBlockId())
                blockStyles.add(insertIdx, nextStyle)
                blockChecked.add(insertIdx, false)
            }
        } else {
            // 合并行（退格/删除换行）
            val removeCount = (-delta).coerceAtMost((paragraphIds.size - 1).coerceAtLeast(0))
            repeat(removeCount) {
                val removeIdx = (lineIdx + 1).coerceAtMost(paragraphIds.lastIndex)
                if (removeIdx > 0 || paragraphIds.size > 1) {
                    paragraphIds.removeAt(removeIdx)
                    blockStyles.removeAt(removeIdx)
                    blockChecked.removeAt(removeIdx)
                }
            }
        }
        ensureMetadataCount(after)
    }

    private fun handleBackspaceAction(): Boolean {
        val ed = text ?: return false
        val composingStart = BaseInputConnection.getComposingSpanStart(ed)
        val composingEnd = BaseInputConnection.getComposingSpanEnd(ed)
        if (composingStart != -1 && composingEnd != -1) {
            return false
        }
        // 已选中前置非文字块时，优先直接触发删除，避免软键盘状态差异导致二次退格失效。
        if (hasSelectedBlock) {
            return onBackspaceAtStart?.invoke() == true
        }
        if (tryExitListOnBackspace()) {
            return true
        }
        if (selectionStart == 0 && selectionEnd == 0) {
            return onBackspaceAtStart?.invoke() == true
        }
        return false
    }

    private fun tryExitListOnBackspace(): Boolean {
        val ed = text ?: return false
        val start = selectionStart
        val end = selectionEnd
        if (start != end) return false
        val ranges = splitLineRanges(ed.toString())
        val lineIdx = lineIndexForOffset(ed.toString(), start)
        val range = ranges.getOrNull(lineIdx) ?: return false
        val style = blockStyles.getOrElse(lineIdx) { ParagraphStyle.PARAGRAPH }
        if (start == range.first && style.isList) {
            suppressWatcher = true
            blockStyles[lineIdx] = ParagraphStyle.PARAGRAPH
            blockChecked[lineIdx] = false
            reapplyParagraphSpans(ed)
            suppressWatcher = false
            emitBlocksChanged(coalesceKey = null)
            emitToolbarState()
            return true
        }
        return false
    }

    private fun tryToggleTaskAtTouch(touchX: Float, touchY: Float): Boolean {
        val ed = text ?: return false
        val lay = layout ?: return false
        if (touchX > taskMarginPx + 8 * density) return false
        val line = lay.getLineForVertical((touchY - totalPaddingTop + scrollY).toInt().coerceAtLeast(0))
        val lineStartOffset = lay.getLineStart(line)
        val blockIdx = lineIndexForOffset(ed.toString(), lineStartOffset)
        if (blockStyles.getOrNull(blockIdx) != ParagraphStyle.TASK) return false
        val range = splitLineRanges(ed.toString()).getOrNull(blockIdx) ?: return false
        // 确保只响应首行左侧圆圈点击
        if (lineStartOffset > range.first) return false

        suppressWatcher = true
        blockChecked[blockIdx] = !(blockChecked.getOrElse(blockIdx) { false })
        reapplyParagraphSpans(ed)
        suppressWatcher = false
        emitBlocksChanged(coalesceKey = null)
        return true
    }

    private fun applyVisualSpansForTyping(ed: Editable, changeStart: Int, afterCount: Int) {
        if (afterCount <= 0) return
        val end = (changeStart + afterCount).coerceAtMost(ed.length)
        if (changeStart >= end) return
        val lineIdx = lineIndexForOffset(ed.toString(), changeStart)
        if (blockStyles.getOrElse(lineIdx) { ParagraphStyle.PARAGRAPH }.isHeading) return
        suppressWatcher = true
        clearInlineSpansInRange(ed, changeStart, end)
        applyInlineSpansToRange(ed, changeStart, end, pendingStyle)
        suppressWatcher = false
    }

    private fun activeSelectionRange(ed: Editable): Pair<Int, Int> {
        val liveStart = selectionStart.coerceIn(0, ed.length)
        val liveEnd = selectionEnd.coerceIn(0, ed.length)
        if (liveStart != liveEnd) {
            return liveStart to liveEnd
        }
        if (formatLockActive) {
            retainedSelection?.let { (rs, re) ->
                val cs = rs.coerceIn(0, ed.length)
                val ce = re.coerceIn(0, ed.length)
                if (cs != ce) return cs to ce
            }
        }
        return liveStart to liveEnd
    }

    private inline fun withPreservedSelection(
        ed: Editable,
        anchor: Int,
        head: Int,
        action: () -> Unit,
    ) {
        val safeA = anchor.coerceIn(0, ed.length)
        val safeH = head.coerceIn(0, ed.length)
        val shouldKeep = safeA != safeH
        suppressWatcher = true
        insideFormatCommand = true
        try {
            action()
            if (shouldKeep) {
                retainedSelection = safeA to safeH
                // 持续格式会话中使用自绘高亮 Span 而非系统浮动手柄，彻底避免 OEM 手柄错位与残留
                if (formatLockActive) {
                    val anchorEnd = maxOf(safeA, safeH).coerceIn(0, ed.length)
                    Selection.setSelection(ed, anchorEnd, anchorEnd)
                    isCursorVisible = false
                    syncRetainedHighlightSpan(ed)
                } else {
                    Selection.setSelection(ed, safeA, safeH)
                }
            }
        } finally {
            insideFormatCommand = false
            suppressWatcher = false
        }
        invalidate()
    }

    private fun clearRetainedHighlightSpan(ed: Editable?) {
        if (ed == null) return
        ed.getSpans(0, ed.length, FormatSelectionHighlightSpan::class.java).forEach {
            ed.removeSpan(it)
        }
    }

    private fun syncRetainedHighlightSpan(ed: Editable?) {
        if (ed == null) return
        val wasSuppressed = suppressWatcher
        suppressWatcher = true
        try {
            clearRetainedHighlightSpan(ed)
            val range = retainedSelection
            if (formatLockActive && range != null) {
                val a = minOf(range.first, range.second).coerceIn(0, ed.length)
                val b = maxOf(range.first, range.second).coerceIn(0, ed.length)
                if (a < b) {
                    ed.setSpan(
                        FormatSelectionHighlightSpan(palette.selectionHighlight),
                        a,
                        b,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            }
        } finally {
            suppressWatcher = wasSuppressed
        }
    }

    private fun applyInlineCommandToBodyRanges(
        ed: Editable,
        selStart: Int,
        selEnd: Int,
        transform: (InlineStyle) -> InlineStyle,
    ) {
        // 仅变更行内样式（字号、粗体、斜体），绝不无故移除/重建段落 Span（避免 OEM 塌陷选区和闪烁）
        val ranges = splitLineRanges(ed.toString())
        ranges.forEachIndexed { idx, lineRange ->
            if (blockStyles.getOrElse(idx) { ParagraphStyle.PARAGRAPH }.isHeading) return@forEachIndexed
            val from = maxOf(selStart, lineRange.first)
            val to = minOf(selEnd, lineRange.last)
            if (from >= to) return@forEachIndexed
            val runs = extractRunsInRange(ed, from, to)
            clearInlineSpansInRange(ed, from, to)
            var cursor = from
            for (run in runs) {
                val next = cursor + run.text.length
                if (next > cursor) {
                    applyInlineSpansToRange(ed, cursor, next, transform(run.style).normalized())
                }
                cursor = next
            }
        }
    }

    private fun reapplyParagraphSpans(ed: Editable) {
        // 移除旧的段落 Span
        ed.getSpans(0, ed.length, BulletDotLeadingSpan::class.java).forEach { ed.removeSpan(it) }
        ed.getSpans(0, ed.length, TaskCheckboxLeadingSpan::class.java).forEach { ed.removeSpan(it) }
        ed.getSpans(0, ed.length, StrikethroughSpan::class.java).forEach { ed.removeSpan(it) }
        ed.getSpans(0, ed.length, ForegroundColorSpan::class.java).forEach { ed.removeSpan(it) }
        ed.getSpans(0, ed.length, HeadingSizeSpan::class.java).forEach { ed.removeSpan(it) }
        ed.getSpans(0, ed.length, HeadingBoldSpan::class.java).forEach { ed.removeSpan(it) }

        val str = ed.toString()
        val ranges = splitLineRanges(str)
        ensureMetadataCount(ed)

        ranges.forEachIndexed { idx, range ->
            val style = blockStyles[idx]
            val checked = blockChecked[idx]
            val flags = Spanned.SPAN_INCLUSIVE_INCLUSIVE
            when {
                style.isHeading -> {
                    if (range.first < range.last) {
                        clearInlineSpansInRange(ed, range.first, range.last)
                        applyHeadingSpans(ed, range.first, range.last, style)
                    }
                }
                style == ParagraphStyle.BULLET -> {
                    val spanEnd = if (range.last > range.first) range.last else range.first
                    ed.setSpan(
                        BulletDotLeadingSpan(bulletMarginPx, bulletRadiusPx, palette.ink),
                        range.first,
                        spanEnd,
                        flags,
                    )
                }
                style == ParagraphStyle.TASK -> {
                    val spanEnd = if (range.last > range.first) range.last else range.first
                    ed.setSpan(
                        TaskCheckboxLeadingSpan(
                            blockId = paragraphIds[idx],
                            checked = checked,
                            marginPx = taskMarginPx,
                            radiusPx = taskRadiusPx,
                            strokeColor = palette.gray,
                            yellowFillColor = palette.yellow,
                            checkMarkColor = palette.checkMark,
                            strokeWidthPx = strokeWidthPx,
                        ),
                        range.first,
                        spanEnd,
                        flags,
                    )
                    if (checked && range.first < range.last) {
                        ed.setSpan(StrikethroughSpan(), range.first, range.last, flags)
                        ed.setSpan(ForegroundColorSpan(palette.gray), range.first, range.last, flags)
                    }
                }
            }
        }
    }

    private fun applyHeadingSpans(ed: Editable, start: Int, end: Int, style: ParagraphStyle) {
        ed.setSpan(HeadingSizeSpan(style.presetFontSizeSp), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        ed.setSpan(HeadingBoldSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun applyInlineSpansToRange(ed: Editable, start: Int, end: Int, style: InlineStyle) {
        if (start >= end) return
        if (style.fontSizeSp != DEFAULT_FONT_SIZE_SP) {
            ed.setSpan(
                AbsoluteSizeSpan(style.fontSizeSp, true),
                start,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        val tfStyle = when {
            style.bold && style.italic -> Typeface.BOLD_ITALIC
            style.bold -> Typeface.BOLD
            style.italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        if (tfStyle != Typeface.NORMAL) {
            ed.setSpan(StyleSpan(tfStyle), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun clearInlineSpansInRange(ed: Editable, start: Int, end: Int) {
        val sizeSpans = ed.getSpans(start, end, AbsoluteSizeSpan::class.java)
            .filterNot { it is HeadingSizeSpan }
        sizeSpans.forEach { span -> splitAndRemoveSpan(ed, span, start, end) }

        val styleSpans = ed.getSpans(start, end, StyleSpan::class.java)
            .filterNot { it is HeadingBoldSpan }
        styleSpans.forEach { span -> splitAndRemoveSpan(ed, span, start, end) }
    }

    private fun splitAndRemoveSpan(ed: Editable, span: Any, removeStart: Int, removeEnd: Int) {
        val sStart = ed.getSpanStart(span)
        val sEnd = ed.getSpanEnd(span)
        val flags = ed.getSpanFlags(span)
        ed.removeSpan(span)
        if (sStart < removeStart) {
            val copy = cloneSpan(span) ?: return
            ed.setSpan(copy, sStart, removeStart, flags)
        }
        if (sEnd > removeEnd) {
            val copy = cloneSpan(span) ?: return
            ed.setSpan(copy, removeEnd, sEnd, flags)
        }
    }

    private fun cloneSpan(span: Any): Any? = when (span) {
        is AbsoluteSizeSpan -> AbsoluteSizeSpan(span.size, span.dip)
        is StyleSpan -> StyleSpan(span.style)
        else -> null
    }

    private fun extractRunsInRange(ed: Spanned, start: Int, end: Int): List<TextRun> {
        if (start >= end) return listOf(TextRun(""))
        val boundaries = sortedSetOf(start, end)
        ed.getSpans(start, end, AbsoluteSizeSpan::class.java)
            .filterNot { it is HeadingSizeSpan }
            .forEach {
                boundaries.add(ed.getSpanStart(it).coerceIn(start, end))
                boundaries.add(ed.getSpanEnd(it).coerceIn(start, end))
            }
        ed.getSpans(start, end, StyleSpan::class.java)
            .filterNot { it is HeadingBoldSpan }
            .forEach {
                boundaries.add(ed.getSpanStart(it).coerceIn(start, end))
                boundaries.add(ed.getSpanEnd(it).coerceIn(start, end))
            }

        val points = boundaries.toList()
        val runs = mutableListOf<TextRun>()
        for (i in 0 until points.lastIndex) {
            val a = points[i]
            val b = points[i + 1]
            if (a >= b) continue
            val textSlice = ed.subSequence(a, b).toString()
            val fontSize = ed.getSpans(a, b, AbsoluteSizeSpan::class.java)
                .filterNot { it is HeadingSizeSpan }
                .lastOrNull()?.size ?: DEFAULT_FONT_SIZE_SP
            var bold = false
            var italic = false
            ed.getSpans(a, b, StyleSpan::class.java)
                .filterNot { it is HeadingBoldSpan }
                .forEach {
                    if (it.style == Typeface.BOLD || it.style == Typeface.BOLD_ITALIC) bold = true
                    if (it.style == Typeface.ITALIC || it.style == Typeface.BOLD_ITALIC) italic = true
                }
            runs.add(TextRun(textSlice, InlineStyle(fontSize, bold, italic).normalized()))
        }
        return mergeRuns(runs)
    }

    private fun syncPendingStyleFromCaret(selStart: Int, selEnd: Int) {
        if (selStart != selEnd) return
        val ed = text ?: return
        val str = ed.toString()
        val lineIdx = lineIndexForOffset(str, selStart)
        if (blockStyles.getOrElse(lineIdx) { ParagraphStyle.PARAGRAPH }.isHeading) {
            pendingStyle = InlineStyle.Default
            return
        }
        val probePos = if (selStart > 0 && str.getOrNull(selStart - 1) != '\n') selStart - 1 else selStart
        val size = ed.getSpans(probePos, (probePos + 1).coerceAtMost(ed.length), AbsoluteSizeSpan::class.java)
            .filterNot { it is HeadingSizeSpan }
            .lastOrNull()?.size ?: DEFAULT_FONT_SIZE_SP
        var bold = false
        var italic = false
        ed.getSpans(probePos, (probePos + 1).coerceAtMost(ed.length), StyleSpan::class.java)
            .filterNot { it is HeadingBoldSpan }
            .forEach {
                if (it.style == Typeface.BOLD || it.style == Typeface.BOLD_ITALIC) bold = true
                if (it.style == Typeface.ITALIC || it.style == Typeface.BOLD_ITALIC) italic = true
            }
        pendingStyle = InlineStyle(fontSizeSp = size, bold = bold, italic = italic).normalized()
    }

    private fun toDocSelection(ed: Spanned, rawStart: Int, rawEnd: Int): DocSelection {
        val str = ed.toString()
        val ranges = splitLineRanges(str)
        fun pos(offset: Int): DocPosition {
            val idx = lineIndexForOffset(str, offset).coerceIn(0, (ranges.size - 1).coerceAtLeast(0))
            val r = ranges.getOrElse(idx) { 0..0 }
            return DocPosition(idx, (offset - r.first).coerceIn(0, r.last - r.first))
        }
        return DocSelection(pos(rawStart), pos(rawEnd))
    }

    private fun splitLineRanges(str: String): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var start = 0
        for (i in str.indices) {
            if (str[i] == '\n') {
                ranges.add(start..i)
                start = i + 1
            }
        }
        ranges.add(start..str.length)
        return ranges
    }

    private fun lineIndexForOffset(str: String, offset: Int): Int {
        var idx = 0
        val limit = offset.coerceIn(0, str.length)
        for (i in 0 until limit) {
            if (str[i] == '\n') idx++
        }
        return idx
    }

    /** 标题预设字号 Span（与正文自定义 AbsoluteSizeSpan 区分开）。 */
    private class HeadingSizeSpan(sizeSp: Int) : AbsoluteSizeSpan(sizeSp, true)

    /** 标题预设粗体 Span（不点亮正文 B 按钮，也不被清除）。 */
    private class HeadingBoldSpan : StyleSpan(Typeface.BOLD)

    /** 持续格式编辑会话期间用于保留选中视觉反馈的临时背景高亮（不入库）。 */
    private class FormatSelectionHighlightSpan(color: Int) : BackgroundColorSpan(color)
}

/**
 * 将文档块列表切分为连续文字段与媒体/表格占位段。
 */
sealed interface EditorSection {
    data class TextGroup(val key: String, val blocks: List<TextBlock>) : EditorSection
    data class MediaItem(val block: app.mynote.document.MediaBlock) : EditorSection
    data class TableItem(val block: app.mynote.document.TableBlock) : EditorSection
}

fun groupDocumentSections(blocks: List<DocumentBlock>): List<EditorSection> {
    val result = mutableListOf<EditorSection>()
    val buffer = mutableListOf<TextBlock>()
    fun flush() {
        if (buffer.isNotEmpty()) {
            result.add(EditorSection.TextGroup(buffer.first().id, buffer.toList()))
            buffer.clear()
        }
    }
    for (block in blocks) {
        when (block) {
            is TextBlock -> buffer.add(block)
            is app.mynote.document.MediaBlock -> {
                flush()
                result.add(EditorSection.MediaItem(block))
            }
            is app.mynote.document.TableBlock -> {
                flush()
                result.add(EditorSection.TableItem(block))
            }
        }
    }
    flush()
    if (result.isEmpty()) {
        val empty = TextBlock.empty()
        result.add(EditorSection.TextGroup(empty.id, listOf(empty)))
    }
    return result
}
