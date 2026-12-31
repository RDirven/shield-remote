package nl.shieldremote.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream

class FramingTest {
    private fun bytes(vararg b: Int) = b.map { it.toByte() }.toByteArray()

    @Test fun `leest meerdere berichten achter elkaar`() {
        val input = ByteArrayInputStream(bytes(2, 10, 11, 1, 12))
        assertArrayEquals(bytes(10, 11), Framing.read(input))
        assertArrayEquals(bytes(12), Framing.read(input))
        assertNull(Framing.read(input))
    }

    @Test fun `leest lengte van twee bytes die druppelsgewijs binnenkomt`() {
        val payload = ByteArray(300) { it.toByte() }
        val all = ByteArrayInputStream(bytes(0xAC, 0x02) + payload)
        val slow = object : InputStream() {
            override fun read() = all.read()
            override fun read(b: ByteArray, off: Int, len: Int) = all.read(b, off, 1)
        }
        assertArrayEquals(payload, Framing.read(slow))
    }

    @Test fun `afgebroken bericht is een fout`() {
        assertThrows(EOFException::class.java) { Framing.read(ByteArrayInputStream(bytes(5, 1, 2))) }
        assertThrows(EOFException::class.java) { Framing.read(ByteArrayInputStream(bytes(0x80))) }
    }

    @Test fun `corrupte of enorme lengte is een fout`() {
        assertThrows(IOException::class.java) { Framing.read(ByteArrayInputStream(ByteArray(8) { -1 })) }
        assertThrows(IOException::class.java) { Framing.read(ByteArrayInputStream(bytes(0xFF, 0xFF, 0xFF, 0x7F))) }
    }

    @Test fun `power-toets heeft de verwachte bytes`() {
        // Veld 10 (key_inject), lengte 4: key_code=26, direction=SHORT(3)
        val out = ByteArrayOutputStream().also { Framing.write(it, Commands.key(RemoteKey.POWER)) }
        assertArrayEquals(bytes(6, 0x52, 4, 0x08, 26, 0x10, 3), out.toByteArray())
    }

    @Test fun `package wordt market-link en deep link blijft gelijk`() {
        fun link(s: String) = Commands.launch(s).remoteAppLinkLaunchRequest.appLink
        assertEquals("market://launch?id=com.netflix.ninja", link("com.netflix.ninja"))
        assertEquals("https://www.youtube.com", link("https://www.youtube.com"))
        assertEquals("plex://", link("plex://"))
    }
}
