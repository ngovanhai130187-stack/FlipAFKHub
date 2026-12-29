package com.flipafk.hub.ui.ai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.flipafk.hub.dexb.dexSafeInsets
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.QuickActionsController

/** Lily trong một cửa sổ riêng, để mở được trên DeX như mọi ứng dụng khác. */
class DexLilyActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppRepository(applicationContext).loadPixdeskSettings()
        val quickActions = QuickActionsController(applicationContext)
        enableEdgeToEdge()
        setContent {
            Box(Modifier.fillMaxSize().background(Color(0xFF17171A)).windowInsetsPadding(dexSafeInsets())) {
                LilyAiBoxScreen(quickActions = quickActions, onClose = ::finish)
            }
        }
    }
}
