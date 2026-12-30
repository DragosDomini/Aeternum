package com.example.aeternumportal.ui

import android.content.Context
import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.aeternumportal.ui.theme.*
import kotlin.math.abs

/**
 * Tracks whether a hardware game controller (Xbox, PlayStation, Bluetooth/USB handheld gamepad)
 * is currently connected and returns its display name, or null when none is attached.
 */
@Composable
fun rememberConnectedControllerName(): String? {
    val context = LocalContext.current
    var controllerName by remember { mutableStateOf(findConnectedControllerName()) }

    DisposableEffect(context) {
        val inputManager = context.getSystemService(Context.INPUT_SERVICE) as? InputManager
        val listener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) {
                controllerName = findConnectedControllerName()
            }

            override fun onInputDeviceRemoved(deviceId: Int) {
                controllerName = findConnectedControllerName()
            }

            override fun onInputDeviceChanged(deviceId: Int) {
                controllerName = findConnectedControllerName()
            }
        }
        inputManager?.registerInputDeviceListener(listener, null)
        onDispose { inputManager?.unregisterInputDeviceListener(listener) }
    }

    return controllerName
}

private fun findConnectedControllerName(): String? {
    for (id in InputDevice.getDeviceIds()) {
        val device = InputDevice.getDevice(id) ?: continue
        if (isGameController(device)) {
            return device.name.ifBlank { "Controller" }
        }
    }
    return null
}

fun isGameController(device: InputDevice?): Boolean {
    if (device == null || device.isVirtual) return false
    val sources = device.sources
    val isGamepad = (sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
    val isJoystick = (sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
    return isGamepad || isJoystick
}

/**
 * Translates left analog stick and hat-switch D-pad motion into throttled directional KeyEvent codes
 * so controllers can smoothly navigate grids, rows, and dialogs.
 */
class AnalogNavigationTranslator {
    private var lastKeyCode: Int? = null
    private var lastEmitMillis: Long = 0L

    fun translate(event: MotionEvent, nowMillis: Long = System.currentTimeMillis()): Int? {
        val isJoystick = (event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
        val isDpad = (event.source and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD
        if (!isJoystick && !isDpad) return null
        if (event.action != MotionEvent.ACTION_MOVE) return null

        val axisX = centeredAxis(event, MotionEvent.AXIS_X)
        val axisY = centeredAxis(event, MotionEvent.AXIS_Y)
        val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)

        val x = if (abs(hatX) > abs(axisX)) hatX else axisX
        val y = if (abs(hatY) > abs(axisY)) hatY else axisY

        val threshold = 0.55f
        val nextKey = when {
            abs(x) < threshold && abs(y) < threshold -> null
            abs(x) >= abs(y) -> if (x > 0f) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
            else -> if (y > 0f) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
        }

        if (nextKey == null) {
            lastKeyCode = null
            return null
        }

        val repeatDelayMs = if (nextKey == lastKeyCode) 240L else 0L
        if (nextKey != lastKeyCode || nowMillis - lastEmitMillis >= repeatDelayMs) {
            lastKeyCode = nextKey
            lastEmitMillis = nowMillis
            return nextKey
        }
        return null
    }

    private fun centeredAxis(event: MotionEvent, axis: Int): Float {
        val range = event.device?.getMotionRange(axis, event.source) ?: return 0f
        val value = event.getAxisValue(axis)
        return if (abs(value) > range.flat.coerceAtLeast(0.18f)) value else 0f
    }
}

/**
 * Adds a high-contrast Celestial Gold focus outline when navigated via gamepad or D-pad.
 */
fun Modifier.consoleFocusBorder(
    shape: Shape,
    focusedColor: Color = CelestialGold,
    unfocusedColor: Color = Color.Transparent,
    onFocusChange: ((Boolean) -> Unit)? = null
): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    this
        .onFocusChanged { state ->
            focused = state.isFocused || state.hasFocus
            onFocusChange?.invoke(focused)
        }
        .border(
            width = if (focused) 2.5.dp else 0.dp,
            color = if (focused) focusedColor else unfocusedColor,
            shape = shape
        )
}

/**
 * Compact console legend bar rendered along the bottom edge in landscape mode.
 * Shows clear button prompts for Xbox/handheld controllers and stays unobtrusive.
 */
@Composable
fun ConsoleControllerHintBar(
    currentDestination: String,
    hasFocusedGame: Boolean,
    isDialogOpen: Boolean,
    canReturnToAeternum: Boolean,
    controllerConnected: Boolean,
    modifier: Modifier = Modifier
) {
    val hints = remember(currentDestination, hasFocusedGame, isDialogOpen, canReturnToAeternum) {
        when {
            isDialogOpen -> listOf(
                "A" to "Enter Portal",
                "X" to "Pin / Unpin",
                "Y" to "Open in Steam",
                "B" to "Close"
            )
            currentDestination == ConsoleTab.HOME.id -> buildList {
                if (hasFocusedGame) {
                    add("A" to "Enter Portal")
                    add("Y" to "Game Card")
                }
                add("X" to "Library")
                add("LB / RB" to "Tabs")
                add("B" to if (canReturnToAeternum) "Aeternum" else "Back")
            }
            else -> listOf(
                "A" to "Select",
                "LB / RB" to "Tabs",
                "B" to "Portal Hub"
            )
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(DeepBlack.copy(alpha = 0.78f))
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom
                )
            )
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .testTag("console_controller_hint_bar"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            hints.forEach { (glyph, label) ->
                ControllerGlyphChip(glyph = glyph, label = label)
            }
        }

        if (controllerConnected) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Gamepad,
                    contentDescription = "Controller Connected",
                    tint = CelestialGold,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "PAD READY",
                    style = MaterialTheme.typography.labelSmall,
                    color = CelestialGold,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp
                )
            }
        }
    }
}

@Composable
private fun ControllerGlyphChip(glyph: String, label: String) {
    val badgeShape = if (glyph.length <= 2) CircleShape else RoundedCornerShape(6.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Surface(
            shape = badgeShape,
            color = Charcoal,
            border = BorderStroke(1.dp, Silver.copy(alpha = 0.55f))
        ) {
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 20.dp, minHeight = 18.dp)
                    .padding(horizontal = if (glyph.length <= 2) 4.dp else 6.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = glyph,
                    style = MaterialTheme.typography.labelSmall,
                    color = PureWhite,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Silver,
            fontSize = 11.sp
        )
    }
}
