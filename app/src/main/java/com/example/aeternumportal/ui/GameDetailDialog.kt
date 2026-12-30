package com.example.aeternumportal.ui

import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.aeternumportal.data.SteamGame
import com.example.aeternumportal.data.rememberSteamArtwork
import com.example.aeternumportal.ui.theme.*

@Composable
fun GameDetailDialog(
    game: SteamGame,
    onDismiss: () -> Unit,
    onTogglePin: () -> Unit,
    onOpenInSteam: () -> Unit,
    onLaunch: () -> Unit
) {
    val artwork = rememberSteamArtwork(game.headerImageUrl, game.fallbackImageUrl)
    val launchFocusRequester = remember { FocusRequester() }

    LaunchedEffect(game.appId) {
        runCatching { launchFocusRequester.requestFocus() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 720.dp)
                .heightIn(max = 320.dp)
                .padding(horizontal = 24.dp, vertical = 12.dp)
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (keyEvent.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> {
                            onDismiss()
                            true
                        }
                        KeyEvent.KEYCODE_BUTTON_X -> {
                            onTogglePin()
                            true
                        }
                        KeyEvent.KEYCODE_BUTTON_Y -> {
                            onOpenInSteam()
                            true
                        }
                        else -> false
                    }
                },
            shape = MaterialTheme.shapes.extraLarge,
            color = Charcoal,
            border = BorderStroke(1.dp, CelestialGold)
        ) {
            // Side-by-side widescreen dialog for horizontal console play
            Row(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .weight(0.45f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp))
                        .background(SurfaceDark)
                ) {
                    if (artwork != null) {
                        Image(
                            bitmap = artwork.bitmap,
                            contentDescription = game.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.SportsEsports,
                            contentDescription = null,
                            tint = CelestialGold,
                            modifier = Modifier
                                .size(48.dp)
                                .align(Alignment.Center)
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(0.55f)
                        .fillMaxHeight()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(
                                text = game.title,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = PureWhite,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )

                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .consoleFocusBorder(CircleShape)
                                    .testTag("game_detail_close")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close",
                                    tint = PureWhite
                                )
                            }
                        }

                        Text(
                            text = listOf(
                                if (game.isOwned) "Owned on Steam" else game.category,
                                game.developers,
                                game.releaseDate
                            ).filter { it.isNotBlank() }.joinToString(" • "),
                            style = MaterialTheme.typography.bodySmall,
                            color = CelestialGold
                        )

                        if (game.shortDescription.isNotBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = game.shortDescription,
                                style = MaterialTheme.typography.bodySmall,
                                color = Silver,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Text(
                            text = buildList {
                                add("AppID ${game.appId}")
                                if (game.playtimeLabel.isNotBlank()) add(game.playtimeLabel)
                                if (game.lastLaunchedLabel.isNotBlank()) add(game.lastLaunchedLabel)
                                game.metacriticScore?.let { add("Metacritic $it") }
                            }.joinToString("  •  "),
                            style = MaterialTheme.typography.labelMedium,
                            color = PureWhite
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            IconButton(
                                onClick = onTogglePin,
                                modifier = Modifier
                                    .consoleFocusBorder(CircleShape)
                                    .testTag("game_detail_pin")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PushPin,
                                    contentDescription = if (game.isPinned) "Unpin from Hub" else "Pin to Hub",
                                    tint = if (game.isPinned) CelestialGold else Silver
                                )
                            }
                            IconButton(
                                onClick = onOpenInSteam,
                                modifier = Modifier
                                    .consoleFocusBorder(CircleShape)
                                    .testTag("game_detail_steam")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.OpenInNew,
                                    contentDescription = "Open in Steam",
                                    tint = Silver
                                )
                            }
                        }

                        Button(
                            onClick = onLaunch,
                            colors = ButtonDefaults.buttonColors(containerColor = CelestialGold, contentColor = DeepBlack),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .focusRequester(launchFocusRequester)
                                .consoleFocusBorder(RoundedCornerShape(24.dp), focusedColor = PureWhite)
                                .testTag("game_detail_launch")
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("ENTER PORTAL", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
