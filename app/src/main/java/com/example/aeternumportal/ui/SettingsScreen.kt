package com.example.aeternumportal.ui

import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cyndyr.crossworlds.pcruntime.DeviceCompatibilityStatus
import com.cyndyr.crossworlds.pcruntime.PcRuntimeManager
import com.example.aeternumportal.data.PortalAction
import com.example.aeternumportal.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(
    viewModel: PortalViewModel,
    onOpenBigPicture: () -> Unit
) {
    val enhancedVisuals by viewModel.enhancedVisuals.collectAsStateWithLifecycle()
    val motionReduction by viewModel.motionReduction.collectAsStateWithLifecycle()
    val steamProfile by viewModel.steamProfile.collectAsStateWithLifecycle()
    val ownedGames by viewModel.ownedGames.collectAsStateWithLifecycle()
    val customMappings by viewModel.customKeyMappings.collectAsStateWithLifecycle()
    val connectedController = rememberConnectedControllerName()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    var pcStatus by remember { mutableStateOf(PcRuntimeManager.getRuntimeStatus(context)) }
    var isAssessingPc by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                pcStatus = PcRuntimeManager.getRuntimeStatus(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var remappingAction by remember { mutableStateOf<PortalAction?>(null) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DeepBlack)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "PORTAL SETTINGS",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = PureWhite
                )

                if (customMappings.isNotEmpty()) {
                    TextButton(
                        onClick = { viewModel.resetKeyMappings() },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .consoleFocusBorder(RoundedCornerShape(8.dp))
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = CelestialGold, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("RESET BINDINGS", color = CelestialGold, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 2-pane horizontal settings layout for landscape screens
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = Charcoal,
                        border = BorderStroke(1.dp, CelestialGold.copy(alpha = 0.4f))
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Text(
                                text = steamProfile?.personaName ?: "Aeternum Steam Bridge",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = PureWhite
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (ownedGames.isNotEmpty()) {
                                    "${ownedGames.size} Steam games supplied by Aeternum."
                                } else {
                                    "Your Steam library is provided directly by Aeternum when opened through the portal button."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = Silver
                            )
                        }
                    }

                    val pcGateColor = when (pcStatus.assessment.status) {
                        DeviceCompatibilityStatus.COMPATIBLE -> CelestialGold
                        DeviceCompatibilityStatus.PARTIALLY_COMPATIBLE,
                        DeviceCompatibilityStatus.EXPERIMENTAL -> Silver
                        DeviceCompatibilityStatus.INCOMPATIBLE,
                        DeviceCompatibilityStatus.UNABLE_TO_VERIFY -> MaterialTheme.colorScheme.error
                    }
                    val pcCaps = pcStatus.assessment.capabilities
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = Charcoal,
                        border = BorderStroke(1.dp, pcGateColor.copy(alpha = 0.45f))
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "PC RUNTIME & COMPATIBILITY",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = pcGateColor
                            )
                            Text(
                                text = "Gate: ${pcStatus.assessment.status.label} · Missing components: ${pcStatus.missingBaselineComponents.size}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = PureWhite
                            )
                            Text(
                                text = "ARM64: ${if (pcCaps.isArm64) "Yes" else "No"} · " +
                                    "RAM: ${pcCaps.totalRamMb?.let { "$it MB" } ?: "Unknown"} · " +
                                    "Vulkan: ${pcCaps.vulkanVersionLabel} · " +
                                    "Pages: ${pcCaps.pageSizeLabel}",
                                style = MaterialTheme.typography.bodySmall,
                                color = Silver
                            )
                            Text(
                                text = "Windows .exe execution is not verified on hardware yet (Milestone 2 pending).",
                                style = MaterialTheme.typography.labelSmall,
                                color = Silver
                            )
                            OutlinedButton(
                                onClick = {
                                    if (!isAssessingPc) {
                                        isAssessingPc = true
                                        coroutineScope.launch {
                                            try {
                                                val refreshed = withContext(Dispatchers.IO) {
                                                    PcRuntimeManager.assessDeviceCompatibility(context)
                                                    PcRuntimeManager.getRuntimeStatus(context)
                                                }
                                                pcStatus = refreshed
                                            } finally {
                                                isAssessingPc = false
                                            }
                                        }
                                    }
                                },
                                enabled = !isAssessingPc,
                                border = BorderStroke(1.dp, CelestialGold.copy(alpha = 0.5f)),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = CelestialGold),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .consoleFocusBorder(RoundedCornerShape(12.dp), focusedColor = PureWhite)
                                    .testTag("pc_runtime_reassess")
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    if (isAssessingPc) "ASSESSING…" else "RE-ASSESS DEVICE",
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = Charcoal,
                        border = BorderStroke(1.dp, if (connectedController != null) CelestialGold.copy(alpha = 0.5f) else SurfaceDark)
                    ) {
                        Row(
                            modifier = Modifier.padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Gamepad,
                                contentDescription = "Controller Status",
                                tint = if (connectedController != null) CelestialGold else Silver,
                                modifier = Modifier.size(28.dp)
                            )
                            Column {
                                Text(
                                    text = if (connectedController != null) "Controller Connected" else "No Controller Detected",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = PureWhite
                                )
                                Text(
                                    text = connectedController
                                        ?: "Pair an Xbox, PlayStation, or USB handheld gamepad for full console control.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (connectedController != null) CelestialGold else Silver
                                )
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = onOpenBigPicture,
                        border = BorderStroke(1.dp, CelestialGold.copy(alpha = 0.55f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = CelestialGold),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .consoleFocusBorder(RoundedCornerShape(26.dp), focusedColor = PureWhite)
                            .testTag("open_steam_big_picture")
                    ) {
                        Icon(Icons.Default.OpenInNew, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("OPEN STEAM BIG PICTURE", fontWeight = FontWeight.Bold)
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SettingToggleItem(
                        title = "Enhanced Console Visuals",
                        subtitle = "Enable dynamic Steam hero artwork, accent lighting, and orbiting portal rings",
                        checked = enhancedVisuals,
                        testTag = "setting_enhanced_visuals",
                        onCheckedChange = { viewModel.setEnhancedVisuals(it) }
                    )
                    SettingToggleItem(
                        title = "Motion Reduction",
                        subtitle = "Use gentle fade transitions instead of full-speed portal warp motion",
                        checked = motionReduction,
                        testTag = "setting_motion_reduction",
                        onCheckedChange = { viewModel.setMotionReduction(it) }
                    )

                    // Controller Key Remapping Section
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = Charcoal,
                        border = BorderStroke(1.dp, SurfaceDark)
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Text(
                                text = "Controller Key Mappings",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = PureWhite
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Select any action below to remap its controller button",
                                style = MaterialTheme.typography.bodySmall,
                                color = Silver
                            )

                            Spacer(modifier = Modifier.height(12.dp))

                            PortalAction.entries.forEach { action ->
                                val currentCode = customMappings[action.id] ?: action.defaultKeyCode
                                val buttonName = keycodeName(currentCode)
                                val isCustom = customMappings.containsKey(action.id)

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = action.title,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = PureWhite,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = action.description,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Silver
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = { remappingAction = action },
                                        border = BorderStroke(1.dp, if (isCustom) CelestialGold else SurfaceDark),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = DeepBlack,
                                            contentColor = if (isCustom) CelestialGold else PureWhite
                                        ),
                                        modifier = Modifier
                                            .heightIn(min = 42.dp)
                                            .consoleFocusBorder(RoundedCornerShape(8.dp))
                                            .testTag("remap_button_${action.id}")
                                    ) {
                                        Text(
                                            text = buttonName,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }

        remappingAction?.let { action ->
            KeyRemapDialog(
                action = action,
                onDismiss = { remappingAction = null },
                onKeyCaptured = { keyCode ->
                    viewModel.updateKeyMapping(action.id, keyCode)
                    remappingAction = null
                }
            )
        }
    }
}

@Composable
fun KeyRemapDialog(
    action: PortalAction,
    onDismiss: () -> Unit,
    onKeyCaptured: (Int) -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .width(420.dp)
                .wrapContentHeight()
                .padding(24.dp)
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val code = event.nativeKeyEvent.keyCode
                    if (code != KeyEvent.KEYCODE_BACK && code != KeyEvent.KEYCODE_UNKNOWN) {
                        onKeyCaptured(code)
                        true
                    } else {
                        false
                    }
                },
            shape = MaterialTheme.shapes.extraLarge,
            color = Charcoal,
            border = BorderStroke(2.dp, CelestialGold)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Gamepad,
                    contentDescription = null,
                    tint = CelestialGold,
                    modifier = Modifier.size(42.dp)
                )

                Text(
                    text = "Press Any Controller Button",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = PureWhite
                )

                Text(
                    text = "Press the gamepad button you want to assign to:\n\"${action.title}\"",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Silver,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )

                Spacer(modifier = Modifier.height(6.dp))

                OutlinedButton(
                    onClick = onDismiss,
                    border = BorderStroke(1.dp, SurfaceDark),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = PureWhite),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("CANCEL")
                }
            }
        }
    }
}

