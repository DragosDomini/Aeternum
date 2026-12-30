package com.example.aeternumportal.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.aeternumportal.ui.theme.*

@Composable
fun CollectionsScreen(
    viewModel: PortalViewModel
) {
    val collections by viewModel.collections.collectAsStateWithLifecycle()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DeepBlack)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 12.dp)
        ) {
            Text(
                text = "STEAM COLLECTIONS",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = PureWhite
            )

            Spacer(modifier = Modifier.height(12.dp))

            if (collections.isEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = Charcoal,
                    border = BorderStroke(1.dp, SurfaceDark)
                ) {
                    Text(
                        text = "Connect from Aeternum or pin Steam games to organize collections.",
                        modifier = Modifier.padding(20.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Silver
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 270.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    items(collections, key = { it.id }) { col ->
                        val cardShape = MaterialTheme.shapes.large
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(cardShape)
                                .consoleFocusBorder(cardShape, focusedColor = PureWhite)
                                .clickable { viewModel.openCollectionInLibrary(col.id) }
                                .testTag("collection_${col.id}"),
                            shape = cardShape,
                            color = Charcoal,
                            border = BorderStroke(1.dp, CelestialGold.copy(alpha = 0.35f))
                        ) {
                            Row(
                                modifier = Modifier.padding(18.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    Icon(Icons.Default.Folder, contentDescription = null, tint = CelestialGold, modifier = Modifier.size(30.dp))
                                    Column {
                                        Text(
                                            col.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = PureWhite,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            col.subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Silver,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text("${col.appIds.size} games", style = MaterialTheme.typography.labelSmall, color = CelestialGold)
                                    }
                                }
                                Icon(Icons.Default.ChevronRight, contentDescription = "Open Collection", tint = Silver)
                            }
                        }
                    }
                }
            }
        }
    }
}
