package com.cyndyr.crossworlds.runtime

import org.json.JSONArray
import org.json.JSONObject

internal enum class VirtualControlKind {
    BUTTON,
    DPAD,
    JOYSTICK,
    TURBO
}

/**
 * Single configurable control element on the Butterscotch-style virtual gamepad.
 * Positions (xNorm, yNorm) are normalized 0.0..1.0 relative to screen width/height
 * so layouts adapt smoothly between portrait, landscape, phones, and tablets.
 */
internal data class VirtualControlElement(
    val id: String,
    val label: String,
    val kind: VirtualControlKind,
    val keyCode: Int = 0,
    val xNorm: Float,
    val yNorm: Float,
    val scale: Float = 1.0f,
    val opacity: Float = 0.78f,
    val turboEligible: Boolean = false,
    val rotationDeg: Float = 0.0f,
    val colorHex: String? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("label", label)
        put("kind", kind.name)
        put("keyCode", keyCode)
        put("xNorm", xNorm.toDouble())
        put("yNorm", yNorm.toDouble())
        put("scale", scale.toDouble())
        put("opacity", opacity.toDouble())
        put("turboEligible", turboEligible)
        put("rotationDeg", rotationDeg.toDouble())
        if (!colorHex.isNullOrBlank()) put("colorHex", colorHex)
    }

    companion object {
        fun fromJson(obj: JSONObject): VirtualControlElement? {
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
            val kind = runCatching { VirtualControlKind.valueOf(obj.optString("kind", "BUTTON")) }
                .getOrDefault(VirtualControlKind.BUTTON)
            return VirtualControlElement(
                id = id,
                label = obj.optString("label", id).take(6),
                kind = kind,
                keyCode = obj.optInt("keyCode", 0),
                xNorm = obj.optDouble("xNorm", 0.5).toFloat().coerceIn(0.05f, 0.95f),
                yNorm = obj.optDouble("yNorm", 0.5).toFloat().coerceIn(0.08f, 0.92f),
                scale = obj.optDouble("scale", 1.0).toFloat().coerceIn(0.55f, 1.85f),
                opacity = obj.optDouble("opacity", 0.78).toFloat().coerceIn(0.15f, 1.0f),
                turboEligible = obj.optBoolean("turboEligible", false),
                rotationDeg = obj.optDouble("rotationDeg", 0.0).toFloat(),
                colorHex = obj.optString("colorHex").takeIf { it.isNotBlank() }
            )
        }
    }
}

internal data class ControllerLayoutProfile(
    val id: String,
    val name: String,
    val elements: List<VirtualControlElement>,
    val turboRateHz: Int = 12,
    val autoHideOnPhysical: Boolean = true,
    val accentHex: String? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("turboRateHz", turboRateHz.coerceIn(4, 30))
        put("autoHideOnPhysical", autoHideOnPhysical)
        if (!accentHex.isNullOrBlank()) put("accentHex", accentHex)
        val arr = JSONArray()
        elements.forEach { arr.put(it.toJson()) }
        put("elements", arr)
    }

    companion object {
        fun fromJson(obj: JSONObject): ControllerLayoutProfile? {
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
            val name = obj.optString("name", "Custom").takeIf { it.isNotBlank() } ?: "Custom"
            val arr = obj.optJSONArray("elements") ?: return null
            val items = mutableListOf<VirtualControlElement>()
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { VirtualControlElement.fromJson(it) }?.let { items.add(it) }
            }
            if (items.isEmpty()) return null
            return ControllerLayoutProfile(
                id = id,
                name = name,
                elements = items,
                turboRateHz = obj.optInt("turboRateHz", 12).coerceIn(4, 30),
                autoHideOnPhysical = obj.optBoolean("autoHideOnPhysical", true),
                accentHex = obj.optString("accentHex").takeIf { it.isNotBlank() }
            )
        }
    }
}

internal object ControllerPresets {
    const val ID_DEFAULT = "butterscotch_default"
    const val ID_LEFT_HANDED = "left_handed"
    const val ID_COMPACT = "compact"
    const val ID_FULL = "full"

    fun defaultButterscotch(): ControllerLayoutProfile = ControllerLayoutProfile(
        id = ID_DEFAULT,
        name = "Butterscotch Default",
        turboRateHz = 12,
        elements = listOf(
            VirtualControlElement("dpad", "D-PAD", VirtualControlKind.DPAD, 0, 0.14f, 0.72f, 1.0f, 0.78f),
            VirtualControlElement("btn_z", "Z", VirtualControlKind.BUTTON, 90, 0.84f, 0.74f, 1.05f, 0.82f, turboEligible = true),
            VirtualControlElement("btn_x", "X", VirtualControlKind.BUTTON, 88, 0.92f, 0.60f, 0.98f, 0.82f, turboEligible = false),
            VirtualControlElement("btn_c", "C", VirtualControlKind.BUTTON, 67, 0.76f, 0.62f, 0.92f, 0.78f, turboEligible = false),
            VirtualControlElement("btn_enter", "↵", VirtualControlKind.BUTTON, 13, 0.90f, 0.86f, 0.85f, 0.74f, turboEligible = false),
            VirtualControlElement("btn_turbo", "TRB", VirtualControlKind.TURBO, 0, 0.74f, 0.84f, 0.80f, 0.74f)
        )
    )

