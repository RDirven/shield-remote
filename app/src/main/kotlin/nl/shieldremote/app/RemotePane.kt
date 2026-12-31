package nl.shieldremote.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.shieldremote.protocol.KeyPress
import nl.shieldremote.protocol.RemoteKey
import kotlin.math.abs
import kotlin.math.hypot

private val RowHeight = 60.dp
private val Gap = 12.dp
private val SideWidth = 72.dp

@Composable
fun RemotePane(ui: UiState, model: MainViewModel, onKeyboard: () -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        // Opengeklapt is er veel breedte maar weinig hoogte: volume en afspelen gaan dan naast de D-pad.
        // Op een smal scherm wordt dat krap, dus daar pas als het onder elkaar echt niet meer past.
        val sideways = maxHeight < (if (maxWidth >= 400.dp) 560.dp else 470.dp) && maxWidth >= 340.dp
        val rows = if (sideways) 2 else 4
        val width = minOf(maxWidth, 460.dp) - 40.dp - if (sideways) (SideWidth + Gap) * 2 else 8.dp
        val dpad = minOf(width, maxHeight - (RowHeight + Gap) * rows - 16.dp, 340.dp).coerceAtLeast(minOf(width, 170.dp))
        val on = ui.connected
        Column(
            Modifier.widthIn(max = 460.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(Gap),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                PowerKey(ui, model, Modifier.weight(1f).height(RowHeight))
                RemoteButton(
                    "Toetsenbord", Icons.Rounded.Keyboard, on, Modifier.weight(1f).height(RowHeight),
                    highlight = ui.shieldState.wantsText, text = "Typen", onKey = onKeyboard,
                )
            }
            if (sideways) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.size(SideWidth, dpad), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val part = Modifier.fillMaxWidth().weight(1f)
                        VolumeUpKey(on, model, part)
                        MuteKey(ui, model, part, showLevel = false)
                        VolumeDownKey(on, model, part)
                    }
                    DPad(dpad, on, model::key)
                    Column(Modifier.size(SideWidth, dpad), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val part = Modifier.fillMaxWidth().weight(1f)
                        ForwardKey(on, model, part)
                        PlayKey(on, model, part)
                        RewindKey(on, model, part)
                    }
                }
            } else {
                DPad(dpad, on, model::key)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                val part = Modifier.weight(1f).height(RowHeight)
                Key("Terug", Icons.AutoMirrored.Rounded.ArrowBack, RemoteKey.BACK, on, model, part, text = "Terug")
                Key("Home", Icons.Rounded.Home, RemoteKey.HOME, on, model, part, text = "Home")
            }
            if (!sideways) {
                Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                    val part = Modifier.weight(1f).height(RowHeight)
                    RewindKey(on, model, part)
                    PlayKey(on, model, Modifier.weight(1.4f).height(RowHeight))
                    ForwardKey(on, model, part)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                    val part = Modifier.weight(1f).height(RowHeight)
                    VolumeDownKey(on, model, part)
                    MuteKey(ui, model, Modifier.weight(1.4f).height(RowHeight), showLevel = true)
                    VolumeUpKey(on, model, part)
                }
            }
        }
    }
}

@Composable
private fun RewindKey(on: Boolean, model: MainViewModel, modifier: Modifier) =
    Key("Terugspoelen", Icons.Rounded.FastRewind, RemoteKey.REWIND, on, model, modifier, repeat = true)

@Composable
private fun ForwardKey(on: Boolean, model: MainViewModel, modifier: Modifier) =
    Key("Vooruitspoelen", Icons.Rounded.FastForward, RemoteKey.FAST_FORWARD, on, model, modifier, repeat = true)

@Composable
private fun VolumeUpKey(on: Boolean, model: MainViewModel, modifier: Modifier) =
    Key("Harder", Icons.AutoMirrored.Rounded.VolumeUp, RemoteKey.VOLUME_UP, on, model, modifier, repeat = true)

@Composable
private fun VolumeDownKey(on: Boolean, model: MainViewModel, modifier: Modifier) =
    Key("Zachter", Icons.AutoMirrored.Rounded.VolumeDown, RemoteKey.VOLUME_DOWN, on, model, modifier, repeat = true)

