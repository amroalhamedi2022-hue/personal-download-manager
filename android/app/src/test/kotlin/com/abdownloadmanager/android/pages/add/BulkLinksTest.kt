package com.abdownloadmanager.android.pages.add

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BulkLinksTest {
    @Test
    fun extractsPartsFromLinesAndMixedTextWithoutReordering() {
        val first = "https://files.example/game.part01.rar"
        val second = "https://files.example/game.part02.rar?signature=abc%2F123"
        val third = "https://files.example/game.part03.rar"
        assertEquals(listOf(first, second, third), collectBulkLinks(
            "Parts: ($first),\n$second $third\n$first\nfile:///local.bin"
        ))
    }

    @Test
    fun ignoresNavigationFragmentsButKeepsDistinctSignedQueries() {
        assertEquals(2, collectBulkLinks(
            "https://files.example/file?token=a#top\nhttps://files.example/file?token=a#bottom\nhttps://files.example/file?token=b"
        ).size)
    }

    @Test
    fun rejectsOversizedTextBeforeParsing() {
        assertTrue(collectBulkLinks("a".repeat(MAX_BULK_TEXT_LENGTH + 1)).isEmpty())
    }
}
