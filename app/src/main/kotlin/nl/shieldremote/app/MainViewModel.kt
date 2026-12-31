package nl.shieldremote.app

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nl.shieldremote.protocol.ClientIdentity
import nl.shieldremote.protocol.CommandResult
import nl.shieldremote.protocol.ConnectionState
import nl.shieldremote.protocol.KeyPress
import nl.shieldremote.protocol.LaunchResult
import nl.shieldremote.protocol.PairingSession
import nl.shieldremote.protocol.RemoteClient
import nl.shieldremote.protocol.RemoteKey
import nl.shieldremote.protocol.ShieldException
import nl.shieldremote.protocol.ShieldProbe
import nl.shieldremote.protocol.ShieldState
import nl.shieldremote.protocol.ShieldTarget
import java.io.IOException

enum class PairingStep { CHOOSE, CONTACTING, ENTER_CODE, CHECKING, NAME }

data class Message(val text: String, val storeApp: TvApp? = null)

data class UiState(
    val loading: Boolean = true,
    val shields: List<SavedShield> = emptyList(),
    val selected: String? = null,
    /** Null: het koppelscherm is dicht. */
    val pairing: PairingStep? = null,
    val pairingError: String? = null,
    val pairingName: String = "",
    val found: List<FoundShield> = emptyList(),
    val connection: ConnectionState = ConnectionState.Disconnected,
    val shieldState: ShieldState = ShieldState(),
    val powerBusy: Boolean = false,
    /** De app die nu gestart wordt. */
    val launching: String? = null,
    val message: Message? = null,
    val update: UpdateState = UpdateState.Idle,
) {
    val shield: SavedShield? get() = shields.find { it.fingerprint == selected }
    val connected: Boolean get() = connection is ConnectionState.Connected
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val storage = Storage(app)
    private val finder = ShieldFinder(app)
    private val updater = Updater(app)
    private lateinit var identity: ClientIdentity
    private lateinit var client: RemoteClient

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private var visible = false
    private var stopJob: Job? = null
    private var searchJob: Job? = null
    private var recoverJob: Job? = null
    private var pairingJob: Job? = null
    private var commandJob: Job? = null
    private var messageJob: Job? = null
    private var installJob: Job? = null
    private var session: PairingSession? = null
    private var pairingHost = ""

    init {
        viewModelScope.launch {
            withContext(Dispatchers.Default) { identity = storage.loadOrCreateIdentity() }
            client = RemoteClient(viewModelScope, identity)
            launch { client.state.collect { s -> _ui.update { it.copy(shieldState = s) } } }
            launch {
                client.connection.collect { c ->
                    _ui.update { it.copy(connection = c) }
                    if (c is ConnectionState.Connected) recoverJob?.cancel() else recoverIfMoved(c)
                }
            }
            val shields = storage.shields
            val selected = (shields.find { it.fingerprint == storage.selected } ?: shields.firstOrNull())?.fingerprint
            _ui.update {
                it.copy(
                    loading = false,
                    shields = shields,
                    selected = selected,
                    pairing = if (shields.isEmpty()) PairingStep.CHOOSE else null,
                )
            }
            if (visible) resume()
        }
    }

    // --- Zichtbaar en verbinden ---

    /** De app is zichtbaar en mag het lokale netwerk gebruiken. */
    fun onVisible() {
        visible = true
        stopJob?.cancel()
        if (!_ui.value.loading) resume()
    }

    fun onHidden() {
        visible = false
        searchJob?.cancel()
        recoverJob?.cancel()
        // Kort wachten, zodat in- of uitklappen en even wisselen van app de verbinding niet verbreekt.
        stopJob = viewModelScope.launch {
            delay(5_000)
            if (!_ui.value.loading) client.disconnect()
        }
    }

    private fun resume() {
        val state = _ui.value
        if (state.pairing != null) startSearch()
        if (state.connection == ConnectionState.Disconnected || state.connection is ConnectionState.Failed) connect()
        if (state.update == UpdateState.Installing) giveUpInstallLater()
        if (System.currentTimeMillis() - storage.lastUpdateCheck > UPDATE_INTERVAL_MS) checkForUpdate(quiet = true)
    }

    fun connect() {
        val shield = _ui.value.shield ?: return client.disconnect()
        client.connect(ShieldTarget(shield.host, shield.fingerprint))
    }

    fun select(fingerprint: String) {
        if (fingerprint == _ui.value.selected && _ui.value.connected) return
        commandJob?.cancel()
        recoverJob?.cancel()
        storage.selected = fingerprint
        _ui.update { it.copy(selected = fingerprint, message = null) }
        connect()
    }

    /** Onbereikbaar of een vreemd apparaat op dit adres: mogelijk kreeg de Shield een nieuw IP-adres. */
    private fun recoverIfMoved(connection: ConnectionState) {
        val error = when (connection) {
            is ConnectionState.Connecting -> connection.lastError
            is ConnectionState.Failed -> connection.error
            else -> null
        }
        if (error !is ShieldException.Unreachable && error !is ShieldException.WrongDevice) return
        val shield = _ui.value.shield ?: return
        if (!visible || recoverJob?.isActive == true) return
        recoverJob = viewModelScope.launch {
            val tried = mutableSetOf(shield.host)
            withTimeoutOrNull(RECOVER_MS) {
                finder.search().collect { found ->
                    for (candidate in found) {
                        if (!tried.add(candidate.host)) continue
                        if (ShieldProbe.fingerprint(candidate.host, identity) != shield.fingerprint) continue
                        changeShield(shield.fingerprint) { it.copy(host = candidate.host) }
                        if (_ui.value.selected == shield.fingerprint) connect()
                    }
                }
            }
        }
    }

    private fun changeShield(fingerprint: String, change: (SavedShield) -> SavedShield) {
        _ui.update { state -> state.copy(shields = state.shields.map { if (it.fingerprint == fingerprint) change(it) else it }) }
        storage.shields = _ui.value.shields
    }

    fun rename(name: String) {
        val clean = name.trim().ifEmpty { return }
        _ui.value.shield?.let { shield -> changeShield(shield.fingerprint) { it.copy(name = clean) } }
    }

    fun removeShield() {
        val removed = _ui.value.selected ?: return
        val left = _ui.value.shields.filter { it.fingerprint != removed }
        storage.shields = left
        storage.selected = left.firstOrNull()?.fingerprint
        _ui.update { it.copy(shields = left, selected = left.firstOrNull()?.fingerprint) }
        if (left.isEmpty()) openPairing()
        connect()
    }

    // --- Koppelen ---

    fun openPairing() {
        _ui.update { it.copy(pairing = PairingStep.CHOOSE, pairingError = null, found = emptyList()) }
        startSearch()
    }

    /** Eén stap terug; vanuit de keuzelijst sluit het scherm, als er al een Shield is. */
    fun pairingBack() {
        cancelSession()
        val step = _ui.value.pairing
        if (step == PairingStep.CHOOSE || step == PairingStep.NAME) {
            if (_ui.value.shields.isNotEmpty()) closePairing()
        } else {
            _ui.update { it.copy(pairing = PairingStep.CHOOSE, pairingError = null) }
        }
    }

    private fun closePairing() {
        searchJob?.cancel()
        _ui.update { it.copy(pairing = null, pairingError = null) }
    }

    private fun startSearch() {
        searchJob?.cancel()
        searchJob = viewModelScope.launch { finder.search().collect { list -> _ui.update { it.copy(found = list) } } }
    }

    fun startPairing(host: String, name: String = "") {
        val address = host.trim()
        if (!address.matches(Regex("""\d{1,3}(\.\d{1,3}){3}""")) || address.split(".").any { it.toInt() > 255 }) {
            _ui.update { it.copy(pairingError = "Vul een geldig IP-adres in, bijvoorbeeld 192.168.1.20.") }
            return
        }
        cancelSession()
        pairingHost = address
        _ui.update { it.copy(pairing = PairingStep.CONTACTING, pairingError = null, pairingName = name) }
        val current = PairingSession(address, identity, Build.MODEL)
        session = current
        pairingJob = viewModelScope.launch {
            try {
                current.start()
                _ui.update { it.copy(pairing = PairingStep.ENTER_CODE) }
            } catch (e: ShieldException) {
                _ui.update { it.copy(pairing = PairingStep.CHOOSE, pairingError = e.explain()) }
            }
        }
    }

    fun submitCode(code: String) {
        val current = session ?: return
        _ui.update { it.copy(pairing = PairingStep.CHECKING, pairingError = null) }
        pairingJob = viewModelScope.launch {
            try {
                val info = current.finish(code)
                session = null
                current.close()
                val known = _ui.value.shields.find { it.fingerprint == info.fingerprint }
                val name = known?.name ?: _ui.value.pairingName.ifEmpty { info.certificateName.ifEmpty { "Shield" } }
                val shield = known?.copy(host = pairingHost) ?: SavedShield(info.fingerprint, name, pairingHost)
                val shields = _ui.value.shields.filter { it.fingerprint != info.fingerprint } + shield
                storage.shields = shields
                storage.selected = shield.fingerprint
                searchJob?.cancel()
                _ui.update { it.copy(shields = shields, selected = shield.fingerprint, pairing = PairingStep.NAME, pairingName = name) }
                connect()
            } catch (e: ShieldException.InvalidCode) {
                _ui.update { it.copy(pairing = PairingStep.ENTER_CODE, pairingError = e.explain()) }
            } catch (e: ShieldException) {
                _ui.update { it.copy(pairing = PairingStep.CHOOSE, pairingError = e.explain()) }
            }
        }
    }

    fun finishPairing(name: String) {
        rename(name)
        closePairing()
    }

    private fun cancelSession() {
        pairingJob?.cancel()
        session?.close()
        session = null
    }

    // --- Bedienen ---

    fun key(key: RemoteKey, press: KeyPress = KeyPress.TAP) {
        if (!client.sendKey(key, press) && press != KeyPress.RELEASE) show("Niet verstuurd: geen verbinding met de Shield.")
    }

    fun power() {
        val on = _ui.value.shieldState.isOn ?: return
        if (_ui.value.powerBusy) return
        viewModelScope.launch {
            _ui.update { it.copy(powerBusy = true) }
            try {
                when (client.setPower(!on)) {
                    CommandResult.CONFIRMED, CommandResult.ALREADY_DONE -> Unit // de knop toont het al
                    CommandResult.NOT_CONFIRMED -> show("Verstuurd, maar de Shield meldde geen verandering.")
                    CommandResult.NOT_SENT -> show("Niet verstuurd: de status van de Shield is onbekend.")
                }
            } finally {
                _ui.update { it.copy(powerBusy = false) }
            }
        }
    }

    fun sendText(text: String): Boolean = client.sendText(text).also {
        if (!it) show("Niet verstuurd: geen verbinding met de Shield.")
    }

    fun launchApp(app: TvApp) {
        val shield = _ui.value.shield ?: return
        commandJob?.cancel()
        commandJob = viewModelScope.launch {
            _ui.update { it.copy(launching = app.id, message = null) }
            try {
                if (_ui.value.shieldState.isOn == false) {
                    if (client.setPower(true) != CommandResult.CONFIRMED) return@launch show("De Shield ging niet aan.")
                    delay(WAKE_SETTLE_MS)
                }
                val wasActive = _ui.value.shieldState.currentApp in app.packages
                val known = shield.workingLinks[app.id]
                when (val result = client.launchApp((listOfNotNull(known) + app.links).distinct(), app.packages)) {
                    is LaunchResult.Started ->
                        // Was de app al actief, dan bewijst dit niets over de gebruikte methode.
                        if (!wasActive && result.link != known) {
                            changeShield(shield.fingerprint) { it.copy(workingLinks = it.workingLinks + (app.id to result.link)) }
                        }
                    LaunchResult.NotSent -> show("Niet verstuurd: geen verbinding met de Shield.")
                    LaunchResult.NotConfirmed ->
                        if (app.packages.isEmpty()) {
                            show("Link verstuurd. Kijk op de tv of het gelukt is.")
                        } else {
                            show("${app.name} startte niet. Staat de app op deze Shield?", app)
                        }
                }
            } finally {
                // Bij wisselen naar een andere app heeft de volgende opdracht deze waarde al overgenomen.
                _ui.update { if (it.launching == app.id) it.copy(launching = null) else it }
            }
        }
    }

    fun openInStore(app: TvApp) {
        if (client.openLink("https://play.google.com/store/apps/details?id=${app.packages.first()}")) {
            show("Kies op de tv Openen of Installeren.")
        }
    }

    // --- Apps beheren ---

    private fun changeApps(change: (List<TvApp>) -> List<TvApp>) {
        _ui.value.shield?.let { shield -> changeShield(shield.fingerprint) { it.copy(apps = change(it.apps)) } }
    }

    fun addApp(app: TvApp) = changeApps { apps -> if (apps.any { it.id == app.id }) apps else apps + app }

    fun removeApp(app: TvApp) = changeApps { apps -> apps.filter { it.id != app.id } }

    fun moveApp(app: TvApp, by: Int) = changeApps { apps ->
        val from = apps.indexOfFirst { it.id == app.id }
        val to = from + by
        if (from < 0 || to !in apps.indices) apps else apps.toMutableList().apply { add(to, removeAt(from)) }
    }

    // --- Updates ---

    fun checkForUpdate(quiet: Boolean = false) {
        val current = _ui.value.update
        if (current == UpdateState.Checking || current is UpdateState.Downloading || current == UpdateState.Installing) return
        if (!quiet) setUpdate(UpdateState.Checking)
        viewModelScope.launch {
            try {
                val release = updater.check()
                // Is er een update, dan na een herstart meteen opnieuw melden.
                if (release == null) storage.lastUpdateCheck = System.currentTimeMillis()
                setUpdate(if (release != null) UpdateState.Available(release) else if (quiet) UpdateState.Idle else UpdateState.UpToDate)
            } catch (e: IOException) {
                if (!quiet) setUpdate(UpdateState.Failed(readable(e)))
            }
        }
    }

    fun installUpdate() {
        val release = when (val current = _ui.value.update) {
            is UpdateState.Available -> current.release
            is UpdateState.Failed -> current.release ?: return checkForUpdate()
            else -> return
        }
        if (!updater.canInstall()) {
            // Eerst regelen: Android herstart de app soms zodra deze toestemming verandert.
            updater.openInstallPermission()
            return show("Zet 'Toestaan van deze bron' aan en tik daarna nog eens op Bijwerken.")
        }
        setUpdate(UpdateState.Downloading(0))
        installJob = viewModelScope.launch {
            try {
                updater.install(release, { setUpdate(UpdateState.Downloading(it)) }, { setUpdate(UpdateState.Installing) })
            } catch (e: IOException) {
                setUpdate(UpdateState.Failed(readable(e), release))
            } catch (e: SecurityException) {
                setUpdate(UpdateState.Failed("Android staat installeren niet toe", release))
            }
        }
    }

    /** Terug in de app terwijl er nog geïnstalleerd zou worden: de vraag van Android is dan weggetikt. */
    private fun giveUpInstallLater() {
        viewModelScope.launch {
            delay(4_000)
            if (_ui.value.update != UpdateState.Installing) return@launch
            installJob?.cancel()
            setUpdate(UpdateState.Idle)
            checkForUpdate(quiet = true)
        }
    }

    private fun readable(e: IOException) = when (e) {
        is java.net.UnknownHostException, is java.net.SocketTimeoutException, is java.net.ConnectException -> "Geen internetverbinding"
        else -> e.message ?: "Er ging iets mis"
    }

    private fun setUpdate(value: UpdateState) = _ui.update { it.copy(update = value) }

    // --- Meldingen ---

    fun dismissMessage() = _ui.update { it.copy(message = null) }

    private fun show(text: String, storeApp: TvApp? = null) {
        _ui.update { it.copy(message = Message(text, storeApp)) }
        messageJob?.cancel()
        messageJob = viewModelScope.launch {
            delay(if (storeApp != null) 10_000 else 4_000)
            dismissMessage()
        }
    }

    override fun onCleared() {
        session?.close()
    }

    private companion object {
        const val UPDATE_INTERVAL_MS = 6L * 60 * 60 * 1000
        const val RECOVER_MS = 20_000L
        const val WAKE_SETTLE_MS = 1_500L
    }
}

fun ShieldException.explain(): String = when (this) {
    is ShieldException.Unreachable ->
        "Geen contact met de Shield. Zit de telefoon op hetzelfde wifi-netwerk?"
    is ShieldException.ConnectionLost -> "De verbinding met de Shield viel weg."
    is ShieldException.ClosedEarly ->
        "De Shield sluit de verbinding direct. Blijft dit zo, koppel dan opnieuw."
    is ShieldException.NotPaired -> "De Shield herkent deze telefoon niet meer. Koppel opnieuw."
    is ShieldException.WrongDevice ->
        "Op dit adres zit nu een ander apparaat. Ik zoek je Shield op het netwerk."
    is ShieldException.InvalidCode -> "$message. Kijk nog eens op de tv."
    is ShieldException.PairingRejected -> "Koppelen mislukt: $message. Probeer het opnieuw."
}