@Composable
private fun PlayKey(on: Boolean, model: MainViewModel, modifier: Modifier) =
    RemoteButton("Afspelen of pauzeren", null, on, modifier, onKey = { model.key(RemoteKey.PLAY_PAUSE) }) {
        Row {
            Icon(Icons.Rounded.PlayArrow, null, Modifier.size(26.dp))
            Icon(Icons.Rounded.Pause, null, Modifier.size(24.dp))
        }
    }

@Composable
private fun MuteKey(ui: UiState, model: MainViewModel, modifier: Modifier, showLevel: Boolean) {
    val volume = ui.shieldState.volume?.takeIf { it.max > 0 }
    val muted = volume?.muted == true
    RemoteButton(
        label = if (muted) "Geluid aan" else "Dempen",
        icon = Icons.AutoMirrored.Rounded.VolumeOff,
        enabled = ui.connected,
        modifier = modifier,
        highlight = muted,
        text = volume?.takeIf { showLevel }?.let { "${it.level}/${it.max}" },
        onKey = { model.key(RemoteKey.MUTE) },
    )
}

@Composable
private fun Key(
    label: String,
    icon: ImageVector,
    key: RemoteKey,
    enabled: Boolean,
    model: MainViewModel,
    modifier: Modifier,
    repeat: Boolean = false,
    text: String? = null,
) = RemoteButton(label, icon, enabled, modifier, repeat = repeat, text = text, onKey = { model.key(key) })

@Composable
private fun RemoteButton(
    label: String,
    icon: ImageVector?,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    repeat: Boolean = false,
    highlight: Boolean = false,
    text: String? = null,
    onKey: () -> Unit,
    content: @Composable () -> Unit = {},
) {
    var pressed by remember { mutableStateOf(false) }
    val background by animateColorAsState(
        when {
            pressed -> Palette.cardPressed
            highlight -> Color(0xFF2B3D26)
            else -> Palette.card
        },
        label = "achtergrond",
    )
    val scale by animateFloatAsState(if (pressed) 0.95f else 1f, label = "schaal")
    val color = when {
        !enabled -> Palette.muted.copy(alpha = 0.4f)
        highlight -> Palette.accent
        else -> Palette.text
    }
    Row(
        modifier
            .scale(scale)
            .clip(RoundedCornerShape(22.dp))
            .background(background)
            .border(1.dp, if (highlight) Palette.accent.copy(alpha = 0.6f) else Palette.outline, RoundedCornerShape(22.dp))
            .remoteKey(label, enabled, repeat, { pressed = it }, onKey),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides color) {
            icon?.let { Icon(it, null, Modifier.size(26.dp)) }
            content()
            text?.let { Text(it, style = MaterialTheme.typography.titleMedium, maxLines = 1) }
        }
    }
}

