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
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.data.BankingAppCompat
import com.flipafk.hub.model.AppFolder
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.PixdeskSettings

/**
 * Ngăn kéo ứng dụng / App Drawer Pixdesk v21:
 * - Icon ứng dụng TRONG SUỐT hoàn toàn (bỏ nền trắng/khung thẻ, chỉ hiện icon app sắc nét!)
 * - Tùy chỉnh tăng/giảm kích thước icon trực tiếp (50%–160%) ngay thanh công cụ trên cùng
 * - Đã bỏ chế độ Lối tắt và chế độ AFK gọn gàng, sạch sẽ!
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PixdeskAppDrawerScreen(
    allApps: List<AppItem>,
    settings: PixdeskSettings,
    widthDp: Int,
    onLaunchApp: (AppItem) -> Unit,
    onTogglePin: (String) -> Unit,
    onHideApp: (String) -> Unit,
    onToggleHiddenApp: (String) -> Unit = onHideApp,
    onUnhideAllApps: () -> Unit = {},
    onChangeIconScale: (Int) -> Unit,
    onOpenFolder: (AppFolder) -> Unit,
    onCreateFolderClick: () -> Unit
) {
    val isDark = settings.wallpaperPreset.isDark
    val cardBg = PixdeskColors.cardSurface(isDark)
    val btnBg = PixdeskColors.softButtonSurface(isDark)
    val textMain = PixdeskColors.primaryText(isDark)
    val textSub = PixdeskColors.secondaryText(isDark)
    val labelShadow = if (isDark) Shadow(Color(0xD8000000), Offset(0f, 1.5f), 4f) else Shadow(Color(0x99FFFFFF), Offset(0f, 1f), 3f)

    val plainLabelColor = if (settings.customWallpaperUri == null) textMain else null

    var selectedCategory by remember { mutableStateOf("ALL") }
    var isGridView by remember { mutableStateOf(true) }
    var isManageHiddenMode by remember { mutableStateOf(false) }
    var manageFilter by remember { mutableStateOf("ALL") }
    var manageQuery by remember { mutableStateOf("") }

    val hiddenCount = remember(allApps, settings.hiddenPackages) {
        allApps.count { it.packageName in settings.hiddenPackages }
    }
    val managedApps = remember(allApps, settings.hiddenPackages, manageFilter, manageQuery) {
        val q = manageQuery.trim().lowercase()
        allApps.filter { app ->
            val matchFilter = when (manageFilter) {
                "VISIBLE" -> app.packageName !in settings.hiddenPackages
                "HIDDEN" -> app.packageName in settings.hiddenPackages
                else -> true
            }
            val matchQuery = q.isEmpty() || app.label.lowercase().contains(q) || app.packageName.lowercase().contains(q)
            matchFilter && matchQuery
        }
    }

    val baseVisible = remember(allApps, settings.hiddenPackages) {
        allApps.filter { it.packageName !in settings.hiddenPackages }
    }
    val pinnedCount = remember(baseVisible) { baseVisible.count { it.isPinned } }
    val bankingCount = remember(baseVisible) { baseVisible.count { BankingAppCompat.isBankingOrSensitiveApp(it.packageName) } }
    val coverCount = remember(baseVisible, settings.coverAllowedPackages) {
        if (settings.coverAllowedPackages.isEmpty()) baseVisible.size
        else baseVisible.count { it.packageName in settings.coverAllowedPackages }
    }

    val visibleApps = remember(baseVisible, selectedCategory, settings.coverAllowedPackages) {
        baseVisible.filter { app ->
            when (selectedCategory) {
                "PINNED" -> app.isPinned
                "BANKING" -> BankingAppCompat.isBankingOrSensitiveApp(app.packageName)
                "COVER" -> settings.coverAllowedPackages.isEmpty() || app.packageName in settings.coverAllowedPackages
                else -> true
            }
        }
    }

    val iconDp = (48f * (settings.iconScalePercent / 100f)).coerceIn(24f, 88f).dp
    val labelSp = (9.5f + (settings.iconScalePercent - 50) * 0.036f).coerceIn(9.5f, 13.5f).sp

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val availWidthDp = maxWidth.value.coerceAtLeast(widthDp.toFloat())
        val cellMinDp = iconDp.value + 20f
        val columns = ((availWidthDp - 20f) / cellMinDp).toInt().coerceIn(2, 7)
        val chunkedGridRows = remember(visibleApps, columns) { visibleApps.chunked(columns) }

    if (settings.uiStyle.isAppllama) {
        val palette = AppllamaTheme.paletteFor(settings)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp)
        ) {
            Spacer(Modifier.height(6.dp))

            // 1. Hàng Chip danh mục (đã bỏ thanh tìm kiếm để hiển thị chi tiết tối đa ứng dụng!)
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
                if (bankingCount > 0) {
                    item(key = "cat_bank") {
                        AppllamaCategoryChip("Ngân hàng", bankingCount, selectedCategory == "BANKING", palette) { selectedCategory = "BANKING" }
                    }
                }
                item(key = "cat_cov") {
                    AppllamaCategoryChip("Màn ngoài", coverCount, selectedCategory == "COVER", palette) { selectedCategory = "COVER" }
                }
                items(settings.folders, key = { "al_dfld_${it.id}" }) { folder ->
                    AppllamaCategoryChip(folder.name, folder.packageNames.size, false, palette) { onOpenFolder(folder) }
                }
            }

            Spacer(Modifier.height(10.dp))

            // 2. Khi đang ẩn / hiện app: nút Xong và Hiện tất cả
            if (isManageHiddenMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(palette.accent)
                            .border(
                                1.dp,
                                palette.accent,
                                RoundedCornerShape(18.dp)
                            )
                            .clickable {
                                isManageHiddenMode = false
                                manageQuery = ""
                            }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = palette.accentInk
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Xong",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.accentInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (hiddenCount > 0) {
                        Box(
                            modifier = Modifier
                                .height(36.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(palette.field)
                                .border(1.dp, palette.hairlineStrong, RoundedCornerShape(18.dp))
                                .clickable(onClick = onUnhideAllApps)
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Hiện tất cả", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = palette.accent, maxLines = 1)
                        }
                    }
                }
            }

            // 3. Thanh công cụ cỡ icon + tạo thư mục + Row/Grid (chỉ hiện khi đang xem lưới/danh sách app)
            if (!isManageHiddenMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${visibleApps.size} ứng dụng",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.labelTertiary,
                        maxLines = 1
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(palette.field)
                                .border(1.dp, palette.hairlineStrong, CircleShape)
                                .clickable { isManageHiddenMode = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Outlined.VisibilityOff, "Ẩn hoặc hiện ứng dụng", Modifier.size(16.dp), tint = palette.labelPrimary)
                        }
                        // Tăng/giảm kích thước icon trực tiếp (50%–160%)
                        Row(
                            modifier = Modifier
                                .height(32.dp)
                                .clip(CircleShape)
                                .background(palette.field)
                                .border(1.dp, palette.hairlineStrong, CircleShape)
                                .padding(horizontal = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(palette.surfaceRaised)
                                    .clickable { onChangeIconScale((settings.iconScalePercent - 10).coerceIn(50, 160)) },
                                contentAlignment = Alignment.Center
                            ) { Text("−", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = palette.labelPrimary) }
                            Text("${settings.iconScalePercent}%", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = palette.labelPrimary, maxLines = 1)
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(palette.surfaceRaised)
                                    .clickable { onChangeIconScale((settings.iconScalePercent + 10).coerceIn(50, 160)) },
                                contentAlignment = Alignment.Center
                            ) { Text("+", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = palette.labelPrimary) }
                        }

                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(palette.field)
                                .border(1.dp, palette.hairlineStrong, CircleShape)
                                .clickable(onClick = onCreateFolderClick),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Outlined.Add, "Tạo thư mục", Modifier.size(16.dp), tint = palette.labelPrimary)
                        }
                        AppllamaSegmentedViewToggle(
                            isGridView = isGridView,
                            palette = palette,
                            onSelectGrid = { isGridView = it }
                        )
                    }
                }
            }

            Spacer(Modifier.height(9.dp))

            if (isManageHiddenMode) {
                ManageHiddenAppsPanel(
                    managedApps = managedApps,
                    hiddenPackages = settings.hiddenPackages,
                    totalCount = allApps.size,
                    visibleCount = baseVisible.size,
                    hiddenCount = hiddenCount,
                    manageFilter = manageFilter,
                    searchQuery = manageQuery,
                    onSearchQueryChange = { manageQuery = it },
                    onSelectFilter = { manageFilter = it },
                    onToggleHiddenApp = onToggleHiddenApp,
                    cardBg = palette.lensCard,
                    chipBg = palette.field,
                    borderCol = palette.hairlineStrong,
                    accentCol = palette.accent,
                    accentInk = palette.accentInk,
                    textMain = palette.labelPrimary,
                    textSub = palette.labelTertiary,
                    modifier = Modifier.weight(1f)
                )
            } else {
            // 4. Danh sách ứng dụng — chế độ ICON TRONG SUỐT (bỏ nền trắng/khung!)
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
                                val cachedImg = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                                if (cachedImg != null) {
                                    Image(
                                        bitmap = cachedImg,
                                        contentDescription = app.label,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.size(iconDp.coerceIn(26.dp, 74.dp))
                                    )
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
                                DropdownMenuItem(text = { Text("Ẩn khỏi ngăn kéo") }, onClick = { menuExpanded = false; onHideApp(app.packageName) })
                            }
                        }
                    }
                } else {
                    items(chunkedGridRows.size, key = { idx -> "al_grow_${columns}_$idx" }) { rowIndex ->
                        val rowApps = chunkedGridRows[rowIndex]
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
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(Color.Transparent)
                                            .combinedClickable(
                                                onClick = { onLaunchApp(app) },
                                                onLongClick = { menuExpanded = true }
                                            )
                                            .padding(vertical = 6.dp, horizontal = 2.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        cachedImg?.let {
                                            Image(
                                                bitmap = it,
                                                contentDescription = app.label,
                                                contentScale = ContentScale.Fit,
                                                modifier = Modifier.size(iconDp)
                                            )
                                        }
                                        Spacer(Modifier.height(5.dp))
                                        HighContrastIconLabel(text = app.label, fontSize = labelSp, plainColor = plainLabelColor)
                                    }
                                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                                        DropdownMenuItem(text = { Text("Mở ứng dụng") }, onClick = { menuExpanded = false; onLaunchApp(app) })
                                        DropdownMenuItem(text = { Text(if (app.isPinned) "Bỏ ghim Dock" else "Ghim lên Dock & DeX") }, onClick = { menuExpanded = false; onTogglePin(app.packageName) })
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
        }
        return@BoxWithConstraints
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp)
    ) {
        // 1. Nút Bật / Tắt Ẩn Ứng Dụng nổi bật cho giao diện Pastel Classic (V1.3.1)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(if (isManageHiddenMode) Color(0xFF2563EB) else cardBg)
                    .clickable {
                        isManageHiddenMode = !isManageHiddenMode
                        if (!isManageHiddenMode) manageQuery = ""
                    }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = if (isManageHiddenMode) Icons.Outlined.Check else Icons.Outlined.VisibilityOff,
                    contentDescription = "Bật / Tắt ẩn ứng dụng",
                    modifier = Modifier.size(16.dp),
                    tint = if (isManageHiddenMode) Color.White else Color(0xFF2563EB)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = when {
                        isManageHiddenMode -> "Xong · Quay lại danh sách app"
                        hiddenCount > 0 -> "Tắt / Mở ẩn ứng dụng (Đã ẩn $hiddenCount)"
                        else -> "Tắt / Mở ẩn ứng dụng"
                    },
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isManageHiddenMode) Color.White else textMain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (isManageHiddenMode && hiddenCount > 0) {
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(cardBg)
                        .clickable(onClick = onUnhideAllApps)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Hiện tất cả", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF2563EB))
                }
            }
        }

        if (!isManageHiddenMode) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Tất cả ứng dụng (${visibleApps.size})",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = textSub,
                    maxLines = 1
                )
                Row(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(cardBg)
                        .padding(horizontal = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(btnBg)
                            .clickable { onChangeIconScale((settings.iconScalePercent - 10).coerceIn(50, 160)) },
                        contentAlignment = Alignment.Center
                    ) { Text("−", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = textMain) }
                    Text("${settings.iconScalePercent}%", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = textMain)
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(btnBg)
                            .clickable { onChangeIconScale((settings.iconScalePercent + 10).coerceIn(50, 160)) },
                        contentAlignment = Alignment.Center
                    ) { Text("+", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = textMain) }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        if (isManageHiddenMode) {
            ManageHiddenAppsPanel(
                managedApps = managedApps,
                hiddenPackages = settings.hiddenPackages,
                totalCount = allApps.size,
                visibleCount = baseVisible.size,
                hiddenCount = hiddenCount,
                manageFilter = manageFilter,
                searchQuery = manageQuery,
                onSearchQueryChange = { manageQuery = it },
                onSelectFilter = { manageFilter = it },
                onToggleHiddenApp = onToggleHiddenApp,
                cardBg = cardBg,
                chipBg = btnBg,
                borderCol = if (isDark) Color(0x3893C5FD) else Color(0x281D4ED8),
                accentCol = Color(0xFF2563EB),
                accentInk = Color.White,
                textMain = textMain,
                textSub = textSub,
                modifier = Modifier.weight(1f)
            )
        } else {
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            if (settings.folders.isNotEmpty()) {
                item(key = "folders_row") {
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
                    }
                }
            }

            // Lưới biểu tượng trong suốt (KHÔNG nền trắng!) — tự điều chỉnh cột theo cỡ icon
            items(chunkedGridRows.size, key = { idx -> "row_${columns}_$idx" }) { rowIndex ->
                val rowApps = chunkedGridRows[rowIndex]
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
                                    .background(Color.Transparent)
                                    .combinedClickable(
                                        onClick = { onLaunchApp(app) },
                                        onLongClick = { menuExpanded = true }
                                    )
                                    .padding(vertical = 6.dp, horizontal = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                if (cachedImg != null) {
                                    Image(
                                        bitmap = cachedImg,
                                        contentDescription = app.label,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.size(iconDp)
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                HighContrastIconLabel(text = app.label, fontSize = labelSp, plainColor = plainLabelColor)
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
    }
}

/**
 * Bảng công tắc Bật/Tắt Ẩn-Hiện từng ứng dụng trực tiếp trên màn hình Ứng dụng (V1.3.0):
 * - Bật công tắc = Hiển thị trên giao diện điện thoại & màn hình ngoài; Tắt công tắc = Ẩn gọn khỏi danh sách.
 * - Lọc nhanh: Tất cả / Đang hiện / Đang ẩn, kèm nút Hiện tất cả 1 chạm.
 */
