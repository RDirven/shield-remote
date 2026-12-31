package nl.shieldremote.app

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun AppsPane(ui: UiState, model: MainViewModel, modifier: Modifier = Modifier) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    val apps = ui.shield?.apps.orEmpty()
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Apps", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            TextButton(onClick = { editing = !editing }) { Text(if (editing) "Klaar" else "Aanpassen") }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(140.dp),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f),
        ) {
            itemsIndexed(apps, key = { _, app -> app.id }) { index, app ->
                AppTile(
                    app = app,
                    active = ui.shieldState.isOn != false && ui.shieldState.currentApp in app.packages,
                    launching = ui.launching == app.id,
                    enabled = ui.connected,
                    editing = editing,
                    canMoveBack = index > 0,
                    canMoveOn = index < apps.lastIndex,
                    onLaunch = { model.launchApp(app) },
                    onEdit = { editing = true },
                    onRemove = { model.removeApp(app) },
                    onMove = { model.moveApp(app, it) },
                    modifier = Modifier.animateItem(),
                )
            }
            item(key = "+") { AddTile { adding = true } }
        }
    }
    if (adding) AddAppSheet(ui, model) { adding = false }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppTile(
    app: TvApp,
    active: Boolean,
    launching: Boolean,
    enabled: Boolean,
    editing: Boolean,
    canMoveBack: Boolean,
    canMoveOn: Boolean,
    onLaunch: () -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
    onMove: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val shape = RoundedCornerShape(22.dp)
    val base = Color(app.color)
    Box(
        modifier
            .height(88.dp)
            .alpha(if (enabled || editing) 1f else 0.45f)
            .clip(shape)
            .background(Brush.linearGradient(listOf(lerp(base, Color.White, 0.08f), lerp(base, Color.Black, 0.45f))))
            .border(if (active) 2.5.dp else 1.dp, if (active) Palette.accent else Color.White.copy(alpha = 0.1f), shape)
            .combinedClickable(
                enabled = enabled || editing,
                onClickLabel = if (editing) null else "Start ${app.name}",
                onLongClickLabel = "Apps aanpassen",
                onLongClick = onEdit,
                onClick = {
                    if (!editing) {
                        haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
                        onLaunch()
                    }
                },
            ),
    ) {
        Text(
            app.name,
            Modifier.align(if (editing) Alignment.TopStart else Alignment.Center).padding(start = 12.dp, end = 12.dp, top = if (editing) 12.dp else 0.dp),
            color = Color.White,
            fontSize = if (editing) 15.sp else 18.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (active && !editing) {
            Text(
                "Actief",
                Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                color = Palette.accent,
                style = MaterialTheme.typography.labelMedium,
            )
        }
        if (launching) CircularProgressIndicator(Modifier.align(Alignment.TopEnd).padding(10.dp).size(18.dp), color = Color.White, strokeWidth = 2.dp)
        if (editing) {
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                IconButton({ onMove(-1) }, enabled = canMoveBack) { Icon(Icons.Rounded.ChevronLeft, "${app.name} naar voren") }
                IconButton(onRemove) { Icon(Icons.Rounded.Close, "${app.name} verwijderen") }
                IconButton({ onMove(1) }, enabled = canMoveOn) { Icon(Icons.Rounded.ChevronRight, "${app.name} naar achteren") }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AddTile(onClick: () -> Unit) = Column(
    Modifier
        .height(88.dp)
        .clip(RoundedCornerShape(22.dp))
        .border(1.dp, Palette.outline, RoundedCornerShape(22.dp))
        .combinedClickable(onClick = onClick),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
) {
    Icon(Icons.Rounded.Add, null, tint = Palette.accent)
    Text("App toevoegen", color = Palette.muted, style = MaterialTheme.typography.labelLarge)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun AddAppSheet(ui: UiState, model: MainViewModel, onClose: () -> Unit) {
    val present = ui.shield?.apps.orEmpty().map { it.id }.toSet()
    val current = ui.shieldState.currentApp?.takeIf { pkg -> ui.shield?.apps.orEmpty().none { pkg in it.packages } }
    var name by rememberSaveable { mutableStateOf("") }
    var target by rememberSaveable { mutableStateOf("") }
    val clean = target.trim()
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item { Text("App toevoegen", style = MaterialTheme.typography.headlineSmall) }
            items(AppCatalog.all.filter { it.id !in present }, key = { it.id }) { app ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).combinedClickable { model.addApp(app) }.heightIn(min = 56.dp).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(Modifier.size(28.dp).clip(CircleShape).background(Color(app.color)))
                    Text(app.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Icon(Icons.Rounded.Add, null, tint = Palette.accent)
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 16.dp)) {
                    Text("Andere app", style = MaterialTheme.typography.titleMedium)
                    if (current != null) {
                        TextButton(onClick = { target = current }) { Text("Neem de app over die nu op de tv staat\n$current") }
                    } else {
                        Text("Tip: open de app op de tv en kom hier terug, dan kun je hem overnemen.", color = Palette.muted)
                    }
                    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Naam") }, singleLine = true)
                    OutlinedTextField(
                        target, { target = it }, Modifier.fillMaxWidth(),
                        label = { Text("Package-naam of link") },
                        placeholder = { Text("com.voorbeeld.app of https://…") },
                        isError = clean.isNotEmpty() && !isLaunchable(clean),
                        singleLine = true,
                    )
                    Button(
                        onClick = {
                            model.addApp(AppCatalog.byPackage(clean) ?: AppCatalog.custom(name.trim(), clean))
                            onClose()
                        },
                        enabled = name.isNotBlank() && isLaunchable(clean),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    ) { Text("Toevoegen") }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}
