package com.abdownloadmanager.android.continuity

import android.content.Intent
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import ir.amirab.downloader.continuity.*
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Real Android runtime / storage / TCP tests. Two isolated logical devices
 * inside the same emulator; not a substitute for a physical hotspot test. */
class ContinuityAndroidDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun hash(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data)
        .joinToString("") { "%02x".format(it.toInt() and 255) }

    @Test fun fortyTwoPercentHandoffThenMissingOnlyLanAndVerifiedPublication() {
        val root = File(context.cacheDir,"continuity-golden-" + UUID.randomUUID()).apply { check(mkdir()) }
        val pool = Executors.newSingleThreadExecutor()
        val payload = ByteArray(100_000) { ((it*31+it/256)%251).toByte() }
        try {
            val client = OkHttpClient.Builder().callTimeout(15,TimeUnit.SECONDS).build()
            val source = File(root,"original.stage").apply {
                writeBytes(payload.copyOfRange(0,42_000) + ByteArray(58_000))
            }
            val tablet = ContinuityTaskStore(File(root,"tablet"),"tablet")
            var phone = ContinuityTaskStore(File(root,"phone"),"phone")
            val id: String
            HttpFixture(payload).use { fixture ->
                val initial = ContinuitySourceProbe.create(client,fixture.url,"golden.bin",hash(payload))
                id = initial.manifest.downloadId
                val receipt = ContinuityReceipt(ContinuityRange(0,42_000),
                    hash(payload.copyOfRange(0,42_000)),"tablet")
                tablet.registerOriginal(initial.copy(manifest=initial.manifest.copy(
                    generation=1,receipts=listOf(receipt))),source)
                tablet.handoffTo(id,"phone")
                val doc = ContinuityDocumentCodec.decode(tablet.exportPassport(id))
                val sealed = ContinuityProtectedPassport.seal(doc,fixture.url)
                val opened = ContinuityProtectedPassport.open(sealed.bytes,sealed.code)
                assertEquals(42_000L,phone.importPassport(ContinuityDocumentCodec.encode(opened.document))
                    .passport.validate().downloadedBytes)
                assertTrue(tablet.load(id)!!.localPaused)
                assertEquals(0L,phone.verifiedLocalBytes(id))
                phone.fetchNext(id,opened.url,ContinuityRangeFetcher(client))
                assertEquals(listOf("bytes=0-0","bytes=42000-99999"),fixture.ranges.toList())
                assertEquals(100_000L,phone.load(id)!!.passport.validate().downloadedBytes)
                assertEquals(58_000L,phone.verifiedLocalBytes(id))
            } // HTTP source stops before local assembly.
            phone = ContinuityTaskStore(File(root,"phone"),"phone")
            val key = ContinuityPeerCredential.create("tablet","phone")
            val peer = ContinuityPeerCredential.accept("phone",key.privateCode())
            repeat(2) {
                ContinuityLan.offerTrusted("127.0.0.1",key,tablet,id,false).use { offer ->
                    val future = pool.submit { offer.serve(tablet,id) }
                    ContinuityLan.connectTrusted(phone,id,offer.endpoint,peer,false,missingOnly=true)
                    future.get(20,TimeUnit.SECONDS)
                    assertEquals(100_000L,phone.verifiedLocalBytes(id))
                    assertEquals(2,phone.load(id)!!.localParts.size)
                }
            }
            val prepared = phone.prepareAssembly(id)
            assertEquals(hash(payload),prepared.result.sha256)
            assertTrue(prepared.result.matchesExpectedHash)
            val saved = File(root,"published.bin")
            prepared.file.copyTo(saved)
            phone.verifySavedAssembly(id,prepared.result) { saved.inputStream() }
            phone.discardAssemblyCheckpoint(id)
            assertArrayEquals(payload,saved.readBytes())
            assertEquals(hash(payload),phone.load(id)!!.lastAssembly!!.sha256)
            assertEquals(42_000L,tablet.verifiedLocalBytes(id))
            assertTrue(source.exists())
        } finally {
            pool.shutdownNow()
            root.deleteRecursively()
        }
    }

    @Test fun androidShareProviderExposesMetadataAndResolvesDedicatedImportTarget() {
        val dir = File(context.cacheDir,"continuity-share/" + UUID.randomUUID()).apply { check(mkdirs()) }
        val file = File(dir,"continuity.hget")
        try {
            val m = ContinuityManifest(downloadId="share-fixture",fileName="fixture.bin",
                fileSize=100,generation=0,receipts=emptyList())
            val bytes = ContinuityPassportCodec.encode(ContinuityPassport(m,"a".repeat(64),"\"v1\""))
            file.writeBytes(bytes)
            val uri = FileProvider.getUriForFile(context,"${context.packageName}.provider",file)
            assertEquals("content",uri.scheme)
            assertArrayEquals(bytes,context.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/vnd.hyperget.passport"
                setPackage(context.packageName)
                putExtra(Intent.EXTRA_STREAM,uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val matches = context.packageManager.queryIntentActivities(intent,android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            assertTrue(matches.any { it.activityInfo.name.endsWith(".ContinuityImportActivity") })
            assertEquals("share-fixture",ContinuityDocumentCodec.decode(bytes).passport.manifest.downloadId)
        } finally { dir.deleteRecursively() }
    }

    private class HttpFixture(private val data: ByteArray) : AutoCloseable {
        private val server = ServerSocket(0,8,InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${server.localPort}/file"
        val ranges = CopyOnWriteArrayList<String>()
        private val worker = thread(isDaemon=true,name="continuity-http-fixture") {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: IOException) { break }
                socket.use { s ->
                    s.soTimeout = 15_000
                    val input = s.getInputStream().bufferedReader(Charsets.US_ASCII)
                    input.readLine() ?: return@use
                    var range: String? = null
                    while (true) {
                        val line = input.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Range:",true)) range = line.substringAfter(':').trim()
                    }
                    val value = requireNotNull(range)
                    ranges.add(value)
                    val (a,b) = value.removePrefix("bytes=").split('-').map { it.toInt() }
                    val output = s.getOutputStream()
                    val header = "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $a-$b/${data.size}\r\n" +
                        "Content-Length: ${b-a+1}\r\nETag: \"golden-v1\"\r\nConnection: close\r\n\r\n"
                    output.write(header.toByteArray(Charsets.US_ASCII))
                    output.write(data,a,b-a+1)
                    output.flush()
                }
            }
        }
        override fun close() { server.close(); worker.join(2000) }
    }
}