@Composable
private fun ManageHiddenAppsPanel(
    managedApps: List<AppItem>,
    hiddenPackages: Set<String>,
    totalCount: Int,
    visibleCount: Int,
    hiddenCount: Int,
    manageFilter: String,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onSelectFilter: (String) -> Unit,
    onToggleHiddenApp: (String) -> Unit,
    cardBg: Color,
    chipBg: Color,
    borderCol: Color,
    accentCol: Color,
    accentInk: Color,
    textMain: Color,
    textSub: Color,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        // Ô tìm kiếm nhanh để lọc & tắt/mở ẩn trong hàng trăm ứng dụng chỉ trong 1 giây
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(cardBg)
                .border(1.dp, borderCol, RoundedCornerShape(16.dp))
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Outlined.Search, null, Modifier.size(16.dp), tint = textSub)
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (searchQuery.isEmpty()) {
                    Text(
                        text = "Tìm tên ứng dụng để tắt / mở ẩn...",
                        fontSize = 12.sp,
                        color = textSub,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(color = textMain, fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                    cursorBrush = SolidColor(accentCol),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (searchQuery.isNotEmpty()) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Xoá tìm kiếm",
                    modifier = Modifier.size(16.dp).clickable { onSearchQueryChange("") },
                    tint = textSub
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf(
                Triple("ALL", "Tất cả", totalCount),
                Triple("VISIBLE", "Đang hiện", visibleCount),
                Triple("HIDDEN", "Đã ẩn", hiddenCount)
            ).forEach { (id, title, cnt) ->
                val selected = manageFilter == id
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (selected) accentCol else chipBg)
                        .border(1.dp, if (selected) accentCol else borderCol, CircleShape)
                        .clickable { onSelectFilter(id) }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "$title ($cnt)",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (selected) accentInk else textMain,
                        maxLines = 1
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        Text(
            text = "Gạt tắt để ẩn ứng dụng khỏi giao diện, gạt bật để hiện lại ngay:",
            fontSize = 11.sp,
            color = textSub
        )

        Spacer(Modifier.height(8.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 18.dp)
        ) {
            if (managedApps.isEmpty()) {
                item(key = "manage_empty") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(cardBg)
                            .border(1.dp, borderCol, RoundedCornerShape(18.dp))
                            .padding(vertical = 22.dp, horizontal = 14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (manageFilter == "HIDDEN") "Chưa có ứng dụng nào đang bị ẩn." else "Không có ứng dụng trong mục này.",
                            fontSize = 12.5.sp,
                            color = textSub,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                items(managedApps, key = { "hide_row_${it.packageName}" }) { app ->
                    val isVisible = app.packageName !in hiddenPackages
                    val cachedImg = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (isVisible) cardBg else cardBg.copy(alpha = 0.58f))
                            .border(1.dp, borderCol, RoundedCornerShape(18.dp))
                            .clickable { onToggleHiddenApp(app.packageName) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (cachedImg != null) {
                            Image(
                                bitmap = cachedImg,
                                contentDescription = app.label,
                                contentScale = ContentScale.Fit,
                                alpha = if (isVisible) 1f else 0.45f,
                                modifier = Modifier.size(38.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = app.label,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isVisible) textMain else textSub,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = if (isVisible) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                                    contentDescription = null,
                                    modifier = Modifier.size(12.dp),
                                    tint = if (isVisible) accentCol else textSub
                                )
                                Text(
                                    text = if (isVisible) "Đang hiển thị trên giao diện" else "Đã ẩn khỏi giao diện",
                                    fontSize = 10.5.sp,
                                    color = if (isVisible) accentCol else textSub,
                                    maxLines = 1
                                )
                            }
                        }
                        Switch(
                            checked = isVisible,
                            onCheckedChange = { onToggleHiddenApp(app.packageName) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = accentInk,
                                checkedTrackColor = accentCol
                            )
                        )
                    }
                }
            }
        }
    }
}

/**
 * Nhãn tên ứng dụng tương phản cực cao (>12:1 trên mọi hình nền sáng/tối/ảnh chụp):
 * Chữ trắng đậm sắc nét có bóng đổ trên viên nền kính tối mờ siêu gọn — giữ biểu tượng phía trên trong suốt 100%!
 */
@Composable
fun HighContrastIconLabel(
    text: String,
    fontSize: TextUnit = 10.5.sp,
    modifier: Modifier = Modifier,
    plainColor: Color? = null
) {
    if (plainColor != null) {
        // Nền gradient có sẵn đủ tương phản nên không cần viên nền tối
        Text(
            text = text,
            fontSize = fontSize * 1.08f,
            fontWeight = FontWeight.Medium,
            color = plainColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = modifier
        )
        return
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xBD090E1A))
            .border(0.5.dp, Color(0x33FFFFFF), RoundedCornerShape(8.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = fontSize,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            style = TextStyle(
                shadow = Shadow(
                    color = Color(0xFF000000),
                    offset = Offset(0f, 1.5f),
                    blurRadius = 4f
                )
            )
        )
    }
}
