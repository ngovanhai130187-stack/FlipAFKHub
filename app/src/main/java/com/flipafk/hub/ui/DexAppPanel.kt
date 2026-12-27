package com.flipafk.hub.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.flipafk.hub.model.PixdeskSettings

/** Cỡ icon và chữ của desktop. "Tự động" tính theo số dòng của màn rời và loại màn (màn cáp hay TV). */
@Composable
fun DexDisplaySizeRow(settings: PixdeskSettings, onChange: (PixdeskSettings) -> Unit) {
    val selected = if (settings.autoFitDesktopScreen) null else settings.desktopDpi
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        DexPadTitle("Cỡ icon và chữ trên DeX")
        DexPadChoices(DESKTOP_SIZES, selected) { dpi ->
            onChange(
                if (dpi == null) settings.copy(autoFitDesktopScreen = true)
                else settings.copy(autoFitDesktopScreen = false, desktopDpi = dpi)
            )
        }
    }
}

private val DESKTOP_SIZES = listOf(null to "Tự động", 160 to "Nhỏ", 200 to "Vừa", 240 to "Lớn")
