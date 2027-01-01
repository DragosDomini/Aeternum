package com.cyndyr.crossworlds.libretro

import android.content.Context
import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

internal data class ConnectedGamepadInfo(
    val deviceId: Int,
    val name: String,
    val descriptor: String
)

internal data class LibretroInputProfile(
    val id: String,
    val name: String,
    val keyMap: Map<Int, RetroPadButton>,
    val deadzone: Float = LibretroInputManager.DEADZONE
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("deadzone", deadzone.toDouble())
        val mapObj = JSONObject()
        keyMap.forEach { (keyCode, btn) ->
            mapObj.put(keyCode.toString(), btn.name)
        }
        put("keyMap", mapObj)
    }

    companion object {
        fun fromJson(obj: JSONObject): LibretroInputProfile? {
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
            val name = obj.optString("name", id)
            val dz = obj.optDouble("deadzone", LibretroInputManager.DEADZONE.toDouble())
                .toFloat()
                .coerceIn(0.02f, 0.45f)
            val parsedMap = mutableMapOf<Int, RetroPadButton>()
            obj.optJSONObject("keyMap")?.let { km ->
                val keys = km.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val code = k.toIntOrNull() ?: continue
                    val btn = runCatching { RetroPadButton.valueOf(km.optString(k)) }.getOrNull() ?: continue
                    parsedMap[code] = btn
                }
            }
            return LibretroInputProfile(
                id = id,
                name = name,
                keyMap = parsedMap.ifEmpty { LibretroInputManager.defaultKeyMap() },
                deadzone = dz
            )
        }
    }
}

/**
 * Manages physical gamepads (Bluetooth/USB HID), keyboard bindings, touchscreen RetroPad
 * overlay state, deadzone filtering, and persistent customizable Libretro input profiles.
 */
internal class LibretroInputManager(private val context: Context) {

