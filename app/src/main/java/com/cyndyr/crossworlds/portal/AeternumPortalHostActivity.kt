package com.cyndyr.crossworlds.portal

import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.aeternumportal.data.SteamGame
import com.example.aeternumportal.integration.AeternumPortalRoot
import com.example.aeternumportal.integration.handlePortalKeyEvent
import com.example.aeternumportal.integration.handlePortalMotionEvent
import com.example.aeternumportal.integration.openSteamUri
import com.example.aeternumportal.ui.AnalogNavigationTranslator
import com.example.aeternumportal.ui.PortalViewModel
import java.util.concurrent.Executors

/**
 * Landscape host activity embedding [AeternumPortalRoot] natively inside Aeternum.
 * Reuses Aeternum's existing Steam settings and GameRuntimeActivity without adding
 * duplicate sign-in flows, Store screens, or mock games.
 */
class AeternumPortalHostActivity : ComponentActivity() {

    private var activeViewModel: PortalViewModel? = null
    private val analogTranslator = AnalogNavigationTranslator()
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private var bridgeSnapshot by mutableStateOf(
        AeternumPortalSteamBridge.BridgeSnapshot(
            profile = null,
            games = emptyList(),
            localMatches = emptyMap()
        )
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }

        // Load cached/local Steam-matched games immediately with zero network wait.
        bridgeSnapshot = AeternumPortalSteamBridge.loadLocalSnapshot(applicationContext)

        setContent {
            val portalViewModel: PortalViewModel = viewModel()
            activeViewModel = portalViewModel

            LaunchedEffect(Unit) {
                ioExecutor.execute {
                    val enriched = AeternumPortalSteamBridge.loadEnrichedSnapshot(applicationContext)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        bridgeSnapshot = enriched
                        if (enriched.games.isEmpty() && enriched.profile == null) {
                            portalViewModel.showStatusMessage(
                                "Connect your Steam Web API key and SteamID64 in Aeternum Settings → Steam & Achievements."
                            )
                        } else if (!enriched.note.isNullOrBlank()) {
                            portalViewModel.showStatusMessage(enriched.note)
                        }
                    }
                }
            }

            AeternumPortalRoot(
                viewModel = portalViewModel,
                hostLabel = "Aeternum",
                steamProfile = bridgeSnapshot.profile,
                steamGames = bridgeSnapshot.games,
                onReturnToAeternum = { finish() },
                onLaunchSteamGame = { game -> handleLaunchSteamGame(game, portalViewModel) },
                onOpenInSteam = { game -> openSteamUri(this, game.steamDetailsUri, portalViewModel) },
                onOpenBigPicture = { openSteamUri(this, STEAM_BIG_PICTURE_URI, portalViewModel) }
            )
        }
    }

    override fun onDestroy() {
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun handleLaunchSteamGame(game: SteamGame, portalViewModel: PortalViewModel) {
        val err = AeternumPortalSteamBridge.launchSteamGame(
            context = this,
            game = game,
            localMatch = bridgeSnapshot.localMatches[game.appId]
        )
        if (err != null) {
            portalViewModel.showStatusMessage(err)
        }
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        val vm = activeViewModel ?: return super.onGenericMotionEvent(event)
        val syntheticKeyCode = handlePortalMotionEvent(
            event = event,
            translator = analogTranslator,
            viewModel = vm,
            customMappings = vm.customKeyMappings.value,
            onReturnToAeternum = { finish() }
        )
        if (syntheticKeyCode != null) {
            val now = event.eventTime
            dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, syntheticKeyCode, 0))
            dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, syntheticKeyCode, 0))
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val vm = activeViewModel ?: return super.onKeyDown(keyCode, event)
        val handled = handlePortalKeyEvent(
            keyCode = keyCode,
            viewModel = vm,
            customMappings = vm.customKeyMappings.value,
            onReturnToAeternum = { finish() }
        )
        return if (handled) true else super.onKeyDown(keyCode, event)
    }

    companion object {
        private const val STEAM_BIG_PICTURE_URI = "steam://open/bigpicture"
    }
}
