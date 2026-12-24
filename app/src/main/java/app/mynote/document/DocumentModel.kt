package app.mynote.document

import java.util.UUID

const val CURRENT_DOCUMENT_VERSION = 1
const val DEFAULT_FONT_SIZE_SP = 16
const val MIN_FONT_SIZE_SP = 12
const val MAX_FONT_SIZE_SP = 32
const val HEADING_1_SIZE_SP = 26
const val HEADING_2_SIZE_SP = 22
const val HEADING_3_SIZE_SP = 19

/**
 * 段落级语义类型。首版仅支持单级圆点列表与待办列表，互斥。
 */
enum class ParagraphStyle(val headingLevel: Int) {
    PARAGRAPH(0),
    H1(1),
    H2(2),
    H3(3),
    BULLET(0),
    TASK(0),
    ;

    val isHeading: Boolean get() = headingLevel > 0
    val isList: Boolean get() = this == BULLET || this == TASK

    val presetFontSizeSp: Int
        get() = when (this) {
            H1 -> HEADING_1_SIZE_SP
            H2 -> HEADING_2_SIZE_SP
            H3 -> HEADING_3_SIZE_SP
            else -> DEFAULT_FONT_SIZE_SP
        }

    companion object {
        fun fromHeadingLevel(level: Int): ParagraphStyle = when (level) {
            1 -> H1
            2 -> H2
            3 -> H3
            else -> PARAGRAPH
        }
    }
}

/**
 * 字符级行内样式。标题块内部仅保留默认样式（无自定义字号/粗体/斜体）。
 */
data class InlineStyle(
    val fontSizeSp: Int = DEFAULT_FONT_SIZE_SP,
    val bold: Boolean = false,
    val italic: Boolean = false,
) {
    fun normalized(): InlineStyle = copy(
        fontSizeSp = fontSizeSp.coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP),
    )

    companion object {
        val Default = InlineStyle()
    }
}

/**
 * 段落内连续同样式文本片段。
 */
data class TextRun(
    val text: String,
    val style: InlineStyle = InlineStyle.Default,
) {
    val length: Int get() = text.length
}

/**
 * 笔记附件媒体类型。
 */
enum class MediaKind {
    PHOTO,
    VIDEO,
    AUDIO,
}

/**
 * 文档块接口，每个块拥有稳定 UUID，便于编辑、引用与跨设备迁移。
 */
sealed interface DocumentBlock {
    val id: String
}

/**
 * 文字段落块（普通正文、H1~H3、单级圆点、单级待办）。
 */
data class TextBlock(
    override val id: String = newBlockId(),
    val style: ParagraphStyle = ParagraphStyle.PARAGRAPH,
    val runs: List<TextRun> = listOf(TextRun("")),
    val checked: Boolean = false,
) : DocumentBlock {

    val plainText: String
        get() = buildString {
            runs.forEach { append(it.text) }
        }

    val textLength: Int
        get() = runs.sumOf { it.text.length }

    /**
     * 规范化段落：标题清除自定义字号与粗斜体；非待办强制 checked=false；合并相邻同样式 run。
     */
    fun normalized(): TextBlock {
        val sanitizedRuns = if (style.isHeading) {
            val text = plainText
            listOf(TextRun(text, InlineStyle.Default))
        } else {
            mergeRuns(runs.map { it.copy(style = it.style.normalized()) })
        }
        return copy(
            runs = sanitizedRuns,
            checked = if (style == ParagraphStyle.TASK) checked else false,
        )
    }

    /**
     * 查询字符偏移 [offset] 处的样式（用于选区归纳）。
     */
    fun styleAt(offset: Int): InlineStyle {
        if (style.isHeading) return InlineStyle.Default
        if (runs.isEmpty()) return InlineStyle.Default
        var cursor = 0
        for (run in runs) {
            val end = cursor + run.text.length
            if (offset < end) return run.style
            cursor = end
        }
        return runs.last().style
    }

    companion object {
        fun empty(
            style: ParagraphStyle = ParagraphStyle.PARAGRAPH,
            id: String = newBlockId(),
        ): TextBlock = TextBlock(id = id, style = style, runs = listOf(TextRun("")))

        fun plain(
            text: String,
            style: ParagraphStyle = ParagraphStyle.PARAGRAPH,
            checked: Boolean = false,
            id: String = newBlockId(),
        ): TextBlock = TextBlock(
            id = id,
            style = style,
            runs = listOf(TextRun(text, InlineStyle.Default)),
            checked = if (style == ParagraphStyle.TASK) checked else false,
        )
    }
}

