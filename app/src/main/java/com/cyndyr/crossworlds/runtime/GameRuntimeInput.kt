
package com.cyndyr.crossworlds.runtime

import android.content.Context
import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import net.perfectdreams.butterscotch.android.ButterscotchRenderController

/**
 * Converts Android input into the keyboard, mouse and gamepad
 * input conventions expected by Butterscotch.
 */
internal object GameRuntimeInput {

    private var controller: ButterscotchRenderController? = null

    private val gamepadSlots = mutableMapOf<Int, Int>()
    private val lock = Any()
    private var inputManager: InputManager? = null
    private var deviceListener: InputManager.InputDeviceListener? = null
    private var onPhysicalControllerStateChanged: ((Boolean, List<String>) -> Unit)? = null

    var turboEnabled: Boolean = false
    var turboRateHz: Int = 12

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val physicalTurboRunnables = mutableMapOf<Pair<Int, Int>, Runnable>()
    private val physicalTurboState = mutableMapOf<Pair<Int, Int>, Boolean>()

    fun attach(renderController: ButterscotchRenderController) {
        synchronized(lock) {
            controller = renderController
            gamepadSlots.clear()
        }
    }

    fun detach() {
        stopAllPhysicalTurbo()
        unregisterDeviceListener()
        synchronized(lock) {
            gamepadSlots.clear()
            controller = null
        }
    }

    private fun startPhysicalTurbo(slot: Int, button: Int, target: ButterscotchRenderController) {
        val key = slot to button
        stopPhysicalTurbo(slot, button, target)
        val intervalMs = (1000L / (turboRateHz.coerceIn(4, 30) * 2)).coerceAtLeast(16L)
        physicalTurboState[key] = true
        target.gamepadButton(slot, button, true)
        val runnable = object : Runnable {
            override fun run() {
                val currentController = controller ?: return
                if (!turboEnabled || !physicalTurboRunnables.containsKey(key)) return
                val down = !(physicalTurboState[key] ?: false)
                physicalTurboState[key] = down
                currentController.gamepadButton(slot, button, down)
                mainHandler.postDelayed(this, intervalMs)
            }
        }
        physicalTurboRunnables[key] = runnable
        mainHandler.postDelayed(runnable, intervalMs)
    }

    private fun stopPhysicalTurbo(slot: Int, button: Int, target: ButterscotchRenderController) {
        val key = slot to button
        physicalTurboRunnables.remove(key)?.let { mainHandler.removeCallbacks(it) }
        if (physicalTurboState.remove(key) == true) {
            target.gamepadButton(slot, button, false)
        }
    }

    fun stopAllPhysicalTurbo() {
        physicalTurboRunnables.keys.toList().forEach { (slot, button) ->
            controller?.let { target ->
                stopPhysicalTurbo(slot, button, target)
            }
        }
        physicalTurboRunnables.clear()
        physicalTurboState.clear()
    }

