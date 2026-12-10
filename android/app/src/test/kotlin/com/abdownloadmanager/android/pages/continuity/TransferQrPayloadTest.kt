package com.abdownloadmanager.android.pages.continuity

import org.junit.Assert.*
import org.junit.Test

class TransferQrPayloadTest {
    private val invite = "HG1:192.168.1.2:12345:" + "A".repeat(43)
    @Test fun roundTripMapAndParts() {
        assertEquals(Triple("device:123", invite, true),
            TransferQrPayload.decode(TransferQrPayload.encode("device:123", invite, map = true)))
        assertEquals(Triple("device:123", invite, false),
            TransferQrPayload.decode(TransferQrPayload.encode("device:123", invite)))
    }
    @Test fun invalidQrRejected() {
        for (bad in listOf("https://example.test", "HGQR1\nmap\n\n$invite",
            "HGQR1\nother\nfile\n$invite", "HGQR1\nmap\nfile\nHG1:bad",
            "HGQR1\nparts\n" + "x".repeat(513) + "\n$invite")) {
            assertTrue(runCatching { TransferQrPayload.decode(bad) }.isFailure)
        }
    }
}
