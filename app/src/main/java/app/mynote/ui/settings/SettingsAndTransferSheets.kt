package app.mynote.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mynote.data.BreadcrumbItem
import app.mynote.data.FolderEntity
import app.mynote.transfer.ExportFormat
import app.mynote.transfer.ExportResult
import app.mynote.transfer.ImportPlan
import app.mynote.ui.components.FolderGlyph
import app.mynote.ui.components.MyNoteBottomSheet
import app.mynote.ui.components.MyNoteCenterDialog
import app.mynote.ui.components.MyNotePillButton
import app.mynote.ui.components.MyNoteSwitch
import app.mynote.ui.components.SheetActionRow
import app.mynote.ui.components.SheetDivider
import app.mynote.ui.icons.MyNoteIcons
import app.mynote.ui.theme.MyNoteThemeTokens
import app.mynote.ui.theme.ThemeMode

/**
 * 输入文件夹名称弹窗（新建 / 重命名）。
 */
@Composable
fun FolderNameDialog(
    title: String,
    initialName: String = "",
    errorMessage: String? = null,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    var textValue by remember(initialName) {
        mutableStateOf(
            TextFieldValue(
                text = initialName,
                selection = TextRange(0, initialName.length),
            ),
        )
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboardController?.show()
    }

    MyNoteCenterDialog(title = title, onDismiss = onDismiss) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(13.dp))
                .background(colors.field)
                .border(1.5.dp, colors.orange.copy(alpha = 0.7f), RoundedCornerShape(13.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            if (textValue.text.isEmpty()) {
                Text("输入文件夹名称（最多 60 字）", color = colors.gray, fontSize = 15.sp)
            }
            BasicTextField(
                value = textValue,
                onValueChange = { if (it.text.length <= 60) textValue = it },
                singleLine = true,
                textStyle = TextStyle(color = colors.ink, fontSize = 16.sp),
                cursorBrush = SolidColor(colors.orange),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onConfirm(textValue.text) }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
            )
        }
        if (!errorMessage.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = errorMessage, color = colors.danger, fontSize = 13.sp)
        }
        Spacer(modifier = Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MyNotePillButton(
                text = "取消",
                onClick = onDismiss,
                backgroundColor = colors.field,
                contentColor = colors.ink,
                modifier = Modifier.weight(1f),
            )
            MyNotePillButton(
                text = "确定",
                onClick = { onConfirm(textValue.text) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * 确认移入最近删除弹窗。
 */
@Composable
fun ConfirmTrashDialog(
    count: Int,
    hasFolders: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    MyNoteCenterDialog(title = "移至最近删除？", onDismiss = onDismiss) {
        Text(
            text = if (hasFolders) {
                "将把所选 $count 项（含文件夹内全部内容）移入最近删除，保留 30 天后自动清理。"
            } else {
                "将把所选 $count 条笔记移入最近删除，保留 30 天后自动清理。"
            },
            color = colors.soft,
            fontSize = 14.sp,
            lineHeight = 21.sp,
        )
        Spacer(modifier = Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MyNotePillButton(
                text = "取消",
                onClick = onDismiss,
                backgroundColor = colors.field,
                contentColor = colors.ink,
                modifier = Modifier.weight(1f),
            )
            MyNotePillButton(
                text = "删除",
                onClick = onConfirm,
                backgroundColor = colors.danger,
                contentColor = colors.onDanger,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * 移动到目录底部抽屉：从根目录逐级浏览目标路径，点「移动到这里」提交。
 */
@Composable
fun MoveTargetSheet(
    breadcrumbs: List<BreadcrumbItem>,
    childFolders: List<FolderEntity>,
    onNavigate: (String?) -> Unit,
    onConfirmMove: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    val scroll = rememberScrollState()
    MyNoteBottomSheet(title = "移动到", onDismiss = onDismiss) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scroll)
                .padding(bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            breadcrumbs.forEachIndexed { idx, crumb ->
                val last = idx == breadcrumbs.lastIndex
                Text(
                    text = crumb.label,
                    fontSize = 14.sp,
                    color = if (last) colors.ink else colors.gray,
                    fontWeight = if (last) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = !last) { onNavigate(crumb.folderId) }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
                if (!last) {
                    Icon(
                        imageVector = MyNoteIcons.ChevronRight,
                        contentDescription = null,
                        tint = colors.gray,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 260.dp),
        ) {
            if (childFolders.isEmpty()) {
                item {
                    Text(
                        text = "当前目录下没有可选的子文件夹",
                        color = colors.gray,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                    )
                }
            } else {
                items(childFolders.size) { idx ->
                    val folder = childFolders[idx]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(13.dp))
                            .clickable { onNavigate(folder.id) }
                            .padding(horizontal = 10.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FolderGlyph(size = 28.dp)
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = folder.name,
                            fontSize = 15.sp,
                            color = colors.ink,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = MyNoteIcons.ChevronRight,
                            contentDescription = null,
                            tint = colors.gray,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MyNotePillButton(
                text = "取消",
                onClick = onDismiss,
                backgroundColor = colors.field,
                contentColor = colors.ink,
                modifier = Modifier.weight(1f),
            )
            MyNotePillButton(
                text = "移动到这里",
                onClick = onConfirmMove,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * 设置底部抽屉：深色模式、应用锁与隐私说明。
 */
@Composable
fun SettingsSheet(
    themeMode: ThemeMode,
    appLockEnabled: Boolean,
    onSetThemeMode: (ThemeMode) -> Unit,
    onToggleAppLock: (Boolean) -> Unit,
    onOpenPrivacy: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    MyNoteBottomSheet(title = "设置", onDismiss = onDismiss) {
        Text("外观", fontSize = 13.sp, color = colors.gray, modifier = Modifier.padding(start = 6.dp, bottom = 6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(15.dp))
                .background(colors.field)
                .padding(4.dp),
        ) {
            listOf(
                ThemeMode.SYSTEM to "跟随系统",
                ThemeMode.LIGHT to "浅色",
                ThemeMode.DARK to "深色",
            ).forEach { (mode, label) ->
                val active = themeMode == mode
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(if (active) colors.paper else androidx.compose.ui.graphics.Color.Transparent)
                        .clickable { onSetThemeMode(mode) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        fontSize = 14.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = colors.ink,
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        SheetDivider()
        SheetActionRow(
            icon = MyNoteIcons.Fingerprint,
            title = "应用锁",
            subtitle = "进入后台立即上锁，隐藏最近任务预览",
            onClick = { onToggleAppLock(!appLockEnabled) },
            trailing = {
                MyNoteSwitch(
                    checked = appLockEnabled,
                    onCheckedChange = onToggleAppLock,
                )
            },
        )
        SheetDivider()
        SheetActionRow(
            icon = MyNoteIcons.ShieldCheck,
            title = "隐私保护说明",
            onClick = onOpenPrivacy,
            trailing = {
                Icon(
                    imageVector = MyNoteIcons.ChevronRight,
                    contentDescription = null,
                    tint = colors.gray,
                    modifier = Modifier.size(18.dp),
                )
            },
        )
    }
}

@Composable
fun PrivacyInfoSheet(onDismiss: () -> Unit) {
    val colors = MyNoteThemeTokens.colors
    MyNoteBottomSheet(title = "隐私保护", onDismiss = onDismiss) {
        Text(
            text = "• 完全离线：myNote 不申请互联网权限，不包含任何账号、广告或云同步。\n" +
                "• 本地加密：所有笔记正文、目录索引和附件原件均使用 Android Keystore 保护的本机密钥加密存储。\n" +
                "• 媒体隔离：现场拍照、录像、录音及导入附件仅保存在应用私有目录，不会写入系统相册。\n" +
                "• 预览保护：开启应用锁后，切到后台立即锁定并隐藏最近任务预览；解锁后允许正常主动截屏。\n" +
                "• 迁移提醒：本应用无自动云备份，换机请使用「导出全部」生成 .mynote 完整包并妥善保管密码。",
            color = colors.soft,
            fontSize = 14.sp,
            lineHeight = 23.sp,
        )
        Spacer(modifier = Modifier.height(16.dp))
        MyNotePillButton(text = "知道了", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
    }
}

/**
 * 导出选项面板（支持 .mynote 完整包 + 可选密码加密，以及 Markdown ZIP）。
 */
@Composable
fun ExportOptionsSheet(
    title: String,
    noteCount: Int,
    folderCount: Int,
    attachmentCount: Int,
    isExporting: Boolean,
    onExport: (ExportFormat, CharArray?) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    var format by remember { mutableStateOf(ExportFormat.MYNOTE_FULL) }
    var encrypt by remember { mutableStateOf(false) }
    var pass1 by remember { mutableStateOf("") }
    var pass2 by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    MyNoteBottomSheet(title = title, onDismiss = { if (!isExporting) onDismiss() }) {
        Text(
            text = "$noteCount 条笔记，$folderCount 个文件夹，$attachmentCount 个原始附件",
            fontSize = 14.sp,
            color = colors.soft,
        )
        Spacer(modifier = Modifier.height(10.dp))
        SheetActionRow(
            icon = MyNoteIcons.Archive,
            title = "myNote 完整包（.mynote）",
            subtitle = "用于换机迁移，完整保留层级、格式与附件原件",
            onClick = { format = ExportFormat.MYNOTE_FULL },
            trailing = {
                Icon(
                    imageVector = if (format == ExportFormat.MYNOTE_FULL) MyNoteIcons.CheckCircle else MyNoteIcons.Circle,
                    contentDescription = null,
                    tint = if (format == ExportFormat.MYNOTE_FULL) colors.gold else colors.gray,
                    modifier = Modifier.size(21.dp),
                )
            },
        )
        SheetDivider()
        SheetActionRow(
            icon = MyNoteIcons.FileText,
            title = "Markdown 和附件 ZIP",
            subtitle = "适合其他软件读取，自定义字号等样式可能丢失且不加密",
            onClick = { format = ExportFormat.MARKDOWN_ZIP },
            trailing = {
                Icon(
                    imageVector = if (format == ExportFormat.MARKDOWN_ZIP) MyNoteIcons.CheckCircle else MyNoteIcons.Circle,
                    contentDescription = null,
                    tint = if (format == ExportFormat.MARKDOWN_ZIP) colors.gold else colors.gray,
                    modifier = Modifier.size(21.dp),
                )
            },
        )
        if (format == ExportFormat.MYNOTE_FULL) {
            SheetDivider()
            SheetActionRow(
                icon = MyNoteIcons.Lock,
                title = "密码加密",
                subtitle = "使用独立密码保护整个包，换机时无需旧设备",
                onClick = { encrypt = !encrypt },
                trailing = { MyNoteSwitch(checked = encrypt, onCheckedChange = { encrypt = it }) },
            )
            if (encrypt) {
                Spacer(modifier = Modifier.height(8.dp))
                PasswordInputField(value = pass1, placeholder = "输入独立导出密码（至少 4 位）") {
                    pass1 = it
                    errorMsg = null
                }
                Spacer(modifier = Modifier.height(8.dp))
                PasswordInputField(value = pass2, placeholder = "再次输入密码确认") {
                    pass2 = it
                    errorMsg = null
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "请妥善保管密码，无法通过指纹找回。",
                    color = colors.gray,
                    fontSize = 12.sp,
                )
            }
        }
        if (!errorMsg.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = errorMsg!!, color = colors.danger, fontSize = 13.sp)
        }
        Spacer(modifier = Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MyNotePillButton(
                text = "取消",
                onClick = onDismiss,
                enabled = !isExporting,
                backgroundColor = colors.field,
                contentColor = colors.ink,
                modifier = Modifier.weight(1f),
            )
            MyNotePillButton(
                text = if (isExporting) "正在导出…" else "开始导出",
                enabled = !isExporting && noteCount + folderCount > 0,
                onClick = {
                    if (format == ExportFormat.MYNOTE_FULL && encrypt) {
                        if (pass1.length < 4) {
                            errorMsg = "密码至少需要 4 位字符"
                            return@MyNotePillButton
                        }
                        if (pass1 != pass2) {
                            errorMsg = "两次输入的密码不一致"
                            return@MyNotePillButton
                        }
                        onExport(format, pass1.toCharArray())
                    } else {
                        onExport(format, null)
                    }
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
fun ExportCompleteSheet(
    result: ExportResult,
    onSaveToDevice: () -> Unit,
    onShare: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    MyNoteBottomSheet(title = "导出包已生成", onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(colors.tint),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MyNoteIcons.CheckCircle,
                    contentDescription = null,
                    tint = colors.gold,
                    modifier = Modifier.size(32.dp),
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = result.displayFileName,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(6.dp))
            val status = if (result.encrypted) "已加密" else "未加密"
            Text(
                text = "${result.noteCount} 条笔记 · ${result.folderCount} 个文件夹 · $status",
                fontSize = 13.sp,
                color = colors.gray,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "当前包保存在私有导出区，请选择「保存到本机」或「立即分享」发送至新设备。",
                fontSize = 13.sp,
                color = colors.soft,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MyNotePillButton(
                text = "保存到本机",
                onClick = onSaveToDevice,
                backgroundColor = colors.field,
                contentColor = colors.ink,
                modifier = Modifier.weight(1f),
            )
            MyNotePillButton(
                text = "立即分享",
                onClick = onShare,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
fun ImportPasswordDialog(
    errorMessage: String?,
    onUnlock: (CharArray) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    var password by remember { mutableStateOf("") }

    MyNoteCenterDialog(title = "解锁加密迁移包", onDismiss = onDismiss) {
        Text(
            text = "请输入导出该 .mynote 文件时设置的独立密码。密码无法通过指纹找回。",
            color = colors.soft,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
        Spacer(modifier = Modifier.height(12.dp))
        PasswordInputField(value = password, placeholder = "输入密码") { password = it }
        if (!errorMessage.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = errorMessage, color = colors.danger, fontSize = 13.sp)
        }
        Spacer(modifier = Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MyNotePillButton(
                text = "取消",
                onClick = onDismiss,
                backgroundColor = colors.field,
                contentColor = colors.ink,
                modifier = Modifier.weight(1f),
            )
            MyNotePillButton(
                text = "解锁预览",
                enabled = password.isNotEmpty(),
                onClick = { onUnlock(password.toCharArray()) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
fun ImportPreviewSheet(
    plan: ImportPlan,
    isImporting: Boolean,
    onConfirmImport: (keepBoth: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    var keepBoth by remember { mutableStateOf(true) }

    MyNoteBottomSheet(title = "确认导入", onDismiss = { if (!isImporting) onDismiss() }) {
        Text(
            text = "新增 ${plan.freshNotes.size} 条笔记、${plan.freshFolders.size} 个文件夹，跳过 ${plan.skippedCount} 个相同条目。",
            fontSize = 14.sp,
            color = colors.soft,
            lineHeight = 21.sp,
        )
        if (plan.conflicts.isNotEmpty()) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "${plan.conflicts.size} 个内容或位置冲突",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = plan.conflicts.take(6).joinToString("、") { it.label } +
                    if (plan.conflicts.size > 6) " 等" else "",
                fontSize = 13.sp,
                color = colors.soft,
            )
            Spacer(modifier = Modifier.height(8.dp))
            SheetActionRow(
                icon = MyNoteIcons.Copy,
                title = "保留两个版本",
                subtitle = "关闭时仅保留本机版本，不会覆盖本机数据",
                onClick = { keepBoth = !keepBoth },
                trailing = { MyNoteSwitch(checked = keepBoth, onCheckedChange = { keepBoth = it }) },
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MyNotePillButton(
                text = "取消",
                onClick = onDismiss,
                enabled = !isImporting,
                backgroundColor = colors.field,
                contentColor = colors.ink,
                modifier = Modifier.weight(1f),
            )
            MyNotePillButton(
                text = if (isImporting) "正在导入…" else "确认导入",
                enabled = !isImporting,
                onClick = { onConfirmImport(keepBoth) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun PasswordInputField(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
) {
    val colors = MyNoteThemeTokens.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(13.dp))
            .background(colors.field)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        if (value.isEmpty()) {
            Text(placeholder, color = colors.gray, fontSize = 14.sp)
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            textStyle = TextStyle(color = colors.ink, fontSize = 15.sp),
            cursorBrush = SolidColor(colors.orange),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
