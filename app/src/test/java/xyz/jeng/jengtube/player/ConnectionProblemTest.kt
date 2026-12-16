package xyz.jeng.jengtube.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ProtocolException
import java.net.UnknownHostException

class ConnectionProblemTest {
    @Test
    fun droppedConnectionsAreRetried() {
        assertTrue(isDroppedConnection(ProtocolException("unexpected end of stream")))
        assertTrue(isDroppedConnection(RuntimeException(UnknownHostException("www.youtube.com"))))
    }

    @Test
    fun otherFailuresAreNot() {
        assertFalse(isDroppedConnection(IllegalStateException("Download failed: HTTP 404")))
        assertFalse(isDroppedConnection(IOException("No space left on device")))
    }
}
