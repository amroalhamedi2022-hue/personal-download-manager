package com.abdownloadmanager.android.ftp

import ir.amirab.downloader.ftp.FtpTransferClient
import ir.amirab.downloader.ftp.FtpDownloadCredentials
import ir.amirab.downloader.ftp.FtpDownloadItem
import com.abdownloadmanager.android.di.Di
import com.abdownloadmanager.shared.downloaderinui.DownloaderInUiRegistry
import ir.amirab.downloader.DownloaderRegistry
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Exercises real FTP data/control sockets and Android's external-storage file provider. */
class FtpAndroidDeviceTest {
    private fun withFixture(block: (Fixture, File) -> Unit) {
        // The emulator grants the same storage access required by the main app.
        val parent = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
        val dir = File(parent, "HyperGet-ftp-test-" + java.util.UUID.randomUUID())
        check(dir.mkdirs()) { "Could not create isolated public Downloads test folder" }
        try {
            Fixture().use { block(it, dir) }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun downloadsArbitraryBinaryWithSpacesAndCustomPort() = withFixture { fixture, dir ->
        val target = File(dir, "archive [1].apk")
        val client = FtpTransferClient()
        assertEquals(fixture.payload.size.toLong(), client.inspectRemote(fixture.url).size)
        val result = client.download(fixture.url, target.toPath())
        assertEquals(fixture.payload.size.toLong(), result.transferredBytes)
        assertArrayEquals(fixture.payload, target.readBytes())
        assertFalse(File(target.path + ".ftp-part").exists())
        assertFalse(File(target.path + ".ftp-part.properties").exists())
        try {
            client.download(fixture.url, target.toPath())
            fail("Existing final file must not be overwritten")
        } catch (_: IOException) {
            assertArrayEquals(fixture.payload, target.readBytes())
        }
    }

    @Test
    fun slowFreshTransferPublishesDespiteMutableExternalStorageTimestamp() = withFixture { fixture, dir ->
        val target = File(dir, "timestamp.bin")
        val partial = File(target.path + ".ftp-part")
        var changedTimestamp = false
        FtpTransferClient().download(fixture.url, target.toPath(), onProgress = { bytes, _ ->
            if (!changedTimestamp && bytes >= 128 * 1024) {
                // Exercise a real public-storage metadata transition while RETR is active.
                Thread.sleep(1100)
                java.nio.file.Files.setLastModifiedTime(partial.toPath(),
                    java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() - 10_000))
                changedTimestamp = true
            }
        })
        assertTrue(changedTimestamp)
        assertArrayEquals(fixture.payload, target.readBytes())
        assertFalse(partial.exists())
    }

    @Test
    fun swappedStageCannotBePublishedEvenWithIdenticalSize() = withFixture { fixture, dir ->
        val target = File(dir, "swapped.bin")
        val partial = File(target.path + ".ftp-part")
        val saved = File(dir, "original.bin")
        val replacement = ByteArray(fixture.payload.size) { 91.toByte() }
        var swapped = false
        try {
            FtpTransferClient().download(fixture.url, target.toPath(), onProgress = { bytes, _ ->
                if (!swapped && bytes == fixture.payload.size.toLong()) {
                    java.nio.file.Files.move(partial.toPath(), saved.toPath())
                    partial.writeBytes(replacement)
                    swapped = true
                }
            })
            fail("A substituted staged path must not be published")
        } catch (e: IOException) {
            assertTrue(swapped)
            assertTrue(e.message.orEmpty().contains("identity changed"))
        }
        assertFalse(target.exists())
        assertArrayEquals(replacement, partial.readBytes())
        assertArrayEquals(fixture.payload, saved.readBytes())
    }

    @Test
    fun interruptedTransferResumesFromVerifiedPartWithoutCorruptingBytes() = withFixture { fixture, dir ->
        val target = File(dir, "resume.bin")
        val client = FtpTransferClient()
        try {
            client.download(fixture.url, target.toPath(), onProgress = { bytes, _ ->
                if (bytes >= 128 * 1024) throw IOException("test interruption")
            })
            fail("Expected interruption")
        } catch (failure: IOException) {
            assertEquals("test interruption", failure.message)
        }
        val partial = File(target.path + ".ftp-part")
        val count = partial.length()
        assertTrue(count > 0 && count < fixture.payload.size)
        assertFalse(target.exists())
        val result = FtpTransferClient().download(fixture.url, target.toPath())
        assertEquals(count, result.resumedFrom)
        assertTrue(fixture.offsets.contains(count))
        assertArrayEquals(fixture.payload, target.readBytes())
        assertFalse(partial.exists())
    }

    @Test
    fun ftpRegistryAndEncryptedCredentialsAreBoundToOrigin() = withFixture { fixture, dir ->
        val registry = Di.getKoin().get<DownloaderInUiRegistry>()
        val ftp = requireNotNull(registry.bestMatchForThisLink(fixture.url))
        assertTrue(ftp.createMinimumCredentials(fixture.url) is FtpDownloadCredentials)
        assertTrue(Di.getKoin().get<DownloaderRegistry>().getAll().any { it.downloadItemClass.qualifiedName == FtpDownloadItem::class.qualifiedName })
        assertNotNull(registry.bestMatchForThisLink("https://example.org/file.apk"))
        assertNull(registry.bestMatchForThisLink("ftp://bad:user@localhost/file"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val vault = AndroidFtpCredentialVault(context)
        val reference = vault.save(fixture.url, "ftp-test", "fixture-password")
        val credentials = FtpDownloadCredentials(fixture.url, username = "ftp-test", credentialRef = reference)
        try {
            assertEquals("fixture-password", AndroidFtpCredentialVault(context).resolve(credentials).password)
            val record = File(context.noBackupFilesDir, "ftp-credentials/$reference")
            assertFalse(record.readBytes().toString(Charsets.ISO_8859_1).contains("fixture-password"))
            try {
                vault.resolve(credentials.copy(link = "ftp://127.0.0.1:1/file.apk"))
                fail("Cross-server credential reuse must fail")
            } catch (_: IOException) { }
            try {
                vault.resolve(credentials.copy(username = "other-user"))
                fail("Cross-account credential reuse must fail")
            } catch (_: IOException) { }
            val checker = FtpLinkChecker(credentials, vault)
            runBlocking { checker.check() }
            assertEquals(fixture.payload.size.toLong(), checker.downloadSize.value?.bytes)
            val login = vault.resolve(credentials)
            val target = File(dir, "authenticated.bin")
            FtpTransferClient().download(credentials.link, target.toPath(), login.username, login.password)
            assertArrayEquals(fixture.payload, target.readBytes())
        } finally {
            File(context.noBackupFilesDir, "ftp-credentials/$reference").delete()
        }
    }

    /** A loopback-only, deterministic, test-only FTP fixture. No real credentials. */
    private class Fixture : AutoCloseable {
        val payload = ByteArray(2 * 1024 * 1024) { ((it * 31 + 7) % 251).toByte() }
        private val loopback = InetAddress.getByName("127.0.0.1")
        private val server = ServerSocket(0, 8, loopback)
        private val connections = CopyOnWriteArrayList<Socket>()
        val offsets = CopyOnWriteArrayList<Long>()
        val url = "ftp://127.0.0.1:${server.localPort}/archive%20%5B1%5D.apk"
        private val worker = thread(isDaemon = true, name = "ftp-fixture") {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: IOException) { break }
                connections.add(socket)
                thread(isDaemon = true) {
                    try { socket.use { handle(it) } }
                    finally { connections.remove(socket) }
                }
            }
        }

        private fun handle(socket: Socket) {
            socket.soTimeout = 15_000
            val input = socket.getInputStream().bufferedReader(Charsets.UTF_8)
            val output = socket.getOutputStream().bufferedWriter(Charsets.UTF_8)
            fun reply(message: String) { output.write(message + "\r\n"); output.flush() }
            var passive: ServerSocket? = null
            var offset = 0L
            var username = ""
            try {
                reply("220 HyperGet loopback fixture")
                while (true) {
                    val line = input.readLine() ?: break
                    val command = line.substringBefore(' ').uppercase(java.util.Locale.ROOT)
                    val argument = line.substringAfter(' ', "")
                    when (command) {
                        "USER" -> { username = argument; reply("331 Password required") }
                        "PASS" -> reply(if ((username == "anonymous" && argument == "anonymous@") ||
                            (username == "ftp-test" && argument == "fixture-password")) "230 Logged in" else "530 Login denied")
                        "FEAT" -> reply("211-Features\r\n UTF8\r\n SIZE\r\n MDTM\r\n REST STREAM\r\n EPSV\r\n211 End")
                        "SYST" -> reply("215 UNIX Type: L8")
                        "TYPE", "OPTS", "NOOP" -> reply("200 OK")
                        "SIZE" -> reply(if (argument == "/archive [1].apk") "213 ${payload.size}" else "550 File unavailable")
                        "MDTM" -> reply(if (argument == "/archive [1].apk") "213 20261023000000" else "550 File unavailable")
                        "REST" -> {
                            offset = argument.toLong()
                            offsets.add(offset)
                            reply("350 Restarting at $offset")
                        }
                        "PASV", "EPSV" -> {
                            passive?.close()
                            val listener = ServerSocket(0, 1, loopback).apply { soTimeout = 15_000 }
                            passive = listener
                            val port = listener.localPort
                            if (command == "EPSV") reply("229 Entering Extended Passive Mode (|||$port|)")
                            else reply("227 Entering Passive Mode (127,0,0,1,${port / 256},${port % 256})")
                        }
                        "RETR" -> {
                            if (argument != "/archive [1].apk") {
                                reply("550 File unavailable")
                                continue
                            }
                            val listener = passive ?: error("Expected passive mode")
                            passive = null
                            reply("150 Binary transfer")
                            var ok = false
                            try {
                                listener.use {
                                    it.accept().use { data ->
                                        data.getOutputStream().use { stream ->
                                            var position = offset.toInt()
                                            while (position < payload.size) {
                                                val n = minOf(16 * 1024, payload.size - position)
                                                stream.write(payload, position, n)
                                                position += n
                                                Thread.sleep(2)
                                            }
                                        }
                                    }
                                }
                                ok = true
                            } catch (_: IOException) { }
                            offset = 0
                            reply(if (ok) "226 Complete" else "426 Aborted")
                        }
                        "QUIT" -> { reply("221 Goodbye"); return }
                        else -> reply("502 Not implemented")
                    }
                }
            } catch (_: IOException) {
                // A cancelled FTP client may close either control or data socket.
            } finally {
                passive?.close()
            }
        }

        override fun close() {
            server.close()
            connections.forEach { runCatching { it.close() } }
            worker.join(2_000)
        }
    }
}
