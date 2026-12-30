package com.example.aeternumportal.integration

import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.aeternumportal.data.PortalAction
import com.example.aeternumportal.data.SteamGame
import com.example.aeternumportal.data.SteamProfile
import com.example.aeternumportal.ui.*
import com.example.aeternumportal.ui.theme.AeternumPortalTheme
import com.example.aeternumportal.ui.theme.CelestialGold
import com.example.aeternumportal.ui.theme.Charcoal
import com.example.aeternumportal.ui.theme.DeepBlack
import com.example.aeternumportal.ui.theme.PureWhite

/**
 * Drop-in Compose entry point for embedding Aeternum Portal natively inside DragosDomini/Aeternum.
 *
 * Built for horizontal (landscape) Android play with full hardware controller support
 * and fully remappable button bindings.
 */
@Composable
fun AeternumPortalRoot(
    viewModel: PortalViewModel = viewModel(),
    hostLabel: String = "Aeternum",
    steamProfile: SteamProfile? = null,
    steamGames: List<SteamGame> = emptyList(),
    onReturnToAeternum: (() -> Unit)? = null,
    onLaunchSteamGame: ((SteamGame) -> Unit)? = null,
    onOpenInSteam: ((SteamGame) -> Unit)? = null,
    onOpenBigPicture: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val connectedController = rememberConnectedControllerName()

    LaunchedEffect(steamProfile, steamGames) {
        if (steamProfile != null || steamGames.isNotEmpty()) {
            viewModel.applyAeternumSteamBridge(steamProfile, steamGames)
        }
    }

    AeternumPortalTheme {
        val currentDestination by viewModel.currentDestination.collectAsStateWithLifecycle()
        val hubGames by viewModel.hubGames.collectAsStateWithLifecycle()
        val ownedGames by viewModel.ownedGames.collectAsStateWithLifecycle()
        val activeProfile by viewModel.steamProfile.collectAsStateWithLifecycle()
        val selectedGame by viewModel.selectedGame.collectAsStateWithLifecycle()
        val launchingGame by viewModel.launchingGame.collectAsStateWithLifecycle()
        val motionReduction by viewModel.motionReduction.collectAsStateWithLifecycle()
        val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()

        val density = LocalDensity.current
        var topBarHeightDp by remember { mutableStateOf(64.dp) }
        var bottomBarHeightDp by remember { mutableStateOf(34.dp) }

        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    viewModel.cancelPortalLaunch()
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }

        if (currentDestination != ConsoleTab.HOME.id && launchingGame == null) {
            BackHandler { viewModel.returnHome() }
        } else if (currentDestination == ConsoleTab.HOME.id && launchingGame == null && onReturnToAeternum != null) {
            BackHandler { onReturnToAeternum() }
        }

        val isWarping = launchingGame != null
        val backgroundDiveScale by animateFloatAsState(
            targetValue = if (isWarping && !motionReduction) 1.14f else 1f,
            animationSpec = tween(durationMillis = if (isWarping) 950 else 250),
            label = "portalDiveScale"
        )

        val defaultOpenInSteam: (SteamGame) -> Unit = { game ->
            if (onOpenInSteam != null) {
                onOpenInSteam(game)
            } else {
                openSteamUri(context, game.steamDetailsUri, viewModel)
            }
        }

        val defaultOpenBigPicture: () -> Unit = {
            if (onOpenBigPicture != null) {
                onOpenBigPicture()
            } else {
                openSteamUri(context, "steam://open/bigpicture", viewModel)
            }
        }

        val profileTitle = activeProfile?.personaName?.uppercase() ?: "AETERNUM"
        val profileSubtitle = if (ownedGames.isNotEmpty()) {
            "${ownedGames.size} Steam Games"
        } else {
            "${hubGames.size} Pinned"
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(DeepBlack)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = backgroundDiveScale
                        scaleY = backgroundDiveScale
                    }
            ) {
                AnimatedContent(
                    targetState = currentDestination,
                    modifier = Modifier.fillMaxSize(),
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "xboxRouteTransition"
                ) { dest ->
                    when (dest) {
                        ConsoleTab.HOME.id -> XboxHomeScreen(
                            viewModel = viewModel,
                            topBarHeightDp = topBarHeightDp,
                            bottomBarHeightDp = bottomBarHeightDp,
                            hostLabel = hostLabel,
                            onReturnToAeternum = onReturnToAeternum
                        ) { target ->
                            viewModel.navigateTo(target)
                        }
                        else -> Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .windowInsetsPadding(
                                    WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
                                )
                                .padding(top = topBarHeightDp, bottom = bottomBarHeightDp)
                        ) {
                            when (dest) {
                                ConsoleTab.LIBRARY.id -> GameLibraryScreen(viewModel)
                                ConsoleTab.COLLECTIONS.id -> CollectionsScreen(viewModel)
                                ConsoleTab.SETTINGS.id -> SettingsScreen(
                                    viewModel = viewModel,
                                    onOpenBigPicture = defaultOpenBigPicture
                                )
                            }
                        }
                    }
                }

                XboxStatusBar(
                    currentDestination = currentDestination,
                    profileLabel = profileTitle,
                    gamesSubtitle = profileSubtitle,
                    hostLabel = hostLabel,
                    controllerName = connectedController,
                    onReturnToAeternum = onReturnToAeternum,
                    onSelectTab = { tabId -> viewModel.navigateTo(tabId) },
                    onBackHome = { viewModel.returnHome() },
                    onOpenSearch = { viewModel.navigateTo(ConsoleTab.LIBRARY.id) },
                    onOpenSettings = { viewModel.navigateTo(ConsoleTab.SETTINGS.id) },
                    modifier = Modifier.onSizeChanged { size ->
                        val measured = with(density) { size.height.toDp() }
                        if (measured > 0.dp) topBarHeightDp = measured
                    }
                )

                ConsoleControllerHintBar(
                    currentDestination = currentDestination,
                    hasFocusedGame = hubGames.isNotEmpty(),
                    isDialogOpen = selectedGame != null,
                    canReturnToAeternum = onReturnToAeternum != null,
                    controllerConnected = connectedController != null,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .onSizeChanged { size ->
                            val measured = with(density) { size.height.toDp() }
                            if (measured > 0.dp) bottomBarHeightDp = measured
                        }
                )

                statusBanner?.let { message ->
                    Snackbar(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(start = 24.dp, end = 24.dp, bottom = bottomBarHeightDp + 10.dp),
                        containerColor = Charcoal,
                        contentColor = CelestialGold,
                        action = {
                            TextButton(onClick = { viewModel.dismissStatusBanner() }) {
                                Text("OK", color = PureWhite)
                            }
                        }
                    ) {
                        Text(message)
                    }
                }

                selectedGame?.let { game ->
                    GameDetailDialog(
                        game = game,
                        onDismiss = { viewModel.selectGame(null) },
                        onTogglePin = { viewModel.togglePin(game) },
                        onOpenInSteam = { defaultOpenInSteam(game) },
                        onLaunch = { viewModel.beginPortalLaunch(game) }
                    )
                }
            }

            AnimatedVisibility(
                visible = launchingGame != null,
                enter = fadeIn(tween(120)),
                exit = fadeOut(tween(200))
            ) {
                launchingGame?.let { targetGame ->
                    PortalLaunchOverlay(
                        game = targetGame,
                        motionReduction = motionReduction,
                        onCancel = { viewModel.cancelPortalLaunch() },
                        onLaunchReady = {
                            val completed = viewModel.completePortalLaunch()
                            if (completed != null) {
                                if (onLaunchSteamGame != null) {
                                    onLaunchSteamGame(completed)
                                } else {
                                    openSteamUri(context, completed.steamRunUri, viewModel)
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}

fun openSteamUri(
    context: Context,
    steamUri: String,
    viewModel: PortalViewModel
) {
    val steamIntent = Intent(Intent.ACTION_VIEW, steamUri.toUri()).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (steamIntent.resolveActivity(context.packageManager) != null) {
        val launched = runCatching { context.startActivity(steamIntent) }.isSuccess
        if (launched) return
    }
    viewModel.showStatusMessage("Steam handler unavailable for $steamUri. Launch through Aeternum.")
}

/**
 * Translates left analog stick or hat D-pad [MotionEvent]s into navigation actions.
 */
fun handlePortalMotionEvent(
    event: MotionEvent,
    translator: AnalogNavigationTranslator,
    viewModel: PortalViewModel,
    customMappings: Map<String, Int>,
    onReturnToAeternum: (() -> Unit)? = null
): Int? {
    val keyCode = translator.translate(event) ?: return null
    val handled = handlePortalKeyAction(keyCode, viewModel, customMappings, onReturnToAeternum)
    return if (handled) null else keyCode
}

fun handlePortalKeyEvent(
    keyCode: Int,
    viewModel: PortalViewModel,
    customMappings: Map<String, Int>,
    onReturnToAeternum: (() -> Unit)? = null
): Boolean {
    return handlePortalKeyAction(keyCode, viewModel, customMappings, onReturnToAeternum)
}

private fun handlePortalKeyAction(
    keyCode: Int,
    viewModel: PortalViewModel,
    customMappings: Map<String, Int>,
    onReturnToAeternum: (() -> Unit)? = null
): Boolean {
    if (viewModel.launchingGame.value != null) {
        val backCode = customMappings[PortalAction.BACK.id] ?: PortalAction.BACK.defaultKeyCode
        if (keyCode == backCode || keyCode == KeyEvent.KEYCODE_BACK) {
            viewModel.cancelPortalLaunch()
            return true
        }
        return true
    }

    val action = PortalAction.fromKeyCode(keyCode, customMappings) ?: return when (keyCode) {
        KeyEvent.KEYCODE_DPAD_LEFT -> {
            if (viewModel.currentDestination.value == ConsoleTab.HOME.id && viewModel.selectedGame.value == null) {
                viewModel.moveGameFocus(-1)
                true
            } else false
        }
        KeyEvent.KEYCODE_DPAD_RIGHT -> {
            if (viewModel.currentDestination.value == ConsoleTab.HOME.id && viewModel.selectedGame.value == null) {
                viewModel.moveGameFocus(1)
                true
            } else false
        }
        else -> false
    }

    return when (action) {
        PortalAction.PREV_TAB -> {
            viewModel.cycleTab(-1)
            true
        }
        PortalAction.NEXT_TAB -> {
            viewModel.cycleTab(1)
            true
        }
        PortalAction.JUMP_FIRST -> {
            if (viewModel.currentDestination.value == ConsoleTab.HOME.id) {
                viewModel.focusGameAt(0)
                true
            } else false
        }
        PortalAction.JUMP_LAST -> {
            if (viewModel.currentDestination.value == ConsoleTab.HOME.id) {
                val last = (viewModel.hubGames.value.size - 1).coerceAtLeast(0)
                viewModel.focusGameAt(last)
                true
            } else false
        }
        PortalAction.CONFIRM -> {
            if (viewModel.currentDestination.value == ConsoleTab.HOME.id && viewModel.selectedGame.value == null) {
                viewModel.confirmFocusedGame()
                true
            } else false
        }
        PortalAction.LIBRARY_SHORTCUT -> {
            if (viewModel.selectedGame.value == null) {
                viewModel.navigateTo(ConsoleTab.LIBRARY.id)
                true
            } else false
        }
        PortalAction.INSPECT -> {
            if (viewModel.currentDestination.value == ConsoleTab.HOME.id && viewModel.selectedGame.value == null) {
                viewModel.inspectFocusedGame()
                true
            } else false
        }
        PortalAction.SETTINGS_SHORTCUT -> {
            if (viewModel.selectedGame.value == null) {
                viewModel.navigateTo(ConsoleTab.SETTINGS.id)
                true
            } else false
        }
        PortalAction.BACK -> {
            when {
                viewModel.selectedGame.value != null -> {
                    viewModel.selectGame(null)
                    true
                }
                viewModel.currentDestination.value != ConsoleTab.HOME.id -> {
                    viewModel.returnHome()
                    true
                }
                onReturnToAeternum != null -> {
                    onReturnToAeternum()
                    true
                }
                else -> false
            }
        }
    }
}
