package com.example.ui

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Hd
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.DeviceHardwareProfile
import com.example.data.DeviceTier
import com.example.data.DriverEntry
import com.example.data.GamepadDeviceInfo
import com.example.data.GamepadLiveState
import com.example.data.GraphicsSettings
import com.example.data.ImportedGame
import com.example.data.SavedataEntry
import com.example.ui.theme.HoloOnAccent
import com.example.ui.theme.HoloTextMuted
import com.example.ui.theme.HoloTextPrimary
import com.example.ui.theme.HoloTextSecondary
import com.example.ui.theme.JediCyan
import com.example.ui.theme.JediCyanBorder
import com.example.ui.theme.JediCyanContainer
import com.example.ui.theme.SpaceAbyss
import com.example.ui.theme.SpaceOutline
import com.example.ui.theme.SpaceSurface
import com.example.ui.theme.SpaceSurfaceElevated
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusInfo
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.YodaEmerald
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun GamesTab(
    uiState: LauncherUiState,
    onAddGame: () -> Unit,
    onImportSaveFile: () -> Unit,
    onImportSaveFolder: () -> Unit,
    onSearchChange: (String) -> Unit,
    onPlay: (ImportedGame) -> Unit,
    onDelete: (ImportedGame) -> Unit,
    onMigrateGame: (ImportedGame) -> Unit,
    onPreviewPad: () -> Unit
) {
    var gameToDelete by remember { mutableStateOf<ImportedGame?>(null) }
    var showSaveImportChoice by remember { mutableStateOf(false) }

    val filteredGames = remember(uiState.games, uiState.searchQuery) {
        if (uiState.searchQuery.isBlank()) uiState.games
        else uiState.games.filter {
            it.displayTitle.contains(uiState.searchQuery, ignoreCase = true) ||
                it.name.contains(uiState.searchQuery, ignoreCase = true)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Distinct Hero Banner Showcase for LEGO Star Wars III: The Clone Wars
        item {
            StarWarsHeroBanner(
                primaryGame = uiState.games.firstOrNull(),
                onPlay = onPlay,
                onAddGame = onAddGame
            )
        }

        // Compact 2-column command deck actions
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                QuickDeckButton(
                    title = if (uiState.savedataList.isEmpty()) "Save Data" else "Save (${uiState.savedataList.size})",
                    subtitle = ".zip / Folder",
                    icon = Icons.Rounded.Save,
                    accent = JediCyan,
                    onClick = { showSaveImportChoice = true },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("import_save_shortcut_button")
                )
                QuickDeckButton(
                    title = "Uji Kontrol",
                    subtitle = "Layar & Pad",
                    icon = Icons.Rounded.Gamepad,
                    accent = YodaEmerald,
                    onClick = onPreviewPad,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("preview_emulation_button")
                )
            }
        }

        // Status banner for core build state
        item {
            EngineStatusBanner(status = uiState.engineStatus)
        }

        if (uiState.importProgress != null) {
            item {
                HoloPanel(borderColor = JediCyanBorder, accentBarColor = JediCyan) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = uiState.importLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = HoloTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${uiState.importProgress}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = JediCyan
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { (uiState.importProgress / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = JediCyan,
                        trackColor = SpaceOutline.copy(alpha = 0.4f)
                    )
                }
            }
        }

        if (uiState.games.size >= 2) {
            item {
                OutlinedTextField(
                    value = uiState.searchQuery,
                    onValueChange = onSearchChange,
                    placeholder = { Text("Cari file Star Wars III...", color = HoloTextMuted) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = JediCyan) },
                    singleLine = true,
                    shape = HoloShape,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = JediCyan,
                        unfocusedBorderColor = SpaceOutline,
                        focusedContainerColor = SpaceSurface.copy(alpha = 0.9f),
                        unfocusedContainerColor = SpaceSurface.copy(alpha = 0.78f),
                        focusedTextColor = HoloTextPrimary,
                        unfocusedTextColor = HoloTextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("search_games_input")
                )
            }
        }

        if (filteredGames.isEmpty()) {
            item {
                HoloPanel(borderColor = JediCyanBorder, accentBarColor = JediCyan) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Image(
                            painter = painterResource(R.drawable.img_game_cover),
                            contentDescription = stringResource(R.string.cd_game_cover),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(84.dp)
                                .clip(HoloShape)
                                .border(1.5.dp, JediCyan.copy(alpha = 0.7f), HoloShape)
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = JediCyan,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = stringResource(R.string.empty_games_title).uppercase(),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = JediCyan
                                )
                            }
                            Spacer(Modifier.height(5.dp))
                            Text(
                                text = stringResource(R.string.empty_games_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = HoloTextSecondary
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                StatusPill(label = "ULUS-10531", color = JediCyan)
                                StatusPill(label = "ULES-01446", color = YodaEmerald)
                            }
                        }
                    }
                }
            }
        } else {
            items(filteredGames, key = { it.path }) { game ->
                MissionDeckCard(
                    game = game,
                    onPlay = { onPlay(game) },
                    onDeleteRequest = { gameToDelete = game },
                    onMigrate = { onMigrateGame(game) }
                )
            }
        }

        // Compact 1x speed & anti-crackle badge footer
        item {
            HoloPanel(
                borderColor = YodaEmerald.copy(alpha = 0.3f),
                backgroundColor = SpaceAbyss.copy(alpha = 0.72f)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            tint = YodaEmerald,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Audio Anti-Gremesek • 30 FPS Asli • Lock 1.00×",
                            style = MaterialTheme.typography.bodySmall,
                            color = HoloTextSecondary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    StatusPill(label = "30 FPS", color = YodaEmerald)
                }
            }
        }

        item { Spacer(Modifier.height(10.dp)) }
    }

    gameToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { gameToDelete = null },
            containerColor = SpaceSurfaceElevated,
            shape = HoloShape,
            title = { Text("Hapus File Misi?", color = JediCyan, style = MaterialTheme.typography.titleMedium) },
            text = {
                Text(
                    "File '${target.name}' dan save state terkait akan dihapus dari penyimpanan aplikasi.",
                    color = HoloTextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDelete(target)
                        gameToDelete = null
                    },
                    shape = HoloBadgeShape,
                    colors = ButtonDefaults.buttonColors(containerColor = StatusError, contentColor = HoloTextPrimary)
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { gameToDelete = null }) {
                    Text(stringResource(R.string.action_cancel), color = HoloTextSecondary)
                }
            }
        )
    }

    if (showSaveImportChoice) {
        AlertDialog(
            onDismissRequest = { showSaveImportChoice = false },
            containerColor = SpaceSurfaceElevated,
            shape = HoloShape,
            title = { Text("Tambah Save Data Star Wars III", color = JediCyan, style = MaterialTheme.typography.titleMedium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Mendukung file save LEGO Star Wars III PSP (.zip / folder ULUS10531 atau ULES01446) maupun save state (.state / .ppst).",
                        style = MaterialTheme.typography.bodySmall,
                        color = HoloTextSecondary
                    )
                    Button(
                        onClick = {
                            showSaveImportChoice = false
                            onImportSaveFile()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = JediCyan, contentColor = HoloOnAccent),
                        shape = HoloShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("pick_save_zip_button")
                    ) {
                        Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Pilih File Save (.zip / .state)", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            showSaveImportChoice = false
                            onImportSaveFolder()
                        },
                        border = BorderStroke(1.dp, JediCyanBorder),
                        shape = HoloShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("pick_save_folder_button")
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = JediCyan, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Pilih Folder Save (SAVEDATA)", color = JediCyan, fontWeight = FontWeight.Bold)
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showSaveImportChoice = false }) {
                    Text(stringResource(R.string.action_cancel), color = HoloTextSecondary)
                }
            }
        )
    }
}