@Composable
private fun PowerKey(ui: UiState, model: MainViewModel, modifier: Modifier) {
    val isOn = ui.shieldState.isOn
    val enabled = ui.connected && isOn != null && !ui.powerBusy
    val background by animateColorAsState(if (isOn == true) Palette.accent else Palette.card, label = "power")
    val color = when {
        isOn == true -> Palette.onAccent
        isOn == null -> Palette.muted.copy(alpha = 0.5f)
        else -> Palette.text
    }
    val status = when {
        isOn == null -> "Onbekend"
        isOn -> "Aan"
        else -> "Uit"
    }
    Row(
        modifier
            .clip(RoundedCornerShape(22.dp))
            .background(background)
            .border(1.dp, Palette.outline, RoundedCornerShape(22.dp))
            .remoteKey(if (isOn == true) "Shield staat aan, zet uit" else "Shield staat $status, zet aan", enabled, onKey = model::power),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (ui.powerBusy) {
            CircularProgressIndicator(Modifier.size(24.dp), color = color, strokeWidth = 3.dp)
        } else {
            Icon(Icons.Rounded.PowerSettingsNew, null, Modifier.size(26.dp), tint = color)
        }
        Text(status, color = color, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** Ronde D-pad. De plek van de vinger bepaalt de toets; er zijn dus geen dode hoeken. */
@Composable
private fun DPad(diameter: Dp, enabled: Boolean, onKey: (RemoteKey, KeyPress) -> Unit) {
    val haptics = LocalHapticFeedback.current
    val send by rememberUpdatedState(onKey)
    var active by remember { mutableStateOf<RemoteKey?>(null) }
    val arrow = if (enabled) Palette.text else Palette.muted.copy(alpha = 0.35f)
    Box(
        Modifier
            .size(diameter)
            .semantics {
                contentDescription = "Richtingsknoppen"
                if (enabled) {
                    customActions = listOf(
                        "OK" to RemoteKey.OK, "Omhoog" to RemoteKey.UP, "Omlaag" to RemoteKey.DOWN,
                        "Links" to RemoteKey.LEFT, "Rechts" to RemoteKey.RIGHT,
                    ).map { (label, key) -> CustomAccessibilityAction(label) { send(key, KeyPress.TAP); true } }
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val position = awaitFirstDown().position
                    val x = position.x - size.width / 2f
                    val y = position.y - size.height / 2f
                    val distance = hypot(x, y) / (size.width / 2f)
                    val key = when {
                        distance > 1.05f -> return@awaitEachGesture
                        distance < CENTER_FRACTION -> RemoteKey.OK
                        abs(x) > abs(y) -> if (x > 0) RemoteKey.RIGHT else RemoteKey.LEFT
                        else -> if (y > 0) RemoteKey.DOWN else RemoteKey.UP
                    }
                    active = key
                    haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
                    try {
                        if (key == RemoteKey.OK) {
                            // Vasthouden opent op de tv vaak een menu; daarom hier een echte lange druk.
                            val released = withTimeoutOrNull(FIRST_REPEAT_MS) { waitForUpOrCancellation(); true }
                            if (released == true) {
                                send(key, KeyPress.TAP)
                            } else {
                                send(key, KeyPress.HOLD)
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                try {
                                    waitForUpOrCancellation()
                                } finally {
                                    send(key, KeyPress.RELEASE)
                                }
                            }
                        } else {
                            send(key, KeyPress.TAP)
                            var wait = FIRST_REPEAT_MS
                            while (withTimeoutOrNull(wait) { waitForUpOrCancellation(); true } == null) {
                                haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                                send(key, KeyPress.TAP)
                                wait = NEXT_REPEAT_MS
                            }
                        }
                    } finally {
                        active = null
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2
            drawCircle(Brush.verticalGradient(listOf(Color(0xFF29322C), Color(0xFF151A17))), r)
            val start = when (active) {
                RemoteKey.RIGHT -> -45f
                RemoteKey.DOWN -> 45f
                RemoteKey.LEFT -> 135f
                RemoteKey.UP -> 225f
                else -> null
            }
            if (start != null) {
                drawArc(
                    Brush.radialGradient(listOf(Palette.accent.copy(alpha = 0.1f), Palette.accent.copy(alpha = 0.45f)), center, r),
                    start, 90f, useCenter = true, topLeft = Offset(center.x - r, center.y - r), size = Size(2 * r, 2 * r),
                )
            }
            drawCircle(Color.White.copy(alpha = 0.08f), r - 1.dp.toPx(), style = Stroke(1.5.dp.toPx()))
            val inner = r * CENTER_FRACTION
            drawCircle(Color(0xFF0D110E), inner + 5.dp.toPx())
            drawCircle(
                if (active == RemoteKey.OK) {
                    Brush.verticalGradient(listOf(Palette.accent, Color(0xFF6DB83B)))
                } else {
                    Brush.verticalGradient(listOf(Color(0xFF38443C), Color(0xFF222A25)), center.y - inner, center.y + inner)
                },
                inner,
            )
        }
        Text("OK", color = if (active == RemoteKey.OK) Palette.onAccent else arrow, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        val distance = diameter * 0.36f
        val iconSize = diameter * 0.17f
        Icon(Icons.Rounded.KeyboardArrowUp, null, Modifier.offset(y = -distance).size(iconSize), tint = arrow)
        Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.offset(y = distance).size(iconSize), tint = arrow)
        @Suppress("DEPRECATION") // links en rechts mogen bij RTL juist niet omdraaien
        Icon(Icons.Rounded.KeyboardArrowLeft, null, Modifier.offset(x = -distance).size(iconSize), tint = arrow)
        @Suppress("DEPRECATION")
        Icon(Icons.Rounded.KeyboardArrowRight, null, Modifier.offset(x = distance).size(iconSize), tint = arrow)
    }
}

private const val CENTER_FRACTION = 0.42f
