package com.qingning.phonemusic.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qingning.phonemusic.ui.theme.FnColor
import com.qingning.phonemusic.ui.theme.FnShape
import kotlinx.coroutines.delay

/** 手机端弹窗外壳：网页弹窗同款视觉（深色玻璃卡、圆角 28dp、方向性描边） */
@Composable
private fun GlassDialogCard(content: @Composable () -> Unit) {
    Column(
        Modifier
            .padding(horizontal = 24.dp)
            .fillMaxWidth()
            .clip(FnShape.Xl)
            .background(Color(0xFF1B161D).copy(alpha = 0.97f))
            .background(Glass.Fill)
            .background(Glass.TopSheen)
            .border(1.dp, Glass.Stroke, FnShape.Xl)
            .padding(20.dp),
    ) {
        content()
    }
}

/** 玻璃输入框：胶囊 + 占位文案 + 可选密码掩码 / 右侧槽（眼睛按钮） */
@Composable
private fun GlassField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    focusRequester: FocusRequester? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(FnShape.Full)
            .background(Glass.FillStrong)
            .background(Glass.TopSheen)
            .border(1.dp, Glass.StrokePill, FnShape.Full)
            .padding(start = 16.dp, end = if (trailing != null) 6.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(placeholder, fontSize = 14.sp, color = FnColor.Fg3, maxLines = 1)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(color = FnColor.Fg, fontSize = 14.sp, fontWeight = FontWeight.W500),
                cursorBrush = SolidColor(FnColor.Brand),
                visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                modifier = (if (focusRequester != null) Modifier.fillMaxWidth().focusRequester(focusRequester) else Modifier.fillMaxWidth()),
            )
        }
        trailing?.invoke()
    }
}

/** 网页弹窗同款视觉的确认框（清缓存、删除歌单等） */
@Composable
fun PhoneConfirmDialog(
    title: String,
    text: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        GlassDialogCard {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
            Spacer(Modifier.height(8.dp))
            Text(text, fontSize = 13.sp, lineHeight = 21.sp, color = FnColor.Fg2)
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FnChip(
                    "取消",
                    modifier = Modifier.weight(1f),
                    tone = ChipTone.White,
                    height = 40.dp,
                    fontSize = 13.sp,
                    onClick = onDismiss,
                )
                FnChip(
                    confirmText,
                    modifier = Modifier.weight(1f),
                    tone = ChipTone.Brand,
                    height = 40.dp,
                    fontSize = 13.sp,
                    onClick = onConfirm,
                )
            }
        }
    }
}

/**
 * 单输入框弹窗（新建歌单等）：进入自动聚焦、输入即时校验长度、确认可异步失败（错误显示在提示行）。
 * [onSubmit] 收到 (输入内容, done)；done(true, _) 关闭弹窗，done(false, 错误信息) 留在弹窗里显示错误。
 */