@Composable
private fun StarWarsHeroBanner(
    primaryGame: ImportedGame?,
    onPlay: (ImportedGame) -> Unit,
    onAddGame: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = HoloShape,
        color = SpaceAbyss,
        border = BorderStroke(1.5.dp, JediCyan.copy(alpha = 0.65f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(214.dp)
        ) {
            Image(
                painter = painterResource(R.drawable.img_bg_launcher),
                contentDescription = stringResource(R.string.cd_game_cover),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            // Bottom atmospheric gradient so artwork shines clearly at top while buttons stay legible
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Transparent,
                                0.42f to SpaceAbyss.copy(alpha = 0.25f),
                                0.72f to SpaceAbyss.copy(alpha = 0.80f),
                                1.0f to SpaceAbyss.copy(alpha = 0.96f)
                            )
                        )
                    )
            )

            // Top-left lock pill
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StatusPill(label = "LOCKED • PSP", color = JediCyan)
                StatusPill(label = "30 FPS • 1.00×", color = YodaEmerald)
            }

            // Bottom action overlay
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(12.dp)
            ) {
                Text(
                    text = "LEGO STAR WARS III: THE CLONE WARS",
                    style = MaterialTheme.typography.titleSmall,
                    color = HoloTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (primaryGame != null) {
                        Button(
                            onClick = { onPlay(primaryGame) },
                            shape = HoloShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = YodaEmerald,
                                contentColor = HoloOnAccent
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("hero_play_button")
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("LUNCUR SEKARANG", fontWeight = FontWeight.ExtraBold, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onAddGame,
                            shape = HoloShape,
                            border = BorderStroke(1.dp, JediCyan.copy(alpha = 0.75f)),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("add_game_button")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Tambah File", tint = JediCyan)
                        }
                    } else {
                        Button(
                            onClick = onAddGame,
                            shape = HoloShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = JediCyan,
                                contentColor = HoloOnAccent
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("add_game_button")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_add_game),
                                fontWeight = FontWeight.ExtraBold,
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

@Composable
private fun QuickDeckButton(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(58.dp),
        shape = HoloShape,
        color = SpaceSurface.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(HoloBadgeShape)
                    .background(accent.copy(alpha = 0.16f))
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(19.dp))
            }
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = HoloTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun MissionDeckCard(
    game: ImportedGame,
    onPlay: () -> Unit,
    onDeleteRequest: () -> Unit,
    onMigrate: () -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }

    HoloPanel(
        borderColor = YodaEmerald.copy(alpha = 0.55f),
        accentBarColor = YodaEmerald,
        modifier = Modifier.testTag("game_item_card")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                painter = painterResource(R.drawable.img_game_cover),
                contentDescription = stringResource(R.string.cd_game_cover),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(66.dp)
                    .clip(HoloShape)
                    .border(1.dp, JediCyanBorder, HoloShape)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = game.displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = HoloTextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill(label = game.extension, color = JediCyan)
                    StatusPill(label = "${game.sizeMb} MB", color = StatusInfo)
                    if (game.hasSaveState) {
                        StatusPill(label = "STATE", color = StatusSuccess)
                    }
                    if (game.isSlowStorage) {
                        StatusPill(label = "SLOW", color = StatusWarning)
                    }
                }
                if (game.lastPlayedMs > 0L) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Terakhir: ${dateFormat.format(Date(game.lastPlayedMs))}",
                        style = MaterialTheme.typography.labelSmall,
                        color = HoloTextMuted
                    )
                }
                if (game.isSlowStorage) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = onMigrate,
                        shape = HoloBadgeShape,
                        border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("migrate_game_button")
                    ) {
                        Icon(Icons.Rounded.Bolt, contentDescription = null, tint = StatusWarning, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Percepat Baca File",
                            color = StatusWarning,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            Column(horizontalAlignment = Alignment.End) {
                Button(
                    onClick = onPlay,
                    shape = HoloShape,
                    colors = ButtonDefaults.buttonColors(containerColor = YodaEmerald, contentColor = HoloOnAccent),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("play_game_button")
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(2.dp))
                    Text(stringResource(R.string.action_play), fontWeight = FontWeight.ExtraBold)
                }
                IconButton(
                    onClick = onDeleteRequest,
                    modifier = Modifier.testTag("delete_game_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = stringResource(R.string.action_delete),
                        tint = StatusError,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GraphicsTab(
    settings: GraphicsSettings,
    deviceProfile: DeviceHardwareProfile,
    savedataList: List<SavedataEntry>,
    savesUsageKb: Long,
    onSave: (GraphicsSettings) -> Unit,
    onApplyPreset: (String) -> Unit,
    onAutoOptimize: () -> Unit,
    onImportSaveFile: () -> Unit,
    onImportSaveFolder: () -> Unit,
    onDeleteSavedata: (SavedataEntry) -> Unit,
    onClearSaveStates: () -> Unit
) {
    var saveToDelete by remember { mutableStateOf<SavedataEntry?>(null) }
    val chipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = JediCyanContainer,
        selectedLabelColor = JediCyan,
        containerColor = SpaceSurfaceElevated,
        labelColor = HoloTextSecondary
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            HoloPanel(borderColor = JediCyanBorder, accentBarColor = JediCyan) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "ANALISIS PERANGKAT",
                        style = MaterialTheme.typography.titleSmall,
                        color = JediCyan
                    )
                    StatusPill(
                        label = deviceProfile.tier.badge,
                        color = when (deviceProfile.tier) {
                            DeviceTier.LOW -> StatusInfo
                            DeviceTier.BALANCED -> JediCyan
                            DeviceTier.HIGH -> YodaEmerald
                        }
                    )
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    text = "${deviceProfile.tier.label} • %.1f GB RAM • %d Core • %s • %s • GLES %s".format(
                        deviceProfile.totalRamGb,
                        deviceProfile.cpuCores,
                        if (deviceProfile.is64Bit) "64-bit" else "32-bit",
                        deviceProfile.gpuName,
                        deviceProfile.glesVersion
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = HoloTextPrimary
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = deviceProfile.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = HoloTextSecondary
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = onAutoOptimize,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("auto_optimize_button"),
                    shape = HoloShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = JediCyan,
                        contentColor = HoloOnAccent
                    )
                ) {
                    Text("Auto-Optimalkan Sesuai HP Ini", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.ExtraBold)
                }
            }
        }

        item {
            SettingSectionCard(
                title = "Preset Performa",
                subtitle = "Hemat (HP ringan) • Optimal (stabil & low-delay) • Tajam (2x HD / flagship)."
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PresetButton(
                        title = "Hemat",
                        sub = "1x Skip FX",
                        icon = Icons.Rounded.BatteryChargingFull,
                        active = settings.resolution == "480x272" && settings.renderingMode == "Skip buffer effects",
                        onClick = { onApplyPreset("battery") },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("preset_battery")
                    )
                    PresetButton(
                        title = "Optimal",
                        sub = "1x Lancar",
                        icon = Icons.Rounded.Speed,
                        active = settings.resolution == "480x272" && settings.renderingMode != "Skip buffer effects",
                        onClick = { onApplyPreset("balanced") },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("preset_balanced")
                    )
                    PresetButton(
                        title = "Tajam",
                        sub = "2x HD",
                        icon = Icons.Rounded.Hd,
                        active = settings.resolution == "960x544" || settings.resolution == "1440x816",
                        onClick = { onApplyPreset("sharp") },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("preset_sharp")
                    )
                }
            }
        }

        item {
            SettingSectionCard(
                title = "FPS Sistem Game (30 FPS Asli PSP)",
                subtitle = "LEGO Star Wars III: The Clone Wars PSP berjalan native di 30 FPS (29.970 Hz). Mode ini mengunci clock game berbasis audio agar pergerakan normal 1.00× (tidak terasa 2×) dan suara bebas gremesek.",
                accentColor = YodaEmerald
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        30 to "30 FPS Asli (Rekomendasi)",
                        0 to "Auto Audio-Clock 1.00×"
                    ).forEach { (fps, label) ->
                        FilterChip(
                            selected = settings.targetFps == fps,
                            onClick = { onSave(settings.copy(targetFps = fps)) },
                            label = { Text(label) },
                            shape = HoloBadgeShape,
                            colors = chipColors,
                            modifier = Modifier.testTag("fps_mode_chip_$fps")
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusPill(label = "NATIVE 29.97 FPS", color = YodaEmerald)
                    StatusPill(label = "ANTI-2× SPEED", color = JediCyan)
                    StatusPill(label = "ANTI-GREMESEK", color = StatusInfo)
                }
            }
        }

        item {
            SettingSectionCard(
                title = "Resolusi Render Internal",
                subtitle = "1x PSP paling stabil & dingin di ${deviceProfile.gpuName}; pilih 2x HD jika FPS sudah aman."
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("480x272" to "1x (PSP)", "960x544" to "2x HD", "1440x816" to "3x FHD").forEach { (res, label) ->
                        FilterChip(
                            selected = settings.resolution == res,
                            onClick = { onSave(settings.copy(resolution = res)) },
                            label = { Text(label) },
                            shape = HoloBadgeShape,
                            colors = chipColors
                        )
                    }
                }
            }
        }

        item {
            SettingSectionCard(title = "Rasio Layar") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "16:9 PSP", 1 to "4:3 Klasik", 2 to "Penuh").forEach { (mode, label) ->
                        FilterChip(
                            selected = settings.aspectMode == mode,
                            onClick = { onSave(settings.copy(aspectMode = mode)) },
                            label = { Text(label) },
                            shape = HoloBadgeShape,
                            colors = chipColors
                        )
                    }
                }
            }
        }

        item {
            SettingSectionCard(title = "Frameskip") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("0" to "Off", "1" to "1 Frame", "2" to "2 Frame", "auto" to "Auto").forEach { (fs, label) ->
                        FilterChip(
                            selected = settings.frameskip == fs,
                            onClick = { onSave(settings.copy(frameskip = fs)) },
                            label = { Text(label) },
                            shape = HoloBadgeShape,
                            colors = chipColors
                        )
                    }
                }
            }
        }

        item {
            SettingSectionCard(title = "Mode Rendering") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Buffered rendering" to "Buffered (Akurat)", "Skip buffer effects" to "Skip Effects (Cepat)").forEach { (mode, label) ->
                        FilterChip(
                            selected = settings.renderingMode == mode,
                            onClick = { onSave(settings.copy(renderingMode = mode)) },
                            label = { Text(label) },
                            shape = HoloBadgeShape,
                            colors = chipColors
                        )
                    }
                }
            }
        }

        item {
            SettingSectionCard(title = "Optimasi Hardware & Tampilan") {
                SettingSwitchRow(
                    title = "Filter Tekstur Bilinear",
                    subtitle = "Haluskan tampilan tekstur saat di-upscale ke 2x/3x.",
                    checked = settings.linearFilter,
                    onCheckedChange = { onSave(settings.copy(linearFilter = it)) }
                )
                SettingSwitchRow(
                    title = "Hardware Transform",
                    subtitle = "Pindahkan kalkulasi geometri 3D ke GPU ${deviceProfile.gpuName}.",
                    checked = settings.hardwareTransform,
                    onCheckedChange = { onSave(settings.copy(hardwareTransform = it)) }
                )
                SettingSwitchRow(
                    title = "Vertex Cache",
                    subtitle = "Mengurangi beban draw-call pada pertempuran Clone Wars ramai.",
                    checked = settings.vertexCache,
                    onCheckedChange = { onSave(settings.copy(vertexCache = it)) }
                )
                SettingSwitchRow(
                    title = "Fast Memory (JIT)",
                    subtitle = "Akses memori lebih cepat untuk CPU ARM64.",
                    checked = settings.fastMemory,
                    onCheckedChange = { onSave(settings.copy(fastMemory = it)) }
                )
                SettingSwitchRow(
                    title = "Matikan Efek Berat (Boost FPS)",
                    subtitle = "Lewati efek framebuffer lambat yang bikin delay & drop.",
                    checked = settings.disableSlowEffects,
                    onCheckedChange = { onSave(settings.copy(disableSlowEffects = it)) }
                )
                SettingSwitchRow(
                    title = "Lazy Texture Caching",
                    subtitle = "Hemat bandwidth GPU saat memuat tekstur berulang.",
                    checked = settings.lazyTextureCaching,
                    onCheckedChange = { onSave(settings.copy(lazyTextureCaching = it)) }
                )
                SettingSwitchRow(
                    title = "Software Skinning (LEGO)",
                    subtitle = "Optimasi khusus animasi karakter LEGO agar lebih ringan.",
                    checked = settings.softwareSkinning,
                    onCheckedChange = { onSave(settings.copy(softwareSkinning = it)) }
                )
                SettingSwitchRow(
                    title = "Cache ISO di RAM (RAM ≥ 5 GB)",
                    subtitle = "Kurangi lag loading & audio putus saat baca file game.",
                    checked = settings.cacheIsoInRam,
                    onCheckedChange = { onSave(settings.copy(cacheIsoInRam = it)) }
                )
            }
        }

        item {
            SettingSectionCard(
                title = "Save Data Star Wars III (PSP)",
                subtitle = "Total terpakai: $savesUsageKb KB • Hanya ULUS10531 / ULES01446 atau .state/.ppst"
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onImportSaveFile,
                        colors = ButtonDefaults.buttonColors(containerColor = JediCyan, contentColor = HoloOnAccent),
                        shape = HoloShape,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("import_save_file_button")
                    ) {
                        Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Import .zip", maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onImportSaveFolder,
                        border = BorderStroke(1.dp, JediCyanBorder),
                        shape = HoloShape,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("import_save_folder_button")
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = JediCyan, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Folder", color = JediCyan, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (savedataList.isEmpty()) {
                    Text(
                        text = "Belum ada save data terpasang. Save otomatis dari dalam game juga akan muncul di sini.",
                        style = MaterialTheme.typography.bodySmall,
                        color = HoloTextMuted
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        savedataList.forEach { entry ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(HoloBadgeShape)
                                    .background(SpaceSurfaceElevated)
                                    .border(1.dp, SpaceOutline, HoloBadgeShape)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.folderName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = HoloTextPrimary,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        StatusPill(label = entry.regionLabel, color = StatusInfo)
                                        Text(
                                            text = "${entry.fileCount} file • ${entry.sizeKb} KB",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = HoloTextMuted
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { saveToDelete = entry },
                                    modifier = Modifier.testTag("delete_savedata_button")
                                ) {
                                    Icon(
                                        Icons.Rounded.Delete,
                                        contentDescription = stringResource(R.string.action_delete),
                                        tint = StatusError,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onClearSaveStates,
                    shape = HoloShape,
                    border = BorderStroke(1.dp, StatusError.copy(alpha = 0.55f)),
                    modifier = Modifier.testTag("clear_states_button")
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = null, tint = StatusError, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Bersihkan Semua Save State", color = StatusError)
                }
            }
        }

        item { Spacer(Modifier.height(10.dp)) }
    }

    saveToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { saveToDelete = null },
            containerColor = SpaceSurfaceElevated,
            shape = HoloShape,
            title = { Text("Hapus Save Data?", color = JediCyan, style = MaterialTheme.typography.titleMedium) },
            text = {
                Text(
                    "Folder save '${target.folderName}' (${target.sizeKb} KB) akan dihapus permanen.",
                    color = HoloTextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteSavedata(target)
                        saveToDelete = null
                    },
                    shape = HoloBadgeShape,
                    colors = ButtonDefaults.buttonColors(containerColor = StatusError, contentColor = HoloTextPrimary)
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { saveToDelete = null }) {
                    Text(stringResource(R.string.action_cancel), color = HoloTextSecondary)
                }
            }
        )
    }
}

