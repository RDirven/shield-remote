package nl.shieldremote.protocol

import java.io.EOFException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException

/** Alle fouten die de verbindingslaag naar buiten geeft. De interface maakt er leesbare tekst van. */
sealed class ShieldException(message: String, cause: Throwable? = null) : IOException(message, cause) {
    /** Geen TCP-verbinding: verkeerd adres, ander netwerk, apparaat uit of poort dicht. */
    class Unreachable(cause: Throwable) : ShieldException("Apparaat niet bereikbaar", cause)

    /** Verbinding was er, maar viel weg of het apparaat antwoordde niet meer. */
    class ConnectionLost(message: String, cause: Throwable? = null) : ShieldException(message, cause)

    /**
     * De Shield nam op, maar sloot direct weer. Vaak is dat een geweigerd certificaat waarvan de
     * TLS-melding verloren ging, maar het kan ook een opstartende Shield zijn. Dus: blijven proberen
     * én opnieuw koppelen aanbieden.
     */
    class ClosedEarly(cause: Throwable) : ShieldException("De Shield sloot de verbinding direct", cause)

    /** De Shield accepteert ons certificaat niet: (opnieuw) koppelen is nodig. */
    class NotPaired(cause: Throwable? = null) : ShieldException("Niet gekoppeld", cause)

    /** Op dit adres antwoordt een ander apparaat dan waarmee gekoppeld is. */
    class WrongDevice : ShieldException("Ander apparaat dan verwacht")

    /** De ingevoerde koppelcode klopt niet. */
    class InvalidCode(message: String) : ShieldException(message)

    /** De Shield weigerde het koppelen. */
    class PairingRejected(message: String) : ShieldException(message)
}

/**
 * Een niet-gekoppeld certificaat wordt geweigerd met een TLS-alert. Met TLS 1.3 komt die pas bij het
 * eerste lezen binnen. Een weggevallen verbinding kan óók als SSLException verschijnen; dat mag nooit
 * als "niet gekoppeld" worden uitgelegd.
 */
internal fun classify(e: IOException): ShieldException {
    if (e is ShieldException) return e
    val chain = generateSequence<Throwable>(e) { it.cause }.take(8).toList()
    // Zowel een afgekeurde pin als een geweigerd certificaat komt verpakt in een SSLException.
    chain.firstNotNullOfOrNull { it as? ShieldException }?.let { return it }
    val transportLoss = chain.any {
        val text = it.message.orEmpty()
        it is EOFException || it is SocketException || it is SocketTimeoutException ||
            text.contains("I/O error", ignoreCase = true) ||
            text.contains("connection reset", ignoreCase = true) ||
            text.contains("connection closed", ignoreCase = true) ||
            text.contains("terminated the handshake", ignoreCase = true)
    }
    val alert = chain.any { it is SSLException && it.message.orEmpty().contains("alert", ignoreCase = true) }
    return if (alert && !transportLoss) {
        ShieldException.NotPaired(e)
    } else {
        ShieldException.ConnectionLost(e.message ?: e.javaClass.simpleName, e)
    }
}
