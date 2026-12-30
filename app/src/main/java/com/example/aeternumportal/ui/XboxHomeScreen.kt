package com.example.aeternumportal.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.aeternumportal.data.SteamGame
import com.example.aeternumportal.data.rememberSteamArtwork
import com.example.aeternumportal.ui.theme.*

private data class PortalGatewayUi(
    val tabId: String,
    val title: String,
    val subtitle: String,
    val accent: Color,
    val icon: ImageVector
)

@Composable
fun XboxHomeScreen(
    viewModel: PortalViewModel,
    topBarHeightDp: Dp = 68.dp,
    bottomBarHeightDp: Dp = 36.dp,
    hostLabel: String = "Aeternum",
    onReturnToAeternum: (() -> Unit)? = null,
    onNavigate: (String) -> Unit
) {
    val hubGames by viewModel.hubGames.collectAsStateWithLifecycle()
    val ownedGames by viewModel.ownedGames.collectAsStateWithLifecycle()
    val collections by viewModel.collections.collectAsStateWithLifecycle()
    val focusedIdx by viewModel.focusedGameIndex.collectAsStateWithLifecycle()
    val enhancedVisuals by viewModel.enhancedVisuals.collectAsStateWithLifecycle()
    val motionReduction by viewModel.motionReduction.collectAsStateWithLifecycle()

    val safeIndex = focusedIdx.coerceIn(0, (hubGames.size - 1).coerceAtLeast(0))
    val focusedGame = hubGames.getOrNull(safeIndex)
    val focusedArtwork = focusedGame?.let { rememberSteamArtwork(it.headerImageUrl, it.fallbackImageUrl) }

    val tileRowState = rememberLazyListState()
    LaunchedEffect(safeIndex, hubGames.size) {
        if (hubGames.isNotEmpty()) {
            tileRowState.animateScrollToItem(safeIndex)
        }
    }

    val targetAccent = when {
        focusedArtwork != null -> Color(focusedArtwork.accentColorHex)
        focusedGame != null -> Color(focusedGame.accentColorHex)
        else -> CelestialGold
    }
    val animatedAccent by animateColorAsState(
        targetValue = targetAccent,
        animationSpec = if (motionReduction) snap() else spring(),
        label = "aeternumHubAccent"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "portalOrbit")
    val orbitAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 18000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "portalRotation"
    )
    val effectiveOrbit = if (motionReduction) 0f else orbitAngle

    val portalGateways = buildList {
        if (onReturnToAeternum != null) {
            add(PortalGatewayUi("aeternum_return", "$hostLabel Gate", "Return to $hostLabel", CelestialGold, Icons.Default.Public))
        }
        add(PortalGatewayUi(ConsoleTab.LIBRARY.id, "Steam Library", if (ownedGames.isNotEmpty()) "${ownedGames.size} Owned" else "${hubGames.size} Pinned", CelestialGold, Icons.Default.SportsEsports))
        add(PortalGatewayUi(ConsoleTab.COLLECTIONS.id, "Collections", "${collections.size} Shelves", AccentPurple, Icons.Default.Folder))
        add(PortalGatewayUi(ConsoleTab.SETTINGS.id, "System Core", "Console Config", AccentGreen, Icons.Default.Settings))
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Full-bleed horizontal hero artwork tinted into deep black
        if (focusedArtwork != null && enhancedVisuals) {
            Image(
                bitmap = focusedArtwork.bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(0.42f)
            )
        }

        // Horizontal left-to-right scrim keeps text crisp on the left and artwork vivid on the right
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            DeepBlack.copy(alpha = 0.94f),
                            DeepBlack.copy(alpha = 0.72f),
                            animatedAccent.copy(alpha = if (enhancedVisuals) 0.16f else 0.08f),
                            DeepBlack.copy(alpha = 0.45f)
                        )
                    )
                )
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            DeepBlack.copy(alpha = 0.45f),
                            Color.Transparent,
                            DeepBlack.copy(alpha = 0.85f),
                            DeepBlack
                        )
                    )
                )
        )

        if (enhancedVisuals) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val baseRadius = size.minDimension * 0.28f
                if (baseRadius > 0f) {
                    val portalCenter = Offset(size.width * 0.76f, size.height * 0.42f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                PureWhite.copy(alpha = 0.22f),
                                animatedAccent.copy(alpha = 0.34f),
                                CelestialGold.copy(alpha = 0.12f),
                                Color.Transparent
                            ),
                            center = portalCenter,
                            radius = baseRadius * 2.0f
                        ),
                        radius = baseRadius * 2.0f,
                        center = portalCenter
                    )
                    rotate(degrees = effectiveOrbit, pivot = portalCenter) {
                        drawCircle(
                            color = CelestialGold.copy(alpha = 0.48f),
                            radius = baseRadius * 1.15f,
                            center = portalCenter,
                            style = Stroke(width = 3f)
                        )
                        drawCircle(
                            color = animatedAccent.copy(alpha = 0.65f),
                            radius = baseRadius * 0.86f,
                            center = portalCenter,
                            style = Stroke(width = 2f)
                        )
                    }
                    rotate(degrees = -effectiveOrbit * 1.4f, pivot = portalCenter) {
                        drawCircle(
                            color = PureWhite.copy(alpha = 0.30f),
                            radius = baseRadius * 0.56f,
                            center = portalCenter,
                            style = Stroke(width = 2f)
                        )
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
            contentPadding = PaddingValues(
                top = topBarHeightDp + 10.dp,
                bottom = bottomBarHeightDp + 22.dp
            ),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            if (focusedGame != null) {
                // Widescreen Hero Stage: Left details/actions, Right open portal showcase
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .widthIn(max = 520.dp)
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = CelestialGold,
                                    border = BorderStroke(1.dp, CelestialGold.copy(alpha = 0.6f))
                                ) {
                                    Text(
                                        text = if (focusedGame.isPinned) "PINNED PORTAL" else focusedGame.category.uppercase(),
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = DeepBlack
                                    )
                                }
                                val meta = focusedGame.playtimeLabel
                                    .ifBlank { focusedGame.lastLaunchedLabel }
                                    .ifBlank { "AppID ${focusedGame.appId}" }
                                Text(
                                    text = meta,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = PureWhite.copy(alpha = 0.88f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            Text(
                                text = focusedGame.title,
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = PureWhite,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )

                            if (focusedGame.shortDescription.isNotBlank()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = focusedGame.shortDescription,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Silver,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Button(
                                    onClick = { viewModel.beginPortalLaunch(focusedGame) },
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = CelestialGold,
                                        contentColor = DeepBlack
                                    ),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .consoleFocusBorder(RoundedCornerShape(8.dp), focusedColor = PureWhite)
                                        .testTag("xbox_hero_play")
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("ENTER PORTAL", fontWeight = FontWeight.Bold)
                                }

                                FilledTonalButton(
                                    onClick = { viewModel.selectGame(focusedGame) },
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = Charcoal.copy(alpha = 0.9f),
                                        contentColor = PureWhite
                                    ),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .consoleFocusBorder(RoundedCornerShape(8.dp))
                                        .testTag("xbox_hero_card")
                                ) {
                                    Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("GAME CARD")
                                }

                                IconButton(
                                    onClick = { viewModel.togglePin(focusedGame) },
                                    modifier = Modifier
                                        .consoleFocusBorder(CircleShape)
                                        .testTag("xbox_hero_pin")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PushPin,
                                        contentDescription = if (focusedGame.isPinned) "Unpin from Hub" else "Pin to Hub",
                                        tint = if (focusedGame.isPinned) CelestialGold else PureWhite.copy(alpha = 0.85f)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.width(24.dp))
                    }
                }

                // Bottom-aligned Steam game tile dock visible right below the hero in landscape
                item {
                    LazyRow(
                        state = tileRowState,
                        contentPadding = PaddingValues(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        itemsIndexed(hubGames.take(24), key = { _, g -> g.appId }) { index, game ->
                            val isFocused = index == safeIndex
                            SteamHomeGameTile(
                                game = game,
                                isFocused = isFocused,
                                motionReduction = motionReduction,
                                onFocus = { viewModel.focusGameAt(index) },
                                onClick = {
                                    if (isFocused) {
                                        viewModel.beginPortalLaunch(game)
                                    } else {
                                        viewModel.focusGameAt(index)
                                    }
                                }
                            )
                        }

                        item(key = "all_steam_games_tile") {
                            val tileShape = RoundedCornerShape(10.dp)
                            Surface(
                                modifier = Modifier
                                    .width(126.dp)
                                    .height(84.dp)
                                    .clip(tileShape)
                                    .consoleFocusBorder(tileShape, focusedColor = PureWhite)
                                    .clickable { onNavigate(ConsoleTab.LIBRARY.id) }
                                    .testTag("xbox_my_games_tile"),
                                shape = tileShape,
                                color = SurfaceDark.copy(alpha = 0.92f),
                                border = BorderStroke(1.dp, CelestialGold.copy(alpha = 0.35f))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Apps,
                                        contentDescription = null,
                                        tint = CelestialGold,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Text(
                                        text = "All Steam\ngames",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = PureWhite
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp),
                        shape = MaterialTheme.shapes.large,
                        color = Charcoal.copy(alpha = 0.92f),
                        border = BorderStroke(1.dp, CelestialGold.copy(alpha = 0.4f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 22.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(20.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.SportsEsports,
                                contentDescription = null,
                                tint = CelestialGold,
                                modifier = Modifier.size(44.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Ready for Aeternum Steam Library",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = PureWhite
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Launch this portal from Aeternum to play your connected Steam games in widescreen with full controller support.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Silver
                                )
                            }
                            if (onReturnToAeternum != null) {
                                Button(
                                    onClick = onReturnToAeternum,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = CelestialGold,
                                        contentColor = DeepBlack
                                    ),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .consoleFocusBorder(RoundedCornerShape(8.dp), focusedColor = PureWhite)
                                ) {
                                    Text("RETURN TO ${hostLabel.uppercase()}", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            // Dimensional Portals Shelf (horizontal compact cards for landscape)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "DIMENSIONAL PORTALS",
                        modifier = Modifier.padding(horizontal = 24.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = CelestialGold
                    )

                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(portalGateways, key = { it.tabId }) { gateway ->
                            DimensionalPortalCard(
                                gateway = gateway,
                                orbitDegrees = effectiveOrbit,
                                onClick = {
                                    if (gateway.tabId == "aeternum_return") {
                                        onReturnToAeternum?.invoke()
                                    } else {
                                        onNavigate(gateway.tabId)
                                    }
                                }
                            )
                        }
                    }
                }
            }

            if (collections.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "STEAM COLLECTIONS",
                                style = MaterialTheme.typography.labelLarge,
                                color = Silver
                            )
                            TextButton(
                                onClick = { onNavigate(ConsoleTab.COLLECTIONS.id) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .consoleFocusBorder(RoundedCornerShape(8.dp))
                            ) {
                                Text("ALL SHELVES", color = CelestialGold, style = MaterialTheme.typography.labelMedium)
                            }
                        }

                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 24.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(collections, key = { it.id }) { col ->
                                val colShape = RoundedCornerShape(10.dp)
                                Surface(
                                    modifier = Modifier
                                        .width(220.dp)
                                        .clip(colShape)
                                        .consoleFocusBorder(colShape, focusedColor = PureWhite)
                                        .clickable { viewModel.openCollectionInLibrary(col.id) }
                                        .testTag("home_collection_${col.id}"),
                                    shape = colShape,
                                    color = Charcoal.copy(alpha = 0.9f),
                                    border = BorderStroke(1.dp, SurfaceDark)
                                ) {
                                    Column(modifier = Modifier.padding(14.dp)) {
                                        Text(
                                            text = col.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = PureWhite,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = "${col.appIds.size} games • ${col.subtitle}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Silver,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SteamHomeGameTile(
    game: SteamGame,
    isFocused: Boolean,
    motionReduction: Boolean,
    onFocus: () -> Unit,
    onClick: () -> Unit
) {
    val tileWidth by animateDpAsState(
        targetValue = if (isFocused) 208.dp else 164.dp,
        animationSpec = if (motionReduction) snap() else spring(),
        label = "steamTileWidth"
    )
    val tileHeight by animateDpAsState(
        targetValue = if (isFocused) 100.dp else 82.dp,
        animationSpec = if (motionReduction) snap() else spring(),
        label = "steamTileHeight"
    )
    val artwork = rememberSteamArtwork(game.headerImageUrl, game.fallbackImageUrl)
    val tileShape = RoundedCornerShape(10.dp)

    Surface(
        modifier = Modifier
            .width(tileWidth)
            .height(tileHeight)
            .clip(tileShape)
            .consoleFocusBorder(tileShape, focusedColor = PureWhite) { hasFocus ->
                if (hasFocus) onFocus()
            }
            .clickable(onClick = onClick)
            .testTag("xbox_tile_${game.appId}"),
        shape = tileShape,
        color = Charcoal,
        border = BorderStroke(
            width = if (isFocused) 2.5.dp else 1.dp,
            color = if (isFocused) CelestialGold else SurfaceDark
        )
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (artwork != null) {
                Image(
                    bitmap = artwork.bitmap,
                    contentDescription = game.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.linearGradient(colors = listOf(SurfaceDark, Charcoal, DeepBlack))),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.SportsEsports, contentDescription = null, tint = CelestialGold.copy(alpha = 0.6f))
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, DeepBlack.copy(alpha = 0.88f))
                        )
                    )
            )

            if (game.isPinned) {
                Icon(
                    imageVector = Icons.Default.PushPin,
                    contentDescription = "Pinned",
                    tint = CelestialGold,
                    modifier = Modifier
                        .size(16.dp)
                        .align(Alignment.TopEnd)
                        .padding(top = 6.dp, end = 6.dp)
                )
            }

            Text(
                text = game.title,
                style = if (isFocused) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = PureWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            )
        }
    }
}

@Composable
private fun DimensionalPortalCard(
    gateway: PortalGatewayUi,
    orbitDegrees: Float,
    onClick: () -> Unit
) {
    val cardShape = RoundedCornerShape(14.dp)
    Surface(
        modifier = Modifier
            .width(184.dp)
            .height(92.dp)
            .clip(cardShape)
            .consoleFocusBorder(cardShape, focusedColor = PureWhite)
            .clickable(onClick = onClick)
            .testTag("portal_gateway_${gateway.tabId}"),
        shape = cardShape,
        color = Charcoal.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, gateway.accent.copy(alpha = 0.48f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            gateway.accent.copy(alpha = 0.18f),
                            Charcoal,
                            DeepBlack
                        )
                    )
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier.size(52.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val r = size.minDimension * 0.44f
                    if (r > 0f) {
                        val center = Offset(size.width / 2f, size.height / 2f)
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(gateway.accent.copy(alpha = 0.35f), Color.Transparent),
                                center = center,
                                radius = r * 1.15f
                            ),
                            radius = r * 1.15f,
                            center = center
                        )
                        rotate(degrees = orbitDegrees, pivot = center) {
                            drawCircle(
                                color = gateway.accent,
                                radius = r,
                                center = center,
                                style = Stroke(width = 2.5f)
                            )
                            drawCircle(
                                color = CelestialGold,
                                radius = 3.0f,
                                center = Offset(center.x + r, center.y)
                            )
                        }
                        rotate(degrees = -orbitDegrees * 1.3f, pivot = center) {
                            drawCircle(
                                color = CelestialGold.copy(alpha = 0.65f),
                                radius = r * 0.74f,
                                center = center,
                                style = Stroke(width = 1.5f)
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(SurfaceDark.copy(alpha = 0.85f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = gateway.icon,
                        contentDescription = null,
                        tint = gateway.accent,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = gateway.title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = PureWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = gateway.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = gateway.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
