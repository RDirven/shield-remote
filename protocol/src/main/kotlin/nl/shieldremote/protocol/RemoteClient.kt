package nl.shieldremote.protocol

import com.google.protobuf.InvalidProtocolBufferException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nl.shieldremote.protocol.wire.RemoteProto.RemoteMessage
import java.io.IOException
import java.net.Socket

data class ShieldTarget(val host: String, val fingerprint: String?, val port: Int = 6466)

sealed interface ConnectionState {
    data object Disconnected : ConnectionState

    /** [lastError] is gevuld als een eerdere poging mislukte en we het opnieuw proberen. */
    data class Connecting(val lastError: ShieldException? = null) : ConnectionState
    data class Connected(val fingerprint: String) : ConnectionState

    /** Opnieuw proberen heeft geen zin zonder actie van de gebruiker. */
    data class Failed(val error: ShieldException) : ConnectionState
}

enum class CommandResult {
    /** De Shield meldde zelf de gewenste toestand. */
    CONFIRMED,

    /** Er hoefde niets verstuurd te worden. */
    ALREADY_DONE,

    /** Verstuurd, maar de Shield meldde de gewenste toestand niet op tijd. */
    NOT_CONFIRMED,

    /** Er is niets verstuurd: geen verbinding, status onbekend of vorige opdracht loopt nog. */
    NOT_SENT,
}

sealed interface LaunchResult {
    /** De Shield meldt de app als actief; [link] is de methode die werkte. */
    data class Started(val link: String) : LaunchResult
    data object NotConfirmed : LaunchResult
    data object NotSent : LaunchResult
}

/** Houdt de verbinding met één Shield in stand en stuurt opdrachten. */
class RemoteClient(private val scope: CoroutineScope, private val identity: ClientIdentity) {
    private val _connection = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connection: StateFlow<ConnectionState> = _connection.asStateFlow()

    private val _state = MutableStateFlow(ShieldState())
    val state: StateFlow<ShieldState> = _state.asStateFlow()

    private val powerLock = Mutex()
    private var job: Job? = null

    /**
     * Hoort bij precies één verbinding. Zo kan een opdracht (zoals power) nooit blijven liggen en pas
     * na opnieuw verbinden aankomen.
     */
    @Volatile private var outgoing: Channel<RemoteMessage>? = null
    @Volatile private var handler: RemoteMessageHandler? = null

    @Synchronized
    fun connect(target: ShieldTarget) {
        val previous = job
        previous?.cancel()
        job = scope.launch {
            previous?.cancelAndJoin()
            keepConnected(target)
        }
    }

    @Synchronized
    fun disconnect() {
        val previous = job ?: return
        previous.cancel()
        job = scope.launch {
            previous.cancelAndJoin()
            _connection.value = ConnectionState.Disconnected
        }
    }

    fun sendKey(key: RemoteKey, press: KeyPress = KeyPress.TAP): Boolean = send(Commands.key(key, press))

    /** Power is een schakelaar: alleen versturen als de gemelde status afwijkt van wat gevraagd is. */
    suspend fun setPower(on: Boolean): CommandResult {
        // Een tweede tik terwijl de Shield nog reageert zou hem weer terugschakelen.
        if (!powerLock.tryLock()) return CommandResult.NOT_SENT
        try {
            val current = _state.value.isOn ?: return CommandResult.NOT_SENT
            if (current == on) return CommandResult.ALREADY_DONE
            if (!sendKey(RemoteKey.POWER)) return CommandResult.NOT_SENT
            return awaitState(POWER_TIMEOUT_MS) { it.isOn == on }
        } finally {
            powerLock.unlock()
        }
    }

    /**
     * Probeert [links] op volgorde tot de Shield één van [packages] als actieve app meldt. Meerdere
     * pogingen zijn nodig omdat niet elke app op elke Shield op dezelfde manier te starten is.
     */
    suspend fun launchApp(links: List<String>, packages: Set<String>): LaunchResult {
        for (link in links) {
            if (!send(Commands.launch(link))) return LaunchResult.NotSent
            if (packages.isEmpty()) return LaunchResult.NotConfirmed // niets om mee te vergelijken
            if (awaitState(LAUNCH_TIMEOUT_MS) { it.currentApp in packages } == CommandResult.CONFIRMED) {
                return LaunchResult.Started(link)
            }
        }
        return LaunchResult.NotConfirmed
    }

