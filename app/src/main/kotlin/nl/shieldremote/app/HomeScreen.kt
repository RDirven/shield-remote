package nl.shieldremote.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import nl.shieldremote.protocol.ConnectionState
import nl.shieldremote.protocol.RemoteKey
import nl.shieldremote.protocol.ShieldException

@Composable
fun HomeScreen(ui: UiState, model: MainViewModel) = Backdrop {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var typing by rememberSaveable { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val wide = maxWidth >= 600.dp
        Column {
            ShieldBar(ui, model) { settings = true }
            StatusLine(ui, model)
            UpdateBanner(ui, model)
            if (wide) {
                Row(Modifier.weight(1f)) {
                    RemotePane(ui, model, { typing = true }, Modifier.weight(1f))
                    AppsPane(ui, model, Modifier.weight(1f))
                }
            } else {
                Box(Modifier.weight(1f)) {
                    if (tab == 0) RemotePane(ui, model, { typing = true }) else AppsPane(ui, model)
                }
                TabBar(tab) { tab = it }
            }
        }
        MessageBar(ui, model, Modifier.align(Alignment.TopCenter).padding(top = 60.dp, start = 16.dp, end = 16.dp))
    }
    if (settings) SettingsSheet(ui, model) { settings = false }
    if (typing) KeyboardSheet(ui, model) { typing = false }
}

@Composable
private fun ShieldBar(ui: UiState, model: MainViewModel, onSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ui.shields.forEach { shield ->
                val selected = shield.fingerprint == ui.selected
                Row(
                    Modifier
                        .height(48.dp)
                        .clip(CircleShape)
                        .background(if (selected) Color(0xFF2B3D26) else Palette.card)
                        .border(1.dp, if (selected) Palette.accent.copy(alpha = 0.7f) else Palette.outline, CircleShape)
                        .selectable(selected, role = Role.Tab) { model.select(shield.fingerprint) }
                        .padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (selected) Box(Modifier.size(10.dp).clip(CircleShape).background(ui.connection.color()))
                    Text(
                        shield.name,
                        color = if (selected) Palette.text else Palette.muted,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1,
                    )
                }
            }
        }
        IconButton(onSettings) { Icon(Icons.Rounded.Settings, "Instellingen", tint = Palette.muted) }
    }
}

private fun ConnectionState.color() = when (this) {
    is ConnectionState.Connected -> Palette.accent
    is ConnectionState.Connecting -> Palette.warn
    else -> Palette.error
}

@Composable
private fun StatusLine(ui: UiState, model: MainViewModel) {
    val connection = ui.connection
    val error: ShieldException? = when (connection) {
        is ConnectionState.Connecting -> connection.lastError
        is ConnectionState.Failed -> connection.error
        else -> null
    }
    val app = ui.shieldState.currentApp?.let { AppCatalog.byPackage(it)?.name ?: ui.shield?.apps?.find { a -> it in a.packages }?.name }
    val text = when {
        connection is ConnectionState.Connected && ui.shieldState.isOn == false -> "Verbonden · in stand-by"
        connection is ConnectionState.Connected -> "Verbonden" + (app?.let { " · $it" } ?: "")
        error != null -> error.explain()
        connection is ConnectionState.Connecting -> "Verbinden…"
        else -> "Niet verbonden"
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), color = if (error != null) Palette.error else Palette.muted, style = MaterialTheme.typography.bodyMedium)
        when {
            error is ShieldException.NotPaired || error is ShieldException.ClosedEarly ->
                TextButton(onClick = { ui.shield?.let { model.openPairing(); model.startPairing(it.host, it.name) } }) { Text("Koppelen") }
            connection is ConnectionState.Failed || error is ShieldException.Unreachable ->
                TextButton(onClick = model::connect) { Text("Opnieuw") }
        }
    }
}

@Composable
private fun TabBar(tab: Int, onTab: (Int) -> Unit) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp).clip(RoundedCornerShape(24.dp)).background(Palette.card).padding(5.dp),
    horizontalArrangement = Arrangement.spacedBy(5.dp),
) {
    listOf("Bediening" to Icons.Rounded.Gamepad, "Apps" to Icons.Rounded.Apps).forEachIndexed { index, (label, icon) ->
        TabItem(label, icon, tab == index, Modifier.weight(1f)) { onTab(index) }
    }
}

@Composable
private fun TabItem(label: String, icon: ImageVector, selected: Boolean, modifier: Modifier, onClick: () -> Unit) = Row(
    modifier
        .height(52.dp)
        .clip(RoundedCornerShape(20.dp))
        .background(if (selected) Palette.accent else Color.Transparent)
        .selectable(selected, role = Role.Tab, onClick = onClick),
    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    verticalAlignment = Alignment.CenterVertically,
) {
    val color = if (selected) Palette.onAccent else Palette.muted
    Icon(icon, null, tint = color)
    Text(label, color = color, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun MessageBar(ui: UiState, model: MainViewModel, modifier: Modifier) {
    // Tijdens het wegfaden is de melding al null; toon dan nog de laatste.
    var last by remember { mutableStateOf(Message("")) }
    LaunchedEffect(ui.message) { ui.message?.let { last = it } }
    val shown = ui.message ?: last
    AnimatedVisibility(ui.message != null, modifier, enter = fadeIn(), exit = fadeOut()) {
        Row(
            Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF303B34))
                .clickable(onClickLabel = "Sluiten", onClick = model::dismissMessage)
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(shown.text, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge)
            shown.storeApp?.let { app -> TextButton(onClick = { model.openInStore(app) }) { Text("Play Store") } }
        }
    }
}

