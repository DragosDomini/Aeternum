package com.cyndyr.crossworlds.portal3d

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import com.cyndyr.crossworlds.ui.PortalSection

/**
 * Isolated experimental 3D Command Lounge Activity (WebView + WebGL prototype).
 *
 * Intentionally non-exported and NOT wired as the default Portal renderer until
 * physical-device GPU, thermal, latency, and WebGL compatibility validation pass.
 */
class Portal3dPrototypeActivity : ComponentActivity() {

    private var webView: WebView? = null
    private var currentSnapshot: Portal3dStateSnapshot? = null
    private var lastStickMoveMs = 0L

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        currentSnapshot = Portal3dBridge.buildDemoSnapshot(this)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                dispatchInputToJs("BACK")
            }
        })

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(6, 7, 10))
        }

        val wv = createHardenedWebView()
        webView = wv
        root.addView(
            wv,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        // Native escape hatch stays visible so users can always return safely even if WebGL stalls.
        val exitChip = TextView(this).apply {
            text = "EXIT 3D"
            setTextColor(Color.rgb(245, 213, 124))
            textSize = 11f
            gravity = Gravity.CENTER
            minHeight = dp(48)
            minWidth = dp(48)
            setPadding(dp(14), 0, dp(14), 0)
            setBackgroundColor(Color.argb(210, 12, 15, 22))
            isClickable = true
            isFocusable = true
            contentDescription = "Exit 3D Portal prototype"
            setOnClickListener { finish() }
        }
        root.addView(
            exitChip,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                dp(48),
                Gravity.TOP or Gravity.END
            ).apply {
                setMargins(0, dp(8), dp(8), 0)
            }
        )

        setContentView(root)
        loadBundledPrototypeHtml(wv)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createHardenedWebView(): WebView {
        return WebView(this).apply {
            setBackgroundColor(Color.rgb(6, 7, 10))
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                @Suppress("DEPRECATION")
                allowFileAccessFromFileURLs = false
                @Suppress("DEPRECATION")
                allowUniversalAccessFromFileURLs = false
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
                cacheMode = WebSettings.LOAD_NO_CACHE
                mediaPlaybackRequiresUserGesture = true
            }

            addJavascriptInterface(
                Portal3dBridge.JsInterface(
                    stateProvider = {
                        val snap = currentSnapshot ?: Portal3dBridge.buildDemoSnapshot(this@Portal3dPrototypeActivity)
                        Portal3dBridge.encodeState(snap)
                    },
                    onCommand = { cmd -> handleJsCommand(cmd) }
                ),
                Portal3dBridge.JS_INTERFACE_NAME
            )

            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean = true
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val host = request?.url?.host
                    return host != Portal3dBridge.ALLOWED_ORIGIN_HOST
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?
                ): Boolean {
                    // Safely recover without crashing the Aeternum host process.
                    runOnUiThread {
                        Toast.makeText(
                            this@Portal3dPrototypeActivity,
                            "3D Portal renderer stopped. Returning to native Aeternum.",
                            Toast.LENGTH_LONG
                        ).show()
                        tearDownWebView()
                        finish()
                    }
                    return true
                }
            }
        }
    }

    private fun loadBundledPrototypeHtml(wv: WebView) {
        val html = try {
            assets.open("portal3d/index.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: Exception) {
            Toast.makeText(this, "Could not load 3D prototype asset.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        wv.loadDataWithBaseURL(
            Portal3dBridge.ALLOWED_BASE_URL,
            html,
            "text/html",
            "UTF-8",
            null
        )
    }

    private fun handleJsCommand(cmd: Portal3dCommand) {
        val snap = currentSnapshot ?: return
        when (cmd.type) {
            Portal3dActionType.SELECT_SECTION -> {
                val sec = cmd.section ?: return
                currentSnapshot = snap.copy(activeSection = sec)
            }
            Portal3dActionType.FOCUS_GAME -> {
                val id = cmd.gameId ?: return
                if (snap.games.any { it.id == id }) {
                    currentSnapshot = snap.copy(selectedGameId = id)
                }
            }
            Portal3dActionType.TOGGLE_FAVORITE -> {
                val id = cmd.gameId ?: return
                val updatedGames = snap.games.map { g ->
                    if (g.id == id) g.copy(isFavorite = !g.isFavorite) else g
                }
                val updatedSnap = snap.copy(
                    games = updatedGames,
                    favoritesCount = updatedGames.count { it.isFavorite }
                )
                currentSnapshot = updatedSnap
                pushStateToJs(updatedSnap)
            }
            Portal3dActionType.LAUNCH_GAME -> {
                val title = snap.games.firstOrNull { it.id == cmd.gameId }?.title ?: "Demo Title"
                Toast.makeText(
                    this,
                    "Prototype sandbox: Launch requested for $title (no real game modified).",
                    Toast.LENGTH_SHORT
                ).show()
            }
            Portal3dActionType.INSPECT_GAME -> {
                val title = snap.games.firstOrNull { it.id == cmd.gameId }?.title ?: "Demo Title"
                Toast.makeText(
                    this,
                    "Prototype sandbox: Inspect requested for $title.",
                    Toast.LENGTH_SHORT
                ).show()
            }
            Portal3dActionType.OPEN_CONTROL_CENTER -> {
                Toast.makeText(
                    this,
                    "Prototype sandbox: Control Center triggered (${snap.activeSection.label}).",
                    Toast.LENGTH_SHORT
                ).show()
            }
            Portal3dActionType.EXIT_PORTAL -> finish()
        }
    }

    private fun pushStateToJs(snapshot: Portal3dStateSnapshot) {
        val json = Portal3dBridge.encodeState(snapshot)
        webView?.evaluateJavascript(
            "window.AeternumPortal3D && window.AeternumPortal3D.applyState($json);",
            null
        )
    }

    private fun dispatchInputToJs(token: String) {
        val wv = webView
        if (wv == null) {
            if (token == "BACK") finish()
            return
        }
        wv.evaluateJavascript(
            "window.AeternumPortal3D && window.AeternumPortal3D.handleInput('$token');",
            null
        )
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val token = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> "LEFT"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "RIGHT"
            KeyEvent.KEYCODE_DPAD_UP -> "UP"
            KeyEvent.KEYCODE_DPAD_DOWN -> "DOWN"
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> "CONFIRM"
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_ESCAPE -> "BACK"
            KeyEvent.KEYCODE_BUTTON_X -> "FAVORITE"
            KeyEvent.KEYCODE_BUTTON_Y -> "INSPECT"
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_PAGE_UP -> "PREV_SECTION"
            KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_PAGE_DOWN -> "NEXT_SECTION"
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MENU -> "CONTROL_CENTER"
            else -> null
        }
        if (token != null) {
            dispatchInputToJs(token)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onGenericMotionEvent(event: MotionEvent?): Boolean {
        if (event != null && (event.source and android.view.InputDevice.SOURCE_CLASS_JOYSTICK) != 0) {
            val now = System.currentTimeMillis()
            if (now - lastStickMoveMs >= 180L) {
                val x = event.getAxisValue(MotionEvent.AXIS_X)
                val y = event.getAxisValue(MotionEvent.AXIS_Y)
                val token = when {
                    x < -0.6f -> "LEFT"
                    x > 0.6f -> "RIGHT"
                    y < -0.6f -> "UP"
                    y > 0.6f -> "DOWN"
                    else -> null
                }
                if (token != null) {
                    lastStickMoveMs = now
                    dispatchInputToJs(token)
                    return true
                }
            }
        }
        return super.onGenericMotionEvent(event)
    }

    override fun onPause() {
        webView?.onPause()
        webView?.evaluateJavascript("window.AeternumPortal3D && window.AeternumPortal3D.setPaused(true);", null)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
        webView?.evaluateJavascript("window.AeternumPortal3D && window.AeternumPortal3D.setPaused(false);", null)
    }

    override fun onDestroy() {
        tearDownWebView()
        super.onDestroy()
    }

    private fun tearDownWebView() {
        val wv = webView ?: return
        webView = null
        wv.removeJavascriptInterface(Portal3dBridge.JS_INTERFACE_NAME)
        wv.stopLoading()
        wv.loadUrl("about:blank")
        wv.clearHistory()
        (wv.parent as? FrameLayout)?.removeView(wv)
        wv.destroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
