package com.example.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.GppGood
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.IntruderPhoto
import com.example.ui.theme.AlertCrimson
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.SignalEmerald

/**
 * Main Screen: Top App Bar (App Name + Settings Gear), Master Protection Toggle Card,
 * and 2-column Captured Intruder Photos Grid with exact date & time stamps.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    state: SentinelUiState,
    snackbarHostState: SnackbarHostState,
    onToggleProtection: (Boolean) -> Unit,
    onRestorePermissionsClick: () -> Unit,
    onOpenSettingsClick: () -> Unit,
    onPhotoClick: (IntruderPhoto) -> Unit,
    onDeletePhotoClick: (IntruderPhoto) -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                ),
                navigationIcon = {
                    Box(
                        modifier = Modifier
                            .padding(start = 16.dp, end = 8.dp)
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Security,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            text = stringResource(R.string.app_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = onOpenSettingsClick,
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .testTag("open_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = stringResource(R.string.cd_settings),
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val gridColumns = when {
                maxWidth >= 840.dp -> 4
                maxWidth >= 600.dp -> 3
                else -> 2
            }

            LazyVerticalGrid(
                columns = GridCells.Fixed(gridColumns),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = 32.dp
                ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("intruder_gallery_grid")
            ) {
                // Master Protection Toggle Card
                item(span = { GridItemSpan(gridColumns) }, key = "master_toggle_card") {
                    MasterProtectionToggleCard(
                        state = state,
                        onToggleProtection = onToggleProtection,
                        onRestorePermissionsClick = onRestorePermissionsClick,
                    )
                }

                // Captured Photos Section Header
                item(span = { GridItemSpan(gridColumns) }, key = "gallery_header") {
                    GallerySectionHeader(photoCount = state.photos.size)
                }

                if (state.photos.isEmpty()) {
                    item(span = { GridItemSpan(gridColumns) }, key = "gallery_empty") {
                        EmptyVaultCard()
                    }
                } else {
                    items(
                        items = state.photos,
                        key = { it.fileName }
                    ) { photo ->
                        IntruderPhotoCard(
                            photo = photo,
                            onClick = { onPhotoClick(photo) },
                            onDeleteClick = { onDeletePhotoClick(photo) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MasterProtectionToggleCard(
    state: SentinelUiState,
    onToggleProtection: (Boolean) -> Unit,
    onRestorePermissionsClick: () -> Unit,
) {
    val permissionsHealthy = state.permissions.cameraGranted && state.permissions.deviceAdminActive
    val isArmed = permissionsHealthy && state.isProtectionEnabled

    val statusAccent by animateColorAsState(
        targetValue = when {
            !permissionsHealthy -> MaterialTheme.colorScheme.error
            isArmed -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        label = "masterAccent"
    )
    val statusContainer by animateColorAsState(
        targetValue = when {
            !permissionsHealthy -> MaterialTheme.colorScheme.errorContainer
            isArmed -> MaterialTheme.colorScheme.primaryContainer
            else -> MaterialTheme.colorScheme.surfaceContainerHighest
        },
        label = "masterContainer"
    )

    val statusTitle = when {
        !permissionsHealthy -> stringResource(R.string.status_attention_title)
        isArmed -> stringResource(R.string.status_armed_title)
        else -> stringResource(R.string.status_paused_title)
    }

    val thresholdLabel = when (state.failedAttemptThreshold) {
        1 -> stringResource(R.string.threshold_1_short)
        2 -> stringResource(R.string.threshold_2_short)
        else -> stringResource(R.string.threshold_3_short)
    }
    val burstLabel = when (state.burstPhotoCount) {
        1 -> stringResource(R.string.burst_1_short)
        else -> stringResource(R.string.burst_n_short, state.burstPhotoCount)
    }
    val statusDescription = when {
        !permissionsHealthy -> stringResource(R.string.status_attention_desc)
        isArmed -> stringResource(R.string.status_armed_desc, thresholdLabel, burstLabel)
        else -> stringResource(R.string.status_paused_desc)
    }

    val shieldIcon = when {
        !permissionsHealthy -> Icons.Filled.GppBad
        isArmed -> Icons.Filled.GppGood
        else -> Icons.Filled.Shield
    }

    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(
            width = if (isArmed) 1.5.dp else 1.dp,
            color = if (isArmed) {
                statusAccent.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    if (isArmed || !permissionsHealthy) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    statusAccent.copy(alpha = 0.14f),
                                    Color.Transparent
                                ),
                                center = Offset(size.width * 0.14f, size.height * 0.18f),
                                radius = size.width * 0.6f
                            )
                        )
                    }
                }
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(statusContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = shieldIcon,
                        contentDescription = null,
                        tint = statusAccent,
                        modifier = Modifier.size(32.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(statusAccent)
                        )
                        Text(
                            text = statusTitle,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold
                            ),
                            color = statusAccent
                        )
                    }
                    Text(
                        text = statusDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Switch(
                    checked = isArmed,
                    onCheckedChange = onToggleProtection,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                        uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ),
                    modifier = Modifier.testTag("protection_toggle")
                )
            }

            if (!permissionsHealthy || !state.permissions.allGranted) {
                Button(
                    onClick = onRestorePermissionsClick,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = statusAccent,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("restore_permissions_button")
                ) {
                    Text(
                        text = stringResource(R.string.btn_fix_permissions),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            // Compact Status Telemetry Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TelemetryMetric(
                    label = stringResource(R.string.stat_captures),
                    value = state.photos.size.toString(),
                    accent = MaterialTheme.colorScheme.onSurface
                )
                TelemetryMetric(
                    label = stringResource(R.string.stat_threshold),
                    value = thresholdLabel.uppercase(),
                    accent = MaterialTheme.colorScheme.onSurface
                )
                TelemetryMetric(
                    label = stringResource(R.string.stat_burst),
                    value = "${state.burstPhotoCount}X",
                    accent = MaterialTheme.colorScheme.onSurface
                )
                TelemetryMetric(
                    label = stringResource(R.string.stat_engine),
                    value = if (state.isCapturing) {
                        stringResource(R.string.stat_capturing)
                    } else {
                        stringResource(R.string.stat_standby)
                    },
                    accent = if (state.isCapturing) SignalEmerald else statusAccent
                )
            }
        }
    }
}

@Composable
private fun TelemetryMetric(
    label: String,
    value: String,
    accent: Color,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = accent
        )
    }
}

@Composable
private fun GallerySectionHeader(
    photoCount: Int,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = stringResource(R.string.gallery_section_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Text(
                text = if (photoCount == 1) {
                    stringResource(R.string.gallery_count_singular)
                } else {
                    stringResource(R.string.gallery_count_plural, photoCount)
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }
    }
}

@Composable
private fun IntruderPhotoCard(
    photo: IntruderPhoto,
    onClick: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(0.78f)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .testTag("photo_card_${photo.fileName}")
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AsyncImage(
                model = photo.file,
                contentDescription = stringResource(R.string.cd_intruder_photo, photo.formattedDateTime),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )

            // Bottom gradient scrim so exact Date & Time stays crisp over bright or dark selfies
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(82.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, ObsidianVoid.copy(alpha = 0.92f))
                        )
                    )
            )

            // Quick Delete Icon Button (48dp touch target)
            IconButton(
                onClick = onDeleteClick,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(48.dp)
                    .testTag("delete_photo_${photo.fileName}")
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(ObsidianVoid.copy(alpha = 0.72f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.DeleteOutline,
                        contentDescription = stringResource(R.string.cd_delete_photo),
                        tint = AlertCrimson,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Exact Date and Time overlay (e.g., 09.12.2026 • 21:40:15)
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = photo.formattedDateTime,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(R.string.photo_badge_private, photo.fileSizeKb),
                    style = MaterialTheme.typography.labelSmall,
                    color = SignalEmerald,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun EmptyVaultCard() {
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(148.dp)
                    .clip(MaterialTheme.shapes.medium)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_sentinel_shield_1796833205247),
                    contentDescription = stringResource(R.string.cd_sentinel_hero),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(ObsidianVoid.copy(alpha = 0.25f))
                )
            }

            Text(
                text = stringResource(R.string.gallery_empty_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.gallery_empty_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
