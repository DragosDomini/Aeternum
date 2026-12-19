package com.cyndyr.crossworlds.runtime

import android.content.Context
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView

/**
 * Dedicated rendering surface view that connects Android SurfaceHolder lifecycle
 * to native C++ ANativeWindow handles.
 */
internal class GameRuntimeSurfaceView(
    context: Context,
    private val onSurfaceReady: (Surface) -> Unit,
    private val onSurfaceChanged: (Surface, Int, Int) -> Unit,
    private val onSurfaceDestroyed: () -> Unit
) : SurfaceView(context), SurfaceHolder.Callback {

    init {
        holder.addCallback(this)
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        onSurfaceReady(holder.surface)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        onSurfaceChanged(holder.surface, width, height)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        onSurfaceDestroyed()
    }
}
