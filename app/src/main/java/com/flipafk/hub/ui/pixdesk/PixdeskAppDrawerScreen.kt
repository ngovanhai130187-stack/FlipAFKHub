package com.flipafk.hub.ui.pixdesk

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.model.AppFolder
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.PixdeskSettings

/**
 * Ngăn kéo ứng dụng / App Drawer (khớp Ảnh 5):
 * - Ô tìm kiếm viên thuốc "Tìm app" ở trên cùng
 * - Hàng gợi ý / thư mục ngang ngay dưới thanh tìm kiếm
 * - Mục "Khác" với lưới icon ứng dụng (tự điều chỉnh theo "Cỡ biểu tượng" 70%-130%)
 * - Nhấn giữ icon mở menu nhanh: Ghim Dock / Ẩn app / Gắn thẻ AFK
 * - Nút viên thuốc "+ Thư mục" ở giữa phía dưới
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PixdeskAppDrawerScreen(
    allApps: List<AppItem>,
    settings: PixdeskSettings,
    widthDp: Int,
    onLaunchApp: (AppItem) -> Unit,
    onTogglePin: (String) -> Unit,
    onToggleAfk: (String) -> Unit,
    onHideApp: (String) -> Unit,
    onOpenFolder: (AppFolder) -> Unit,
    onCreateFolderClick: () -> Unit
) {
    val isDark = settings.wallpaperPreset.isDark
    val cardBg = PixdeskColors.cardSurface(isDark)
    val textMain = PixdeskColors.primaryText(isDark)
    val textSub = PixdeskColors.secondaryText(isDark)

    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("ALL") }
    var isGridView by remember { mutableStateOf(true) }

    val baseVisible = remember(allApps, settings.hiddenPackages) {
        allApps.filter { it.packageName !in settings.hiddenPackages }
    }
    val pinnedCount = remember(baseVisible) { baseVisible.count { it.isPinned } }
    val afkCount = remember(baseVisible) { baseVisible.count { it.isAfkTagged } }
    val coverCount = remember(baseVisible, settings.coverAllowedPackages) {
        if (settings.coverAllowedPackages.isEmpty()) baseVisible.size
        else baseVisible.count { it.packageName in settings.coverAllowedPackages }
    }

    val visibleApps = remember(baseVisible, selectedCategory, settings.coverAllowedPackages, query) {
        baseVisible.filter { app ->
            val catOk = when (selectedCategory) {
                "PINNED" -> app.isPinned
                "COVER" -> settings.coverAllowedPackages.isEmpty() || app.packageName in settings.coverAllowedPackages
                "AFK" -> app.isAfkTagged
                else -> true
            }
            catOk && (query.isBlank() || app.label.contains(query, ignoreCase = true))
        }
    }

    val iconDp = (46f * (settings.iconScalePercent / 100f)).dp
    val columns = when {
        widthDp >= 640 -> 8
        widthDp >= 480 -> 6
        widthDp >= 350 -> 5
        else -> 4
    }

    if (settings.uiStyle.isAppllama) {
        val palette = AppllamaTheme.paletteFor(settings)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp)
        ) {
            Spacer(Modifier.height(8.dp))

            // 1. Thanh tìm kiếm viên thuốc chuẩn mobile appllama.io (#212020 + viền hairline)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(palette.field)
                    .border(1.dp, palette.hairlineStrong, CircleShape)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.Search, null, Modifier.size(18.dp), tint = palette.labelTertiary)
                Spacer(Modifier.width(10.dp))
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text("Thử tìm “Zalo”, “YouTube”...", fontSize = 13.sp, color = palette.labelTertiary)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = palette.labelPrimary, fontSize = 13.sp),
                        cursorBrush = SolidColor(palette.brandChampagne),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }, modifier = Modifier.size(26.dp)) {
                        Icon(Icons.Outlined.Close, "Xoá", Modifier.size(15.dp), tint = palette.labelSecondary)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // 2. Hàng Chip danh mục chuẩn appllama.io ("Tất cả 128" trắng đặc + các chip phụ & thư mục)
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                item(key = "cat_all") {
                    AppllamaCategoryChip("Tất cả", baseVisible.size, selectedCategory == "ALL", palette) { selectedCategory = "ALL" }
                }
                item(key = "cat_pin") {
                    AppllamaCategoryChip("Đã ghim", pinnedCount, selectedCategory == "PINNED", palette) { selectedCategory = "PINNED" }
                }
                item(key = "cat_cov") {
                    AppllamaCategoryChip("Màn ngoài", coverCount, selectedCategory == "COVER", palette) { selectedCategory = "COVER" }
                }
                item(key = "cat_afk") {
                    AppllamaCategoryChip("AFK", afkCount, selectedCategory == "AFK", palette) { selectedCategory = "AFK" }
                }
                items(settings.folders, key = { "al_dfld_${it.id}" }) { folder ->
                    AppllamaCategoryChip(folder.name, folder.packageNames.size, false, palette) { onOpenFolder(folder) }
                }
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = palette.hairline, thickness = 1.dp)
            Spacer(Modifier.height(8.dp))

            // 3. Thanh công cụ số lượng + nút tạo thư mục tròn + bộ chuyển Row/Grid viền Champagne chuẩn appllama.io!
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${visibleApps.size} ứng dụng",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.labelTertiary
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(palette.field)
                            .border(1.dp, palette.hairlineStrong, CircleShape)
                            .clickable(onClick = onCreateFolderClick),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Outlined.Add, "Tạo thư mục", Modifier.size(18.dp), tint = palette.labelPrimary)
                    }
                    AppllamaSegmentedViewToggle(
                        isGridView = isGridView,
                        palette = palette,
                        onSelectGrid = { isGridView = it }
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // 4. Danh sách ứng dụng dạng Lưới (Grid) hoặc Thẻ ngang (.AppLens Row)
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 18.dp)
            ) {
                if (!isGridView) {
                    items(visibleApps, key = { "al_row_${it.packageName}" }) { app ->
                        var menuExpanded by remember { mutableStateOf(false) }
                        Box {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(palette.lensCard)
                                    .border(1.dp, palette.hairline, RoundedCornerShape(22.dp))
                                    .combinedClickable(
                                        onClick = { onLaunchApp(app) },
                                        onLongClick = { menuExpanded = true }
                                    )
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(46.dp)
                                        .clip(RoundedCornerShape(percent = 24))
                                        .background(palette.surfaceRaised)
                                        .border(1.dp, palette.hairlineStrong, RoundedCornerShape(percent = 24))
                                        .padding(2.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    val cachedImg = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                                    cachedImg?.let {
                                        Image(
                                            bitmap = it,
                                            contentDescription = app.label,
                                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(percent = 22))
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = app.label,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.labelPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = buildString {
                                            if (app.isPinned) append("Đã ghim · ")
                                            if (app.isAfkTagged) append("AFK · ")
                                            append(app.packageName.substringAfterLast('.'))
                                        },
                                        fontSize = 11.sp,
                                        color = palette.labelTertiary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = { onTogglePin(app.packageName) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = if (app.isPinned) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                                        contentDescription = "Ghim",
                                        modifier = Modifier.size(18.dp),
                                        tint = if (app.isPinned) palette.brandChampagne else palette.labelTertiary
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(palette.accent)
                                        .clickable { onLaunchApp(app) }
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text("Mở", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = palette.accentInk)
                                }
                            }
                            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                                DropdownMenuItem(text = { Text("Mở ứng dụng") }, onClick = { menuExpanded = false; onLaunchApp(app) })
                                DropdownMenuItem(text = { Text(if (app.isPinned) "Bỏ ghim Dock" else "Ghim lên Dock & DeX") }, onClick = { menuExpanded = false; onTogglePin(app.packageName) })
                                DropdownMenuItem(text = { Text(if (app.isAfkTagged) "Bỏ thẻ AFK" else "Thêm vào App AFK") }, onClick = { menuExpanded = false; onToggleAfk(app.packageName) })
                                DropdownMenuItem(text = { Text("Ẩn khỏi ngăn kéo") }, onClick = { menuExpanded = false; onHideApp(app.packageName) })
                            }
                        }
                    }
                } else {
                    val rows = remember(visibleApps, columns) { visibleApps.chunked(columns) }
                    items(rows.size, key = { idx -> "al_grow_$idx" }) { rowIndex ->
                        val rowApps = rows[rowIndex]
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rowApps.forEach { app ->
                                var menuExpanded by remember { mutableStateOf(false) }
                                val cachedImg = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(18.dp))
                                            .background(palette.lensCard)
                                            .border(1.dp, palette.hairline, RoundedCornerShape(18.dp))
                                            .combinedClickable(
                                                onClick = { onLaunchApp(app) },
                                                onLongClick = { menuExpanded = true }
                                            )
                                            .padding(vertical = 8.dp, horizontal = 4.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        cachedImg?.let {
                                            Image(
                                                bitmap = it,
                                                contentDescription = app.label,
                                                modifier = Modifier
                                                    .size(iconDp)
                                                    .clip(RoundedCornerShape(percent = 24))
                                                    .border(1.dp, palette.hairlineStrong, RoundedCornerShape(percent = 24))
                                            )
                                        }
                                        Spacer(Modifier.height(5.dp))
                                        Text(
                                            text = app.label,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = palette.labelPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                                        DropdownMenuItem(text = { Text("Mở ứng dụng") }, onClick = { menuExpanded = false; onLaunchApp(app) })
                                        DropdownMenuItem(text = { Text(if (app.isPinned) "Bỏ ghim Dock" else "Ghim lên Dock & DeX") }, onClick = { menuExpanded = false; onTogglePin(app.packageName) })
                                        DropdownMenuItem(text = { Text(if (app.isAfkTagged) "Bỏ thẻ AFK" else "Thêm vào App AFK") }, onClick = { menuExpanded = false; onToggleAfk(app.packageName) })
                                        DropdownMenuItem(text = { Text("Ẩn khỏi ngăn kéo") }, onClick = { menuExpanded = false; onHideApp(app.packageName) })
                                    }
                                }
                            }
                            repeat(columns - rowApps.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp)
    ) {
        // 1. Thanh tìm kiếm "Tìm app" giống hệt Ảnh 5
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(cardBg)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp), tint = textSub)
            Spacer(Modifier.width(8.dp))
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text("Tìm app", fontSize = 14.sp, color = textSub)
                }
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(color = textMain, fontSize = 14.sp),
                    cursorBrush = SolidColor(textMain),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (query.isNotEmpty()) {
                IconButton(onClick = { query = "" }, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.Outlined.Close, "Xoá tìm kiếm", Modifier.size(15.dp), tint = textSub)
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            // 2. Thanh gợi ý nhanh & Thư mục người dùng đã tạo (hàng ngang)
            if (query.isBlank()) {
                item(key = "quick_shortcuts_row") {
                    val quickItems = remember(visibleApps) { visibleApps.take(8) }
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(horizontal = 2.dp)
                    ) {
                        items(settings.folders, key = { "fld_${it.id}" }) { folder ->
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(cardBg)
                                    .clickable { onOpenFolder(folder) }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Outlined.Folder, null, Modifier.size(14.dp), tint = textMain)
                                Text(folder.name, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = textMain, maxLines = 1)
                            }
                        }

                        items(quickItems, key = { "short_${it.packageName}" }) { app ->
                            Text(
                                text = app.label,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = textMain,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .widthIn(max = 84.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(cardBg)
                                    .clickable { onLaunchApp(app) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            // 3. Tiêu đề "Khác"
            item(key = "section_other") {
                Text(
                    text = if (query.isBlank()) "Khác" else "Kết quả (${visibleApps.size})",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = textSub
                )
            }

            // 4. Lưới biểu tượng ứng dụng mượt mà (dùng remember chunked rows + ImageBitmap đệm để giữ 120fps!)
            val rows = remember(visibleApps, columns) { visibleApps.chunked(columns) }
            items(rows.size, key = { idx -> "row_$idx" }) { rowIndex ->
                val rowApps = rows[rowIndex]
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    rowApps.forEach { app ->
                        var menuExpanded by remember { mutableStateOf(false) }
                        val cachedImg = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()

                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(cardBg.copy(alpha = 0.72f))
                                    .combinedClickable(
                                        onClick = { onLaunchApp(app) },
                                        onLongClick = { menuExpanded = true }
                                    )
                                    .padding(vertical = 6.dp, horizontal = 3.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                if (cachedImg != null) {
                                    Image(
                                        bitmap = cachedImg,
                                        contentDescription = app.label,
                                        modifier = Modifier
                                            .size(iconDp)
                                            .clip(RoundedCornerShape(14.dp))
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = app.label,
                                    fontSize = 11.sp,
                                    color = textMain,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                            }

                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Mở ứng dụng") },
                                    onClick = { menuExpanded = false; onLaunchApp(app) }
                                )
                                DropdownMenuItem(
                                    text = { Text(if (app.isPinned) "Bỏ ghim Dock" else "Ghim lên Dock & DeX") },
                                    onClick = { menuExpanded = false; onTogglePin(app.packageName) }
                                )
                                DropdownMenuItem(
                                    text = { Text(if (app.isAfkTagged) "Bỏ thẻ AFK" else "Thêm vào App AFK") },
                                    onClick = { menuExpanded = false; onToggleAfk(app.packageName) }
                                )
                                DropdownMenuItem(
                                    text = { Text("Ẩn khỏi ngăn kéo") },
                                    onClick = { menuExpanded = false; onHideApp(app.packageName) }
                                )
                            }
                        }
                    }
                    repeat(columns - rowApps.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }

            // 5. Nút "+ Thư mục" ở giữa phía dưới giống Ảnh 5
            item(key = "add_folder_btn") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(24.dp))
                            .background(cardBg)
                            .clickable(onClick = onCreateFolderClick)
                            .padding(horizontal = 22.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = "+ Thư mục",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = textMain
                        )
                    }
                }
            }
        }
    }
}
