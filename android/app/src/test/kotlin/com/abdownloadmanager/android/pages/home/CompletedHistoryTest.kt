package com.abdownloadmanager.android.pages.home

import ir.amirab.downloader.continuity.ContinuityQueueEntry
import ir.amirab.downloader.continuity.ContinuityQueueStatus
import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.monitor.CompletedDownloadItemState
import ir.amirab.downloader.monitor.RangeBasedProcessingDownloadItemState
import ir.amirab.downloader.monitor.UiRangedPart
import ir.amirab.downloader.part.PartDownloadStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CompletedHistoryTest {
    private fun active(id: Long) = RangeBasedProcessingDownloadItemState(id, "", "x", "", 100, "", 0, 0, 0,
        DownloadJobStatus.Downloading, 25, listOf(UiRangedPart(1, PartDownloadStatus.ReceivingData, 42, 42, 100, 1f)), true, false)

    @Test fun tenThousandItemsAndRestartsDoNotDoubleCountOrRescanHistory() {
        var reads = 0
        val history = CompletedHistory(object : AbstractList<CompletedDownloadItemState>() {
            override val size = 10000
            override fun get(index: Int): CompletedDownloadItemState {
                reads++
                return CompletedDownloadItemState(index.toLong(),"","x","",100,"",0,0,0)
            }
        })
        val items = listOf(active(7))
        repeat(100) {
            val result = history.summarize(items, emptySet(), emptyList(), emptySet())
            assertEquals(9999, result.completed)
            assertEquals(999942L, result.downloaded)
            assertEquals(25L, result.speed)
            assertEquals(.42f, requireNotNull(result.fraction), .0001f)
        }
        assertEquals(10000, reads)
    }

    @Test fun transferReplacesOriginalAndPausedSpeedIsExcluded() {
        val entry = ContinuityQueueEntry("a","test",60,100,ContinuityQueueStatus.PAUSED,true,40,18,false,50)
        val result = CompletedHistory(emptyList()).summarize(listOf(active(2)), setOf(2L), listOf(entry), emptySet())
        assertEquals(60L, result.downloaded)
        assertEquals(1, result.unfinished)
        assertEquals(0L, result.speed)
        assertNull(result.fraction)
    }
}
