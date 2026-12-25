package com.flipafk.hub.ui.driving

import android.speech.tts.TextToSpeech
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.voice.VietnameseVoice

/** Chọn giọng tiếng Việt có trong máy; chạm là đọc thử. Lựa chọn dùng chung cho mọi nơi app đọc thành tiếng. */
@Composable
internal fun PhoneVoicePicker(tts: TextToSpeech?, card: Color, inner: Color, border: Color, text: Color, muted: Color, accent: Color, onAccent: Color, onSample: () -> Unit) {
    val context = LocalContext.current
    val engine = tts ?: return
    val options = remember(engine) { VietnameseVoice.options(engine) }
    var selected by remember(engine) { mutableStateOf(VietnameseVoice.selectedId(context) ?: engine.voice?.name) }
    if (options.size < 2) return
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(card).border(1.dp, border, RoundedCornerShape(20.dp)).padding(13.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Giọng đọc", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = text)
        Text("Chạm để nghe thử và chọn", fontSize = 11.sp, color = muted)
        options.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                row.forEach { option ->
                    val on = option.id == selected
                    Text(
                        option.label,
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if (on) accent else inner).clickable {
                            VietnameseVoice.select(context, option.id)
                            VietnameseVoice.apply(engine, context)
                            selected = option.id
                            onSample()
                        }.padding(vertical = 10.dp, horizontal = 4.dp),
                        fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (on) onAccent else text,
                        textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