    private val prefs by lazy {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    private val inputManager = context.applicationContext.getSystemService(Context.INPUT_SERVICE) as? InputManager
    private var deviceListener: InputManager.InputDeviceListener? = null

    @Volatile
    private var hardwareButtonsMask: Int = 0

    @Volatile
    private var touchButtonsMask: Int = 0

    @Volatile
    private var leftX: Int = 0

    @Volatile
    private var leftY: Int = 0

    @Volatile
    private var rightX: Int = 0

    @Volatile
    private var rightY: Int = 0

    @Volatile
    private var activeProfile: LibretroInputProfile = loadActiveProfileInternal()

    fun getSavedProfiles(): List<LibretroInputProfile> {
        val raw = prefs.getString(KEY_PROFILES_JSON, null)
        if (raw.isNullOrBlank()) {
            return listOf(defaultProfile())
        }
        return try {
            val arr = JSONArray(raw)
            val out = (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { LibretroInputProfile.fromJson(it) }
            }
            if (out.any { it.id == DEFAULT_PROFILE_ID }) out else listOf(defaultProfile()) + out
        } catch (_: Exception) {
            listOf(defaultProfile())
        }
    }

    fun getActiveProfile(): LibretroInputProfile = activeProfile

    fun setActiveProfile(profileId: String) {
        prefs.edit().putString(KEY_ACTIVE_PROFILE_ID, profileId).apply()
        activeProfile = loadActiveProfileInternal()
    }

    fun saveProfile(profile: LibretroInputProfile) {
        val current = getSavedProfiles().toMutableList()
        val idx = current.indexOfFirst { it.id == profile.id }
        if (idx >= 0) current[idx] = profile else current.add(profile)
        persistProfiles(current)
        if (activeProfile.id == profile.id) {
            activeProfile = profile
        }
    }

    fun bindKeyToButton(profileId: String, keyCode: Int, button: RetroPadButton): LibretroInputProfile {
        val base = getSavedProfiles().firstOrNull { it.id == profileId } ?: defaultProfile()
        val updatedMap = base.keyMap.toMutableMap().apply { put(keyCode, button) }
        val updated = base.copy(keyMap = updatedMap)
        saveProfile(updated)
        return updated
    }

    fun resetActiveProfileToDefaults(): LibretroInputProfile {
        val def = defaultProfile()
        saveProfile(def)
        setActiveProfile(def.id)
        return def
    }

    fun exportProfilesJson(): String {
        val root = JSONObject().apply {
            put("activeProfileId", activeProfile.id)
            val arr = JSONArray()
            getSavedProfiles().forEach { arr.put(it.toJson()) }
            put("profiles", arr)
        }
        return root.toString(2)
    }

    fun importProfilesJson(raw: String): Boolean {
        return try {
            val root = JSONObject(raw)
            val arr = root.optJSONArray("profiles") ?: return false
            val imported = (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { LibretroInputProfile.fromJson(it) }
            }
            if (imported.isEmpty()) return false
            persistProfiles(imported)
            val desiredActive = root.optString("activeProfileId", DEFAULT_PROFILE_ID)
            prefs.edit().putString(KEY_ACTIVE_PROFILE_ID, desiredActive).apply()
            activeProfile = loadActiveProfileInternal()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun loadActiveProfileInternal(): LibretroInputProfile {
        val desiredId = prefs.getString(KEY_ACTIVE_PROFILE_ID, DEFAULT_PROFILE_ID) ?: DEFAULT_PROFILE_ID
        val all = getSavedProfiles()
        return all.firstOrNull { it.id == desiredId } ?: all.first()
    }

    private fun persistProfiles(profiles: List<LibretroInputProfile>) {
        val arr = JSONArray()
        profiles.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_PROFILES_JSON, arr.toString()).apply()
    }

    fun listConnectedGamepads(): List<ConnectedGamepadInfo> {
        val ids = inputManager?.inputDeviceIds ?: return emptyList()
        return ids.toList().mapNotNull { id ->
            val dev = inputManager?.getInputDevice(id) ?: return@mapNotNull null
            val sources = dev.sources
            val isGamepad = (sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
            if (!isGamepad || dev.isVirtual) return@mapNotNull null
            ConnectedGamepadInfo(
                deviceId = dev.id,
                name = dev.name ?: "Controller #$id",
                descriptor = dev.descriptor ?: ""
            )
        }
    }

    fun registerListener(onDevicesChanged: (List<ConnectedGamepadInfo>) -> Unit) {
        val im = inputManager ?: return
        unregisterListener()
        val listener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) = onDevicesChanged(listConnectedGamepads())
            override fun onInputDeviceRemoved(deviceId: Int) = onDevicesChanged(listConnectedGamepads())
            override fun onInputDeviceChanged(deviceId: Int) = onDevicesChanged(listConnectedGamepads())
        }
        deviceListener = listener
        im.registerInputDeviceListener(listener, null)
    }

    fun unregisterListener() {
        val listener = deviceListener ?: return
        runCatching { inputManager?.unregisterInputDeviceListener(listener) }
        deviceListener = null
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        val btn = activeProfile.keyMap[event.keyCode] ?: return false
        val pressed = event.action == KeyEvent.ACTION_DOWN
        if (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP) {
            hardwareButtonsMask = if (pressed) {
                hardwareButtonsMask or btn.bit
            } else {
                hardwareButtonsMask and btn.bit.inv()
            }
            pushSnapshot()
            return true
        }
        return false
    }

    fun handleMotionEvent(event: MotionEvent): Boolean {
        val isJoystick = (event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (event.source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
        if (!isJoystick || event.action != MotionEvent.ACTION_MOVE) return false

        val dz = activeProfile.deadzone
        val rawLx = event.getAxisValue(MotionEvent.AXIS_X)
        val rawLy = event.getAxisValue(MotionEvent.AXIS_Y)
        val rawRx = event.getAxisValue(MotionEvent.AXIS_Z)
        val rawRy = event.getAxisValue(MotionEvent.AXIS_RZ)
        val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        val lTrig = event.getAxisValue(MotionEvent.AXIS_LTRIGGER)
        val rTrig = event.getAxisValue(MotionEvent.AXIS_RTRIGGER)

        leftX = axisToRetro(rawLx, dz)
        leftY = axisToRetro(rawLy, dz)
        rightX = axisToRetro(rawRx, dz)
        rightY = axisToRetro(rawRy, dz)

        var hatMask = hardwareButtonsMask and
            (RetroPadButton.LEFT.bit or RetroPadButton.RIGHT.bit or RetroPadButton.UP.bit or RetroPadButton.DOWN.bit or
                RetroPadButton.L2.bit or RetroPadButton.R2.bit).inv()
        if (hatX < -0.5f) hatMask = hatMask or RetroPadButton.LEFT.bit
        if (hatX > 0.5f) hatMask = hatMask or RetroPadButton.RIGHT.bit
        if (hatY < -0.5f) hatMask = hatMask or RetroPadButton.UP.bit
        if (hatY > 0.5f) hatMask = hatMask or RetroPadButton.DOWN.bit
        if (lTrig > 0.35f) hatMask = hatMask or RetroPadButton.L2.bit
        if (rTrig > 0.35f) hatMask = hatMask or RetroPadButton.R2.bit
        hardwareButtonsMask = hatMask

        pushSnapshot()
        return true
    }

    fun setTouchButton(button: RetroPadButton, pressed: Boolean) {
        touchButtonsMask = if (pressed) {
            touchButtonsMask or button.bit
        } else {
            touchButtonsMask and button.bit.inv()
        }
        pushSnapshot()
    }

    fun clearAll() {
        hardwareButtonsMask = 0
        touchButtonsMask = 0
        leftX = 0
        leftY = 0
        rightX = 0
        rightY = 0
        pushSnapshot()
    }

    fun currentButtonsMask(): Int = hardwareButtonsMask or touchButtonsMask

    fun pushSnapshot() {
        if (!LibretroNativeBridge.isNativeAvailable) return
        LibretroNativeBridge.nativeSetInputState(
            port = 0,
            buttonsMask = currentButtonsMask(),
            leftX = leftX,
            leftY = leftY,
            rightX = rightX,
            rightY = rightY
        )
    }

    companion object {
        const val DEADZONE = 0.12f
        private const val PREFS_NAME = "aeternum_libretro_prefs"
        private const val KEY_PROFILES_JSON = "input_profiles_json"
        private const val KEY_ACTIVE_PROFILE_ID = "active_input_profile_id"
        const val DEFAULT_PROFILE_ID = "retropad_default"

        fun axisToRetro(raw: Float, deadzone: Float = DEADZONE): Int {
            if (abs(raw) < deadzone) return 0
            val clamped = raw.coerceIn(-1f, 1f)
            return (clamped * 32767f).toInt().coerceIn(-32767, 32767)
        }

        fun defaultKeyMap(): Map<Int, RetroPadButton> = mapOf(
            // Standard Android Gamepad
            KeyEvent.KEYCODE_BUTTON_A to RetroPadButton.A,
            KeyEvent.KEYCODE_BUTTON_B to RetroPadButton.B,
            KeyEvent.KEYCODE_BUTTON_X to RetroPadButton.X,
            KeyEvent.KEYCODE_BUTTON_Y to RetroPadButton.Y,
            KeyEvent.KEYCODE_BUTTON_L1 to RetroPadButton.L,
            KeyEvent.KEYCODE_BUTTON_R1 to RetroPadButton.R,
            KeyEvent.KEYCODE_BUTTON_L2 to RetroPadButton.L2,
            KeyEvent.KEYCODE_BUTTON_R2 to RetroPadButton.R2,
            KeyEvent.KEYCODE_BUTTON_THUMBL to RetroPadButton.L3,
            KeyEvent.KEYCODE_BUTTON_THUMBR to RetroPadButton.R3,
            KeyEvent.KEYCODE_BUTTON_START to RetroPadButton.START,
            KeyEvent.KEYCODE_BUTTON_SELECT to RetroPadButton.SELECT,
            KeyEvent.KEYCODE_DPAD_UP to RetroPadButton.UP,
            KeyEvent.KEYCODE_DPAD_DOWN to RetroPadButton.DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT to RetroPadButton.LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT to RetroPadButton.RIGHT,
            // Hardware Keyboard Fallbacks
            KeyEvent.KEYCODE_Z to RetroPadButton.B,
            KeyEvent.KEYCODE_X to RetroPadButton.A,
            KeyEvent.KEYCODE_A to RetroPadButton.Y,
            KeyEvent.KEYCODE_S to RetroPadButton.X,
            KeyEvent.KEYCODE_Q to RetroPadButton.L,
            KeyEvent.KEYCODE_W to RetroPadButton.R,
            KeyEvent.KEYCODE_ENTER to RetroPadButton.START,
            KeyEvent.KEYCODE_SHIFT_RIGHT to RetroPadButton.SELECT
        )

        fun defaultProfile(): LibretroInputProfile = LibretroInputProfile(
            id = DEFAULT_PROFILE_ID,
            name = "RetroPad Standard",
            keyMap = defaultKeyMap(),
            deadzone = DEADZONE
        )
    }
}
