package ir.amirab.downloader.continuity

import kotlinx.coroutines.*
import java.net.InetAddress
import kotlin.test.*

class ContinuityPairingTest {
    @Test fun declinedPairingDoesNotReturnCredential() = runBlocking {
        val host=InetAddress.getByName("127.0.0.1")
        val listener=ContinuityPairing.listen(host)
        try {
            val server=async(Dispatchers.IO) {
                runCatching { listener.accept(ContinuityPairing.Device("tablet","Tablet")) { _,_ -> false } }
            }
            val client=async(Dispatchers.IO) {
                runCatching { ContinuityPairing.connect(host,listener.port,ContinuityPairing.Device("phone","Phone")) { _,_ -> true } }
            }
            assertTrue(server.await().isFailure)
            assertTrue(client.await().isFailure)
        } finally { listener.close() }
    }

    @Test fun bothDevicesConfirmAndDeriveSameCredential() = runBlocking {
        val host=InetAddress.getByName("127.0.0.1")
        val listener=ContinuityPairing.listen(host)
        try {
            val left=CompletableDeferred<String>(); val right=CompletableDeferred<String>()
            val server=async(Dispatchers.IO) {
                listener.accept(ContinuityPairing.Device("tablet","Tablet")) { peer,code ->
                    assertEquals("phone",peer.id); left.complete(code); code==right.await()
                }
            }
            val client=async(Dispatchers.IO) {
                ContinuityPairing.connect(host,listener.port,ContinuityPairing.Device("phone","Phone")) { peer,code ->
                    assertEquals("tablet",peer.id); right.complete(code); code==left.await()
                }
            }
            val a=server.await(); val b=client.await()
            assertEquals(left.await(),right.await())
            assertContentEquals(a.credential.transferKey(),b.credential.transferKey())
        } finally { listener.close() }
    }
}
