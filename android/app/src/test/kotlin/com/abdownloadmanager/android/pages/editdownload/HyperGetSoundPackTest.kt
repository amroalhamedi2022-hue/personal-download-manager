package com.abdownloadmanager.android.pages.editdownload

import com.abdownloadmanager.shared.util.notification.HyperGetSoundPack
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class HyperGetSoundPackTest {
    @Test fun allSixTonesAreShortQuietDistinctAndFadeOut() {
        val sounds = HyperGetSoundPack.choices.values.filterNot { it.endsWith("/silent") }
            .map { requireNotNull(HyperGetSoundPack.samples(it)) }
        assertEquals(6,sounds.size)
        for (pcm in sounds) {
            assertTrue(pcm.size in 9600..18000)
            assertEquals(0,pcm.first().toInt())
            assertTrue(abs(pcm.last().toInt()) <= 3)
            assertTrue(pcm.maxOf { abs(it.toInt()) } in 100..12000)
        }
        for (i in sounds.indices) for (j in 0 until i) assertFalse(sounds[i].contentEquals(sounds[j]))
        assertNull(HyperGetSoundPack.samples("hyperget://sound/silent"))
        assertNull(HyperGetSoundPack.samples("hyperget://sound/unknown"))
    }
}
