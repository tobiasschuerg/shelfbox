package com.tobiasschuerg.shelfbox

import com.google.zxing.BarcodeFormat
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class QrPhotoTest {

    private val text = TvCode.create(listOf("192.168.178.20"), 43210, "Living room").encode()

    /** The code on a TV in a dark room, seen from the side by a tilted camera, with noise. */
    private fun photo(degrees: Double, perspective: Double): RGBLuminanceSource {
        val code = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0)
        val random = Random(1)
        val (width, height) = 1000 to 750
        val angle = Math.toRadians(degrees)
        val pixels = IntArray(width * height) { index ->
            val x = (index % width - width / 2) / 420.0
            val y = (index / width - height / 2) / 420.0
            val depth = 1 + perspective * x
            val u = (x * cos(angle) + y * sin(angle)) / depth + 0.5
            val v = (y * cos(angle) - x * sin(angle)) / depth + 0.5
            val light = when {
                u !in 0.0..<1.0 || v !in 0.0..<1.0 -> 40
                code[(u * code.width).toInt(), (v * code.height).toInt()] -> 50
                else -> 200
            } + random.nextInt(-25, 25)
            light * 0x010101
        }
        return RGBLuminanceSource(width, height, pixels)
    }

    @Test
    fun `reads the code of the TV from a photo`() {
        assertEquals(text, findQrCode(photo(degrees = 0.0, perspective = 0.0)))
        assertEquals(text, findQrCode(photo(degrees = 12.0, perspective = 0.2)))
        assertEquals(text, findQrCode(photo(degrees = 90.0, perspective = -0.2)))
    }

    @Test
    fun `finds nothing in other photos`() {
        assertNull(findQrCode(RGBLuminanceSource(300, 300, IntArray(300 * 300) { it * 31 })))
    }
}