@Composable
private fun PresetButton(
    title: String,
    sub: String,
    icon: ImageVector,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = HoloShape,
        color = if (active) JediCyanContainer else SpaceSurfaceElevated,
        border = BorderStroke(1.dp, if (active) JediCyan else SpaceOutline)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (active) JediCyan else HoloTextSecondary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = if (active) JediCyan else HoloTextPrimary
            )
            Text(
                text = sub,
                style = MaterialTheme.typography.labelSmall,
                color = HoloTextMuted
            )
        }
    }
}

@Composable
fun DriversTab(
    uiState: LauncherUiState,
    activeDriver: String,
    onImportDriver: () -> Unit,
    onSelectDriver: (String) -> Unit,
    onDeleteDriver: (DriverEntry) -> Unit
) {
    var driverToDelete by remember { mutableStateOf<DriverEntry?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            MaliWarningCard(
                gpuName = uiState.engineStatus.gpuName,
                gpuVendor = uiState.engineStatus.gpuVendor,
                isAdreno = uiState.engineStatus.isAdreno,
                glesVersion = uiState.engineStatus.glesVersion
            )
        }

        item {
            SettingSectionCard(title = "Telemetri Hardware Perangkat") {
                SpecRow("Model", "${Build.MANUFACTURER} ${Build.MODEL}", HoloTextPrimary)
                SpecRow("GPU Asli", uiState.engineStatus.gpuName, JediCyan)
                if (uiState.engineStatus.gpuVendor.isNotBlank()) {
                    SpecRow("Vendor GPU", uiState.engineStatus.gpuVendor, HoloTextPrimary)
                }
                SpecRow("Chipset / Board", "${Build.HARDWARE} / ${Build.BOARD}", HoloTextPrimary)
                SpecRow("ABI", uiState.engineStatus.supportedAbis, JediCyan)
                SpecRow("OpenGL ES", uiState.engineStatus.glesVersion, YodaEmerald)
            }
        }

        item {
            Button(
                onClick = onImportDriver,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("import_driver_button"),
                shape = HoloShape,
                colors = ButtonDefaults.buttonColors(containerColor = JediCyan, contentColor = HoloOnAccent)
            ) {
                Icon(Icons.Rounded.UploadFile, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.action_import_driver), fontWeight = FontWeight.ExtraBold)
            }
        }

        items(uiState.drivers, key = { it.name }) { driver ->
            val selected = if (driver.isBuiltIn) {
                GraphicsSettings.isBuiltInDriverName(activeDriver)
            } else {
                driver.name == activeDriver
            }
            val builtInDesc = buildString {
                append("Driver bawaan sistem")
                if (uiState.engineStatus.gpuVendor.isNotBlank()) {
                    append(" (${uiState.engineStatus.gpuVendor})")
                }
                append(" — stabil untuk OpenGL ES ${uiState.engineStatus.glesVersion}")
            }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectDriver(driver.name) },
                shape = HoloShape,
                color = if (selected) JediCyanContainer.copy(alpha = 0.88f) else SpaceSurface.copy(alpha = 0.88f),
                border = BorderStroke(1.dp, if (selected) JediCyan else SpaceOutline)
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = selected,
                        onClick = { onSelectDriver(driver.name) },
                        colors = RadioButtonDefaults.colors(selectedColor = JediCyan, unselectedColor = HoloTextMuted)
                    )
                    Spacer(Modifier.width(6.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = driver.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = HoloTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (driver.isBuiltIn) builtInDesc
                            else "Custom driver • ${driver.sizeBytes / 1024L} KB",
                            style = MaterialTheme.typography.bodySmall,
                            color = HoloTextMuted
                        )
                    }
                    if (!driver.isBuiltIn) {
                        IconButton(onClick = { driverToDelete = driver }) {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = stringResource(R.string.action_delete),
                                tint = StatusError,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    } else {
                        Icon(
                            Icons.Rounded.Memory,
                            contentDescription = null,
                            tint = JediCyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        item { Spacer(Modifier.height(10.dp)) }
    }

    driverToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { driverToDelete = null },
            containerColor = SpaceSurfaceElevated,
            shape = HoloShape,
            title = { Text("Hapus Driver?", color = JediCyan, style = MaterialTheme.typography.titleMedium) },
            text = { Text("Hapus file driver '${target.name}'?", color = HoloTextSecondary) },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteDriver(target)
                        driverToDelete = null
                    },
                    shape = HoloBadgeShape,
                    colors = ButtonDefaults.buttonColors(containerColor = StatusError, contentColor = HoloTextPrimary)
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { driverToDelete = null }) {
                    Text(stringResource(R.string.action_cancel), color = HoloTextSecondary)
                }
            }
        )
    }
}

