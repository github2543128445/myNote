package app.mynote.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 与 myNote.html 原型风格一致的 24dp 线条矢量图标集（无额外图标包体积开销）。
 */
object MyNoteIcons {

    private fun lucide(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply(block).build()

    private fun ImageVector.Builder.stroke(
        d: String,
        width: Float = 1.9f,
        fill: Color? = null,
    ) {
        path(
            fill = fill?.let { SolidColor(it) },
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            // Simple parser for common SVG path commands used below
            parseSvgPath(d)
        }
    }

    private fun androidx.compose.ui.graphics.vector.PathBuilder.parseSvgPath(d: String) {
        val tokens = Regex("[MmLlHhVvCcQqZz]|-?\\d*\\.?\\d+").findAll(d).map { it.value }.toList()
        var i = 0
        var cmd = 'M'
        while (i < tokens.size) {
            val t = tokens[i]
            if (t.length == 1 && t[0].isLetter()) {
                cmd = t[0]
                i++
                if (cmd == 'Z' || cmd == 'z') {
                    close()
                    continue
                }
            }
            when (cmd) {
                'M' -> { moveTo(tokens[i].toFloat(), tokens[i + 1].toFloat()); i += 2; cmd = 'L' }
                'm' -> { moveToRelative(tokens[i].toFloat(), tokens[i + 1].toFloat()); i += 2; cmd = 'l' }
                'L' -> { lineTo(tokens[i].toFloat(), tokens[i + 1].toFloat()); i += 2 }
                'l' -> { lineToRelative(tokens[i].toFloat(), tokens[i + 1].toFloat()); i += 2 }
                'H' -> { horizontalLineTo(tokens[i].toFloat()); i++ }
                'h' -> { horizontalLineToRelative(tokens[i].toFloat()); i++ }
                'V' -> { verticalLineTo(tokens[i].toFloat()); i++ }
                'v' -> { verticalLineToRelative(tokens[i].toFloat()); i++ }
                'C' -> {
                    curveTo(
                        tokens[i].toFloat(), tokens[i + 1].toFloat(),
                        tokens[i + 2].toFloat(), tokens[i + 3].toFloat(),
                        tokens[i + 4].toFloat(), tokens[i + 5].toFloat(),
                    )
                    i += 6
                }
                'Q' -> {
                    quadTo(
                        tokens[i].toFloat(), tokens[i + 1].toFloat(),
                        tokens[i + 2].toFloat(), tokens[i + 3].toFloat(),
                    )
                    i += 4
                }
                else -> i++
            }
        }
    }

    val Search: ImageVector by lazy {
        lucide("Search") {
            stroke("M11 3C15.4 3 19 6.6 19 11C19 15.4 15.4 19 11 19C6.6 19 3 15.4 3 11C3 6.6 6.6 3 11 3Z")
            stroke("M21 21L16.65 16.65")
        }
    }

    val MoreVertical: ImageVector by lazy {
        lucide("MoreVertical") {
            stroke("M12 5H12.01", 2.8f)
            stroke("M12 12H12.01", 2.8f)
            stroke("M12 19H12.01", 2.8f)
        }
    }

    val Plus: ImageVector by lazy {
        lucide("Plus") {
            stroke("M5 12H19", 2.2f)
            stroke("M12 5V19", 2.2f)
        }
    }

    val Minus: ImageVector by lazy {
        lucide("Minus") { stroke("M5 12H19", 2.1f) }
    }

    val ArrowLeft: ImageVector by lazy {
        lucide("ArrowLeft") {
            stroke("M19 12H5")
            stroke("M12 19L5 12L12 5")
        }
    }

    val ChevronLeft: ImageVector by lazy {
        lucide("ChevronLeft") { stroke("M15 18L9 12L15 6") }
    }

    val ChevronRight: ImageVector by lazy {
        lucide("ChevronRight") { stroke("M9 18L15 12L9 6") }
    }

    val Close: ImageVector by lazy {
        lucide("Close") {
            stroke("M18 6L6 18")
            stroke("M6 6L18 18")
        }
    }

    val Check: ImageVector by lazy {
        lucide("Check") { stroke("M20 6L9 17L4 12", 2.3f) }
    }

    val Circle: ImageVector by lazy {
        lucide("Circle") {
            stroke("M12 3C16.97 3 21 7.03 21 12C21 16.97 16.97 21 12 21C7.03 21 3 16.97 3 12C3 7.03 7.03 3 12 3Z")
        }
    }

    val CheckCircle: ImageVector by lazy {
        lucide("CheckCircle") {
            stroke("M12 3C16.97 3 21 7.03 21 12C21 16.97 16.97 21 12 21C7.03 21 3 16.97 3 12C3 7.03 7.03 3 12 3Z")
            stroke("M8.5 12.2L11 14.7L15.8 9.8")
        }
    }

    val Filter: ImageVector by lazy {
        lucide("Filter") {
            stroke("M3 6H21")
            stroke("M6 12H18")
            stroke("M10 18H14")
        }
    }

    val Undo: ImageVector by lazy {
        lucide("Undo") {
            stroke("M9 14L4 9L9 4")
            stroke("M4 9H14.5C17.54 9 20 11.46 20 14.5C20 17.54 17.54 20 14.5 20H11")
        }
    }

    val Redo: ImageVector by lazy {
        lucide("Redo") {
            stroke("M15 14L20 9L15 4")
            stroke("M20 9H9.5C6.46 9 4 11.46 4 14.5C4 17.54 6.46 20 9.5 20H13")
        }
    }

    val Keyboard: ImageVector by lazy {
        lucide("Keyboard") {
            stroke("M3 5H21V16H3Z")
            stroke("M7 9H7.01M11 9H11.01M15 9H15.01M17 9H17.01M8 12.5H16")
        }
    }

    val KeyboardOff: ImageVector by lazy {
        lucide("KeyboardOff") {
            stroke("M3 4H21V14H3Z")
            stroke("M7 8H7.01M11 8H11.01M15 8H15.01M17 8H17.01M8 11H16")
            // 清晰的向下收起箭头，明确表示「收起键盘」
            stroke("M9 17.5L12 20.5L15 17.5", 2.1f)
        }
    }

    val PenLine: ImageVector by lazy {
        lucide("PenLine") {
            stroke("M13 21H21")
            stroke("M18.5 3.5L20.5 5.5L8 18L4 19L5 15Z")
        }
    }

    val Pin: ImageVector by lazy {
        lucide("Pin") {
            stroke("M12 17V22")
            stroke("M9 10.76V7C9 5.9 8.1 5 7 5H17C15.9 5 15 5.9 15 7V10.76L17.8 14.5V16H6.2V14.5Z")
        }
    }

    val FolderPlus: ImageVector by lazy {
        lucide("FolderPlus") {
            stroke("M3 6C3 4.9 3.9 4 5 4H9L11 7H19C20.1 7 21 7.9 21 9V18C21 19.1 20.1 20 19 20H5C3.9 20 3 19.1 3 18Z")
            stroke("M12 11V16M9.5 13.5H14.5")
        }
    }

    val FolderInput: ImageVector by lazy {
        lucide("FolderInput") {
            stroke("M3 6C3 4.9 3.9 4 5 4H9L11 7H19C20.1 7 21 7.9 21 9V18C21 19.1 20.1 20 19 20H5C3.9 20 3 19.1 3 18Z")
            stroke("M8 13H15M12.5 10.5L15 13L12.5 15.5")
        }
    }

    val Trash: ImageVector by lazy {
        lucide("Trash") {
            stroke("M3 6H21")
            stroke("M8 6V4H16V6")
            stroke("M19 6V19C19 20.1 18.1 21 17 21H7C5.9 21 5 20.1 5 19V6")
            stroke("M10 11V17M14 11V17")
        }
    }

    val Restore: ImageVector by lazy {
        lucide("Restore") {
            stroke("M3 12C3 7.03 7.03 3 12 3C16.97 3 21 7.03 21 12C21 16.97 16.97 21 12 21C8.8 21 6 19.3 4.4 16.8")
            stroke("M3 4V9H8")
        }
    }

    val Settings: ImageVector by lazy {
        lucide("Settings") {
            stroke("M12 8C14.2 8 16 9.8 16 12C16 14.2 14.2 16 12 16C9.8 16 8 14.2 8 12C8 9.8 9.8 8 12 8Z")
            stroke("M12 2V4M12 20V22M4.9 4.9L6.3 6.3M17.7 17.7L19.1 19.1M2 12H4M20 12H22M4.9 19.1L6.3 17.7M17.7 6.3L19.1 4.9")
        }
    }

    val Export: ImageVector by lazy {
        lucide("Export") {
            stroke("M12 3V15")
            stroke("M7 8L12 3L17 8")
            stroke("M4 17V19C4 20.1 4.9 21 6 21H18C19.1 21 20 20.1 20 19V17")
        }
    }

    val Import: ImageVector by lazy {
        lucide("Import") {
            stroke("M12 15V3")
            stroke("M7 10L12 15L17 10")
            stroke("M4 17V19C4 20.1 4.9 21 6 21H18C19.1 21 20 20.1 20 19V17")
        }
    }

    val Share: ImageVector by lazy {
        lucide("Share") {
            stroke("M18 3C19.1 3 20 3.9 20 5C20 6.1 19.1 7 18 7C16.9 7 16 6.1 16 5C16 3.9 16.9 3 18 3Z")
            stroke("M6 10C7.1 10 8 10.9 8 12C8 13.1 7.1 14 6 14C4.9 14 4 13.1 4 12C4 10.9 4.9 10 6 10Z")
            stroke("M18 17C19.1 17 20 17.9 20 19C20 20.1 19.1 21 18 21C16.9 21 16 20.1 16 19C16 17.9 16.9 17 18 17Z")
            stroke("M8.6 13.5L15.4 17.5M15.4 6.5L8.6 10.5")
        }
    }

    val Image: ImageVector by lazy {
        lucide("Image") {
            stroke("M3 5H21V19H3Z")
            stroke("M8 10C8.8 10 9.5 9.3 9.5 8.5C9.5 7.7 8.8 7 8 7C7.2 7 6.5 7.7 6.5 8.5C6.5 9.3 7.2 10 8 10Z")
            stroke("M21 15L16 10L6 19")
        }
    }

    val Film: ImageVector by lazy {
        lucide("Film") {
            stroke("M2 6H15V18H2Z")
            stroke("M15 10L22 6V18L15 14")
        }
    }

    val Mic: ImageVector by lazy {
        lucide("Mic") {
            stroke("M9 5C9 3.3 10.3 2 12 2C13.7 2 15 3.3 15 5V11C15 12.7 13.7 14 12 14C10.3 14 9 12.7 9 11Z")
            stroke("M5 10V11C5 14.9 8.1 18 12 18C15.9 18 19 14.9 19 11V10")
            stroke("M12 18V22M8 22H16")
        }
    }

    val Table: ImageVector by lazy {
        lucide("Table") {
            stroke("M3 4H21V20H3Z")
            stroke("M3 9H21M3 15H21M9 4V20")
        }
    }

    val Camera: ImageVector by lazy {
        lucide("Camera") {
            stroke("M3 8H7L9 5H15L17 8H21V19H3Z")
            stroke("M12 10C13.9 10 15.5 11.6 15.5 13.5C15.5 15.4 13.9 17 12 17C10.1 17 8.5 15.4 8.5 13.5C8.5 11.6 10.1 10 12 10Z")
        }
    }

    val Play: ImageVector by lazy {
        lucide("Play") { stroke("M7 4L19 12L7 20Z") }
    }

    val Pause: ImageVector by lazy {
        lucide("Pause") {
            stroke("M7 4H10V20H7Z")
            stroke("M14 4H17V20H14Z")
        }
    }

    val Lock: ImageVector by lazy {
        lucide("Lock") {
            stroke("M5 11H19V21H5Z")
            stroke("M8 11V7C8 4.8 9.8 3 12 3C14.2 3 16 4.8 16 7V11")
        }
    }

    val Fingerprint: ImageVector by lazy {
        lucide("Fingerprint") {
            stroke("M12 3C7.6 3 4 6.6 4 11V14")
            stroke("M12 3C16.4 3 20 6.6 20 11V16")
            stroke("M8 11C8 8.8 9.8 7 12 7C14.2 7 16 8.8 16 11V18")
            stroke("M12 11V19")
            stroke("M6 19C6.8 16 7 14 7 11")
        }
    }

    val ShieldCheck: ImageVector by lazy {
        lucide("ShieldCheck") {
            stroke("M12 2L20 5V11C20 16.2 16.6 20.5 12 22C7.4 20.5 4 16.2 4 11V5Z")
            stroke("M8.5 12.2L11 14.7L15.5 9.8")
        }
    }

    val SunMoon: ImageVector by lazy {
        lucide("SunMoon") {
            stroke("M12 3C7.03 3 3 7.03 3 12C3 16.97 7.03 21 12 21C16.97 21 21 16.97 21 12")
            stroke("M12 8C14.2 8 16 9.8 16 12C16 14.2 14.2 16 12 16C9.8 16 8 14.2 8 12C8 9.8 9.8 8 12 8Z")
        }
    }

    val SelectAll: ImageVector by lazy {
        lucide("SelectAll") {
            stroke("M9 11L12 14L20 6")
            stroke("M21 12V19C21 20.1 20.1 21 19 21H5C3.9 21 3 20.1 3 19V5C3 3.9 3.9 3 5 3H15")
        }
    }

    val Archive: ImageVector by lazy {
        lucide("Archive") {
            stroke("M3 4H21V8H3Z")
            stroke("M5 8V20H19V8")
            stroke("M10 12H14")
        }
    }

    val FileText: ImageVector by lazy {
        lucide("FileText") {
            stroke("M6 2H14L20 8V22H6Z")
            stroke("M14 2V8H20")
            stroke("M9 13H17M9 17H14")
        }
    }

    val Copy: ImageVector by lazy {
        lucide("Copy") {
            stroke("M9 9H20V20H9Z")
            stroke("M5 15H4V4H15V5")
        }
    }

    val SquarePen: ImageVector by lazy {
        lucide("SquarePen") {
            stroke("M12 3H5C3.9 3 3 3.9 3 5V19C3 20.1 3.9 21 5 21H19C20.1 21 21 20.1 21 19V12")
            stroke("M18.5 3.5L20.5 5.5L11 15L8 16L9 13Z")
        }
    }
}
