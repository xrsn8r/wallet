package app.wallet

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Runs against a real Seanime server. Skipped unless SEANIME_TEST_URL is set, e.g.
 *   SEANIME_TEST_URL=http://127.0.0.1:43211 SEANIME_TEST_PASSWORD=secret ./gradlew testDebugUnitTest
 */
class SeanimeClientLiveTest {
    private val url = System.getenv("SEANIME_TEST_URL").orEmpty()
    private val password = System.getenv("SEANIME_TEST_PASSWORD").orEmpty()

    @Test
    fun hashMatchesSeanime() {
        // sha256("password") — same value the Seanime web login sends
        assertEquals(
            "5e884898da28047151d0e56f8dc6292773603d0d6aabbdd62a11ef721d1542d8",
            SeanimeClient.sha256Hex("password"),
        )
    }

    @Test
    fun wrongPasswordIsRejected() = runBlocking {
        assumeTrue(url.isNotBlank())
        val c = SeanimeClient(url, SeanimeClient.sha256Hex("definitely-wrong"))
        val e = runCatching { c.connect() }.exceptionOrNull()
        println("wrong password -> $e")
        assertTrue(e?.message.orEmpty().contains("Wrong password"))
    }

    @Test
    fun loginWebsocketAndClientIdentity() = runBlocking {
        assumeTrue(url.isNotBlank())
        val c = SeanimeClient(url, SeanimeClient.sha256Hex(password))
        val report = c.connect()
        println("connect -> $report")
        println("websocket client id -> ${c.clientId}")
        assertNotNull("websocket gave no client id (${c.webSocketError})", c.clientId)
        assertEquals("server must see the same client id on HTTP calls", c.clientId, c.serverSeenClientId())
        println("collection -> ${c.getCollection().size} shows")
        c.close()
    }
}