/**
 * 媒体占位块，仅保存稳定的 attachmentId，不保存设备路径或 URI。
 */
data class MediaBlock(
    override val id: String = newBlockId(),
    val kind: MediaKind,
    val attachmentId: String,
    val fileName: String = "",
    val mimeType: String = "",
    val durationMs: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
) : DocumentBlock

/**
 * 表格单元格。保留空单元格及基础文字样式。
 */
data class TableCell(
    val runs: List<TextRun> = listOf(TextRun("")),
) {
    val plainText: String
        get() = buildString { runs.forEach { append(it.text) } }

    fun normalized(): TableCell = copy(
        runs = mergeRuns(runs.map { it.copy(style = it.style.normalized()) }),
    )

    companion object {
        fun plain(text: String = ""): TableCell = TableCell(listOf(TextRun(text)))
    }
}

/**
 * 表格块。无合并单元格与公式，行列操作可撤销。
 */
data class TableBlock(
    override val id: String = newBlockId(),
    val rows: List<List<TableCell>>,
) : DocumentBlock {

    val rowCount: Int get() = rows.size
    val colCount: Int get() = rows.firstOrNull()?.size ?: 0

    fun normalized(): TableBlock {
        if (rows.isEmpty()) return this
        val cols = rows.maxOf { it.size }.coerceAtLeast(1)
        val normRows = rows.map { row ->
            val padded = if (row.size < cols) row + List(cols - row.size) { TableCell() } else row
            padded.map { it.normalized() }
        }
        return copy(rows = normRows)
    }

    companion object {
        fun create(rows: Int = 3, cols: Int = 3, id: String = newBlockId()): TableBlock {
            val r = rows.coerceIn(1, 20)
            val c = cols.coerceIn(1, 8)
            return TableBlock(
                id = id,
                rows = List(r) { List(c) { TableCell() } },
            )
        }
    }
}

/**
 * 笔记正文文档根对象。
 */
data class NoteDocument(
    val version: Int = CURRENT_DOCUMENT_VERSION,
    val blocks: List<DocumentBlock> = listOf(TextBlock.empty()),
) {
    init {
        if (version > CURRENT_DOCUMENT_VERSION) {
            throw UnsupportedDocumentVersionException(version)
        }
    }

    fun normalized(): NoteDocument {
        val normBlocks = blocks.map { block ->
            when (block) {
                is TextBlock -> block.normalized()
                is MediaBlock -> block
                is TableBlock -> block.normalized()
            }
        }
        return copy(
            blocks = normBlocks.ifEmpty { listOf(TextBlock.empty()) },
        )
    }

    /**
     * 判断正文是否完全为空（无非空文字、无媒体、无表格）。
     */
    fun isEffectivelyEmpty(): Boolean = blocks.all { block ->
        when (block) {
            is TextBlock -> block.plainText.isBlank()
            is MediaBlock -> false
            is TableBlock -> false
        }
    }

    /**
     * 统计正文非空白文字数（包含段落与表格单元格）。
     */
    fun wordCount(): Int {
        var count = 0
        for (block in blocks) {
            when (block) {
                is TextBlock -> count += block.plainText.count { !it.isWhitespace() }
                is TableBlock -> {
                    for (row in block.rows) {
                        for (cell in row) {
                            count += cell.plainText.count { !it.isWhitespace() }
                        }
                    }
                }
                is MediaBlock -> Unit
            }
        }
        return count
    }

    /**
     * 提取用于索引和搜索的纯文本（含段落与表格单元格）。
     */
    fun extractSearchableText(): String = buildString {
        blocks.forEachIndexed { index, block ->
            if (index > 0 && isNotEmpty()) append('\n')
            when (block) {
                is TextBlock -> append(block.plainText)
                is TableBlock -> block.rows.forEach { row ->
                    row.forEach { cell ->
                        if (cell.plainText.isNotEmpty()) {
                            append(cell.plainText).append(' ')
                        }
                    }
                }
                is MediaBlock -> {
                    if (block.fileName.isNotEmpty()) append(block.fileName)
                }
            }
        }
    }

    /**
     * 提取所有附件 ID（保持出现顺序，含重复引用）。
     */
    fun attachmentIds(): List<String> = blocks.mapNotNull { (it as? MediaBlock)?.attachmentId }

    /**
     * 生成首页列表卡片所需的展示信息。独立标题为空时取正文首个非空行，不回填标题栏且不重复出现在摘要中。
     */
    fun deriveDisplayInfo(explicitTitle: String): NoteDisplayInfo {
        val nonEmptyLines = blocks.mapNotNull { block ->
            (block as? TextBlock)?.plainText?.trim()?.takeIf { it.isNotEmpty() }
        }.toMutableList()

        val trimmedTitle = explicitTitle.trim()
        val displayTitle = if (trimmedTitle.isNotEmpty()) {
            trimmedTitle
        } else {
            if (nonEmptyLines.isNotEmpty()) nonEmptyLines.removeAt(0) else "无标题笔记"
        }

        val firstMedia = blocks.firstOrNull { it is MediaBlock } as? MediaBlock
        val todos = blocks.mapNotNull { block ->
            if (block is TextBlock && block.style == ParagraphStyle.TASK) {
                TodoPreview(text = block.plainText.trim(), checked = block.checked)
            } else {
                null
            }
        }
        val fallbackSummary = when {
            nonEmptyLines.isNotEmpty() -> nonEmptyLines.joinToString("  ")
            firstMedia != null -> when (firstMedia.kind) {
                MediaKind.PHOTO -> "图片"
                MediaKind.VIDEO -> "视频"
                MediaKind.AUDIO -> "音频"
            }
            blocks.any { it is TableBlock } -> "表格"
            else -> ""
        }

        return NoteDisplayInfo(
            displayTitle = displayTitle,
            summary = fallbackSummary,
            todos = todos,
            firstMedia = firstMedia,
            hasTable = blocks.any { it is TableBlock },
        )
    }

    companion object {
        fun empty(): NoteDocument = NoteDocument(blocks = listOf(TextBlock.empty()))
    }
}

