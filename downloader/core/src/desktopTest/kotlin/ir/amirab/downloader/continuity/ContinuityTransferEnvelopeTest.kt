package ir.amirab.downloader.continuity

import kotlin.test.*
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import okhttp3.OkHttpClient

class ContinuityTransferEnvelopeTest {
    private fun doc(url: String) = ContinuityPassportDocument(ContinuityPassport(
        ContinuityManifest(downloadId="test",fileName="file.bin",fileSize=4,generation=1,receipts=emptyList()),
        continuityResourceFingerprint(url),"\"v1\""))

    @Test fun peerRoundTripAndWrongPeerRejection() {
        val url = "https://example.com/file?token=secret"
        val sender = ContinuityPeerCredential.create("tablet","phone")
        val receiver = ContinuityPeerCredential.accept("phone",sender.privateCode())
        val ctx = ContinuitySourceContext(url,headers=mapOf("Cookie" to "session=secret"),userAgent="HyperGet",
            preferredConnectionCount=8,speedLimit=1234,maxRetryCount=3)
        val sealed = ContinuityTransferEnvelope.seal(doc(url),ctx,sender)
        assertNull(sealed.code)
        assertFalse(sealed.bytes.decodeToString().contains("session=secret"))
        assertEquals(ctx,ContinuityTransferEnvelope.open(sealed.bytes,receiver).source)
        assertFails { ContinuityTransferEnvelope.open(sealed.bytes,ContinuityPeerCredential.create("phone","tablet")) }
        val tampered=sealed.bytes.copyOf().apply { this[lastIndex]=(this[lastIndex].toInt() xor 1).toByte() }
        assertFails { ContinuityTransferEnvelope.open(tampered,receiver) }
        val portable=ContinuityTransferEnvelope.seal(doc(url),ctx)
        assertEquals(ctx,ContinuityTransferEnvelope.open(portable.bytes,code=portable.code).source)
    }

    @Test fun requiredHeadersAreReplayedAndRangeIsNotOverridden() {
        val root=Files.createTempDirectory("hg-context").toFile()
        val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        server.createContext("/file") { ex ->
            try {
                if (ex.requestHeaders.getFirst("Cookie")!="session=ok" ||
                    ex.requestHeaders.getFirst("Range")!="bytes=0-3") ex.sendResponseHeaders(403,-1)
                else {
                    ex.responseHeaders.set("ETag","\"v1\"")
                    ex.responseHeaders.set("Content-Range","bytes 0-3/4")
                    ex.sendResponseHeaders(206,4)
                    ex.responseBody.use { it.write(byteArrayOf(1,2,3,4)) }
                }
            } finally { ex.close() }
        }
        server.start()
        try {
            val url="http://127.0.0.1:${server.address.port}/file"
            val passport=doc(url).passport
            assertFailsWith<ContinuityFetchException> {
                ContinuityRangeFetcher(OkHttpClient()).fetch(passport,url,ContinuityRange(0,4),"phone",root.resolve("bad"))
            }
            val ctx=ContinuitySourceContext(url,headers=mapOf("Cookie" to "session=ok","Range" to "bytes=99-100"))
            val file=root.resolve("good")
            ContinuityRangeFetcher(OkHttpClient(),ctx).fetch(passport,url,ContinuityRange(0,4),"phone",file)
            assertContentEquals(byteArrayOf(1,2,3,4),file.readBytes())
        } finally { server.stop(0); root.deleteRecursively() }
    }
}
