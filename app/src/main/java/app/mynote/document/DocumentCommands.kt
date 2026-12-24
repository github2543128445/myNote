package app.mynote.document

/**
 * 文本选区位置（以块索引和块内 UTF-16 字符偏移表示）。
 */
data class DocPosition(
    val blockIndex: Int,
    val offset: Int,
) : Comparable<DocPosition> {
    override fun compareTo(other: DocPosition): Int {
        val byBlock = blockIndex.compareTo(other.blockIndex)
        return if (byBlock != 0) byBlock else offset.compareTo(other.offset)
    }
}

/**
 * 编辑器选区。支持反向选区，[start] <= [end]。
 */
data class DocSelection(
    val anchor: DocPosition,
    val head: DocPosition,
) {
    val start: DocPosition get() = if (anchor <= head) anchor else head
    val end: DocPosition get() = if (anchor <= head) head else anchor
    val isCollapsed: Boolean get() = anchor == head

    companion object {
        fun collapsed(blockIndex: Int, offset: Int): DocSelection {
            val pos = DocPosition(blockIndex, offset)
            return DocSelection(pos, pos)
        }

        val Start = collapsed(0, 0)
    }
}

/**
 * 删除非文字块后的建议光标落点（[atEnd] 为 true 时落在块末尾，否则落在块开头）。
 */
data class BlockDeleteFocusTarget(
    val blockId: String,
    val atEnd: Boolean,
)

/**
 * 悬浮格式栏状态快照。
 * 与 design.md 第 4.2 节严格一致：
 * - 独立标题栏聚焦时：标题与五项正文格式全部禁用。
 * - 纯标题选区（含不同级别标题混选）：五项正文格式全部禁用；不同级别混选时标题按钮显示 H，同级显示 H1~H3。
 * - 标题与正文混选：五项正文格式可用，仅基于选中的正文计算并修改，标题保持原样。
 * - 字号按钮始终不显示激活底纹。
 */
data class FormatToolbarState(
    val titleFocused: Boolean = false,
    val bodyFocused: Boolean = true,
    val headingLevel: Int = 0,
    val onlyHeadings: Boolean = false,
    val mixedHeadingAndBody: Boolean = false,
    val fontSizeSp: Int = DEFAULT_FONT_SIZE_SP,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val bullet: Boolean = false,
    val task: Boolean = false,
    val activeTableBlockId: String? = null,
) {
    val headingLabel: String
        get() = if (headingLevel in 1..3) "H$headingLevel" else "H"

    val headingEnabled: Boolean
        get() = !titleFocused

    val bodyFormatEnabled: Boolean
        get() = !titleFocused && !onlyHeadings
}

/**
 * 选区格式归纳与编辑命令处理器（纯 Kotlin，便于严格单元测试）。
 */
object DocumentEditorEngine {

