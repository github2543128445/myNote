package app.mynote.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mynote.ui.icons.MyNoteIcons
import app.mynote.ui.theme.MyNoteThemeTokens
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 与 myNote.html 原型完全一致的分层黄色文件夹图标。
 */
@Composable
fun FolderGlyph(
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
) {
    Canvas(modifier = modifier.size(width = size, height = size * 0.84f)) {
        val sx = this.size.width / 48f
        val sy = this.size.height / 40f

        // 背部深黄标签
        val backPath = Path().apply {
            moveTo(1f * sx, 8f * sy)
            quadraticTo(1f * sx, 2f * sy, 7f * sx, 2f * sy)
            lineTo(18f * sx, 2f * sy)
            cubicTo(22f * sx, 2f * sy, 22f * sx, 7f * sy, 26f * sx, 7f * sy)
            lineTo(41f * sx, 7f * sy)
            quadraticTo(47f * sx, 7f * sy, 47f * sx, 13f * sy)
            lineTo(47f * sx, 31f * sy)
            quadraticTo(47f * sx, 37f * sy, 41f * sx, 37f * sy)
            lineTo(7f * sx, 37f * sy)
            quadraticTo(1f * sx, 37f * sy, 1f * sx, 31f * sy)
            close()
        }
        drawPath(backPath, Color(0xFFEBA51B))

        // 内页奶白纸张
        drawRoundRect(
            color = Color(0xFFFFF3CE),
            topLeft = Offset(4f * sx, 10f * sy),
            size = Size(40f * sx, 21f * sy),
            cornerRadius = CornerRadius(3f * sx, 3f * sy),
        )

        // 前侧主黄色袋面
        val frontPath = Path().apply {
            moveTo(1f * sx, 17f * sy)
            quadraticTo(1f * sx, 12f * sy, 6f * sx, 12f * sy)
            lineTo(42f * sx, 12f * sy)
            quadraticTo(47f * sx, 12f * sy, 47f * sx, 17f * sy)
            lineTo(47f * sx, 32f * sy)
            quadraticTo(47f * sx, 38f * sy, 41f * sx, 38f * sy)
            lineTo(7f * sx, 38f * sy)
            quadraticTo(1f * sx, 38f * sy, 1f * sx, 32f * sy)
            close()
        }
        drawPath(frontPath, Color(0xFFFFCC36))

        // 顶部柔和亮面
        val glossPath = Path().apply {
            moveTo(1f * sx, 18f * sy)
            quadraticTo(1f * sx, 13f * sy, 6f * sx, 13f * sy)
            lineTo(42f * sx, 13f * sy)
            quadraticTo(47f * sx, 13f * sy, 47f * sx, 18f * sy)
            lineTo(47f * sx, 20f * sy)
            lineTo(1f * sx, 36f * sy)
            close()
        }
        drawPath(glossPath, Color(0xFFFFDA59))
    }
}

/**
 * myNote 应用标志（黄色顶栏 + 虚线 + 白色横线纸张）。
 */
@Composable
fun MyNoteLogo(size: Dp = 56.dp) {
    val radius = size * 0.27f
    Box(
        modifier = Modifier
            .size(size)
            .shadow(4.dp, RoundedCornerShape(radius))
            .clip(RoundedCornerShape(radius))
            .background(Color.White),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val topH = this.size.height * 0.31f
            drawRect(Color(0xFFFFCF36), Offset.Zero, Size(this.size.width, topH))
            drawRect(Color(0xFFFFDA52), Offset.Zero, Size(this.size.width, topH * 0.55f))
            drawLine(
                color = Color(0xFFCCCCCC),
                start = Offset(0f, topH + 3f),
                end = Offset(this.size.width, topH + 3f),
                strokeWidth = 2f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
            )
            var y = topH + this.size.height * 0.16f
            val step = this.size.height * 0.16f
            while (y < this.size.height - 4f) {
                drawLine(
                    color = Color(0xFFDEDEDF),
                    start = Offset(0f, y),
                    end = Offset(this.size.width, y),
                    strokeWidth = 2f,
                    cap = StrokeCap.Butt,
                )
                y += step
            }
        }
    }
}

@Composable
fun RoundIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 43.dp,
    iconSize: Dp = 21.dp,
    elevated: Boolean = true,
    tint: Color = MyNoteThemeTokens.colors.ink,
    enabled: Boolean = true,
) {
    val colors = MyNoteThemeTokens.colors
    val mod = modifier
        .size(size)
        .let { if (elevated) it.shadow(elevation = 4.dp, shape = CircleShape, ambientColor = Color(0x18000000), spotColor = Color(0x18000000)) else it }
        .clip(CircleShape)
        .background(if (elevated) colors.paper else Color.Transparent)
        .clickable(enabled = enabled, onClick = onClick)
    Box(modifier = mod, contentAlignment = Alignment.Center) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else tint.copy(alpha = 0.28f),
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
fun MyNoteSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MyNoteThemeTokens.colors
    Box(
        modifier = modifier
            .size(width = 44.dp, height = 26.dp)
            .clip(CircleShape)
            .background(if (checked) colors.yellow else colors.active)
            .clickable { onCheckedChange(!checked) }
            .padding(3.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .shadow(2.dp, CircleShape)
                .background(Color.White, CircleShape),
        )
    }
}

