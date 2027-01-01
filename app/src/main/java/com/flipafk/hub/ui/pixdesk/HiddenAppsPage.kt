package com.flipafk.hub.ui.pixdesk

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.model.AppItem

/** Tích nhiều ứng dụng rồi bấm Lưu một lần. Chỉ ẩn trong các danh sách của Pixdesk, ứng dụng vẫn chạy bình thường. */
@Composable
fun PixdeskHiddenAppsDialog(allApps: List<AppItem>, hiddenPackages: Set<String>, onSave: (Set<String>) -> Unit, onDismiss: () -> Unit) {
    PixPageDialog("Ẩn ứng dụng", onDismiss) { palette ->
        HiddenAppsPicker(allApps, hiddenPackages, palette) {
            onSave(it)
            onDismiss()
        }
    }
}

@Composable
fun ColumnScope.HiddenAppsPicker(
    allApps: List<AppItem>, hiddenPackages: Set<String>, palette: AppllamaPalette, onSave: (Set<String>) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf(hiddenPackages) }
    // Ứng dụng đang ẩn đứng đầu, giữ nguyên thứ tự trong lúc chọn để danh sách không nhảy.
    val ordered = remember(allApps) { allApps.distinctBy { it.packageName }.sortedByDescending { it.packageName in hiddenPackages } }
    val shown = remember(ordered, query) {
        val q = query.trim()
        if (q.isEmpty()) ordered else ordered.filter { it.label.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true) }
    }
    val shownNames = remember(shown) { shown.map { it.packageName }.toSet() }
    val allShownChosen = shownNames.isNotEmpty() && chosen.containsAll(shownNames)

    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        placeholder = { Text("Tìm ứng dụng") },
        leadingIcon = { Icon(Icons.Outlined.Search, null, Modifier.size(20.dp)) },
        trailingIcon = if (query.isEmpty()) null else ({ IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, "Xoá") } }),
        singleLine = true,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    )
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Tích ứng dụng muốn ẩn khỏi Pixdesk", Modifier.weight(1f).padding(start = 6.dp), fontSize = 13.sp, color = palette.labelSecondary)
        TextButton(onClick = { chosen = if (allShownChosen) chosen - shownNames else chosen + shownNames }, enabled = shownNames.isNotEmpty()) {
            Text(if (allShownChosen) "Bỏ chọn hết" else "Chọn hết")
        }
    }
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 8.dp)) {
        if (shown.isEmpty()) item {
            Text("Không tìm thấy ứng dụng nào.", Modifier.padding(16.dp), fontSize = 14.sp, color = palette.labelSecondary)
        }
        items(shown, key = { it.packageName }) { app ->
            val hide = app.packageName in chosen
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .clickable(role = Role.Checkbox) { chosen = if (hide) chosen - app.packageName else chosen + app.packageName }
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                (app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap())?.let {
                    Image(it, null, Modifier.size(36.dp), alpha = if (hide) 0.45f else 1f)
                }
                Text(
                    app.label, Modifier.weight(1f), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (hide) palette.labelTertiary else palette.labelPrimary
                )
                Checkbox(checked = hide, onCheckedChange = { chosen = if (hide) chosen - app.packageName else chosen + app.packageName })
            }
        }
    }
    Button(
        onClick = { onSave(chosen) },
        enabled = chosen != hiddenPackages,
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).heightIn(min = 48.dp)
    ) { Text(if (chosen.isEmpty()) "Lưu, hiện tất cả" else "Lưu, ẩn ${chosen.size} ứng dụng") }
}
