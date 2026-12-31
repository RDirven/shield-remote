package nl.shieldremote.protocol

import com.google.protobuf.MessageLite
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Elk bericht wordt voorafgegaan door zijn lengte als protobuf-varint. */
internal object Framing {
    /** Ruim boven elk normaal bericht; beschermt tegen een corrupte lengte. */
    const val MAX_MESSAGE_SIZE = 1 shl 20

    /** Leest één bericht, of null als de verbinding netjes tussen twee berichten is gesloten. */
    fun read(input: InputStream): ByteArray? {
        var length = 0L
        var shift = 0
        while (true) {
            val b = input.read()
            if (b < 0) {
                if (shift == 0) return null
                throw EOFException("Verbinding verbroken in berichtlengte")
            }
            length = length or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) break
            shift += 7
            if (shift > 28) throw IOException("Ongeldige berichtlengte")
        }
        if (length > MAX_MESSAGE_SIZE) throw IOException("Bericht te groot: $length bytes")
        val data = ByteArray(length.toInt())
        var offset = 0
        while (offset < data.size) {
            val n = input.read(data, offset, data.size - offset)
            if (n < 0) throw EOFException("Verbinding verbroken midden in een bericht")
            offset += n
        }
        return data
    }

    fun write(output: OutputStream, message: MessageLite) {
        // Eerst naar geheugen: lengte en inhoud gaan zo in één keer de deur uit.
        val buffer = java.io.ByteArrayOutputStream(message.serializedSize + 5)
        message.writeDelimitedTo(buffer)
        output.write(buffer.toByteArray())
        output.flush()
    }
}
