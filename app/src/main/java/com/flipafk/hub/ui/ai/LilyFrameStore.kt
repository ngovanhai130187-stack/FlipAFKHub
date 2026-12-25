package com.flipafk.hub.ui.ai

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/** Một khung hình đã giải nén, kèm dải khẩu hình và chỗ đặt miệng nếu đoạn đó có nói. */
internal class LilyPicture {
    var body: Bitmap? = null
    var mouth: Bitmap? = null
    var bodyImage: ImageBitmap? = null
    var mouthImage: ImageBitmap? = null
    var hasMouth = false
    var mouthX = 0
    var mouthY = 0
}

/**
 * Đọc khung hình của Lily từ `assets/lily`. Bộ nhớ của ba tấm ảnh được dùng lại liên tục, nên chạy lâu
 * không cấp phát thêm: một tấm đang hiện, một tấm mờ dần khi đổi dáng, một tấm đang giải nén.
 *
 * Chỉ gọi [load] từ một luồng tại một thời điểm.
 */
internal class LilyFrameStore(private val assets: AssetManager) {
    private val mouthSpots: Map<String, IntArray> by lazy { readMouthSpots() }

    /** Trả về `false` khi thiếu tệp hoặc tệp hỏng; khi đó [into] không dùng được. */
    fun load(frame: LilyFrame, into: LilyPicture): Boolean {
        val name = "%s/%03d".format(java.util.Locale.ROOT, frame.clip.folder, frame.index)
        val body = decode("$DIR/$name.webp", into.body) ?: return false
        if (body !== into.body) {
            into.body = body
            into.bodyImage = body.asImageBitmap()
        }
        val spot = if (frame.clip.hasMouth) mouthSpots[name] else null
        val mouth = spot?.let { decode("$DIR/${name}m.webp", into.mouth) }
        if (mouth != null && mouth !== into.mouth) {
            into.mouth = mouth
            into.mouthImage = mouth.asImageBitmap()
        }
        into.hasMouth = mouth != null
        into.mouthX = spot?.get(0) ?: 0
        into.mouthY = spot?.get(1) ?: 0
        return true
    }

    private fun decode(path: String, reuse: Bitmap?): Bitmap? {
        fun read(target: Bitmap?) = assets.open(path).use { input ->
            BitmapFactory.decodeStream(input, null, BitmapFactory.Options().apply {
                inMutable = true
                inScaled = false
                inBitmap = target
            })
        }
        return runCatching { read(reuse) }.getOrNull()
            // Máy không cho dùng lại tấm cũ thì giải nén ra tấm mới.
            ?: runCatching { read(null) }.getOrNull()
    }

    private fun readMouthSpots(): Map<String, IntArray> = runCatching {
        assets.open("$DIR/mouth.txt").bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() }.associate { line ->
                val (name, x, y) = line.split(' ')
                name to intArrayOf(x.toInt(), y.toInt())
            }
        }
    }.getOrDefault(emptyMap())

    companion object {
        private const val DIR = "lily"
        const val WIDTH = 560
        const val HEIGHT = 1400
    }
}
