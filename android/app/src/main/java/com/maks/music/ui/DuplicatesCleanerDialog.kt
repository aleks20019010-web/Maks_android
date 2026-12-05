package com.maks.music.ui

import android.app.Activity
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.maks.music.media.LocalLibraryScanner
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
internal fun DuplicatesCleanerDialog(
    viewModel: MaksViewModel,
    onDismiss: () -> Unit,
    onLibraryChanged: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var isScanning by remember { mutableStateOf(true) }
    var isProcessing by remember { mutableStateOf(false) }
    var groups by remember { mutableStateOf<List<LocalLibraryScanner.DuplicateGroup>>(emptyList()) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var pendingDeleteIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingAlreadyDeletedCount by remember { mutableStateOf(0) }

    fun rescan() {
        isScanning = true
        confirmDelete = false
        scope.launch {
            val found = runCatching { viewModel.findDuplicateGroups() }.getOrDefault(emptyList())
            groups = found
            selectedIds = found.flatMap { g ->
                g.items.filterNot { it.isRecommendedKeep }.map { it.track.id }
            }.toSet()
            isScanning = false
        }
    }

    val mediaDeleteLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val idsToFinalize = pendingDeleteIds
        val prevDeleted = pendingAlreadyDeletedCount
        pendingDeleteIds = emptyList()
        pendingAlreadyDeletedCount = 0
        scope.launch {
            if (result.resultCode == Activity.RESULT_OK && idsToFinalize.isNotEmpty()) {
                viewModel.finalizeDeletedTracks(idsToFinalize)
                val total = prevDeleted + idsToFinalize.size
                Toast.makeText(context, "Удалено файлов: $total", Toast.LENGTH_SHORT).show()
                onLibraryChanged()
                rescan()
            } else {
                if (prevDeleted > 0) {
                    Toast.makeText(context, "Удалено файлов: $prevDeleted (остальные отменены)", Toast.LENGTH_SHORT).show()
                    onLibraryChanged()
                    rescan()
                } else {
                    Toast.makeText(context, "Удаление отменено", Toast.LENGTH_SHORT).show()
                }
            }
            isProcessing = false
        }
    }

    LaunchedEffect(Unit) {
        rescan()
    }

    val allItemsById = remember(groups) {
        groups.flatMap { it.items }.associateBy { it.track.id }
    }
    val selectedBytes = remember(selectedIds, allItemsById) {
        selectedIds.sumOf { allItemsById[it]?.fileSizeBytes ?: 0L }
    }
    val totalExtraCount = remember(groups) {
        groups.sumOf { (it.items.size - 1).coerceAtLeast(0) }
    }

    Dialog(
        onDismissRequest = { if (!isProcessing) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.88f)
                .clip(RoundedCornerShape(22.dp))
                .background(MaksColors.SpaceBg)
                .border(1.dp, MaksColors.SpaceBorder, RoundedCornerShape(22.dp))
                .padding(14.dp),
        ) {
            // Заголовок
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        tint = MaksColors.CyanAccent,
                        modifier = Modifier.size(20.dp),
                    )
                    Column {
                        Text(
                            text = "Поиск дубликатов",
                            color = MaksColors.TextPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        val subtitle = when {
                            isScanning -> "Анализируем медиатеку…"
                            groups.isEmpty() -> "Повторяющиеся треки не найдены"
                            else -> "${groups.size} групп · $totalExtraCount лишних (${formatDupBytes(selectedBytes)} выбрано)"
                        }
                        Text(
                            text = subtitle,
                            color = MaksColors.TextMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(
                    onClick = { if (!isProcessing) onDismiss() },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Закрыть",
                        tint = MaksColors.TextSecondary,
                    )
                }
            }

            if (!isScanning && groups.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Лучшая копия отмечена автоматически",
                        color = MaksColors.TealAccent,
                        fontSize = 11.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = {
                                confirmDelete = false
                                selectedIds = groups.flatMap { g ->
                                    g.items.filterNot { it.isRecommendedKeep }.map { it.track.id }
                                }.toSet()
                            },
                            enabled = !isProcessing,
                        ) {
                            Text("Автовыбор", color = MaksColors.CyanAccent, fontSize = 12.sp)
                        }
                        TextButton(
                            onClick = {
                                confirmDelete = false
                                selectedIds = emptySet()
                            },
                            enabled = !isProcessing && selectedIds.isNotEmpty(),
                        ) {
                            Text("Снять", color = MaksColors.TextSecondary, fontSize = 12.sp)
                        }
                    }
                }
            }

            HorizontalDivider(color = MaksColors.SpaceBorder, thickness = 1.dp)
            Spacer(modifier = Modifier.height(8.dp))

            // Контент
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                when {
                    isScanning -> {
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                color = MaksColors.CyanAccent,
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(36.dp),
                            )
                            Text(
                                text = "Сравниваем названия, версии и битрейт…",
                                color = MaksColors.TextSecondary,
                                fontSize = 13.sp,
                            )
                        }
                    }

                    groups.isEmpty() -> {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(horizontal = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DoneAll,
                                contentDescription = null,
                                tint = MaksColors.TealAccent,
                                modifier = Modifier.size(44.dp),
                            )
                            Text(
                                text = "Медиатека чистая",
                                color = MaksColors.TextPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Дубликатов не обнаружено. Ремиксы, лайвы, акустику и разные версии трека мы специально не трогаем.",
                                color = MaksColors.TextMuted,
                                fontSize = 12.sp,
                            )
                        }
                    }

                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(groups, key = { it.key }) { group ->
                                DuplicateGroupCard(
                                    group = group,
                                    selectedIds = selectedIds,
                                    enabled = !isProcessing,
                                    onToggleTrack = { trackId ->
                                        confirmDelete = false
                                        selectedIds = if (trackId in selectedIds) {
                                            selectedIds - trackId
                                        } else {
                                            selectedIds + trackId
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (!isScanning && groups.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = MaksColors.SpaceBorder, thickness = 1.dp)
                Spacer(modifier = Modifier.height(10.dp))

                if (confirmDelete && selectedIds.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaksColors.LikeRose.copy(alpha = 0.14f))
                            .border(1.dp, MaksColors.LikeRose.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Удалить ${selectedIds.size} файл(ов) с устройства (${formatDupBytes(selectedBytes)})? Действие необратимо.",
                            color = MaksColors.TextPrimary,
                            fontSize = 12.sp,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(
                                onClick = { confirmDelete = false },
                                enabled = !isProcessing,
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaksColors.SpaceSurfaceRecessed,
                                    contentColor = MaksColors.TextPrimary,
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Отмена", fontSize = 12.sp)
                            }
                            FilledTonalButton(
                                onClick = {
                                    val targets = selectedIds.mapNotNull { allItemsById[it]?.track }
                                    if (targets.isEmpty()) return@FilledTonalButton
                                    isProcessing = true
                                    confirmDelete = false
                                    scope.launch {
                                        val res = viewModel.deleteDuplicateTracks(targets)
                                        if (res.pendingMediaStoreUris.isNotEmpty() &&
                                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                                        ) {
                                            val launched = runCatching {
                                                val pi = MediaStore.createDeleteRequest(
                                                    context.contentResolver,
                                                    res.pendingMediaStoreUris,
                                                )
                                                pendingDeleteIds = res.pendingMediaStoreIds
                                                pendingAlreadyDeletedCount = res.deletedIds.size
                                                mediaDeleteLauncher.launch(
                                                    IntentSenderRequest.Builder(pi.intentSender).build()
                                                )
                                                true
                                            }.getOrDefault(false)
                                            if (!launched) {
                                                Toast.makeText(
                                                    context,
                                                    "Не удалось запросить удаление файлов",
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                                if (res.deletedIds.isNotEmpty()) {
                                                    onLibraryChanged()
                                                    rescan()
                                                }
                                                isProcessing = false
                                            }
                                        } else {
                                            val msg = buildString {
                                                append("Удалено файлов: ${res.deletedIds.size}")
                                                if (res.failedCount > 0) append(" (ошибок: ${res.failedCount})")
                                            }
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            if (res.deletedIds.isNotEmpty()) {
                                                onLibraryChanged()
                                            }
                                            isProcessing = false
                                            rescan()
                                        }
                                    }
                                },
                                enabled = !isProcessing,
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaksColors.LikeRose,
                                    contentColor = Color.White,
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Да, удалить", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            onClick = {
                                val ids = selectedIds
                                if (ids.isEmpty()) return@FilledTonalButton
                                isProcessing = true
                                scope.launch {
                                    val hidden = viewModel.hideDuplicateTracks(ids)
                                    Toast.makeText(context, "Скрыто из медиатеки: $hidden", Toast.LENGTH_SHORT).show()
                                    onLibraryChanged()
                                    isProcessing = false
                                    rescan()
                                }
                            },
                            enabled = !isProcessing && selectedIds.isNotEmpty(),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaksColors.SpaceSurfaceRecessed,
                                contentColor = MaksColors.CyanAccent,
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VisibilityOff,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Скрыть (${selectedIds.size})", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }

                        FilledTonalButton(
                            onClick = { confirmDelete = true },
                            enabled = !isProcessing && selectedIds.isNotEmpty(),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaksColors.LikeRose.copy(alpha = 0.22f),
                                contentColor = MaksColors.LikeRose,
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Удалить (${selectedIds.size})", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DuplicateGroupCard(
    group: LocalLibraryScanner.DuplicateGroup,
    selectedIds: Set<String>,
    enabled: Boolean,
    onToggleTrack: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaksColors.SpaceSurfaceRecessed)
            .border(1.dp, MaksColors.SpaceBorder, RoundedCornerShape(14.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = group.title,
                    color = MaksColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${group.artist} · ${group.items.size} копии",
                    color = MaksColors.TextMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (group.reclaimableBytes > 0L) {
                Text(
                    text = "~${formatDupBytes(group.reclaimableBytes)}",
                    color = MaksColors.WarningAmber,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        group.items.forEach { item ->
            val checked = item.track.id in selectedIds
            val rowBg = when {
                checked -> MaksColors.LikeRose.copy(alpha = 0.12f)
                item.isRecommendedKeep -> MaksColors.TealAccent.copy(alpha = 0.10f)
                else -> Color.Transparent
            }
            val rowBorder = when {
                checked -> MaksColors.LikeRose.copy(alpha = 0.40f)
                item.isRecommendedKeep -> MaksColors.TealAccent.copy(alpha = 0.35f)
                else -> MaksColors.SpaceBorder.copy(alpha = 0.5f)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(rowBg)
                    .border(1.dp, rowBorder, RoundedCornerShape(10.dp))
                    .clickable(enabled = enabled) { onToggleTrack(item.track.id) }
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = if (checked) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                    contentDescription = null,
                    tint = if (checked) MaksColors.LikeRose else MaksColors.TextMuted,
                    modifier = Modifier.size(20.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = item.formatLabel,
                            color = if (item.formatLabel in setOf("FLAC", "WAV", "ALAC")) MaksColors.TealAccent else MaksColors.CyanAccent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        val metaParts = buildList {
                            if (item.bitrateKbps > 0) add("${item.bitrateKbps} kbps")
                            if (item.fileSizeBytes > 0L) add(formatDupBytes(item.fileSizeBytes))
                            if (item.track.durationMs > 0L) add(formatDupDuration(item.track.durationMs))
                        }
                        if (metaParts.isNotEmpty()) {
                            Text(
                                text = metaParts.joinToString(" · "),
                                color = MaksColors.TextSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    val fileCaption = buildString {
                        if (item.folderLabel.isNotBlank()) {
                            append(item.folderLabel)
                            if (item.track.displayName.isNotBlank()) append(" / ")
                        }
                        append(item.track.displayName.ifBlank { item.track.title })
                    }
                    Text(
                        text = fileCaption,
                        color = MaksColors.TextMuted,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (item.isRecommendedKeep && !checked) {
                    Text(
                        text = "ЛУЧШИЙ",
                        color = MaksColors.TealAccent,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaksColors.TealAccent.copy(alpha = 0.16f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

private fun formatDupBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 МБ"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.0f КБ", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.1f МБ", mb)
    return String.format(Locale.US, "%.2f ГБ", mb / 1024.0)
}

private fun formatDupDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", min, sec)
}
