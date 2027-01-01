package com.flipafk.hub.dexb

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.openOnSameDisplay
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.ui.pixdesk.AppllamaTheme
import com.flipafk.hub.ui.pixdesk.DesktopSettingsSection
import com.flipafk.hub.ui.pixdesk.HiddenAppsPicker
import com.flipafk.hub.ui.pixdesk.PixdeskMaterialTheme
import com.flipafk.hub.ui.pixdesk.solid

/** Mọi cài đặt DeX của Pixdesk trong một cửa sổ riêng, mở được ngay trên desktop; cùng một phần với trang Cài đặt trên điện thoại. */
class DexSettingsActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repository = AppRepository(applicationContext)
        val dark = AppllamaTheme.paletteFor(repository.loadPixdeskSettings()).isDark
        val bars = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        setContent { DexSettingsScreen(repository, onClose = ::finish) }
    }

    companion object {
        fun open(context: Context) = context.openOnSameDisplay(DexSettingsActivity::class.java)
    }
}

@Composable
fun DexSettingsScreen(repository: AppRepository, onClose: () -> Unit) {
    val settings by AppRepository.settingsFlow.collectAsState()
    val palette = AppllamaTheme.paletteFor(settings).solid()
    var apps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var hidingApps by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { apps = repository.loadInstalledApps() }
    fun save(next: com.flipafk.hub.model.PixdeskSettings) {
        repository.savePixdeskSettings(next)
        FlipControlAccessibilityService.syncCoverConfig()
    }
    BackHandler(hidingApps) { hidingApps = false }

    PixdeskMaterialTheme(palette) {
        Column(Modifier.fillMaxSize().background(palette.ink).windowInsetsPadding(dexSafeInsets()).padding(horizontal = 12.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { if (hidingApps) hidingApps = false else onClose() }) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Quay lại", tint = palette.labelPrimary)
                }
                Text(if (hidingApps) "Ẩn ứng dụng" else "Cài đặt DeX", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = palette.labelPrimary)
            }
            if (hidingApps) {
                HiddenAppsPicker(apps, settings.hiddenPackages, palette) {
                    save(AppRepository.settingsFlow.value.copy(hiddenPackages = it))
                    hidingApps = false
                }
            } else {
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) { DesktopSettingsSection(settings, palette, ::save, onHideApps = { hidingApps = true }) }
            }
        }
    }
}