@Composable
fun PhoneInputDialog(
    title: String,
    lead: String? = null,
    placeholder: String,
    hint: String = "",
    minLen: Int = 1,
    maxLen: Int = 60,
    confirmText: String = "确定",
    onSubmit: (String, (Boolean, String) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    var value by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val n = value.trim().length
    val canOk = n in minLen..maxLen && !busy

    LaunchedEffect(Unit) {
        delay(160)
        runCatching { focus.requestFocus() }
    }

    val hintText = when {
        err.isNotBlank() -> err
        n == 0 -> hint
        n < minLen -> "至少 $minLen 个字符，还差 ${minLen - n} 个"
        n > maxLen -> "最多 $maxLen 个字符"
        else -> hint
    }
    val hintBad = err.isNotBlank() || n > maxLen || (n in 1 until minLen)

    val submit = {
        if (canOk) {
            busy = true
            err = ""
            onSubmit(value.trim()) { ok, msg ->
                busy = false
                if (ok) onDismiss() else err = msg.ifBlank { "操作失败，请重试" }
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        GlassDialogCard {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
            if (lead != null) {
                Spacer(Modifier.height(6.dp))
                Text(lead, fontSize = 12.5.sp, lineHeight = 19.sp, color = FnColor.Fg2)
            }
            Spacer(Modifier.height(14.dp))
            GlassField(
                value = value,
                onValueChange = { if (it.length <= maxLen + 20) { value = it; err = "" } },
                placeholder = placeholder,
                focusRequester = focus,
            )
            if (hintText.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    hintText,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = if (hintBad) FnColor.Alarm else FnColor.Fg3,
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FnChip(
                    "取消",
                    modifier = Modifier.weight(1f),
                    tone = ChipTone.White,
                    height = 40.dp,
                    fontSize = 13.sp,
                    onClick = { if (!busy) onDismiss() },
                )
                FnChip(
                    if (busy) "处理中…" else confirmText,
                    modifier = Modifier.weight(1f),
                    tone = if (canOk) ChipTone.Brand else ChipTone.Neutral,
                    height = 40.dp,
                    fontSize = 13.sp,
                    onClick = if (canOk) submit else null,
                )
            }
        }
    }
}

/**
 * 修改登录密码弹窗（旧密码 + 新密码，网页端同款交互）：
 * 进入自动聚焦当前密码、新密码即时校验（6–64 位、不能与当前密码相同）、眼睛切换明文、错误信息显示在提示行。
 */
@Composable
fun PhoneChangePasswordDialog(
    onSubmit: (String, String, (Boolean, String) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    var old by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var showNew by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    val oldFocus = remember { FocusRequester() }
    val n = new.length
    val canOk = old.isNotEmpty() && n in 6..64 && old != new && !busy

    LaunchedEffect(Unit) {
        delay(160)
        runCatching { oldFocus.requestFocus() }
    }

    val hintText = when {
        err.isNotBlank() -> err
        old.isEmpty() && n == 0 -> "新密码至少 6 位，最多 64 位"
        old.isEmpty() -> "请输入当前密码"
        n in 1..5 -> "新密码至少 6 位，还差 ${6 - n} 位"
        n > 64 -> "新密码最多 64 位"
        n >= 6 && old == new -> "新密码不能与当前密码相同"
        n >= 6 -> "长度符合要求"
        else -> "新密码至少 6 位，最多 64 位"
    }
    val hintBad = err.isNotBlank() || n > 64 || n in 1..5 || (n >= 6 && old == new)

    val submit = {
        if (canOk) {
            busy = true
            err = ""
            onSubmit(old, new) { ok, msg ->
                busy = false
                if (ok) onDismiss() else err = msg.ifBlank { "修改失败，请重试" }
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        GlassDialogCard {
            Text("修改登录密码", fontSize = 17.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
            Spacer(Modifier.height(6.dp))
            Text("修改后，这台设备保持登录，其他设备的登录会立即失效。", fontSize = 12.5.sp, lineHeight = 19.sp, color = FnColor.Fg2)
            Spacer(Modifier.height(14.dp))
            GlassField(
                value = old,
                onValueChange = { old = it; err = "" },
                placeholder = "当前密码",
                password = true,
                focusRequester = oldFocus,
            )
            Spacer(Modifier.height(10.dp))
            GlassField(
                value = new,
                onValueChange = { if (it.length <= 80) { new = it; err = "" } },
                placeholder = "新密码（6–64 位）",
                password = !showNew,
                trailing = {
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(FnShape.Full)
                            .clickable(interactionSource = null, indication = null) { showNew = !showNew },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (showNew) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (showNew) "隐藏密码" else "显示密码",
                            tint = FnColor.Fg3,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                },
            )
            Spacer(Modifier.height(8.dp))
            Text(
                hintText,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = if (hintBad) FnColor.Alarm else FnColor.Fg3,
            )
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FnChip(
                    "取消",
                    modifier = Modifier.weight(1f),
                    tone = ChipTone.White,
                    height = 40.dp,
                    fontSize = 13.sp,
                    onClick = { if (!busy) onDismiss() },
                )
                FnChip(
                    if (busy) "保存中…" else "保存新密码",
                    modifier = Modifier.weight(1f),
                    tone = if (canOk) ChipTone.Brand else ChipTone.Neutral,
                    height = 40.dp,
                    fontSize = 13.sp,
                    onClick = if (canOk) submit else null,
                )
            }
        }
    }
}
