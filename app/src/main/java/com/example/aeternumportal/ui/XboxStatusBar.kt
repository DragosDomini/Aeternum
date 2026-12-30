package com.example.aeternumportal.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cyndyr.crossworlds.R
import com.example.aeternumportal.ui.theme.*
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Single-row horizontal console header tailored for landscape handheld play.
 * Keeps vertical height minimal so hero artwork and game tiles remain front and center.
 */
@Composable
fun XboxStatusBar(
    currentDestination: String,
    profileLabel: String,
    gamesSubtitle: String,
    hostLabel: String = "Aeternum",
    controllerName: String? = null,
    onReturnToAeternum: (() -> Unit)? = null,
    onSelectTab: (String) -> Unit,
    onBackHome: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    var currentTime by remember { mutableStateOf(formatTime()) }
    LaunchedEffect(Unit) {
        while (true) {
            currentTime = formatTime()
            delay(30_000L)
        }
    }

    val isHome = currentDestination == ConsoleTab.HOME.id

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(DeepBlack.copy(alpha = if (isHome) 0.56f else 0.94f))
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Horizontal + WindowInsetsSides.Top
                )
            )
            .padding(horizontal = 18.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Left anchor: Return pill / Profile pill OR Back button + section label
        if (isHome) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (onReturnToAeternum != null) {
                    val returnShape = CircleShape
                    Surface(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(returnShape)
                            .consoleFocusBorder(returnShape, focusedColor = PureWhite)
                            .clickable { onReturnToAeternum() }
                            .testTag("aeternum_return_button"),
                        shape = returnShape,
                        color = CelestialGold,
                        border = BorderStroke(1.dp, PureWhite.copy(alpha = 0.45f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.return_to_aeternum),
                                tint = DeepBlack,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = hostLabel.uppercase(),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = DeepBlack,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                val profileShape = CircleShape
                Surface(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(profileShape)
                        .consoleFocusBorder(profileShape)
                        .clickable { onOpenSettings() }
                        .testTag("xbox_profile_pill"),
                    shape = profileShape,
                    color = Charcoal.copy(alpha = 0.8f),
                    border = BorderStroke(1.dp, CelestialGold.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(CelestialGold),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Person,
                                contentDescription = "Steam Profile",
                                tint = DeepBlack,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Column(modifier = Modifier.widthIn(max = 128.dp)) {
                            Text(
                                text = profileLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = PureWhite,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = gamesSubtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = CelestialGold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        } else {
            val title = when (currentDestination) {
                ConsoleTab.LIBRARY.id -> "LIBRARY"
                ConsoleTab.COLLECTIONS.id -> "COLLECTIONS"
                ConsoleTab.SETTINGS.id -> "SETTINGS"
                else -> "AETERNUM"
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(
                    onClick = onBackHome,
                    modifier = Modifier
                        .consoleFocusBorder(CircleShape)
                        .testTag("xbox_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.back_to_command_center),
                        tint = CelestialGold
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = PureWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Center: Inline horizontal console tab strip
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ConsoleTab.entries.forEach { tab ->
                val selected = currentDestination == tab.id
                val tabShape = RoundedCornerShape(18.dp)
                Surface(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(tabShape)
                        .consoleFocusBorder(tabShape, focusedColor = PureWhite)
                        .clickable { onSelectTab(tab.id) }
                        .testTag("console_tab_${tab.id}"),
                    shape = tabShape,
                    color = if (selected) CelestialGold else Charcoal.copy(alpha = 0.72f),
                    border = BorderStroke(
                        1.dp,
                        if (selected) CelestialGold else PureWhite.copy(alpha = 0.14f)
                    )
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (selected) DeepBlack else PureWhite.copy(alpha = 0.85f),
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // Right cluster: Controller indicator, Search, Settings, Clock
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (controllerName != null) {
                Icon(
                    imageVector = Icons.Default.Gamepad,
                    contentDescription = "Connected controller: $controllerName",
                    tint = CelestialGold,
                    modifier = Modifier
                        .padding(horizontal = 6.dp)
                        .size(20.dp)
                        .testTag("connected_controller_icon")
                )
            }
            IconButton(
                onClick = onOpenSearch,
                modifier = Modifier
                    .consoleFocusBorder(CircleShape)
                    .testTag("xbox_search_button")
            ) {
                Icon(Icons.Default.Search, contentDescription = "Search Steam Library", tint = PureWhite.copy(alpha = 0.85f))
            }
            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier
                    .consoleFocusBorder(CircleShape)
                    .testTag("xbox_settings_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = "Settings",
                    tint = if (currentDestination == ConsoleTab.SETTINGS.id) CelestialGold else PureWhite.copy(alpha = 0.85f)
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = currentTime,
                style = MaterialTheme.typography.labelMedium,
                color = PureWhite.copy(alpha = 0.9f),
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

private fun formatTime(): String {
    return SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
}
