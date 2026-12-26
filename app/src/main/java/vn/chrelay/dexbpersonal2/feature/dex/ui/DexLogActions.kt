package vn.chrelay.dexbpersonal2.feature.dex.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import vn.chrelay.dexbpersonal2.Dexb2Container

/** Hai nút lấy nhật ký mở DeX để gửi khi báo lỗi. */
@Composable
fun DexLogActions(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun withLog(action: (String) -> Unit) {
        scope.launch { action(Dexb2Container.get(context).dexControllerRepository.sessionLog()) }
    }
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { withLog { copyLog(context, it) } },
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 10.dp),
            shape = RoundedCornerShape(14.dp)
        ) {
            Icon(Icons.Outlined.ContentCopy, null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Chép nhật ký", maxLines = 1)
        }
        OutlinedButton(
            onClick = { withLog { shareLog(context, it) } },
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 10.dp),
            shape = RoundedCornerShape(14.dp)
        ) {
            Icon(Icons.Outlined.Share, null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Chia sẻ", maxLines = 1)
        }
    }
}

private fun copyLog(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Nhật ký DeX", text))
    Toast.makeText(context, "Đã chép nhật ký DeX", Toast.LENGTH_SHORT).show()
}

private fun shareLog(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, "Nhật ký DeX Pixdesk")
        .putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, "Chia sẻ nhật ký DeX").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
