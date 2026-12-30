package com.tobiasschuerg.shelfbox

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Reads a QR code from a photo that the camera app takes, so ShelfBox doesn't need the camera permission. There is only
 * one photo at a time, which is deleted once it was read.
 */
class QrPhoto(context: Context) {

    private val context = context.applicationContext
    private val file = File(this.context.cacheDir, "photos/qr.jpg")

    /** Where the camera app has to put the photo. */
    fun prepare(): Uri {
        file.parentFile?.mkdirs()
        file.delete()
        return FileProvider.getUriForFile(context, "${context.packageName}.photos", file)
    }

    /** The text of the QR code in the photo, null when there is none. */
    suspend fun read(): String? = withContext(Dispatchers.Default) {
        try {
            // Too many pixels show the grid of the display instead of the code, too few lose the code
            SIZES.firstNotNullOfOrNull { size -> load(size)?.let(::findQrCode) }
        } finally {
            file.delete()
        }
    }

    private fun load(size: Int): LuminanceSource? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        options.inJustDecodeBounds = false
        options.inSampleSize = (maxOf(options.outWidth, options.outHeight) / size).coerceAtLeast(1)
        val bitmap = BitmapFactory.decodeFile(file.path, options) ?: return null
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return RGBLuminanceSource(bitmap.width, bitmap.height, pixels).also { bitmap.recycle() }
    }

    private companion object {
        val SIZES = listOf(1000, 2000, 500)
    }
}

/** Like the original, but with the grants that Android only adds on its own for now. */
class TakeQrPhoto : ActivityResultContracts.TakePicture() {
    override fun createIntent(context: Context, input: Uri): Intent = super.createIntent(context, input).apply {
        clipData = ClipData.newRawUri(null, input)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }
}

internal fun findQrCode(image: LuminanceSource): String? {
    val hints = mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))
    return listOf(HybridBinarizer(image), GlobalHistogramBinarizer(image)).firstNotNullOfOrNull { binarizer ->
        try {
            QRCodeReader().decode(BinaryBitmap(binarizer), hints).text
        } catch (_: ReaderException) {
            null
        }
    }
}