@Composable
fun SheetActionRow(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    tint: Color = MyNoteThemeTokens.colors.ink,
    trailing: @Composable (() -> Unit)? = null,
) {
    val colors = MyNoteThemeTokens.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(13.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = tint,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = colors.gray,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(8.dp))
            trailing()
        }
    }
}

@Composable
fun SheetDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .height(1.dp)
            .background(MyNoteThemeTokens.colors.line),
    )
}

@Composable
fun MyNotePillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    backgroundColor: Color = MyNoteThemeTokens.colors.yellow,
    contentColor: Color = MyNoteThemeTokens.colors.onYellow,
    enabled: Boolean = true,
) {
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(if (enabled) backgroundColor else backgroundColor.copy(alpha = 0.4f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (enabled) contentColor else contentColor.copy(alpha = 0.5f),
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 底部抽屉容器（匹配原型圆角 30dp 与顶部拖拽指示条）。
 */
@Composable
fun MyNoteBottomSheet(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.scrim)
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .clickable(enabled = false) {}
                .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)),
            color = colors.paper,
            shadowElevation = 12.dp,
            shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .size(width = 36.dp, height = 4.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(colors.line),
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.ink,
                        modifier = Modifier.weight(1f),
                    )
                    RoundIconButton(
                        icon = MyNoteIcons.Close,
                        contentDescription = "关闭",
                        onClick = onDismiss,
                        elevated = false,
                        size = 38.dp,
                        iconSize = 20.dp,
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                content()
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

/**
 * 居中圆角弹窗容器（匹配原型圆角 26dp）。
 */
@Composable
fun MyNoteCenterDialog(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.scrim)
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.88f)
                .imePadding()
                .clickable(enabled = false) {},
            color = colors.paper,
            shadowElevation = 14.dp,
            shape = RoundedCornerShape(26.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp),
            ) {
                Text(
                    text = title,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.ink,
                )
                Spacer(modifier = Modifier.height(12.dp))
                content()
            }
        }
    }
}

/**
 * 匹配搜索关键字的高亮文本（使用备忘录黄背景）。
 */
@Composable
fun buildHighlightedText(
    text: String,
    query: String,
): AnnotatedString {
    val colors = MyNoteThemeTokens.colors
    val needle = query.trim()
    if (needle.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        val lowerText = text.lowercase()
        val lowerNeedle = needle.lowercase()
        var start = 0
        while (start < lowerText.length) {
            val idx = lowerText.indexOf(lowerNeedle, start)
            if (idx == -1) break
            addStyle(
                style = SpanStyle(
                    background = colors.yellow,
                    color = Color(0xFF191815),
                ),
                start = idx,
                end = (idx + lowerNeedle.length).coerceAtMost(text.length),
            )
            start = idx + lowerNeedle.length
        }
    }
}

/**
 * 悬浮提示条（Toast）。
 */
@Composable
fun MyNoteToast(
    message: String?,
    modifier: Modifier = Modifier,
) {
    if (message.isNullOrBlank()) return
    val colors = MyNoteThemeTokens.colors
    Box(
        modifier = modifier
            .shadow(8.dp, RoundedCornerShape(22.dp))
            .clip(RoundedCornerShape(22.dp))
            .background(colors.ink)
            .padding(horizontal = 18.dp, vertical = 10.dp),
    ) {
        Text(
            text = message,
            color = colors.paper,
            fontSize = 14.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 格式化笔记修改时间（本地时间显示）。
 */
fun formatNoteTimestamp(epochMs: Long): String {
    val now = Calendar.getInstance()
    val target = Calendar.getInstance().apply { timeInMillis = epochMs }
    val diffMs = now.timeInMillis - epochMs
    if (diffMs in 0..59_999L) return "刚刚"
    val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    val sameYear = now.get(Calendar.YEAR) == target.get(Calendar.YEAR)
    val sameDay = sameYear && now.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)
    if (sameDay) return "今天 ${timeFmt.format(Date(epochMs))}"
    val yesterday = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
    val isYesterday = yesterday.get(Calendar.YEAR) == target.get(Calendar.YEAR) &&
        yesterday.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)
    if (isYesterday) return "昨天 ${timeFmt.format(Date(epochMs))}"
    return if (sameYear) {
        SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()).format(Date(epochMs))
    } else {
        SimpleDateFormat("yyyy/M/d HH:mm", Locale.getDefault()).format(Date(epochMs))
    }
}

fun formatDuration(durationMs: Long): String {
    val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.US, "%02d:%02d", min, sec)
}

@Composable
fun BorderedOutlineButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MyNoteThemeTokens.colors
    Box(
        modifier = modifier
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(21.dp))
            .border(1.dp, colors.line, RoundedCornerShape(21.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, color = colors.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}
