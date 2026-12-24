package app.mynote.document

/**
 * 零外部依赖的严格 JSON 工具（纯 Kotlin，可在 JVM 单测与 Android 运行时一致运行）。
 * 用于 NoteDocument 与 .mynote 迁移包清单的确定性序列化/反序列化。
 */
object StrictJson {

    fun stringify(value: Any?): String {
        val sb = StringBuilder(256)
        writeValue(sb, value)
        return sb.toString()
    }

    fun parseObject(json: String): Map<String, Any?> {
        val result = JsonParser(json).parseRoot()
        if (result !is Map<*, *>) {
            throw IllegalArgumentException("JSON 根节点必须是对象")
        }
        val out = LinkedHashMap<String, Any?>(result.size)
        for ((k, v) in result) {
            out[k.toString()] = v
        }
        return out
    }

    fun parseArray(json: String): List<Any?> {
        val result = JsonParser(json).parseRoot()
        return result as? List<Any?>
            ?: throw IllegalArgumentException("JSON 根节点必须是数组")
    }

    private fun writeValue(sb: StringBuilder, value: Any?) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (value) "true" else "false")
            is Number -> {
                if (value is Double && (!value.isFinite())) {
                    throw IllegalArgumentException("不支持非有限浮点数")
                }
                if (value is Float && (!value.isFinite())) {
                    throw IllegalArgumentException("不支持非有限浮点数")
                }
                sb.append(value.toString())
            }
            is String -> writeString(sb, value)
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) sb.append(',')
                    first = false
                    writeString(sb, k.toString())
                    sb.append(':')
                    writeValue(sb, v)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (item in value) {
                    if (!first) sb.append(',')
                    first = false
                    writeValue(sb, item)
                }
                sb.append(']')
            }
            else -> throw IllegalArgumentException("不支持的 JSON 值类型：${value::class.java.name}")
        }
    }

    private fun writeString(sb: StringBuilder, text: String) {
        sb.append('"')
        for (ch in text) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append(String.format("\\u%04x", ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
    }

    private class JsonParser(private val src: String) {
        private var pos = 0

        fun parseRoot(): Any? {
            skipWhitespace()
            val value = parseValue()
            skipWhitespace()
            if (pos != src.length) {
                throw IllegalArgumentException("JSON 末尾存在多余字符，偏移 $pos")
            }
            return value
        }

        private fun skipWhitespace() {
            while (pos < src.length) {
                when (src[pos]) {
                    ' ', '\t', '\r', '\n' -> pos++
                    else -> return
                }
            }
        }

        private fun peek(): Char {
            if (pos >= src.length) throw IllegalArgumentException("JSON 意外结束，偏移 $pos")
            return src[pos]
        }

        private fun parseValue(): Any? {
            skipWhitespace()
            return when (val ch = peek()) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("JSON 非法字符 '$ch'，偏移 $pos")
            }
        }

        private fun parseLiteral(expected: String, result: Any?): Any? {
            if (!src.startsWith(expected, pos)) {
                throw IllegalArgumentException("JSON 期望 '$expected'，偏移 $pos")
            }
            pos += expected.length
            return result
        }

        private fun parseObject(): Map<String, Any?> {
            pos++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                if (peek() != '"') throw IllegalArgumentException("JSON 对象键必须是字符串，偏移 $pos")
                val key = parseString()
                skipWhitespace()
                if (peek() != ':') throw IllegalArgumentException("JSON 对象缺少 ':'，偏移 $pos")
                pos++
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                when (val sep = peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("JSON 对象期望 ',' 或 '}'，实际 '$sep'，偏移 $pos")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            pos++ // '['
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWhitespace()
                when (val sep = peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("JSON 数组期望 ',' 或 ']'，实际 '$sep'，偏移 $pos")
                }
            }
        }

        private fun parseString(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                if (ch == '"') return sb.toString()
                if (ch == '\\') {
                    if (pos >= src.length) throw IllegalArgumentException("JSON 转义序列未结束")
                    when (val esc = src[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > src.length) throw IllegalArgumentException("JSON Unicode 转义不完整")
                            val hex = src.substring(pos, pos + 4)
                            pos += 4
                            sb.append(hex.toInt(16).toChar())
                        }
                        else -> throw IllegalArgumentException("JSON 非法转义 '\\$esc'")
                    }
                } else {
                    sb.append(ch)
                }
            }
            throw IllegalArgumentException("JSON 字符串未闭合")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (src[pos] == '-') pos++
            var isFloat = false
            while (pos < src.length && src[pos] in '0'..'9') pos++
            if (pos < src.length && src[pos] == '.') {
                isFloat = true
                pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val token = src.substring(start, pos)
            return if (isFloat) {
                token.toDouble()
            } else {
                token.toLong()
            }
        }
    }
}

/**
 * NoteDocument 与稳定 JSON 字符串之间的双向编解码器。
 */
object DocumentJsonCodec {

    fun encode(doc: NoteDocument): String {
        val normalized = doc.normalized()
        val root = linkedMapOf<String, Any?>(
            "version" to normalized.version,
            "blocks" to normalized.blocks.map(::encodeBlock),
        )
        return StrictJson.stringify(root)
    }

