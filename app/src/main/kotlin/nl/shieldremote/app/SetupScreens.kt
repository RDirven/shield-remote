package nl.shieldremote.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
private fun Page(content: @Composable ColumnScope.() -> Unit) = Backdrop {
    Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

@Composable
private fun Title(text: String) = Text(text, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)

@Composable
private fun ErrorText(text: String?) {
    if (text != null) Text(text, color = Palette.error, style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun MainButton(text: String, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 64.dp), enabled, shape = MaterialTheme.shapes.large) { Text(text, fontSize = 18.sp) }

@Composable
fun LoadingScreen() = Backdrop { CircularProgressIndicator(Modifier.align(Alignment.Center)) }

@Composable
fun PermissionScreen(denied: Boolean, onRequest: () -> Unit, onSettings: () -> Unit) = Page {
    Title("Toegang tot je netwerk")
    Text("Om je Shield te vinden en te bedienen heeft de app toegang nodig tot apparaten op je wifi-netwerk.")
    MainButton("Toegang geven", onClick = onRequest)
    if (denied) {
        ErrorText("Zonder deze toegang werkt de app niet. Verschijnt er geen vraag meer, zet de toegang dan aan in de instellingen.")
        TextButton(onClick = onSettings) { Text("Instellingen openen") }
    }
}

@Composable
fun PairingScreen(ui: UiState, model: MainViewModel) = Page {
    BackHandler(enabled = ui.shields.isNotEmpty() || ui.pairing != PairingStep.CHOOSE, onBack = model::pairingBack)
    when (ui.pairing) {
        PairingStep.CONTACTING -> {
            Title("Contact maken…")
            CircularProgressIndicator()
            TextButton(onClick = model::pairingBack) { Text("Annuleren") }
        }
        PairingStep.ENTER_CODE, PairingStep.CHECKING -> EnterCode(ui, model)
        PairingStep.NAME -> NameShield(ui, model)
        else -> ChooseShield(ui, model)
    }
}

@Composable
private fun ChooseShield(ui: UiState, model: MainViewModel) {
    var ip by rememberSaveable { mutableStateOf("") }
    Title("Shield koppelen")
    Text("Zet de Shield en de tv aan, zodat je straks de code kunt zien.", color = Palette.muted)
    ErrorText(ui.pairingError)
    Text("Gevonden op je netwerk", style = MaterialTheme.typography.titleMedium)
    if (ui.found.isEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            Text("Zoeken…")
        }
    }
    ui.found.forEach { found ->
        val known = ui.shields.find { it.host == found.host }
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Palette.card)
                .border(1.dp, Palette.outline, RoundedCornerShape(22.dp))
                .clickable { model.startPairing(found.host, found.name) }
                .padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(Icons.Rounded.Tv, null, tint = Palette.accent)
            Column {
                Text(found.name, style = MaterialTheme.typography.titleMedium)
                Text(found.host + (known?.let { " · al gekoppeld als ${it.name}" } ?: ""), color = Palette.muted)
            }
        }
    }
    Text("Of vul het IP-adres in", style = MaterialTheme.typography.titleMedium)
    OutlinedTextField(
        value = ip,
        onValueChange = { ip = it.replace(',', '.') },
        label = { Text("IP-adres") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { model.startPairing(ip) }),
        modifier = Modifier.fillMaxWidth(),
    )
    FilledTonalButton(
        onClick = { model.startPairing(ip) },
        enabled = ip.isNotBlank(),
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) { Text("Koppel met dit adres") }
    if (ui.shields.isNotEmpty()) TextButton(onClick = model::pairingBack) { Text("Annuleren") }
}

@Composable
private fun EnterCode(ui: UiState, model: MainViewModel) {
    var code by rememberSaveable { mutableStateOf("") }
    val checking = ui.pairing == PairingStep.CHECKING
    val ready = code.length == 6 && !checking
    Title("Code op de tv")
    Text("Typ de 6 tekens die nu op de tv staan.", color = Palette.muted)
    ErrorText(ui.pairingError)
    OutlinedTextField(
        value = code,
        onValueChange = { input -> code = input.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }.take(6) },
        label = { Text("Koppelcode") },
        singleLine = true,
        enabled = !checking,
        textStyle = MaterialTheme.typography.headlineMedium.copy(letterSpacing = 6.sp),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { if (ready) model.submitCode(code) }),
        modifier = Modifier.fillMaxWidth(),
    )
    MainButton(if (checking) "Controleren…" else "Koppelen", ready) { model.submitCode(code) }
    TextButton(onClick = model::pairingBack) { Text("Annuleren") }
}

@Composable
private fun NameShield(ui: UiState, model: MainViewModel) {
    var name by rememberSaveable { mutableStateOf(ui.pairingName) }
    Title("Gekoppeld!")
    Text("Hoe wil je deze Shield noemen?", color = Palette.muted)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Woonkamer", "Slaapkamer").forEach { FilterChip(name == it, { name = it }, { Text(it) }) }
    }
    OutlinedTextField(
        name, { name = it.take(24) }, Modifier.fillMaxWidth(),
        label = { Text("Naam") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (name.isNotBlank()) model.finishPairing(name) }),
    )
    MainButton("Klaar", name.isNotBlank()) { model.finishPairing(name) }
}