@Composable
private fun SpecRow(label: String, value: String, valueColor: Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = HoloTextMuted)
        Text(value, style = MaterialTheme.typography.labelSmall, color = valueColor, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun GamepadTab(
    connectedPads: List<GamepadDeviceInfo>,
    liveState: GamepadLiveState,
    settings: GraphicsSettings,
    onSave: (GraphicsSettings) -> Unit,
    onResetPad: () -> Unit,
    onPreviewPad: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SettingSectionCard(
                title = "Status Gamepad Bluetooth / USB",
                accentColor = if (connectedPads.isEmpty()) JediCyan else YodaEmerald
            ) {
                if (connectedPads.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Gamepad,
                            contentDescription = null,
                            tint = HoloTextMuted,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "Belum ada gamepad terhubung. Pasangkan controller Bluetooth (Xbox / PS4 / PS5 / Ipega / DualSense) atau USB OTG — otomatis terbaca tanpa izin tambahan.",
                            style = MaterialTheme.typography.bodySmall,
                            color = HoloTextSecondary
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        connectedPads.forEach { pad ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(HoloBadgeShape)
                                    .background(YodaEmerald.copy(alpha = 0.12f))
                                    .border(1.dp, YodaEmerald.copy(alpha = 0.4f), HoloBadgeShape)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StatusPill(label = "TERHUBUNG", color = YodaEmerald)
                                Spacer(Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = pad.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = HoloTextPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "VID:%04X PID:%04X".format(pad.vendorId, pad.productId),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = HoloTextMuted
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            LiveGamepadTesterCard(liveState = liveState)
        }

        item {
            SettingSectionCard(title = "Pengaturan Gamepad Virtual di Layar") {
                SettingSwitchRow(
                    title = "Tampilkan Virtual Gamepad",
                    subtitle = if (settings.showVirtualPad) "Aktif saat bermain" else "Disembunyikan (mode controller fisik)",
                    checked = settings.showVirtualPad,
                    onCheckedChange = { onSave(settings.copy(showVirtualPad = it)) }
                )
                SettingSwitchRow(
                    title = "Getaran Sentuh (Haptic)",
                    subtitle = "Getaran halus responsif saat tombol disentuh.",
                    checked = settings.hapticFeedback,
                    onCheckedChange = { onSave(settings.copy(hapticFeedback = it)) }
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Transparansi Tombol: ${(settings.padOpacity * 100).toInt()}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = HoloTextSecondary
                )
                Slider(
                    value = settings.padOpacity,
                    onValueChange = { onSave(settings.copy(padOpacity = it)) },
                    valueRange = 0.25f..1.0f,
                    colors = SliderDefaults.colors(
                        thumbColor = JediCyan,
                        activeTrackColor = JediCyan,
                        inactiveTrackColor = SpaceOutline
                    )
                )
                Text(
                    text = "Ukuran Tombol: ${(settings.padScale * 100).toInt()}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = HoloTextSecondary
                )
                Slider(
                    value = settings.padScale,
                    onValueChange = { onSave(settings.copy(padScale = it)) },
                    valueRange = 0.75f..1.25f,
                    colors = SliderDefaults.colors(
                        thumbColor = YodaEmerald,
                        activeTrackColor = YodaEmerald,
                        inactiveTrackColor = SpaceOutline
                    )
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onPreviewPad,
                        shape = HoloShape,
                        colors = ButtonDefaults.buttonColors(containerColor = YodaEmerald, contentColor = HoloOnAccent),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("gamepad_preview_launch_button")
                    ) {
                        Icon(Icons.Rounded.SportsEsports, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Uji Di Layar", fontWeight = FontWeight.ExtraBold, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onResetPad,
                        shape = HoloShape,
                        border = BorderStroke(1.dp, JediCyanBorder),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("gamepad_reset_button")
                    ) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = "Reset", tint = JediCyan)
                        Spacer(Modifier.width(4.dp))
                        Text("Reset", color = JediCyan, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        item {
            SettingSectionCard(title = "Mapping Tombol LEGO Star Wars III") {
                val mappings = listOf(
                    "Analog Kiri / D-Pad" to "Gerak Karakter",
                    "A / Cross (✕)" to "Lompat / Double Jump",
                    "B / Circle (○)" to "Force Power / Aksi",
                    "X / Square (□)" to "Lightsaber / Bangun",
                    "Y / Triangle (△)" to "Ganti Karakter",
                    "L1 / R1" to "Tukar Karakter Kiri / Kanan",
                    "L2 / R2" to "Trigger L2 / R2",
                    "Select / Start" to "Peta Hub / Pause",
                    "Home / Mode" to "Menu Emulator"
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    mappings.forEach { (hw, psp) ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(hw, style = MaterialTheme.typography.labelSmall, color = JediCyan)
                            Text(psp, style = MaterialTheme.typography.bodySmall, color = HoloTextSecondary)
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(10.dp)) }
    }
}
