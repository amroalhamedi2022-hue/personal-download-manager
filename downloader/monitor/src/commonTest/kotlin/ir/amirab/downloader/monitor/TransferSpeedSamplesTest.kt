package ir.amirab.downloader.monitor

import kotlin.test.Test
import kotlin.test.assertEquals

class TransferSpeedSamplesTest {
    @Test fun delayedSamplingUsesActualElapsedTime() {
        assertEquals(mapOf(1L to 2000L), calculateTransferSpeeds(mapOf(1L to 1000L), mapOf(1L to 5000L), 2_000_000_000L))
        assertEquals(mapOf(1L to 8000L), calculateTransferSpeeds(mapOf(1L to 1000L), mapOf(1L to 5000L), 500_000_000L))
    }
    @Test fun newAndRemovedTransfersDoNotReportOldBytes() {
        assertEquals(mapOf(2L to 0L), calculateTransferSpeeds(mapOf(1L to 8000L), mapOf(2L to 9000L), 1_000_000_000L))
        assertEquals(emptyMap(), calculateTransferSpeeds(mapOf(1L to 8000L), emptyMap(), 1_000_000_000L))
    }
    @Test fun resetCounterAndInvalidTimeAreSafe() {
        assertEquals(mapOf(1L to 200L), calculateTransferSpeeds(mapOf(1L to 8000L), mapOf(1L to 100L), 500_000_000L))
        assertEquals(mapOf(1L to 0L), calculateTransferSpeeds(mapOf(1L to 100L), mapOf(1L to 1000L), 0))
    }
}
