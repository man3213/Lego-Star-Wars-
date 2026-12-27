package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.SaveSlotInfo
import com.example.ui.theme.HoloOnAccent
import com.example.ui.theme.HoloTextMuted
import com.example.ui.theme.HoloTextPrimary
import com.example.ui.theme.HoloTextSecondary
import com.example.ui.theme.JediCyan
import com.example.ui.theme.JediCyanBorder
import com.example.ui.theme.JediCyanContainer
import com.example.ui.theme.SpaceAbyss
import com.example.ui.theme.SpaceSurfaceElevated
import com.example.ui.theme.StatusInfo
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.YodaEmerald
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun InGameMenuDialog(
    gameTitle: String,
    engineRunning: Boolean,
    showPad: Boolean,
    onShowPadChange: (Boolean) -> Unit,
    saveSlots: List<SaveSlotInfo>,
    selectedSlot: Int,
    onSelectSlot: (Int) -> Unit,
    autoSaveOnExit: Boolean,
    onAutoSaveOnExitChange: (Boolean) -> Unit,
    autoLoadOnStart: Boolean,
    onAutoLoadOnStartChange: (Boolean) -> Unit,
    memcardSummary: String,
    onSaveToSlot: (SaveSlotInfo) -> Unit,
    onLoadFromSlot: (SaveSlotInfo) -> Unit,
    onDeleteSlot: (SaveSlotInfo) -> Unit,
    onResetGame: () -> Unit,
    onResume: () -> Unit,
    onSaveAndExit: () -> Unit
) {
    val activeSlotInfo = saveSlots.firstOrNull { it.slot == selectedSlot } ?: saveSlots.firstOrNull()
    var pendingDeleteSlot by remember { mutableStateOf<SaveSlotInfo?>(null) }

    Dialog(
        onDismissRequest = onResume,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 520.dp)
                .padding(vertical = 12.dp),
            shape = HoloShape,
            color = SpaceSurfaceElevated,
            border = BorderStroke(1.5.dp, JediCyanBorder)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = gameTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = JediCyan,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(3.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StatusPill(label = "30 FPS • 1.00×", color = YodaEmerald)
                            Text(
                                text = "Asli game PSP • Audio Low-Delay",
                                style = MaterialTheme.typography.labelSmall,
                                color = HoloTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = JediCyanBorder.copy(alpha = 0.25f))

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.save_section_title).uppercase(),
                        style = MaterialTheme.typography.titleSmall,
                        color = JediCyan
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        saveSlots.forEach { slot ->
                            val isSelected = activeSlotInfo?.slot == slot.slot
                            FilterChip(
                                selected = isSelected,
                                onClick = { onSelectSlot(slot.slot) },
                                shape = HoloBadgeShape,
                                label = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (slot.exists) StatusSuccess else HoloTextMuted.copy(alpha = 0.4f)
                                                )
                                        )
                                        Text(
                                            text = slot.label,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                        )
                                    }
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = JediCyanContainer,
                                    selectedLabelColor = JediCyan,
                                    containerColor = SpaceAbyss.copy(alpha = 0.65f),
                                    labelColor = HoloTextSecondary
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = isSelected,
                                    borderColor = JediCyanBorder.copy(alpha = 0.25f),
                                    selectedBorderColor = JediCyan
                                ),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("save_slot_chip_${slot.slot}")
                            )
                        }
                    }

                    if (activeSlotInfo != null) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = HoloShape,
                            color = SpaceAbyss.copy(alpha = 0.72f),
                            border = BorderStroke(
                                1.dp,
                                if (activeSlotInfo.exists) StatusSuccess.copy(alpha = 0.35f)
                                else JediCyanBorder.copy(alpha = 0.18f)
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (activeSlotInfo.isAuto) "Slot Auto-Save" else activeSlotInfo.label,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = HoloTextPrimary
                                        )
                                        Text(
                                            text = if (activeSlotInfo.exists) {
                                                "${formatSaveTimestamp(activeSlotInfo.lastModifiedMs)} • ${formatSaveSize(activeSlotInfo.sizeBytes)}"
                                            } else {
                                                stringResource(R.string.save_slot_empty)
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (activeSlotInfo.exists) StatusSuccess else HoloTextMuted
                                        )
                                    }
                                    StatusPill(
                                        label = if (activeSlotInfo.exists) "TERISI" else "KOSONG",
                                        color = if (activeSlotInfo.exists) StatusSuccess else StatusWarning
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { onSaveToSlot(activeSlotInfo) },
                                        enabled = engineRunning,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = JediCyan,
                                            contentColor = HoloOnAccent
                                        ),
                                        shape = HoloShape,
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("save_slot_write_button")
                                    ) {
                                        Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(stringResource(R.string.action_save_state), fontWeight = FontWeight.Bold)
                                    }
                                    OutlinedButton(
                                        onClick = { onLoadFromSlot(activeSlotInfo) },
                                        enabled = engineRunning && activeSlotInfo.exists,
                                        border = BorderStroke(
                                            1.dp,
                                            if (engineRunning && activeSlotInfo.exists) JediCyanBorder else HoloTextMuted.copy(alpha = 0.25f)
                                        ),
                                        shape = HoloShape,
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("save_slot_load_button")
                                    ) {
                                        Icon(
                                            Icons.Rounded.Restore,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                            tint = if (engineRunning && activeSlotInfo.exists) JediCyan else HoloTextMuted
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(R.string.action_load_state),
                                            color = if (engineRunning && activeSlotInfo.exists) JediCyan else HoloTextMuted
                                        )
                                    }
                                    IconButton(
                                        onClick = { pendingDeleteSlot = activeSlotInfo },
                                        enabled = activeSlotInfo.exists,
                                        modifier = Modifier.testTag("save_slot_delete_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = stringResource(R.string.cd_delete_slot),
                                            tint = if (activeSlotInfo.exists) MaterialTheme.colorScheme.error else HoloTextMuted.copy(alpha = 0.35f)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (!engineRunning) {
                        Text(
                            text = "Catatan: Simpan/Muat slot aktif penuh setelah APK dibangun via GitHub Actions.",
                            style = MaterialTheme.typography.bodySmall,
                            color = HoloTextMuted
                        )
                    }

                    HorizontalDivider(color = JediCyanBorder.copy(alpha = 0.2f))

                    Text(
                        text = stringResource(R.string.save_settings_title).uppercase(),
                        style = MaterialTheme.typography.titleSmall,
                        color = JediCyan
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = autoSaveOnExit,
                            onCheckedChange = onAutoSaveOnExitChange,
                            colors = CheckboxDefaults.colors(checkedColor = YodaEmerald, checkmarkColor = HoloOnAccent),
                            modifier = Modifier.testTag("toggle_auto_save_exit")
                        )
                        Text(
                            text = stringResource(R.string.save_auto_exit_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = HoloTextPrimary
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = autoLoadOnStart,
                            onCheckedChange = onAutoLoadOnStartChange,
                            colors = CheckboxDefaults.colors(checkedColor = YodaEmerald, checkmarkColor = HoloOnAccent),
                            modifier = Modifier.testTag("toggle_auto_load_start")
                        )
                        Text(
                            text = stringResource(R.string.save_auto_load_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = HoloTextPrimary
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SpaceAbyss.copy(alpha = 0.55f), HoloBadgeShape)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SdStorage,
                            contentDescription = null,
                            tint = StatusInfo,
                            modifier = Modifier.size(18.dp)
                        )
                        Column {
                            Text(
                                text = memcardSummary,
                                style = MaterialTheme.typography.labelMedium,
                                color = HoloTextPrimary,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = stringResource(R.string.save_memcard_hint),
                                style = MaterialTheme.typography.labelSmall,
                                color = HoloTextSecondary
                            )
                        }
                    }

                    HorizontalDivider(color = JediCyanBorder.copy(alpha = 0.2f))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = showPad,
                            onCheckedChange = onShowPadChange,
                            colors = CheckboxDefaults.colors(checkedColor = JediCyan, checkmarkColor = HoloOnAccent),
                            modifier = Modifier.testTag("toggle_virtual_pad")
                        )
                        Text(
                            text = "Tampilkan Virtual Gamepad",
                            style = MaterialTheme.typography.bodyMedium,
                            color = HoloTextPrimary
                        )
                    }

                    if (engineRunning) {
                        OutlinedButton(
                            onClick = onResetGame,
                            border = BorderStroke(1.dp, JediCyanBorder.copy(alpha = 0.45f)),
                            shape = HoloShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("reset_game_button")
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp), tint = HoloTextSecondary)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.action_reset_game), color = HoloTextSecondary)
                        }
                    }
                }

                HorizontalDivider(color = JediCyanBorder.copy(alpha = 0.25f))
                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onSaveAndExit,
                        border = BorderStroke(1.dp, JediCyanBorder.copy(alpha = 0.45f)),
                        shape = HoloShape,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("save_and_exit_button")
                    ) {
                        Text(
                            text = if (engineRunning && autoSaveOnExit) {
                                stringResource(R.string.action_save_and_exit)
                            } else {
                                stringResource(R.string.action_exit_launcher)
                            },
                            color = HoloTextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Button(
                        onClick = onResume,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = YodaEmerald,
                            contentColor = HoloOnAccent
                        ),
                        shape = HoloShape,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("resume_game_button")
                    ) {
                        Text(
                            text = stringResource(R.string.action_resume),
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }

    pendingDeleteSlot?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteSlot = null },
            containerColor = SpaceSurfaceElevated,
            shape = HoloShape,
            title = { Text("Hapus ${target.label}?", color = JediCyan, style = MaterialTheme.typography.titleMedium) },
            text = {
                Text(
                    "Progres yang tersimpan di ${target.label} akan dihapus permanen. Slot lain dan Memory Card PSP tidak terpengaruh.",
                    color = HoloTextPrimary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteSlot(target)
                        pendingDeleteSlot = null
                    },
                    modifier = Modifier.testTag("confirm_delete_slot_button")
                ) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteSlot = null }) {
                    Text(stringResource(R.string.action_cancel), color = HoloTextSecondary)
                }
            }
        )
    }
}

private fun formatSaveTimestamp(ms: Long): String {
    if (ms <= 0L) return "-"
    val sdf = SimpleDateFormat("dd MMM yyyy • HH:mm", Locale.getDefault())
    return sdf.format(Date(ms))
}

private fun formatSaveSize(bytes: Long): String {
    if (bytes <= 0L) return "0 KB"
    val kb = bytes / 1024.0
    return if (kb >= 1024.0) {
        String.format(Locale.getDefault(), "%.1f MB", kb / 1024.0)
    } else {
        String.format(Locale.getDefault(), "%.0f KB", kb)
    }
}
