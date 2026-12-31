package nl.shieldremote.app

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

object Palette {
    val accent = Color(0xFF9BE564)
    val onAccent = Color(0xFF10260A)
    val card = Color(0xFF1B211D)
    val cardPressed = Color(0xFF2C3A2F)
    val outline = Color(0xFF2E3831)
    val text = Color(0xFFEEF3EE)
    val muted = Color(0xFFA3AFA6)
    val warn = Color(0xFFFFC857)
    val error = Color(0xFFFF9B8F)
}

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Palette.accent,
        onPrimary = Palette.onAccent,
        secondaryContainer = Color(0xFF2B3D26),
        onSecondaryContainer = Palette.accent,
        background = Color(0xFF0A0D0B),
        surface = Color(0xFF0A0D0B),
        surfaceContainerLow = Color(0xFF151A17),
        surfaceContainer = Color(0xFF151A17),
        surfaceContainerHigh = Color(0xFF1B211D),
        surfaceContainerHighest = Color(0xFF252D28),
        onBackground = Palette.text,
        onSurface = Palette.text,
        onSurfaceVariant = Palette.muted,
        outline = Color(0xFF4A574E),
        outlineVariant = Palette.outline,
        error = Palette.error,
    ),
    shapes = Shapes(
        medium = RoundedCornerShape(18.dp),
        large = RoundedCornerShape(24.dp),
        extraLarge = RoundedCornerShape(32.dp),
    ),
    content = content,
)

/** Donkere achtergrond met een zachte gloed bovenin. */
@Composable
fun Backdrop(content: @Composable BoxScope.() -> Unit) = Box(
    Modifier
        .fillMaxSize()
        .background(Brush.verticalGradient(listOf(Color(0xFF111713), Color(0xFF080A09))))
        .drawBehind {
            drawRect(
                Brush.radialGradient(
                    listOf(Palette.accent.copy(alpha = 0.13f), Color.Transparent),
                    center = Offset(size.width * 0.5f, 0f),
                    radius = size.minDimension * 0.9f,
                ),
            )
        },
) {
    CompositionLocalProvider(LocalContentColor provides Palette.text) { content() }
}

/**
 * Knop die reageert bij het indrukken in plaats van het loslaten, met trilling. Met [repeat] herhaalt
 * hij zolang je hem vasthoudt.
 */
@Composable
fun Modifier.remoteKey(
    label: String,
    enabled: Boolean,
    repeat: Boolean = false,
    onPressedChange: (Boolean) -> Unit = {},
    onKey: () -> Unit,
): Modifier {
    val haptics = LocalHapticFeedback.current
    val key by rememberUpdatedState(onKey)
    val pressedChange by rememberUpdatedState(onPressedChange)
    return this
        .semantics(mergeDescendants = true) {
            role = Role.Button
            contentDescription = label
            if (enabled) onClick { key(); true } else disabled()
        }
        .pointerInput(enabled, repeat) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                awaitFirstDown()
                pressedChange(true)
                try {
                    haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
                    key()
                    var wait = if (repeat) FIRST_REPEAT_MS else Long.MAX_VALUE
                    while (withTimeoutOrNull(wait) { waitForUpOrCancellation(); true } == null) {
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                        key()
                        wait = NEXT_REPEAT_MS
                    }
                } finally {
                    pressedChange(false)
                }
            }
        }
}

const val FIRST_REPEAT_MS = 400L
const val NEXT_REPEAT_MS = 110L