    /**
     * 根据文档、选区、焦点和待输入样式计算工具栏按钮状态。
     */
    fun analyzeToolbarState(
        document: NoteDocument,
        selection: DocSelection?,
        titleFocused: Boolean,
        pendingStyle: InlineStyle = InlineStyle.Default,
        activeTableBlockId: String? = null,
    ): FormatToolbarState {
        if (titleFocused) {
            return FormatToolbarState(
                titleFocused = true,
                bodyFocused = false,
                activeTableBlockId = null,
            )
        }
        if (selection == null || document.blocks.isEmpty()) {
            return FormatToolbarState(
                titleFocused = false,
                bodyFocused = false,
                activeTableBlockId = activeTableBlockId,
            )
        }

        val start = selection.start
        val end = selection.end
        var heading: Int? = null
        var fontSize: Int? = null
        var bold: Boolean? = null
        var italic: Boolean? = null
        var bullet: Boolean? = null
        var task: Boolean? = null
        var hasBody = false
        var hasHeading = false

        fun mergeInt(current: Int?, next: Int, fallback: Int): Int =
            when {
                current == null -> next
                current == next -> current
                else -> fallback
            }

        fun mergeBool(current: Boolean?, next: Boolean): Boolean =
            when {
                current == null -> next
                current == next -> current
                else -> false
            }

        fun inspectTextBlock(block: TextBlock, style: InlineStyle) {
            if (block.style.isHeading) {
                hasHeading = true
                heading = mergeInt(heading, block.style.headingLevel, 0)
            } else {
                hasBody = true
                fontSize = mergeInt(fontSize, style.fontSizeSp, DEFAULT_FONT_SIZE_SP)
                bold = mergeBool(bold, style.bold)
                italic = mergeBool(italic, style.italic)
                bullet = mergeBool(bullet, block.style == ParagraphStyle.BULLET)
                task = mergeBool(task, block.style == ParagraphStyle.TASK)
            }
        }

        if (selection.isCollapsed) {
            val block = document.blocks.getOrNull(start.blockIndex)
            if (block is TextBlock) {
                inspectTextBlock(block, pendingStyle)
            } else {
                return FormatToolbarState(
                    titleFocused = false,
                    bodyFocused = true,
                    activeTableBlockId = activeTableBlockId,
                )
            }
        } else {
            val safeStart = start.blockIndex.coerceIn(0, document.blocks.lastIndex)
            val safeEnd = end.blockIndex.coerceIn(safeStart, document.blocks.lastIndex)
            for (idx in safeStart..safeEnd) {
                val block = document.blocks[idx] as? TextBlock ?: continue
                val fromOff = if (idx == start.blockIndex) start.offset.coerceIn(0, block.textLength) else 0
                val toOff = if (idx == end.blockIndex) end.offset.coerceIn(0, block.textLength) else block.textLength
                if (block.textLength == 0 || fromOff >= toOff) {
                    // 空段落或选区恰好落在块边界：空段落按块本身参与判断；跨多块且完全跳过时仅当该块完全位于选区区间内
                    val isSingleBlock = safeStart == safeEnd
                    val isInterior = idx > safeStart && idx < safeEnd
                    if (isSingleBlock || isInterior || (block.textLength == 0 && (idx == safeStart || idx == safeEnd))) {
                        inspectTextBlock(block, InlineStyle.Default)
                    }
                    continue
                }
                if (block.style.isHeading) {
                    inspectTextBlock(block, InlineStyle.Default)
                } else {
                    var cursor = 0
                    var touchedRun = false
                    for (run in block.runs) {
                        val runStart = cursor
                        val runEnd = cursor + run.text.length
                        cursor = runEnd
                        if (run.text.isEmpty() || runEnd <= fromOff || runStart >= toOff) continue
                        touchedRun = true
                        inspectTextBlock(block, run.style)
                    }
                    if (!touchedRun) {
                        inspectTextBlock(block, InlineStyle.Default)
                    }
                }
            }
        }

        if (!hasHeading && !hasBody) {
            return FormatToolbarState(
                titleFocused = false,
                bodyFocused = true,
                activeTableBlockId = activeTableBlockId,
            )
        }

        if (hasHeading && !hasBody) {
            val level = heading ?: 0
            return FormatToolbarState(
                titleFocused = false,
                bodyFocused = true,
                headingLevel = level,
                onlyHeadings = true,
                mixedHeadingAndBody = false,
                fontSizeSp = ParagraphStyle.fromHeadingLevel(level).presetFontSizeSp,
                bold = false,
                italic = false,
                bullet = false,
                task = false,
                activeTableBlockId = activeTableBlockId,
            )
        }

        return FormatToolbarState(
            titleFocused = false,
            bodyFocused = true,
            headingLevel = 0,
            onlyHeadings = false,
            mixedHeadingAndBody = hasHeading && hasBody,
            fontSizeSp = fontSize ?: DEFAULT_FONT_SIZE_SP,
            bold = bold ?: false,
            italic = italic ?: false,
            bullet = bullet ?: false,
            task = task ?: false,
            activeTableBlockId = activeTableBlockId,
        )
    }

    /**
     * 对覆盖到的文字段落应用标题级别（1..3）或恢复为普通正文（0）。
     * 应用标题时清除自定义字号、粗斜体与列表属性。
     */
    fun applyHeading(
        document: NoteDocument,
        selection: DocSelection,
        level: Int,
    ): NoteDocument {
        val targetStyle = ParagraphStyle.fromHeadingLevel(level)
        val startIdx = selection.start.blockIndex.coerceIn(0, document.blocks.lastIndex)
        val endIdx = selection.end.blockIndex.coerceIn(startIdx, document.blocks.lastIndex)
        val newBlocks = document.blocks.mapIndexed { idx, block ->
            if (idx !in startIdx..endIdx || block !is TextBlock) {
                block
            } else {
                if (targetStyle.isHeading) {
                    block.copy(
                        style = targetStyle,
                        runs = listOf(TextRun(block.plainText, InlineStyle.Default)),
                        checked = false,
                    )
                } else {
                    block.copy(style = ParagraphStyle.PARAGRAPH, checked = false).normalized()
                }
            }
        }
        return document.copy(blocks = newBlocks).normalized()
    }