    /**
     * Registers a real Android InputManager listener to detect physical Bluetooth/USB
     * controllers while excluding virtual devices, keyboards, touchscreens, and sensors.
     */
    fun registerDeviceListener(
        context: Context,
        onChanged: (hasPhysicalGamepad: Boolean, names: List<String>) -> Unit
    ) {
        unregisterDeviceListener()
        val im = context.getSystemService(Context.INPUT_SERVICE) as? InputManager ?: return
        inputManager = im
        onPhysicalControllerStateChanged = onChanged

        val listener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) = notifyPhysicalControllers()
            override fun onInputDeviceRemoved(deviceId: Int) {
                synchronized(lock) {
                    val slot = gamepadSlots.remove(deviceId)
                    if (slot != null) {
                        controller?.gamepadDisconnected(slot)
                        physicalTurboRunnables.keys.filter { it.first == slot }.forEach { (s, b) ->
                            controller?.let { stopPhysicalTurbo(s, b, it) }
                        }
                    }
                }
                notifyPhysicalControllers()
            }
            override fun onInputDeviceChanged(deviceId: Int) = notifyPhysicalControllers()
        }
        deviceListener = listener
        im.registerInputDeviceListener(listener, null)
        notifyPhysicalControllers()
    }

    fun unregisterDeviceListener() {
        deviceListener?.let { listener ->
            inputManager?.unregisterInputDeviceListener(listener)
        }
        deviceListener = null
        inputManager = null
        onPhysicalControllerStateChanged = null
    }

    fun connectedPhysicalGamepads(): List<InputDevice> {
        return InputDevice.getDeviceIds()
            .asSequence()
            .mapNotNull { InputDevice.getDevice(it) }
            .filter { isPhysicalGamepad(it) }
            .toList()
    }

    private fun isPhysicalGamepad(device: InputDevice): Boolean {
        if (device.isVirtual) return false
        val sources = device.sources
        val hasGamepad = (sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
        val hasJoystick = (sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
        return hasGamepad || hasJoystick
    }

    private fun notifyPhysicalControllers() {
        val names = connectedPhysicalGamepads().map { it.name.ifBlank { "Gamepad" } }
        onPhysicalControllerStateChanged?.invoke(names.isNotEmpty(), names)
    }

    fun handleTouchEvent(event: MotionEvent): Boolean {
        val target = controller ?: return false

        val metrics = event.viewDisplayMetrics()

        val width = metrics.first.coerceAtLeast(1)
        val height = metrics.second.coerceAtLeast(1)

        val x = (event.rawX / width).coerceIn(0f, 1f)
        val y = (event.rawY / height).coerceIn(0f, 1f)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.actionIndex == 0) {
                    target.cursorPosition(x, y)
                    target.mouseButton(0, true)
                }
            }

            MotionEvent.ACTION_MOVE -> {
                target.cursorPosition(x, y)
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_POINTER_UP,
            MotionEvent.ACTION_CANCEL -> {
                target.cursorPosition(x, y)
                target.mouseButton(0, false)
            }
        }

        return true
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        val target = controller ?: return false

        if (event.isFromSource(InputDevice.SOURCE_GAMEPAD) ||
            event.isFromSource(InputDevice.SOURCE_JOYSTICK)
        ) {
            return handleGamepadKey(event, target)
        }

        val mappedKey = mapAndroidKey(event.keyCode) ?: return false

        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                target.keyDown(mappedKey)

                if (event.repeatCount == 0) {
                    val character = event.unicodeChar
                    if (character > 0) {
                        target.character(character)
                    }
                }
            }

            KeyEvent.ACTION_UP -> {
                target.keyUp(mappedKey)
            }

            else -> return false
        }

        return true
    }

    fun handleGenericMotionEvent(event: MotionEvent): Boolean {
        val target = controller ?: return false

        if (event.source and InputDevice.SOURCE_CLASS_JOYSTICK == 0) {
            return false
        }

        val device = event.device ?: return false
        val slot = getOrCreateGamepad(device.id, device.name, target)

        // Left and right analog sticks (support both Z/RZ and RX/RY right-stick conventions).
        val rx = event.getAxisValue(MotionEvent.AXIS_Z).takeIf { kotlin.math.abs(it) > 0.01f }
            ?: event.getAxisValue(MotionEvent.AXIS_RX)
        val ry = event.getAxisValue(MotionEvent.AXIS_RZ).takeIf { kotlin.math.abs(it) > 0.01f }
            ?: event.getAxisValue(MotionEvent.AXIS_RY)
        target.gamepadAxis(slot, 0, event.getAxisValue(MotionEvent.AXIS_X))
        target.gamepadAxis(slot, 1, event.getAxisValue(MotionEvent.AXIS_Y))
        target.gamepadAxis(slot, 2, rx)
        target.gamepadAxis(slot, 3, ry)

        // D-pad hat axes are buttons, not native analog axes.
        val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)

        target.gamepadButton(slot, 14, hatX < -0.5f)
        target.gamepadButton(slot, 15, hatX > 0.5f)
        target.gamepadButton(slot, 12, hatY < -0.5f)
        target.gamepadButton(slot, 13, hatY > 0.5f)

        return true
    }

    private fun handleGamepadKey(
        event: KeyEvent,
        target: ButterscotchRenderController
    ): Boolean {
        val device = event.device ?: return false
        val slot = getOrCreateGamepad(device.id, device.name, target)

        val button = when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> 0
            KeyEvent.KEYCODE_BUTTON_B -> 1
            KeyEvent.KEYCODE_BUTTON_X -> 2
            KeyEvent.KEYCODE_BUTTON_Y -> 3
            KeyEvent.KEYCODE_BUTTON_L1 -> 4
            KeyEvent.KEYCODE_BUTTON_R1 -> 5
            KeyEvent.KEYCODE_BUTTON_SELECT -> 8
            KeyEvent.KEYCODE_BUTTON_START -> 9
            KeyEvent.KEYCODE_BUTTON_THUMBL -> 10
            KeyEvent.KEYCODE_BUTTON_THUMBR -> 11
            KeyEvent.KEYCODE_DPAD_UP -> 12
            KeyEvent.KEYCODE_DPAD_DOWN -> 13
            KeyEvent.KEYCODE_DPAD_LEFT -> 14
            KeyEvent.KEYCODE_DPAD_RIGHT -> 15
            KeyEvent.KEYCODE_BUTTON_MODE -> 16
            else -> return false
        }

        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount > 0) return true
                if (turboEnabled && (button == 0 || button == 1 || button == 2 || button == 3)) {
                    startPhysicalTurbo(slot, button, target)
                } else {
                    target.gamepadButton(slot, button, true)
                }
            }

            KeyEvent.ACTION_UP -> {
                stopPhysicalTurbo(slot, button, target)
                target.gamepadButton(slot, button, false)
            }

            else -> return false
        }

        return true
    }

    private fun getOrCreateGamepad(
        androidDeviceId: Int,
        name: String?,
        target: ButterscotchRenderController
    ): Int {
        synchronized(lock) {
            val existing = gamepadSlots[androidDeviceId]
            if (existing != null) return existing

            val used = gamepadSlots.values.toSet()
            val available = (0 until 16).firstOrNull { it !in used }
                ?: return 0

            gamepadSlots[androidDeviceId] = available
            target.gamepadConnected(available, name)

            return available
        }
    }

    /**
     * Convert Android key codes to GameMaker virtual key codes.
     */
    private fun mapAndroidKey(androidKey: Int): Int? {
        return when (androidKey) {
            KeyEvent.KEYCODE_DEL -> 8
            KeyEvent.KEYCODE_TAB -> 9
            KeyEvent.KEYCODE_ENTER -> 13
            KeyEvent.KEYCODE_SHIFT_LEFT,
            KeyEvent.KEYCODE_SHIFT_RIGHT -> 16
            KeyEvent.KEYCODE_CTRL_LEFT,
            KeyEvent.KEYCODE_CTRL_RIGHT -> 17
            KeyEvent.KEYCODE_ALT_LEFT,
            KeyEvent.KEYCODE_ALT_RIGHT -> 18
            KeyEvent.KEYCODE_SPACE -> 32
            KeyEvent.KEYCODE_PAGE_UP -> 33
            KeyEvent.KEYCODE_PAGE_DOWN -> 34
            KeyEvent.KEYCODE_MOVE_END -> 35
            KeyEvent.KEYCODE_MOVE_HOME -> 36
            KeyEvent.KEYCODE_DPAD_LEFT -> 37
            KeyEvent.KEYCODE_DPAD_UP -> 38
            KeyEvent.KEYCODE_DPAD_RIGHT -> 39
            KeyEvent.KEYCODE_DPAD_DOWN -> 40
            KeyEvent.KEYCODE_INSERT -> 45
            KeyEvent.KEYCODE_FORWARD_DEL -> 46
            KeyEvent.KEYCODE_ESCAPE -> 27

            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 ->
                48 + androidKey - KeyEvent.KEYCODE_0

            in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z ->
                65 + androidKey - KeyEvent.KEYCODE_A

            in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 ->
                112 + androidKey - KeyEvent.KEYCODE_F1

            else -> null
        }
    }

    /**
     * Read the current display dimensions without requiring an Activity reference.
     */
    private fun MotionEvent.viewDisplayMetrics(): Pair<Int, Int> {
        val display = android.content.res.Resources.getSystem().displayMetrics
        return Pair(display.widthPixels, display.heightPixels)
    }
}