fun keycodeName(keyCode: Int): String {
    return when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> "A / Cross"
        KeyEvent.KEYCODE_BUTTON_B -> "B / Circle"
        KeyEvent.KEYCODE_BUTTON_X -> "X / Square"
        KeyEvent.KEYCODE_BUTTON_Y -> "Y / Triangle"
        KeyEvent.KEYCODE_BUTTON_L1 -> "LB / L1"
        KeyEvent.KEYCODE_BUTTON_R1 -> "RB / R1"
        KeyEvent.KEYCODE_BUTTON_L2 -> "LT / L2"
        KeyEvent.KEYCODE_BUTTON_R2 -> "RT / R2"
        KeyEvent.KEYCODE_BUTTON_THUMBL -> "L3"
        KeyEvent.KEYCODE_BUTTON_THUMBR -> "R3"
        KeyEvent.KEYCODE_BUTTON_START -> "Start / Options"
        KeyEvent.KEYCODE_BUTTON_SELECT -> "Select / Share"
        KeyEvent.KEYCODE_DPAD_CENTER -> "D-Pad Center"
        else -> KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_")
    }
}

@Composable
private fun SettingToggleItem(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    val cardShape = MaterialTheme.shapes.large
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .consoleFocusBorder(cardShape, focusedColor = PureWhite),
        shape = cardShape,
        color = Charcoal,
        border = BorderStroke(1.dp, SurfaceDark)
    ) {
        Row(
            modifier = Modifier.padding(18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PureWhite)
                Spacer(modifier = Modifier.height(4.dp))
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Silver)
            }
            Spacer(modifier = Modifier.width(12.dp))
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = Modifier.testTag(testTag),
                colors = SwitchDefaults.colors(
                    checkedThumbColor = DeepBlack,
                    checkedTrackColor = CelestialGold,
                    uncheckedThumbColor = Silver,
                    uncheckedTrackColor = SurfaceDark
                )
            )
        }
    }
}
