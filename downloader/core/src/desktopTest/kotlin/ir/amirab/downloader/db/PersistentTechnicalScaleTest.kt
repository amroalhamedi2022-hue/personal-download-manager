package ir.amirab.downloader.db

import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass
import java.nio.file.Files
import kotlin.system.measureTimeMillis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFalse

class PersistentTechnicalScaleTest {
    @Test
    fun tenThousandSavedItemsReloadInOrderWithRecoveryAndDeletion() = runBlocking {
        val folder = Files.createTempDirectory("hyperget-persisted-history-").toFile()
        val saver = TransactionalFileSaver(Json {
            serializersModule = SerializersModule {
                polymorphic(IDownloadItem::class) { subclass(HttpDownloadItem::class, HttpDownloadItem.serializer()) }
            }
        })
        try {
            // Seed exactly the production per-record format, without timing 10k setup writes.
            for (id in 1L..10_000L) {
                val item: IDownloadItem = HttpDownloadItem(id = id, name = "$id.bin",
                    folder = folder.absolutePath, link = "https://example.test/$id", status = DownloadStatus.Completed)
                folder.resolve("$id.json").writeText(saver.json.encodeToString<IDownloadItem>(item))
            }
            val recovery = folder.resolve("5000.json")
            recovery.renameTo(folder.resolve("5000.json.bak")).also { check(it) }
            folder.resolve("uncommitted.json.tmp").writeText("not an item")
            val storage = DownloadListFileStorage(folder, saver)
            var loaded = emptyList<IDownloadItem>()
            val elapsed = measureTimeMillis { loaded = storage.getAll() }
            assertEquals((1L..10_000L).toList(), loaded.map { it.id })
            assertEquals(10_000L, storage.getLastId())
            assertEquals(5000L, storage.getById(5000L)?.id)
            storage.removeById(5000L)
            assertNull(storage.getById(5000L))
            assertFalse(folder.resolve("5000.json.bak").exists())
            val restarted = DownloadListFileStorage(folder, saver)
            assertEquals(9999, restarted.getAll().size)
            assertEquals(10_000L, restarted.getLastId())
            println("10k persistent history cold read: ${elapsed}ms (host only)")
        } finally {
            folder.deleteRecursively()
        }
    }
}
