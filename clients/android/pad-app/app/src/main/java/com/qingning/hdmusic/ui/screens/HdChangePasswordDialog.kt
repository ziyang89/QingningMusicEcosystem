package com.qingning.hdmusic.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import com.qingning.hdmusic.ui.HdViewModel
import com.qingning.hdmusic.ui.components.ChipTone
import com.qingning.hdmusic.ui.components.FnChip
import com.qingning.hdmusic.ui.components.Glass
import com.qingning.hdmusic.ui.theme.FnColor
import com.qingning.hdmusic.ui.theme.FnShape
import kotlinx.coroutines.delay

/**
 * 平板端「修改登录密码」弹窗（与手机端 / 网页端同款交互）：
 * 旧密码 + 新密码，新密码即时校验（6–64 位、不能与旧密码相同）、眼睛切换明文、错误信息显示在提示行。
 * 成功后当前设备保持登录，该账号其他设备的登录立即失效。
 */
@Composable
fun HdChangePasswordDialog(vm: HdViewModel, onDismiss: () -> Unit) {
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
            vm.changePassword(old, new) { ok, msg ->
                busy = false
                if (ok) onDismiss() else err = msg.ifBlank { "修改失败，请重试" }
            }
        }
    }

    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Column(
            Modifier
                .width(520.dp)
                .clip(FnShape.Xl)
                .background(Color(0xFF17131A))
                .border(1.dp, Glass.Stroke, FnShape.Xl)
                .padding(horizontal = 28.dp, vertical = 24.dp),
        ) {
            Text("修改登录密码", fontSize = 22.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
            Spacer(Modifier.height(6.dp))
            Text(
                "修改后，这台设备保持登录，其他设备的登录会立即失效。",
                fontSize = 14.sp,
                lineHeight = 21.sp,
                color = FnColor.Fg2,
            )
            Spacer(Modifier.height(16.dp))
            HdPwField(
                value = old,
                onValueChange = { old = it; err = "" },
                placeholder = "当前密码",
                password = true,
                focusRequester = oldFocus,
            )
            Spacer(Modifier.height(12.dp))
            HdPwField(
                value = new,
                onValueChange = { if (it.length <= 80) { new = it; err = "" } },
                placeholder = "新密码（6–64 位）",
                password = !showNew,
                trailing = {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(FnShape.Full)
                            .clickable(interactionSource = null, indication = null) { showNew = !showNew },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (showNew) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (showNew) "隐藏密码" else "显示密码",
                            tint = FnColor.Fg3,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                },
            )
            Spacer(Modifier.height(10.dp))
            Text(
                hintText,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = if (hintBad) FnColor.Alarm else FnColor.Fg3,
            )
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FnChip(
                    "取消",
                    modifier = Modifier.weight(1f),
                    tone = ChipTone.White,
                    height = 46.dp,
                    fontSize = 15.sp,
                    onClick = { if (!busy) onDismiss() },
                )
                FnChip(
                    if (busy) "保存中…" else "保存新密码",
                    modifier = Modifier.weight(1f),
                    tone = if (canOk) ChipTone.Brand else ChipTone.Neutral,
                    height = 46.dp,
                    fontSize = 15.sp,
                    onClick = if (canOk) submit else null,
                )
            }
        }
    }
}

@Composable
private fun HdPwField(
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
            .height(54.dp)
            .clip(FnShape.Lg)
            .background(Glass.FillStrong)
            .background(Glass.TopSheen)
            .border(1.dp, Glass.StrokePill, FnShape.Lg)
            .padding(start = 18.dp, end = if (trailing != null) 8.dp else 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(placeholder, fontSize = 16.sp, color = FnColor.Fg3, maxLines = 1)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(color = FnColor.Fg, fontSize = 16.sp, fontWeight = FontWeight.W500),
                cursorBrush = SolidColor(FnColor.Brand),
                visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                modifier = if (focusRequester != null) Modifier.fillMaxWidth().focusRequester(focusRequester) else Modifier.fillMaxWidth(),
            )
        }
        trailing?.invoke()
    }
}
