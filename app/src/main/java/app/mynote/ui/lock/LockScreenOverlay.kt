package app.mynote.ui.lock

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mynote.ui.components.MyNoteLogo
import app.mynote.ui.components.MyNotePillButton
import app.mynote.ui.icons.MyNoteIcons
import app.mynote.ui.theme.MyNoteThemeTokens

/**
 * 不含任何笔记内容的隐私锁屏遮罩（design.md 第 6 节）。
 * [showManualPrompt] 为 false 时仅渲染纯色背景（用于自动唤起系统验证期间，避免闪现“已锁定”页面）。
 */
@Composable
fun LockScreenOverlay(
    showManualPrompt: Boolean,
    statusMessage: String?,
    onUnlockClick: () -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.surface)
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (!showManualPrompt) return@Column
        MyNoteLogo(size = 64.dp)
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = "myNote 已锁定",
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = colors.ink,
        )
        Spacer(modifier = Modifier.height(28.dp))
        Icon(
            imageVector = MyNoteIcons.Fingerprint,
            contentDescription = "验证解锁",
            tint = colors.gold,
            modifier = Modifier.size(72.dp),
        )
        Spacer(modifier = Modifier.height(24.dp))
        if (!statusMessage.isNullOrBlank()) {
            Text(
                text = statusMessage,
                color = colors.gray,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(16.dp))
        }
        MyNotePillButton(
            text = "验证身份解锁",
            onClick = onUnlockClick,
        )
    }
}

/**
 * 当本机密钥不可用或数据库初始化失败时的明确阻断界面（禁止静默删库）。
 */
@Composable
fun StorageErrorScreen(message: String) {
    val colors = MyNoteThemeTokens.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.surface)
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        MyNoteLogo(size = 56.dp)
        Spacer(modifier = Modifier.height(18.dp))
        Text(
            text = "无法打开本地加密库",
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = colors.ink,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = message,
            fontSize = 14.sp,
            color = colors.soft,
            textAlign = TextAlign.Center,
            lineHeight = 22.sp,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "为保护已有数据，myNote 不会自动重置或覆盖本地数据库。",
            fontSize = 13.sp,
            color = colors.gray,
            textAlign = TextAlign.Center,
        )
    }
}
