package com.cyndyr.crossworlds.runtime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot

/**
 * Multi-touch Butterscotch-style virtual gamepad overlay with:
 * - True multi-touch tracking (simultaneous D-pad diagonals + face buttons)
 * - Analog-style virtual joystick mapped to GameMaker directional keys
 * - Configurable Turbo button (press-to-toggle or per-button repeat, instant stop on release)
 * - Live drag-to-reposition Edit Mode
 */
internal class VirtualGamepadView(
    context: Context,
    private val accentColor: Int,
    private val onKeyDown: (Int) -> Unit,
    private val onKeyUp: (Int) -> Unit,
    private val onElementSelectedInEdit: ((VirtualControlElement) -> Unit)? = null,
    private val onLayoutEdited: ((ControllerLayoutProfile) -> Unit)? = null
) : View(context) {

    var profile: ControllerLayoutProfile = ControllerPresets.defaultButterscotch()
        set(value) {
            field = value
            turboRateHz = value.turboRateHz.coerceIn(4, 30)
            invalidate()
        }

    var editMode: Boolean = false
        set(value) {
            if (field != value) {
                releaseAllInputs()
                field = value
                selectedElementId = null
                invalidate()
            }
        }

    var selectedElementId: String? = null
        set(value) {
            field = value
            invalidate()
        }

    var turboActive: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (!value) stopAllTurboLoops()
                invalidate()
            }
        }

    var turboRateHz: Int = 12

    private val density = context.resources.displayMetrics.density
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    // Active pointer tracking: pointerId -> active key codes / element ID
    private val pointerKeys = mutableMapOf<Int, MutableSet<Int>>()
    private val pointerElementId = mutableMapOf<Int, String>()
    private val pointerJoyOffset = mutableMapOf<String, Pair<Float, Float>>()
    private val keyRefCount = mutableMapOf<Int, Int>()

    // Turbo handler state
    private val mainHandler = Handler(Looper.getMainLooper())
    private val turboPulseState = mutableMapOf<Int, Boolean>()
    private val turboRunnables = mutableMapOf<Int, Runnable>()

    // Edit-mode dragging
    private var draggingId: String? = null
    private var dragOffsetX = 0f
    private var dragOffsetY = 0f

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)

        profile.elements.forEach { el ->
            val cx = el.xNorm * w
            val cy = el.yNorm * h
            val isPressed = pointerElementId.values.contains(el.id)
            val isSelected = editMode && selectedElementId == el.id
            val baseAlpha = (el.opacity.coerceIn(0.15f, 1.0f) * 255).toInt()

            canvas.save()
            canvas.rotate(el.rotationDeg, cx, cy)

            when (el.kind) {
                VirtualControlKind.DPAD -> drawDpad(canvas, cx, cy, el.scale, baseAlpha, isPressed, isSelected, el)
                VirtualControlKind.JOYSTICK -> drawJoystick(canvas, el.id, cx, cy, el.scale, baseAlpha, isPressed, isSelected, el)
                VirtualControlKind.TURBO -> drawButton(
                    canvas = canvas,
                    cx = cx,
                    cy = cy,
                    scale = el.scale,
                    label = if (turboActive) "TRB•" else el.label,
                    alpha = baseAlpha,
                    pressed = isPressed || turboActive,
                    selected = isSelected,
                    accentTint = turboActive,
                    el = el
                )
                VirtualControlKind.BUTTON -> drawButton(
                    canvas = canvas,
                    cx = cx,
                    cy = cy,
                    scale = el.scale,
                    label = el.label,
                    alpha = baseAlpha,
                    pressed = isPressed,
                    selected = isSelected,
                    accentTint = el.turboEligible && turboActive,
                    el = el
                )
            }
            canvas.restore()
        }
    }

    private fun elementRadiusPx(el: VirtualControlElement): Float = when (el.kind) {
        VirtualControlKind.DPAD -> 64f * density * el.scale
        VirtualControlKind.JOYSTICK -> 58f * density * el.scale
        VirtualControlKind.TURBO -> 26f * density * el.scale
        VirtualControlKind.BUTTON -> 30f * density * el.scale
    }

    private fun getEffectiveColor(el: VirtualControlElement, defaultCol: Int): Int {
        if (!el.colorHex.isNullOrBlank()) {
            val parsed = runCatching { Color.parseColor(el.colorHex) }.getOrNull()
            if (parsed != null) return parsed
        }
        if (!profile.accentHex.isNullOrBlank()) {
            val parsed = runCatching { Color.parseColor(profile.accentHex) }.getOrNull()
            if (parsed != null) return parsed
        }
        return defaultCol
    }

    private fun drawButton(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        scale: Float,
        label: String,
        alpha: Int,
        pressed: Boolean,
        selected: Boolean,
        accentTint: Boolean,
        el: VirtualControlElement
    ) {
        val r = 29f * density * scale
        val effectiveAcc = getEffectiveColor(el, accentColor)
        fillPaint.color = when {
            accentTint && pressed -> Color.argb((alpha * 0.95f).toInt().coerceAtMost(255), Color.red(effectiveAcc), Color.green(effectiveAcc), Color.blue(effectiveAcc))
            !el.colorHex.isNullOrBlank() && pressed -> Color.argb((alpha * 0.95f).toInt().coerceAtMost(255), Color.red(effectiveAcc), Color.green(effectiveAcc), Color.blue(effectiveAcc))
            pressed -> Color.argb((alpha * 0.95f).toInt().coerceAtMost(255), 55, 65, 92)
            !el.colorHex.isNullOrBlank() -> Color.argb((alpha * 0.80f).toInt(), Color.red(effectiveAcc), Color.green(effectiveAcc), Color.blue(effectiveAcc))
            else -> Color.argb((alpha * 0.72f).toInt(), 20, 24, 34)
        }
        canvas.drawCircle(cx, cy, r, fillPaint)

        strokePaint.strokeWidth = (if (selected || pressed) 2.5f else 1.7f) * density
        strokePaint.color = when {
            selected -> effectiveAcc
            accentTint -> effectiveAcc
            !el.colorHex.isNullOrBlank() -> effectiveAcc
            pressed -> Color.WHITE
            else -> Color.argb(alpha.coerceAtMost(220), 220, 225, 240)
        }
        canvas.drawCircle(cx, cy, r, strokePaint)

        labelPaint.textSize = (if (label.length >= 3) 12.5f else 19f) * density * scale
        labelPaint.color = Color.argb(if (pressed) 255 else alpha.coerceAtLeast(180), 245, 247, 252)
        val textY = cy - (labelPaint.descent() + labelPaint.ascent()) / 2f
        canvas.drawText(label, cx, textY, labelPaint)
    }

    private fun drawDpad(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        scale: Float,
        alpha: Int,
        pressed: Boolean,
        selected: Boolean,
        el: VirtualControlElement
    ) {
        val arm = 58f * density * scale
        val halfW = 19f * density * scale
        val effectiveAcc = getEffectiveColor(el, accentColor)
        fillPaint.color = Color.argb((alpha * 0.60f).toInt(), 18, 22, 32)
        canvas.drawCircle(cx, cy, arm * 1.05f, fillPaint)

        strokePaint.strokeWidth = (if (selected) 2.5f else 1.5f) * density
        strokePaint.color = if (selected) effectiveAcc else Color.argb((alpha * 0.8f).toInt(), 210, 216, 232)
        canvas.drawCircle(cx, cy, arm * 1.05f, strokePaint)

        // Cross arms
        fillPaint.color = Color.argb((alpha * if (pressed) 0.92f else 0.72f).toInt().coerceAtMost(255), 34, 40, 56)
        canvas.drawRoundRect(cx - halfW, cy - arm * 0.88f, cx + halfW, cy + arm * 0.88f, 8f * density, 8f * density, fillPaint)
        canvas.drawRoundRect(cx - arm * 0.88f, cy - halfW, cx + arm * 0.88f, cy + halfW, 8f * density, 8f * density, fillPaint)

        labelPaint.textSize = 15f * density * scale
        labelPaint.color = Color.argb(alpha.coerceAtLeast(185), 242, 244, 248)
        val off = arm * 0.56f
        val baselineShift = -(labelPaint.descent() + labelPaint.ascent()) / 2f
        canvas.drawText("↑", cx, cy - off + baselineShift, labelPaint)
        canvas.drawText("↓", cx, cy + off + baselineShift, labelPaint)
        canvas.drawText("←", cx - off, cy + baselineShift, labelPaint)
        canvas.drawText("→", cx + off, cy + baselineShift, labelPaint)
    }

    private fun drawJoystick(
        canvas: Canvas,
        id: String,
        cx: Float,
        cy: Float,
        scale: Float,
        alpha: Int,
        pressed: Boolean,
        selected: Boolean,
        el: VirtualControlElement
    ) {
        val baseR = 54f * density * scale
        val knobR = 22f * density * scale
        val effectiveAcc = getEffectiveColor(el, accentColor)
        fillPaint.color = Color.argb((alpha * 0.58f).toInt(), 18, 22, 32)
        canvas.drawCircle(cx, cy, baseR, fillPaint)
        strokePaint.strokeWidth = (if (selected) 2.5f else 1.5f) * density
        strokePaint.color = if (selected) effectiveAcc else Color.argb((alpha * 0.78f).toInt(), 210, 216, 232)
        canvas.drawCircle(cx, cy, baseR, strokePaint)

        val (ox, oy) = pointerJoyOffset[id] ?: (0f to 0f)
        fillPaint.color = if (pressed) {
            Color.argb(alpha.coerceAtLeast(210), Color.red(effectiveAcc), Color.green(effectiveAcc), Color.blue(effectiveAcc))
        } else {
            Color.argb((alpha * 0.85f).toInt(), 70, 78, 102)
        }
        canvas.drawCircle(cx + ox, cy + oy, knobR, fillPaint)
        strokePaint.strokeWidth = 1.6f * density
        strokePaint.color = Color.argb(alpha.coerceAtLeast(180), 235, 240, 250)
        canvas.drawCircle(cx + ox, cy + oy, knobR, strokePaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)

        if (editMode) {
            return handleEditTouch(event, w, h)
        }

        val action = event.actionMasked
        val actionIndex = event.actionIndex
        val pointerId = event.getPointerId(actionIndex)

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val x = event.getX(actionIndex)
                val y = event.getY(actionIndex)
                val hit = findHitElement(x, y, w, h) ?: return false
                pointerElementId[pointerId] = hit.id
                when (hit.kind) {
                    VirtualControlKind.TURBO -> {
                        turboActive = !turboActive
                        invalidate()
                    }
                    VirtualControlKind.BUTTON -> {
                        if (hit.turboEligible && turboActive) {
                            startTurboLoop(hit.keyCode)
                        } else {
                            setPointerKeys(pointerId, setOf(hit.keyCode))
                        }
                    }
                    VirtualControlKind.DPAD -> {
                        setPointerKeys(pointerId, computeDpadKeys(x, y, hit.xNorm * w, hit.yNorm * h))
                    }
                    VirtualControlKind.JOYSTICK -> {
                        val keys = updateJoystick(hit, x, y, w, h)
                        setPointerKeys(pointerId, keys)
                    }
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                var handled = false
                for (i in 0 until event.pointerCount) {
                    val pid = event.getPointerId(i)
                    val eid = pointerElementId[pid] ?: continue
                    val el = profile.elements.firstOrNull { it.id == eid } ?: continue
                    val x = event.getX(i)
                    val y = event.getY(i)
                    when (el.kind) {
                        VirtualControlKind.DPAD -> {
                            setPointerKeys(pid, computeDpadKeys(x, y, el.xNorm * w, el.yNorm * h))
                            handled = true
                        }
                        VirtualControlKind.JOYSTICK -> {
                            setPointerKeys(pid, updateJoystick(el, x, y, w, h))
                            handled = true
                        }
                        else -> handled = true
                    }
                }
                if (handled) invalidate()
                return handled
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val eid = pointerElementId.remove(pointerId)
                if (eid != null) {
                    val el = profile.elements.firstOrNull { it.id == eid }
                    if (el != null) {
                        if (el.kind == VirtualControlKind.JOYSTICK) {
                            pointerJoyOffset.remove(el.id)
                        }
                        if (el.kind == VirtualControlKind.BUTTON && el.turboEligible) {
                            stopTurboLoop(el.keyCode)
                        }
                    }
                    setPointerKeys(pointerId, emptySet())
                    invalidate()
                    if (action == MotionEvent.ACTION_UP) performClick()
                    return true
                }
                return false
            }
        }
        return false
    }

    override fun performClick(): Boolean = super.performClick()

    private fun handleEditTouch(event: MotionEvent, w: Float, h: Float): Boolean {
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = findHitElement(x, y, w, h) ?: return false
                draggingId = hit.id
                selectedElementId = hit.id
                dragOffsetX = x - hit.xNorm * w
                dragOffsetY = y - hit.yNorm * h
                onElementSelectedInEdit?.invoke(hit)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val id = draggingId ?: return false
                val nx = ((x - dragOffsetX) / w).coerceIn(0.06f, 0.94f)
                val ny = ((y - dragOffsetY) / h).coerceIn(0.10f, 0.90f)
                val updated = profile.elements.map {
                    if (it.id == id) it.copy(xNorm = nx, yNorm = ny) else it
                }
                profile = profile.copy(elements = updated)
                onLayoutEdited?.invoke(profile)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                draggingId = null
                return true
            }
        }
        return true
    }

    private fun findHitElement(x: Float, y: Float, w: Float, h: Float): VirtualControlElement? {
        return profile.elements.asReversed().firstOrNull { el ->
            val cx = el.xNorm * w
            val cy = el.yNorm * h
            val r = elementRadiusPx(el) * 1.15f
            val rad = Math.toRadians((-el.rotationDeg).toDouble())
            val cos = Math.cos(rad).toFloat()
            val sin = Math.sin(rad).toFloat()
            val tx = x - cx
            val ty = y - cy
            val rx = tx * cos - ty * sin
            val ry = tx * sin + ty * cos
            hypot(rx, ry) <= r
        }
    }

    private fun computeDpadKeys(x: Float, y: Float, cx: Float, cy: Float): Set<Int> {
        val dx = x - cx
        val dy = y - cy
        val dead = 14f * density
        val keys = mutableSetOf<Int>()
        if (dx < -dead) keys.add(37) // Left
        if (dx > dead) keys.add(39)  // Right
        if (dy < -dead) keys.add(38) // Up
        if (dy > dead) keys.add(40)  // Down
        return keys
    }

    private fun updateJoystick(el: VirtualControlElement, x: Float, y: Float, w: Float, h: Float): Set<Int> {
        val cx = el.xNorm * w
        val cy = el.yNorm * h
        val maxR = 40f * density * el.scale
        var dx = x - cx
        var dy = y - cy
        val dist = hypot(dx, dy)
        if (dist > maxR && dist > 0f) {
            dx = dx / dist * maxR
            dy = dy / dist * maxR
        }
        pointerJoyOffset[el.id] = dx to dy
        val dead = maxR * 0.28f
        val keys = mutableSetOf<Int>()
        if (dx < -dead) keys.add(37)
        if (dx > dead) keys.add(39)
        if (dy < -dead) keys.add(38)
        if (dy > dead) keys.add(40)
        return keys
    }

    private fun setPointerKeys(pointerId: Int, nextKeys: Set<Int>) {
        val prev = pointerKeys[pointerId].orEmpty()
        (prev - nextKeys).forEach { releaseKeyRef(it) }
        (nextKeys - prev).forEach { pressKeyRef(it) }
        if (nextKeys.isEmpty()) {
            pointerKeys.remove(pointerId)
        } else {
            pointerKeys[pointerId] = nextKeys.toMutableSet()
        }
    }

    private fun pressKeyRef(keyCode: Int) {
        val count = (keyRefCount[keyCode] ?: 0) + 1
        keyRefCount[keyCode] = count
        if (count == 1) onKeyDown(keyCode)
    }

    private fun releaseKeyRef(keyCode: Int) {
        val count = (keyRefCount[keyCode] ?: 0) - 1
        if (count <= 0) {
            if (keyRefCount.remove(keyCode) != null) {
                onKeyUp(keyCode)
            }
        } else {
            keyRefCount[keyCode] = count
        }
    }

    private fun startTurboLoop(keyCode: Int) {
        stopTurboLoop(keyCode)
        val intervalMs = (1000L / (turboRateHz.coerceIn(4, 30) * 2)).coerceAtLeast(16L)
        turboPulseState[keyCode] = true
        pressKeyRef(keyCode)
        val runnable = object : Runnable {
            override fun run() {
                if (!turboActive || !turboRunnables.containsKey(keyCode)) return
                val down = !(turboPulseState[keyCode] ?: false)
                turboPulseState[keyCode] = down
                if (down) pressKeyRef(keyCode) else releaseKeyRef(keyCode)
                mainHandler.postDelayed(this, intervalMs)
            }
        }
        turboRunnables[keyCode] = runnable
        mainHandler.postDelayed(runnable, intervalMs)
    }

    private fun stopTurboLoop(keyCode: Int) {
        val r = turboRunnables.remove(keyCode)
        if (r != null) mainHandler.removeCallbacks(r)
        if (turboPulseState.remove(keyCode) == true) {
            releaseKeyRef(keyCode)
        }
    }

    private fun stopAllTurboLoops() {
        turboRunnables.keys.toList().forEach { stopTurboLoop(it) }
    }

    fun releaseAllInputs() {
        stopAllTurboLoops()
        pointerKeys.clear()
        pointerElementId.clear()
        pointerJoyOffset.clear()
        keyRefCount.keys.toList().forEach { onKeyUp(it) }
        keyRefCount.clear()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        releaseAllInputs()
        super.onDetachedFromWindow()
    }
}