@Composable
private fun UpdateBanner(ui: UiState, model: MainViewModel) {
    val update = ui.update
    val show = update is UpdateState.Available || update is UpdateState.Downloading || update == UpdateState.Installing ||
        (update is UpdateState.Failed && update.release != null)
    if (show) {
        UpdateCard(ui, model, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    }
}

@Composable
private fun UpdateCard(ui: UiState, model: MainViewModel, modifier: Modifier = Modifier) = Column(
    modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Palette.card).padding(horizontal = 16.dp, vertical = 8.dp),
) {
    @Composable
    fun line(text: String, button: String? = null, onClick: () -> Unit = {}) =
        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f))
            button?.let { TextButton(onClick) { Text(it) } }
        }
    when (val update = ui.update) {
        UpdateState.Idle -> line("Versie ${BuildConfig.VERSION_NAME}", "Zoek naar updates") { model.checkForUpdate() }
        UpdateState.Checking -> line("Zoeken naar updates…")
        UpdateState.UpToDate -> line("Je hebt de nieuwste versie (${BuildConfig.VERSION_NAME})", "Opnieuw") { model.checkForUpdate() }
        is UpdateState.Available -> line("Versie ${update.release.version} is beschikbaar", "Bijwerken", model::installUpdate)
        is UpdateState.Downloading -> {
            line("Downloaden… ${update.percent}%")
            LinearProgressIndicator({ update.percent / 100f }, Modifier.fillMaxWidth())
        }
        UpdateState.Installing -> line("Installeren… De app sluit daarna even. Open hem dan opnieuw.")
        is UpdateState.Failed -> line("Bijwerken lukte niet: ${update.message}", "Opnieuw", model::installUpdate)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(ui: UiState, model: MainViewModel, onClose: () -> Unit) {
    val shield = ui.shield
    var name by rememberSaveable(shield?.fingerprint) { mutableStateOf(shield?.name.orEmpty()) }
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Instellingen", style = MaterialTheme.typography.headlineSmall)
            if (shield != null) {
                OutlinedTextField(
                    name, { name = it.take(24) }, Modifier.fillMaxWidth(),
                    label = { Text("Naam van deze Shield") },
                    supportingText = { Text(listOfNotNull(ui.shieldState.model, shield.host).joinToString(" · ")) },
                    singleLine = true,
                    trailingIcon = {
                        if (name.isNotBlank() && name.trim() != shield.name) TextButton({ model.rename(name) }) { Text("Bewaar") }
                    },
                )
                TextButton(onClick = { confirmRemove = true }) { Text("${shield.name} verwijderen", color = Palette.error) }
            }
            FilledTonalButton(
                onClick = { onClose(); model.openPairing() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) {
                Icon(Icons.Rounded.Add, null)
                Text("  Nog een Shield koppelen")
            }
            HorizontalDivider()
            UpdateCard(ui, model)
        }
    }
    if (confirmRemove && shield != null) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("${shield.name} verwijderen?") },
            text = { Text("De app vergeet deze Shield en zijn app-indeling. Je kunt hem later opnieuw koppelen.") },
            confirmButton = { TextButton({ confirmRemove = false; onClose(); model.removeShield() }) { Text("Verwijderen", color = Palette.error) } },
            dismissButton = { TextButton({ confirmRemove = false }) { Text("Annuleren") } },
        )
    }
}

/** Een vast venster boven het toetsenbord; een bottom sheet belandt daar soms buiten beeld. */
@Composable
private fun KeyboardSheet(ui: UiState, model: MainViewModel, onClose: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    fun send() {
        if (text.isNotEmpty() && model.sendText(text)) text = ""
    }
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onClose() } }.safeDrawingPadding(), contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier
                    .padding(12.dp)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(Color(0xFF1B211D))
                    .pointerInput(Unit) { detectTapGestures { } } // tikken op het venster sluit het niet
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Typen op de tv", style = MaterialTheme.typography.titleLarge)
                Text(
                    if (ui.shieldState.wantsText) "Er staat een tekstveld klaar op de tv." else "Kies eerst een zoek- of tekstveld op de tv.",
                    color = if (ui.shieldState.wantsText) Palette.accent else Palette.muted,
                )
                OutlinedTextField(
                    text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus),
                    label = { Text("Tekst") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SheetKey("Wissen op de tv", Icons.AutoMirrored.Rounded.Backspace, ui.connected, true) { model.key(RemoteKey.BACKSPACE) }
                    SheetKey("Enter op de tv", Icons.AutoMirrored.Rounded.KeyboardReturn, ui.connected, false) { model.key(RemoteKey.ENTER) }
                    Button(::send, Modifier.weight(1f).height(56.dp), enabled = ui.connected && text.isNotEmpty()) {
                        Text("Verstuur", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
}

@Composable
private fun SheetKey(label: String, icon: ImageVector, enabled: Boolean, repeat: Boolean, onKey: () -> Unit) = Box(
    Modifier.size(width = 72.dp, height = 56.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFF2A332D)).remoteKey(label, enabled, repeat, onKey = onKey),
    contentAlignment = Alignment.Center,
) { Icon(icon, null, tint = if (enabled) Palette.text else Palette.muted) }