    /**
     * 修改选中正文部分的字符级样式；标题块及纯标题选区完全忽略。
     */
    fun applyInlineStyle(
        document: NoteDocument,
        selection: DocSelection,
        transform: (InlineStyle) -> InlineStyle,
    ): NoteDocument {
        if (selection.isCollapsed) return document
        val start = selection.start
        val end = selection.end
        val startIdx = start.blockIndex.coerceIn(0, document.blocks.lastIndex)
        val endIdx = end.blockIndex.coerceIn(startIdx, document.blocks.lastIndex)
        val newBlocks = document.blocks.mapIndexed { idx, block ->
            if (idx !in startIdx..endIdx || block !is TextBlock || block.style.isHeading) {
                block
            } else {
                val fromOff = if (idx == startIdx) start.offset.coerceIn(0, block.textLength) else 0
                val toOff = if (idx == endIdx) end.offset.coerceIn(0, block.textLength) else block.textLength
                if (fromOff >= toOff) {
                    block
                } else {
                    block.copy(runs = applyInlineStyleToRange(block.runs, fromOff, toOff, transform))
                }
            }
        }
        return document.copy(blocks = newBlocks).normalized()
    }

    /**
     * 切换正文圆点列表或待办列表。
     * 仅作用于正文段落，混选时保留标题及其级别。
     * 若选区中所有正文段落均已处于该列表类型，则批量取消；否则全部设为该列表类型。
     */
    fun toggleList(
        document: NoteDocument,
        selection: DocSelection,
        targetList: ParagraphStyle,
    ): NoteDocument {
        require(targetList.isList) { "目标类型必须为圆点或待办列表" }
        val startIdx = selection.start.blockIndex.coerceIn(0, document.blocks.lastIndex)
        val endIdx = selection.end.blockIndex.coerceIn(startIdx, document.blocks.lastIndex)
        val bodyBlocks = (startIdx..endIdx).mapNotNull { idx ->
            (document.blocks[idx] as? TextBlock)?.takeIf { !it.style.isHeading }
        }
        if (bodyBlocks.isEmpty()) return document
        val allAlreadyTarget = bodyBlocks.all { it.style == targetList }
        val newStyle = if (allAlreadyTarget) ParagraphStyle.PARAGRAPH else targetList
        val newBlocks = document.blocks.mapIndexed { idx, block ->
            if (idx !in startIdx..endIdx || block !is TextBlock || block.style.isHeading) {
                block
            } else {
                block.copy(
                    style = newStyle,
                    checked = if (newStyle == ParagraphStyle.TASK) block.checked else false,
                )
            }
        }
        return document.copy(blocks = newBlocks).normalized()
    }

    /**
     * 切换待办项完成状态，保持原位不移动。
     */
    fun toggleTaskChecked(document: NoteDocument, blockId: String): NoteDocument {
        val newBlocks = document.blocks.map { block ->
            if (block is TextBlock && block.id == blockId && block.style == ParagraphStyle.TASK) {
                block.copy(checked = !block.checked)
            } else {
                block
            }
        }
        return document.copy(blocks = newBlocks)
    }

    /**
     * 表格编辑辅助：在指定行下方新增一行（无合并单元格，复制列数）。
     */
    fun addTableRowAfter(document: NoteDocument, tableId: String, rowIndex: Int): NoteDocument =
        updateTable(document, tableId) { table ->
            val insertAt = (rowIndex + 1).coerceIn(0, table.rows.size)
            val cols = table.colCount.coerceAtLeast(1)
            val mutable = table.rows.toMutableList()
            mutable.add(insertAt, List(cols) { TableCell() })
            table.copy(rows = mutable)
        }

    fun addTableColumnAfter(document: NoteDocument, tableId: String, colIndex: Int): NoteDocument =
        updateTable(document, tableId) { table ->
            val cols = table.colCount.coerceAtLeast(1)
            val insertAt = (colIndex + 1).coerceIn(0, cols)
            val newRows = table.rows.map { row ->
                val mutable = row.toMutableList()
                mutable.add(insertAt.coerceAtMost(mutable.size), TableCell())
                mutable
            }
            table.copy(rows = newRows)
        }

