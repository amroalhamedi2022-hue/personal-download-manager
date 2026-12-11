package com.abdownloadmanager.android.pages.continuity

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferQrPayloadTest {
    private val invite = "HG1:192.168.1.2:12345:" + "A".repeat(43)

    @Test fun qrRoundTripSupportsBothOldAndDirectTransfers() {
        val direct = DirectTransferNetwork("DIRECT-AZ-HyperGet", "z".repeat(32))
        for (kind in TransferQrPayload.Kind.entries) {
            for (network in listOf(null, direct)) {
                val text = TransferQrPayload.encode("device:123", invite, kind, network)
                val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 320, 320)
                val pixels = IntArray(matrix.width * matrix.height) { offset ->
                    if (matrix[offset % matrix.width, offset / matrix.width]) 0xff000000.toInt() else -1
                }
                val qr = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(matrix.width, matrix.height, pixels)))
                assertEquals(
                    TransferQrPayload.Transfer("device:123", invite, kind, network),
                    TransferQrPayload.parse(QRCodeReader().decode(qr).text),
                )
            }
        }
        assertEquals(TransferQrPayload.Kind.PARTS, TransferQrPayload.parse("HGQR1\r\nparts\r\nfile\r\n$invite").kind)
    }

    @Test fun rejectsMalformedQrAndPublicAddresses() {
        val bad = listOf(
            "https://example.test",
            "HGQR1\nmap\n\n$invite",
            "HGQR1\nother\nfile\n$invite",
            "HGQR1\nmap\nfile\nHG1:bad",
            "HGQR1\nparts\n" + "x".repeat(129) + "\n$invite",
            "HGQR2\nmove\nfile\n" + invite.replace("192.168.1.2", "8.8.8.8"),
            "HGQR2\nmove\nfile\n$invite\nUnrelatedNetwork\n" + "a".repeat(32),
        )
        for (code in bad) assertTrue(runCatching { TransferQrPayload.parse(code) }.isFailure)
    }
}