data class TodoPreview(
    val text: String,
    val checked: Boolean,
)

data class NoteDisplayInfo(
    val displayTitle: String,
    val summary: String,
    val todos: List<TodoPreview>,
    val firstMedia: MediaBlock?,
    val hasTable: Boolean,
)

/**
 * 未知或高于当前支持的文档版本异常，调用方须明确提示升级而非丢弃内容。
 */
class UnsupportedDocumentVersionException(val version: Int) :
    IllegalArgumentException("不支持的文档版本：$version（当前最高支持 $CURRENT_DOCUMENT_VERSION）")

/**
 * 合并相邻且样式相同的 TextRun，去除空 fragment（但保证至少返回一个空 run）。
 */
fun mergeRuns(runs: List<TextRun>): List<TextRun> {
    if (runs.isEmpty()) return listOf(TextRun(""))
    val result = mutableListOf<TextRun>()
    for (run in runs) {
        if (run.text.isEmpty()) continue
        val prev = result.lastOrNull()
        if (prev != null && prev.style == run.style) {
            result[result.lastIndex] = prev.copy(text = prev.text + run.text)
        } else {
            result.add(run)
        }
    }
    return result.ifEmpty { listOf(TextRun("")) }
}

/**
 * 将字符区间 [start, end) 内的样式按 [transform] 修改，区间外保持不变。
 */
fun applyInlineStyleToRange(
    runs: List<TextRun>,
    start: Int,
    end: Int,
    transform: (InlineStyle) -> InlineStyle,
): List<TextRun> {
    if (start >= end) return mergeRuns(runs)
    val result = mutableListOf<TextRun>()
    var cursor = 0
    for (run in runs) {
        val runStart = cursor
        val runEnd = cursor + run.text.length
        cursor = runEnd

        if (runEnd <= start || runStart >= end) {
            result.add(run)
        } else {
            if (runStart < start) {
                result.add(TextRun(run.text.substring(0, start - runStart), run.style))
            }
            val midStart = maxOf(0, start - runStart)
            val midEnd = minOf(run.text.length, end - runStart)
            result.add(
                TextRun(
                    text = run.text.substring(midStart, midEnd),
                    style = transform(run.style).normalized(),
                ),
            )
            if (runEnd > end) {
                result.add(TextRun(run.text.substring(end - runStart), run.style))
            }
        }
    }
    return mergeRuns(result)
}

fun newBlockId(): String = UUID.randomUUID().toString()
