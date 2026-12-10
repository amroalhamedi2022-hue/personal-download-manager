package com.abdownloadmanager.android.pages.continuity

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter

/** A short-lived LAN invitation; no account, device pairing or task URL is encoded. */
internal object ContinuityQuickQr {
    data class Ticket(val id: String, val code: String, val map: Boolean)
    fun ticket(id: String, code: String, map: Boolean = false): String =
        "${if (map) "HG-MAP1" else "HG-PARTS1"}|$id|$code".also { parse(it) }
    fun parse(value: String): Ticket {
        require(value.length in 1..1024)
        val fields = value.trim().split('|')
        require(fields.size == 3 && fields[0] in listOf("HG-PARTS1", "HG-MAP1"))
        require(fields[1].isNotBlank() && fields[1].encodeToByteArray().size <= 512)
        require(fields[2].matches(Regex("HG1:[0-9.]{7,15}:[0-9]{4,5}:[A-Za-z0-9_-]{43}")))
        return Ticket(fields[1], fields[2], fields[0] == "HG-MAP1")
    }
    fun decode(bitmap: Bitmap): String {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val binary = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(bitmap.width, bitmap.height, pixels)))
        val result = MultiFormatReader().decode(binary, mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            DecodeHintType.TRY_HARDER to true))
        return result.text.also { parse(it) }
    }
    @Composable
    fun Display(value: String) {
        val matrix = remember(value) { QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 1, 1) }
        Box(Modifier.fillMaxWidth(), contentAlignment = androidx.compose.ui.Alignment.Center) {
            Canvas(Modifier.size(244.dp).background(Color.White)) {
                val cell = kotlin.math.floor(size.width / matrix.width).coerceAtLeast(1f)
                val start = (size.width - matrix.width * cell) / 2
                for (y in 0 until matrix.height) for (x in 0 until matrix.width) if (matrix[x,y])
                    drawRect(Color.Black, Offset(start+x*cell,start+y*cell), Size(cell,cell))
            }
        }
    }
}