    fun leftHanded(): ControllerLayoutProfile = ControllerLayoutProfile(
        id = ID_LEFT_HANDED,
        name = "Left-Handed",
        turboRateHz = 12,
        elements = listOf(
            VirtualControlElement("dpad", "D-PAD", VirtualControlKind.DPAD, 0, 0.86f, 0.72f, 1.0f, 0.78f),
            VirtualControlElement("btn_z", "Z", VirtualControlKind.BUTTON, 90, 0.16f, 0.74f, 1.05f, 0.82f, turboEligible = true),
            VirtualControlElement("btn_x", "X", VirtualControlKind.BUTTON, 88, 0.08f, 0.60f, 0.98f, 0.82f, turboEligible = false),
            VirtualControlElement("btn_c", "C", VirtualControlKind.BUTTON, 67, 0.24f, 0.62f, 0.92f, 0.78f, turboEligible = false),
            VirtualControlElement("btn_enter", "↵", VirtualControlKind.BUTTON, 13, 0.10f, 0.86f, 0.85f, 0.74f, turboEligible = false),
            VirtualControlElement("btn_turbo", "TRB", VirtualControlKind.TURBO, 0, 0.26f, 0.84f, 0.80f, 0.74f)
        )
    )

    fun compact(): ControllerLayoutProfile = ControllerLayoutProfile(
        id = ID_COMPACT,
        name = "Compact",
        turboRateHz = 12,
        elements = listOf(
            VirtualControlElement("joy", "JOY", VirtualControlKind.JOYSTICK, 0, 0.15f, 0.74f, 0.90f, 0.66f),
            VirtualControlElement("btn_z", "Z", VirtualControlKind.BUTTON, 90, 0.84f, 0.76f, 0.92f, 0.70f, turboEligible = true),
            VirtualControlElement("btn_x", "X", VirtualControlKind.BUTTON, 88, 0.92f, 0.62f, 0.88f, 0.70f, turboEligible = false),
            VirtualControlElement("btn_c", "C", VirtualControlKind.BUTTON, 67, 0.76f, 0.64f, 0.82f, 0.66f, turboEligible = false)
        )
    )

    fun full(): ControllerLayoutProfile = ControllerLayoutProfile(
        id = ID_FULL,
        name = "Full (Joystick + D-Pad)",
        turboRateHz = 15,
        elements = listOf(
            VirtualControlElement("dpad", "D-PAD", VirtualControlKind.DPAD, 0, 0.12f, 0.74f, 0.95f, 0.76f),
            VirtualControlElement("joy", "JOY", VirtualControlKind.JOYSTICK, 0, 0.27f, 0.56f, 0.80f, 0.62f),
            VirtualControlElement("btn_z", "Z", VirtualControlKind.BUTTON, 90, 0.84f, 0.74f, 1.02f, 0.82f, turboEligible = true),
            VirtualControlElement("btn_x", "X", VirtualControlKind.BUTTON, 88, 0.92f, 0.60f, 0.96f, 0.82f, turboEligible = false),
            VirtualControlElement("btn_c", "C", VirtualControlKind.BUTTON, 67, 0.76f, 0.60f, 0.92f, 0.78f, turboEligible = false),
            VirtualControlElement("btn_shift", "SHF", VirtualControlKind.BUTTON, 16, 0.88f, 0.44f, 0.78f, 0.72f, turboEligible = false),
            VirtualControlElement("btn_esc", "ESC", VirtualControlKind.BUTTON, 27, 0.10f, 0.18f, 0.72f, 0.64f, turboEligible = false),
            VirtualControlElement("btn_enter", "↵", VirtualControlKind.BUTTON, 13, 0.90f, 0.86f, 0.85f, 0.74f, turboEligible = false),
            VirtualControlElement("btn_turbo", "TRB", VirtualControlKind.TURBO, 0, 0.74f, 0.84f, 0.80f, 0.74f)
        )
    )

    val all: List<ControllerLayoutProfile> = listOf(
        defaultButterscotch(),
        leftHanded(),
        compact(),
        full()
    )

    val remappableKeys: List<Pair<String, Int>> = listOf(
        "Z (Confirm)" to 90,
        "X (Cancel)" to 88,
        "C (Menu)" to 67,
        "Enter (↵)" to 13,
        "Shift (Run)" to 16,
        "Ctrl" to 17,
        "Space" to 32,
        "Escape" to 27,
        "Tab" to 9,
        "F4" to 115
    )
}