    fun deleteTableRow(document: NoteDocument, tableId: String, rowIndex: Int): NoteDocument {
        val target = document.blocks.firstOrNull { it.id == tableId } as? TableBlock ?: return document
        if (target.rows.size <= 1) {
            return deleteBlock(document, tableId)
        }
        return updateTable(document, tableId) { table ->
            val mutable = table.rows.toMutableList()
            if (rowIndex in mutable.indices) mutable.removeAt(rowIndex)
            table.copy(rows = mutable)
        }
    }

    fun deleteTableColumn(document: NoteDocument, tableId: String, colIndex: Int): NoteDocument {
        val target = document.blocks.firstOrNull { it.id == tableId } as? TableBlock ?: return document
        if (target.colCount <= 1) {
            return deleteBlock(document, tableId)
        }
        return updateTable(document, tableId) { table ->
            table.copy(
                rows = table.rows.map { row ->
                    val mutable = row.toMutableList()
                    if (colIndex in mutable.indices) mutable.removeAt(colIndex)
                    mutable
                },
            )
        }
    }

    /**
     * 查找紧邻在指定文字块之前的非文字块（图片/视频/音频/表格），用于退格两段式选中与删除。
     */
    fun findPrecedingRemovableBlockId(document: NoteDocument, textBlockId: String): String? {
        val idx = document.blocks.indexOfFirst { it.id == textBlockId }
        if (idx <= 0) return null
        val prev = document.blocks[idx - 1]
        return if (prev is MediaBlock || prev is TableBlock) prev.id else null
    }

    /**
     * 计算删除非文字块后光标应当落回的目标文字块与位置。
     * 优先落回前一个文字块末尾；若删除的是文档开头块，则落回后一个文字块开头。
     */
    fun findBlockDeleteFocusTarget(document: NoteDocument, blockId: String): BlockDeleteFocusTarget? {
        val idx = document.blocks.indexOfFirst { it.id == blockId }
        if (idx < 0) return null
        for (i in idx - 1 downTo 0) {
            val prev = document.blocks[i]
            if (prev is TextBlock) {
                return BlockDeleteFocusTarget(blockId = prev.id, atEnd = true)
            }
        }
        for (i in idx + 1 until document.blocks.size) {
            val next = document.blocks[i]
            if (next is TextBlock) {
                return BlockDeleteFocusTarget(blockId = next.id, atEnd = false)
            }
        }
        return null
    }

    fun deleteBlock(document: NoteDocument, blockId: String): NoteDocument {
        val filtered = document.blocks.filterNot { it.id == blockId }
        return document.copy(blocks = filtered.ifEmpty { listOf(TextBlock.empty()) }).normalized()
    }

    fun updateTableCell(
        document: NoteDocument,
        tableId: String,
        rowIndex: Int,
        colIndex: Int,
        newText: String,
    ): NoteDocument = updateTable(document, tableId) { table ->
        val newRows = table.rows.mapIndexed { r, row ->
            if (r != rowIndex) row else row.mapIndexed { c, cell ->
                if (c != colIndex) cell else cell.copy(runs = listOf(TextRun(newText)))
            }
        }
        table.copy(rows = newRows)
    }

    /**
     * 在指定块之后插入新块（媒体或表格），若后方无文字块则补一个空普通段落便于继续输入。
     */
    fun insertBlockAfter(
        document: NoteDocument,
        afterBlockIndex: Int,
        newBlock: DocumentBlock,
    ): Pair<NoteDocument, Int> {
        val mutable = document.blocks.toMutableList()
        val insertAt = (afterBlockIndex + 1).coerceIn(0, mutable.size)
        mutable.add(insertAt, newBlock)
        if (insertAt == mutable.lastIndex || mutable[insertAt + 1] !is TextBlock) {
            mutable.add(insertAt + 1, TextBlock.empty())
        }
        return document.copy(blocks = mutable).normalized() to (insertAt + 1)
    }

    private fun updateTable(
        document: NoteDocument,
        tableId: String,
        transform: (TableBlock) -> TableBlock,
    ): NoteDocument {
        val newBlocks = document.blocks.map { block ->
            if (block is TableBlock && block.id == tableId) transform(block) else block
        }
        return document.copy(blocks = newBlocks).normalized()
    }
}