    /** Verstuurt een link zonder op het resultaat te wachten. */
    fun openLink(link: String): Boolean = send(Commands.launch(link))

    /** Werkt alleen als op de tv een tekstveld actief is; de Shield meldt niet of het gelukt is. */
    fun sendText(text: String): Boolean {
        val current = handler ?: return false
        return text.isNotEmpty() && send(current.text(text))
    }

    private suspend fun awaitState(timeoutMs: Long, reached: (ShieldState) -> Boolean): CommandResult =
        if (withTimeoutOrNull(timeoutMs) { state.first(reached) } != null) {
            CommandResult.CONFIRMED
        } else {
            CommandResult.NOT_CONFIRMED
        }

    private fun send(message: RemoteMessage): Boolean = outgoing?.trySend(message)?.isSuccess == true

    private suspend fun keepConnected(target: ShieldTarget) {
        var current = target
        var lastError: ShieldException? = null
        var retryDelay = FIRST_RETRY_MS
        while (true) {
            _connection.value = ConnectionState.Connecting(lastError)
            try {
                runConnection(current) { fingerprint ->
                    current = current.copy(fingerprint = fingerprint)
                    retryDelay = FIRST_RETRY_MS
                    _connection.value = ConnectionState.Connected(fingerprint)
                }
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                lastError = classify(e)
                if (lastError is ShieldException.NotPaired || lastError is ShieldException.WrongDevice) {
                    _connection.value = ConnectionState.Failed(lastError)
                    return
                }
            }
            _connection.value = ConnectionState.Connecting(lastError)
            delay(retryDelay)
            retryDelay = (retryDelay * 2).coerceAtMost(MAX_RETRY_MS)
        }
    }

    private suspend fun runConnection(target: ShieldTarget, onReady: (String) -> Unit): Unit = withContext(Dispatchers.IO) {
        var raw: Socket? = null
        val closeLock = Any()
        var closed = false
        val close = {
            synchronized(closeLock) {
                closed = true
                runCatching { raw?.close() }
            }
            Unit
        }
        closeOnCancel(close) {
            coroutineScope {
                val queue = Channel<RemoteMessage>(Channel.UNLIMITED)
                var ready = false
                try {
                    val socket = ShieldTls.connect(target.host, target.port, identity, target.fingerprint) {
                        synchronized(closeLock) {
                            raw = it
                            if (closed) it.close()
                        }
                    }
                    // De Shield pingt elke 5 seconden; blijft het zo lang stil, dan is de verbinding dood.
                    socket.soTimeout = IDLE_TIMEOUT_MS
                    val fingerprint = ShieldTls.peerCertificate(socket).keyFingerprint()
                    launch { for (message in queue) Framing.write(socket.outputStream, message) }

                    val handler = RemoteMessageHandler()
                    this@RemoteClient.handler = handler
                    while (true) {
                        val bytes = Framing.read(socket.inputStream)
                            ?: throw ShieldException.ConnectionLost("De Shield sloot de verbinding")
                        val message = try {
                            RemoteMessage.parseFrom(bytes)
                        } catch (_: InvalidProtocolBufferException) {
                            continue // onbekend bericht: de stroom zelf is nog intact
                        }
                        handler.handle(message)?.let(queue::trySend)
                        _state.value = handler.state
                        if (!ready && message.hasRemoteStart()) {
                            ready = true
                            outgoing = queue
                            onReady(fingerprint)
                        }
                    }
                } catch (e: IOException) {
                    val error = classify(e)
                    throw if (!ready && error is ShieldException.ConnectionLost) {
                        ShieldException.ClosedEarly(error)
                    } else {
                        error
                    }
                } finally {
                    outgoing = null
                    handler = null
                    // Oude status nooit gebruiken voor een aan/uit-beslissing.
                    _state.value = ShieldState()
                    close()
                    queue.cancel()
                }
            }
        }
    }

    private companion object {
        const val IDLE_TIMEOUT_MS = 16_000
        const val POWER_TIMEOUT_MS = 10_000L
        const val LAUNCH_TIMEOUT_MS = 5_000L
        const val FIRST_RETRY_MS = 500L
        const val MAX_RETRY_MS = 10_000L
    }
}
