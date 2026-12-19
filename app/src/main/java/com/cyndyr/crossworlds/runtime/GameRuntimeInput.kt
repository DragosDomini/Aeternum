package com.cyndyr.crossworlds.runtime

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent

/**
 * Handles touch, physical keyboard, and gamepad/controller input events
 * and dispatches them to native JNI hooks.
 */
internal object GameRuntimeInput {

    external fun nativeInjectTouch(action: Int, pointerId: Int, x: Float, y: Float)
    external fun nativeInjectKey(action: Int, keyCode: Int, unicode: Int)
    external fun nativeInjectAxis(deviceId: Int, axis: Int, value: Float)

    fun handleTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val pointerIndex = event.actionIndex
        val pointerId = event.getPointerId(pointerIndex)
        val x = event.getX(pointerIndex)
        val y = event.getY(pointerIndex)

        // Map MotionEvent actions to clean native action constants
        // 0 = Down, 1 = Up, 2 = Move, 5 = Pointer Down, 6 = Pointer Up
        val mappedAction = when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> 0
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> 1
            MotionEvent.ACTION_MOVE -> 2
            else -> -1
        }
        if (mappedAction >= 0) {
            nativeInjectTouch(mappedAction, pointerId, x, y)
        }
        return true
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        val action = event.action // 0 = DOWN, 1 = UP
        if (action != KeyEvent.ACTION_DOWN && action != KeyEvent.ACTION_UP) return false

        val keyCode = event.keyCode
        val unicode = event.unicodeChar
        nativeInjectKey(action, keyCode, unicode)
        return true
    }

    fun handleGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.source and InputDevice.SOURCE_CLASS_JOYSTICK != 0) {
            val deviceId = event.deviceId
            // Common axes: X, Y, Z, RZ, HAT_X, HAT_Y
            val axes = intArrayOf(
                MotionEvent.AXIS_X,
                MotionEvent.AXIS_Y,
                MotionEvent.AXIS_Z,
                MotionEvent.AXIS_RZ,
                MotionEvent.AXIS_HAT_X,
                MotionEvent.AXIS_HAT_Y
            )
            for (axis in axes) {
                val value = event.getAxisValue(axis)
                if (value != 0f) {
                    nativeInjectAxis(deviceId, axis, value)
                }
            }
            return true
        }
        return false
    }
}
