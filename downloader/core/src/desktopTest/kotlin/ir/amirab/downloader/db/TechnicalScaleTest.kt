package ir.amirab.downloader.db

import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.system.measureTimeMillis

class TechnicalScaleTest {
    @Test
    fun tenThousandRecordsPreserveOrderLookupAndReplay() = runBlocking {
        val db = MemoryDownloadListDB()
        val count = 10_000L
        val elapsed = measureTimeMillis {
            for (id in 1L..count) db.add(HttpDownloadItem(id = id, name = "$id.bin", folder = ".", link = "https://example.test/$id"))
            for (id in count downTo 1L) assertEquals(id, db.getById(id)?.id)
            for (id in 1L..count step 2) {
                val item = db.getById(id) as HttpDownloadItem
                db.update(item.copy(name = "updated-$id.bin"))
            }
            assertFailsWith<IllegalArgumentException> { db.add(db.getById(1L)!!) }
            for (id in 2L..count step 2) db.removeById(id)
            assertNull(db.getById(2L))
            db.onDbUpdate()
            val snapshot = db.allAsFlow().first()
            assertEquals((1L..count step 2).toList(), snapshot.map { it.id })
            assertEquals(count - 1, db.getLastId())
            assertEquals("updated-9999.bin", db.getById(9999L)?.name)
        }
        println("10k memory store exercise: ${elapsed}ms (host only, no UI claim)")
    }
}
