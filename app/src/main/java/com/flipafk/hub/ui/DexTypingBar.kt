package com.flipafk.hub.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.KeyEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.automirrored.outlined.KeyboardReturn
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.flipafk.hub.dexb.DexbRemote

/** Gõ trên điện thoại bằng bàn phím quen dùng (kể cả tiếng Việt) rồi gửi vào ô đang chọn trên desktop. */
@Composable
fun DexTypingBar(onClose: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    var text by remember { mutableStateOf("") }
    val submit = {
        if (text.isNotEmpty()) {
            sendToDesktop(context, text)
            text = ""
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text("Gõ rồi gửi sang màn rời") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }),
                modifier = Modifier.weight(1f).focusRequester(focus)
            )
            IconButton(onClick = { submit() }) { Icon(Icons.AutoMirrored.Outlined.Send, "Gửi") }
            IconButton(onClick = { DexbRemote.key(KeyEvent.KEYCODE_DEL) }) {
                Icon(Icons.AutoMirrored.Outlined.Backspace, "Xóa một ký tự trên màn rời")
            }
            IconButton(onClick = { DexbRemote.key(KeyEvent.KEYCODE_ENTER) }) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardReturn, "Enter trên màn rời")
            }
            IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Đóng bàn phím") }
        }
    }
}

/** Bàn phím ảo của Android chỉ bơm được ký tự ASCII, nên chữ có dấu đi qua bộ nhớ tạm rồi dán. */
private fun sendToDesktop(context: Context, text: String) {
    if (text.all { it.code in 32..126 }) {
        DexbRemote.text(text)
        return
    }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("DeX", text))
    DexbRemote.key(KeyEvent.KEYCODE_PASTE)
}
