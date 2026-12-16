package com.flipafk.hub.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.flipafk.hub.model.AppItem

@Composable
fun AppPickerDialog(
    apps: List<AppItem>,
    onDismiss: () -> Unit,
    onLaunch: (AppItem) -> Unit,
    onTogglePin: (String) -> Unit,
    onToggleAfk: (String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var filterMode by remember { mutableIntStateOf(0) }

    val filteredApps = remember(apps, query, filterMode) {
        apps.filter { app ->
            val matchQuery = query.isBlank() || app.label.contains(query, ignoreCase = true)
            val matchTab = when (filterMode) {
                1 -> app.isPinned
                2 -> app.isAfkTagged
                else -> true
            }
            matchQuery && matchTab
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(0.95f),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("Tìm ứng dụng...", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f).height(48.dp)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, "Đóng")
                    }
                }

                Spacer(Modifier.height(6.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Tất cả", "Đã ghim", "App AFK").forEachIndexed { idx, title ->
                        FilterChip(
                            selected = filterMode == idx,
                            onClick = { filterMode = idx },
                            label = { Text(title, fontSize = 11.sp) }
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(filteredApps, key = { it.packageName }) { app ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onLaunch(app) }
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            app.iconBitmap?.let {
                                Image(
                                    bitmap = it.asImageBitmap(),
                                    contentDescription = null,
                                    modifier = Modifier.size(30.dp).clip(CircleShape)
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(app.label, fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(1f))

                            IconButton(onClick = { onToggleAfk(app.packageName) }, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    Icons.Default.Star,
                                    contentDescription = "Gắn thẻ AFK",
                                    tint = if (app.isAfkTagged) Color(0xFFFACC15) else Color.DarkGray,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(onClick = { onTogglePin(app.packageName) }, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    Icons.Default.PushPin,
                                    contentDescription = "Ghim",
                                    tint = if (app.isPinned) MaterialTheme.colorScheme.primary else Color.DarkGray,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
