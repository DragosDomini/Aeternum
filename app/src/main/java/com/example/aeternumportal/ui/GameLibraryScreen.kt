package com.example.aeternumportal.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.aeternumportal.data.SteamGame
import com.example.aeternumportal.data.rememberSteamArtwork
import com.example.aeternumportal.ui.theme.*

@Composable
fun GameLibraryScreen(
    viewModel: PortalViewModel
) {
    val allGames by viewModel.allLibraryGames.collectAsStateWithLifecycle()
    val collections by viewModel.collections.collectAsStateWithLifecycle()
    val searchQuery by viewModel.librarySearchQuery.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val sortOrder by viewModel.sortOrder.collectAsStateWithLifecycle()
    val activeCollectionId by viewModel.activeCollectionId.collectAsStateWithLifecycle()

    val categories = listOf("All", "Pinned", "Recent", "Most Played")
    val activeCollection = collections.find { it.id == activeCollectionId }

    val filteredGames = remember(allGames, searchQuery, selectedCategory, sortOrder, activeCollectionId, collections) {
        allGames.filter { game ->
            val matchesCollection = activeCollection == null || activeCollection.appIds.contains(game.appId)
            val matchesSearch = game.title.contains(searchQuery, ignoreCase = true) ||
                game.category.contains(searchQuery, ignoreCase = true) ||
                game.appId.toString().contains(searchQuery)
            val matchesCategory = when (selectedCategory) {
                "Pinned" -> game.isPinned
                "Recent" -> game.isRecentlyPlayed || game.lastLaunchedMillis > 0L
                "Most Played" -> game.playtimeMinutes > 0
                else -> true
            }
            matchesCollection && matchesSearch && matchesCategory
        }.let { list ->
            when (sortOrder) {
                GameSortOrder.RECENT -> list.sortedWith(
                    compareByDescending<SteamGame> { it.lastLaunchedMillis }
                        .thenByDescending { it.isRecentlyPlayed }
                        .thenByDescending { it.isPinned }
                        .thenByDescending { it.isOwned }
                )
                GameSortOrder.PLAYTIME -> list.sortedByDescending { it.playtimeMinutes }
                GameSortOrder.TITLE -> list.sortedBy { it.title.lowercase() }
            }
        }
    }

    val recentlyPlayed = remember(allGames) {
        allGames.filter { it.isRecentlyPlayed || it.lastLaunchedMillis > 0L }
            .sortedByDescending { it.lastLaunchedMillis }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(DeepBlack, Charcoal.copy(alpha = 0.7f), DeepBlack)
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 10.dp)
        ) {
            if (activeCollection != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = activeCollection.title.uppercase(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = PureWhite,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = activeCollection.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = CelestialGold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextButton(
                        onClick = { viewModel.clearCollectionFilter() },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .consoleFocusBorder(RoundedCornerShape(8.dp))
                    ) {
                        Text("SHOW ALL", color = CelestialGold)
                    }
                }
            }

            // Compact single-row horizontal toolbar for maximum vertical game space
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { viewModel.setLibrarySearchQuery(it) },
                    placeholder = { Text("Search Steam games or AppID...", color = Silver, maxLines = 1) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = CelestialGold) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { viewModel.setLibrarySearchQuery("") }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear Search", tint = Silver)
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("library_search_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CelestialGold,
                        unfocusedBorderColor = SurfaceDark,
                        focusedTextColor = PureWhite,
                        unfocusedTextColor = PureWhite,
                        focusedContainerColor = Charcoal,
                        unfocusedContainerColor = Charcoal
                    ),
                    shape = MaterialTheme.shapes.medium
                )

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(categories) { category ->
                        FilterChip(
                            selected = selectedCategory == category && activeCollection == null,
                            onClick = { viewModel.setCategory(category) },
                            label = { Text(category, maxLines = 1) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .consoleFocusBorder(RoundedCornerShape(8.dp), focusedColor = PureWhite),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CelestialGold,
                                selectedLabelColor = DeepBlack,
                                containerColor = Charcoal,
                                labelColor = Silver
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selectedCategory == category && activeCollection == null,
                                selectedBorderColor = CelestialGold,
                                borderColor = SurfaceDark
                            )
                        )
                    }
                }

                var sortExpanded by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(
                        onClick = { sortExpanded = true },
                        border = BorderStroke(1.dp, SurfaceDark),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = Charcoal,
                            contentColor = CelestialGold
                        ),
                        modifier = Modifier
                            .heightIn(min = 52.dp)
                            .consoleFocusBorder(RoundedCornerShape(24.dp), focusedColor = PureWhite)
                            .testTag("library_sort_button")
                    ) {
                        Icon(Icons.Default.SwapVert, contentDescription = "Sort", modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("SORT", style = MaterialTheme.typography.labelMedium)
                    }
                    DropdownMenu(
                        expanded = sortExpanded,
                        onDismissRequest = { sortExpanded = false },
                        containerColor = Charcoal
                    ) {
                        GameSortOrder.entries.forEach { order ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = order.label,
                                        color = if (order == sortOrder) CelestialGold else PureWhite
                                    )
                                },
                                onClick = {
                                    viewModel.setSortOrder(order)
                                    sortExpanded = false
                                }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Multi-column landscape grid for Steam games
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 290.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                if (searchQuery.isEmpty() && activeCollection == null && selectedCategory == "All" && recentlyPlayed.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "RECENTLY PLAYED",
                                style = MaterialTheme.typography.labelMedium,
                                color = CelestialGold
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(recentlyPlayed, key = { "recent_${it.appId}" }) { game ->
                                    RecentSteamCard(
                                        game = game,
                                        onClick = { viewModel.beginPortalLaunch(game) }
                                    )
                                }
                            }
                            Text(
                                text = "ALL STEAM TITLES (${filteredGames.size})",
                                style = MaterialTheme.typography.labelMedium,
                                color = Silver
                            )
                        }
                    }
                }

                if (filteredGames.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.large,
                            color = Charcoal,
                            border = BorderStroke(1.dp, SurfaceDark)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                Icon(Icons.Default.SearchOff, contentDescription = null, tint = CelestialGold, modifier = Modifier.size(34.dp))
                                Column {
                                    Text("No Steam games to display", style = MaterialTheme.typography.titleMedium, color = PureWhite)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text("Open from Aeternum to load your Steam library, or clear your search filter.", style = MaterialTheme.typography.bodySmall, color = Silver)
                                }
                            }
                        }
                    }
                } else {
                    items(filteredGames, key = { it.appId }) { game ->
                        SteamLibraryCard(
                            game = game,
                            onInspect = { viewModel.selectGame(game) },
                            onLaunch = { viewModel.beginPortalLaunch(game) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentSteamCard(game: SteamGame, onClick: () -> Unit) {
    val artwork = rememberSteamArtwork(game.headerImageUrl, game.fallbackImageUrl)
    val cardShape = MaterialTheme.shapes.large
    Surface(
        modifier = Modifier
            .width(210.dp)
            .clip(cardShape)
            .consoleFocusBorder(cardShape, focusedColor = PureWhite)
            .clickable(onClick = onClick)
            .testTag("recent_game_${game.appId}"),
        shape = cardShape,
        color = Charcoal,
        border = BorderStroke(1.dp, CelestialGold.copy(alpha = 0.45f))
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
                    .background(SurfaceDark)
            ) {
                if (artwork != null) {
                    Image(
                        bitmap = artwork.bitmap,
                        contentDescription = game.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            Column(modifier = Modifier.padding(10.dp)) {
                Text(
                    text = game.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = PureWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = game.playtimeLabel.ifBlank { game.lastLaunchedLabel }.ifBlank { game.category },
                    style = MaterialTheme.typography.labelSmall,
                    color = CelestialGold
                )
            }
        }
    }
}

@Composable
private fun SteamLibraryCard(
    game: SteamGame,
    onInspect: () -> Unit,
    onLaunch: () -> Unit
) {
    val artwork = rememberSteamArtwork(game.headerImageUrl, game.fallbackImageUrl)
    val cardShape = MaterialTheme.shapes.large
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .consoleFocusBorder(cardShape, focusedColor = PureWhite)
            .clickable(onClick = onInspect)
            .testTag("game_card_${game.appId}"),
        shape = cardShape,
        color = Charcoal,
        border = BorderStroke(1.dp, if (game.isPinned || game.isOwned) CelestialGold.copy(alpha = 0.45f) else SurfaceDark)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(96.dp)
                    .height(52.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(SurfaceDark),
                contentAlignment = Alignment.Center
            ) {
                if (artwork != null) {
                    Image(
                        bitmap = artwork.bitmap,
                        contentDescription = game.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(Icons.Default.SportsEsports, contentDescription = null, tint = CelestialGold)
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = game.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = PureWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = listOf(
                        game.category,
                        game.playtimeLabel.ifBlank { game.lastLaunchedLabel }
                    ).filter { it.isNotBlank() }.joinToString(" • "),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (game.isOwned) CelestialGold else Silver,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Button(
                onClick = onLaunch,
                colors = ButtonDefaults.buttonColors(containerColor = CelestialGold, contentColor = DeepBlack),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .consoleFocusBorder(RoundedCornerShape(24.dp), focusedColor = PureWhite)
                    .testTag("library_launch_${game.appId}")
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(2.dp))
                Text("PLAY", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
