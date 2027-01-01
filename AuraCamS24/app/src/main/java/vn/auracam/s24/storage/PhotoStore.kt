package vn.auracam.s24.storage

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ghi ảnh vào DCIM/AuraCam qua MediaStore, nên không cần quyền bộ nhớ. */
class PhotoStore(private val context: Context) {
    fun stamp(): String = "AURA_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    fun values(name: String, mime: String) = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name); put(MediaStore.Images.Media.MIME_TYPE, mime); put(MediaStore.Images.Media.RELATIVE_PATH, FOLDER)
    }

    /** Ảnh gốc: chép nguyên từng byte, giữ cả EXIF và lớp HDR. */
    fun saveOriginal(from: File, name: String): Uri = save("$name.jpg", "image/jpeg") { o -> from.inputStream().use { it.copyTo(o) } }

    fun saveComposite(b: Bitmap, name: String, exifFrom: File?): Uri {
        val uri = save("$name.jpg", "image/jpeg") { o -> if (!b.compress(Bitmap.CompressFormat.JPEG, 95, o)) throw IOException("Không nén được ảnh") }
        // Mất thông số chụp không đáng để bỏ cả tấm ảnh.
        if (exifFrom != null) runCatching {
            val a = ExifInterface(exifFrom)
            context.contentResolver.openFileDescriptor(uri, "rw")?.use { fd -> ExifInterface(fd.fileDescriptor).apply { KEEP.forEach { t -> a.getAttribute(t)?.let { setAttribute(t, it) } }; setAttribute(ExifInterface.TAG_SOFTWARE, "AuraCam S24"); saveAttributes() } }
        }
        return uri
    }

    private fun save(name: String, mime: String, write: (OutputStream) -> Unit): Uri {
        val r = context.contentResolver; val v = values(name, mime).apply { put(MediaStore.Images.Media.IS_PENDING, 1) }
        val uri = r.insert(COLLECTION, v) ?: throw IOException("Không tạo được ảnh trong thư viện")
        try {
            (r.openOutputStream(uri) ?: throw IOException("Không ghi được ảnh")).use(write)
            r.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null); return uri
        } catch (e: Exception) { r.delete(uri, null, null); throw e }
    }

    companion object {
        val COLLECTION: Uri = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        private val FOLDER = Environment.DIRECTORY_DCIM + "/AuraCam"
        private val KEEP = listOf(ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM)
    }
}