    fun decode(json: String): NoteDocument {
        val root = StrictJson.parseObject(json)
        val version = (root["version"] as? Number)?.toInt()
            ?: throw IllegalArgumentException("文档缺少 version 字段")
        if (version > CURRENT_DOCUMENT_VERSION) {
            throw UnsupportedDocumentVersionException(version)
        }
        val rawBlocks = root["blocks"] as? List<*>
            ?: throw IllegalArgumentException("文档缺少 blocks 数组")
        val blocks = rawBlocks.map { item ->
            val obj = item as? Map<*, *>
                ?: throw IllegalArgumentException("文档块必须是对象")
            decodeBlock(obj)
        }
        return NoteDocument(version = version, blocks = blocks).normalized()
    }

    private fun encodeBlock(block: DocumentBlock): Map<String, Any?> = when (block) {
        is TextBlock -> linkedMapOf(
            "type" to "text",
            "id" to block.id,
            "style" to block.style.name.lowercase(),
            "checked" to block.checked,
            "runs" to block.runs.map(::encodeRun),
        )
        is MediaBlock -> linkedMapOf(
            "type" to "media",
            "id" to block.id,
            "kind" to block.kind.name.lowercase(),
            "attachmentId" to block.attachmentId,
            "fileName" to block.fileName,
            "mimeType" to block.mimeType,
            "durationMs" to block.durationMs,
            "width" to block.width,
            "height" to block.height,
        )
        is TableBlock -> linkedMapOf(
            "type" to "table",
            "id" to block.id,
            "rows" to block.rows.map { row ->
                row.map { cell ->
                    linkedMapOf("runs" to cell.runs.map(::encodeRun))
                }
            },
        )
    }

    private fun encodeRun(run: TextRun): Map<String, Any?> {
        val map = linkedMapOf<String, Any?>("t" to run.text)
        if (run.style.fontSizeSp != DEFAULT_FONT_SIZE_SP) map["s"] = run.style.fontSizeSp
        if (run.style.bold) map["b"] = true
        if (run.style.italic) map["i"] = true
        return map
    }

    private fun decodeBlock(obj: Map<*, *>): DocumentBlock {
        val id = (obj["id"] as? String)?.takeIf { it.isNotBlank() } ?: newBlockId()
        return when (val type = obj["type"] as? String) {
            "text" -> {
                val styleName = (obj["style"] as? String)?.uppercase() ?: "PARAGRAPH"
                val style = runCatching { ParagraphStyle.valueOf(styleName) }
                    .getOrElse { throw IllegalArgumentException("未知段落类型：$styleName") }
                val checked = (obj["checked"] as? Boolean) ?: false
                val rawRuns = obj["runs"] as? List<*> ?: emptyList<Any?>()
                val runs = rawRuns.map { decodeRun(it as Map<*, *>) }
                TextBlock(id = id, style = style, runs = runs.ifEmpty { listOf(TextRun("")) }, checked = checked)
            }
            "media" -> {
                val kindName = (obj["kind"] as? String)?.uppercase()
                    ?: throw IllegalArgumentException("媒体块缺少 kind")
                val kind = runCatching { MediaKind.valueOf(kindName) }
                    .getOrElse { throw IllegalArgumentException("未知媒体类型：$kindName") }
                val attachmentId = (obj["attachmentId"] as? String)?.takeIf { it.isNotBlank() }
                    ?: throw IllegalArgumentException("媒体块缺少 attachmentId")
                MediaBlock(
                    id = id,
                    kind = kind,
                    attachmentId = attachmentId,
                    fileName = (obj["fileName"] as? String).orEmpty(),
                    mimeType = (obj["mimeType"] as? String).orEmpty(),
                    durationMs = (obj["durationMs"] as? Number)?.toLong() ?: 0L,
                    width = (obj["width"] as? Number)?.toInt() ?: 0,
                    height = (obj["height"] as? Number)?.toInt() ?: 0,
                )
            }
            "table" -> {
                val rawRows = obj["rows"] as? List<*>
                    ?: throw IllegalArgumentException("表格块缺少 rows")
                val rows = rawRows.map { rawRow ->
                    val cells = rawRow as? List<*>
                        ?: throw IllegalArgumentException("表格行必须是数组")
                    cells.map { rawCell ->
                        val cellObj = rawCell as? Map<*, *>
                            ?: throw IllegalArgumentException("表格单元格必须是对象")
                        val rawRuns = cellObj["runs"] as? List<*> ?: emptyList<Any?>()
                        TableCell(runs = rawRuns.map { decodeRun(it as Map<*, *>) }.ifEmpty { listOf(TextRun("")) })
                    }
                }
                TableBlock(id = id, rows = rows)
            }
            else -> throw IllegalArgumentException("不支持的文档块类型：$type")
        }
    }

    private fun decodeRun(obj: Map<*, *>): TextRun {
        val text = (obj["t"] as? String).orEmpty()
        val fontSize = (obj["s"] as? Number)?.toInt() ?: DEFAULT_FONT_SIZE_SP
        val bold = (obj["b"] as? Boolean) ?: false
        val italic = (obj["i"] as? Boolean) ?: false
        return TextRun(
            text = text,
            style = InlineStyle(fontSizeSp = fontSize, bold = bold, italic = italic).normalized(),
        )
    }
}
