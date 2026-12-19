package com.maks.music.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maks.music.core.memory.MusicMemoryDb
import com.maks.music.media.LocalTrack
import com.maks.music.media.PlayerUiState
import com.maks.music.media.SmartMix
import com.maks.music.media.YandexTrackMeta
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class LibraryFilter(val label: String) {
    ALL("Все"),
    LIKED("Любимые"),
    ARTISTS("Артисты"),
    FOLDERS("Папки"),
    PLAYLISTS("Плейлисты"),
}

private enum class LikedSubTab(val label: String) {
    TRACKS("Треки"),
    TASTE_MAP("Карта вкуса"),
}

private enum class QueueSubTab(val label: String) {
    QUEUE("Очередь"),
    HISTORY("История"),
}

private fun formatRelativeHistoryTime(ts: Long): String {
    if (ts <= 0L) return ""
    val diffMs = (System.currentTimeMillis() - ts).coerceAtLeast(0L)
    val mins = diffMs / 60_000L
    return when {
        mins < 2L -> "Только что"
        mins < 60L -> "$mins мин назад"
        mins < 24L * 60L -> "${mins / 60L} ч назад"
        mins < 48L * 60L -> "Вчера"
        else -> SimpleDateFormat("d MMM", Locale("ru")).format(Date(ts))
    }
}

private fun formatPlaylistDuration(totalMs: Long): String {
    val totalMin = (totalMs / 60_000L).toInt().coerceAtLeast(0)
    val hours = totalMin / 60
    val mins = totalMin % 60
    return when {
        hours > 0 -> "${hours} ч ${mins} мин"
        totalMin > 0 -> "$totalMin мин"
        else -> "0 мин"
    }
}

private fun formatListeningDuration(totalMinutes: Int): String {
    val mins = totalMinutes.coerceAtLeast(0)
    val hours = mins / 60
    val rem = mins % 60
    return if (hours > 0) "${hours} ч ${rem} м" else "$mins мин"
}

private fun localizedBucketLabel(bucket: String): String = when (bucket.lowercase()) {
    "morning" -> "Утро"
    "day" -> "День"
    "evening" -> "Вечер"
    "night" -> "Ночь"
    else -> "—"
}

private fun buildTrackLookupMaps(tracks: List<LocalTrack>): Pair<Map<String, LocalTrack>, Map<String, LocalTrack>> {
    val byId = HashMap<String, LocalTrack>(tracks.size)
    val byKey = HashMap<String, LocalTrack>(tracks.size)
    for (t in tracks) {
        byId[t.id] = t
        val k = MusicMemoryDb.trackKey(t.artist, t.title)
        if (k.isNotEmpty() && k !in byKey) {
            byKey[k] = t
        }
    }
    return byId to byKey
}

@Composable
internal fun LikedTracksTab(
    player: PlayerUiState,
    accent: Color,
    onPlayShuffled: () -> Unit,
    onPlayEntry: (MusicMemoryDb.LikedSeedEntry) -> Unit,
    onPlayNext: (LocalTrack) -> Unit = {},
    onAddToQueueEnd: (LocalTrack) -> Unit = {},
    onToggleLikeTrack: (LocalTrack) -> Unit = {},
    onAddTracksToPlaylist: (Long, String, List<LocalTrack>) -> Unit = { _, _, _ -> },
    onCreatePlaylist: (String, List<LocalTrack>) -> Unit = { _, _ -> },
    onPlayArtist: (String) -> Unit = {},
    onPlayGenreWave: (String) -> Unit = {},
    onRefreshStats: () -> Unit = {},
) {
    var searchQuery by remember { mutableStateOf("") }
    var subTab by remember { mutableStateOf(LikedSubTab.TRACKS) }
    var actionTargetTrack by remember { mutableStateOf<LocalTrack?>(null) }
    var playlistPickerTracks by remember { mutableStateOf<List<LocalTrack>?>(null) }

    LaunchedEffect(Unit) {
        onRefreshStats()
    }

    val (tracksById, tracksByKey) = remember(player.allTracks) {
        buildTrackLookupMaps(player.allTracks)
    }

    val entries = remember(player.likedEntries, searchQuery) {
        val q = searchQuery.trim().lowercase().replace('ё', 'е')
        if (q.isEmpty()) player.likedEntries
        else player.likedEntries.filter {
            it.title.lowercase().replace('ё', 'е').contains(q) ||
                it.artist.lowercase().replace('ё', 'е').contains(q)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Мне нравится",
                    color = MaksColors.TextPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                )
                val stats = player.listeningStats
                val subline = buildString {
                    append("${player.likedEntries.size} любимых")
                    if (stats.totalPlays > 0) {
                        append(" · ${stats.totalPlays} прослуш.")
                    }
                    if (stats.totalListeningMinutes > 0) {
                        append(" · ${formatListeningDuration(stats.totalListeningMinutes)}")
                    }
                }
                Text(
                    text = subline,
                    color = MaksColors.TextMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.horizontalGradient(listOf(MaksColors.LikeRose, MaksColors.VioletAccent))
                    )
                    .clickable { onPlayShuffled() }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            ) {
                Text(
                    text = "Включить",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LikedSubTab.entries.forEach { tab ->
                val selected = subTab == tab
                val labelText = when (tab) {
                    LikedSubTab.TRACKS -> "${tab.label} (${player.likedEntries.size})"
                    LikedSubTab.TASTE_MAP -> tab.label
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (selected) MaksColors.LikeRose.copy(alpha = 0.20f) else MaksColors.SpaceSurface
                        )
                        .border(
                            1.dp,
                            if (selected) MaksColors.LikeRose.copy(alpha = 0.75f) else MaksColors.SpaceBorder,
                            RoundedCornerShape(12.dp),
                        )
                        .clickable {
                            subTab = tab
                            if (tab == LikedSubTab.TASTE_MAP) onRefreshStats()
                        }
                        .padding(horizontal = 13.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (tab == LikedSubTab.TASTE_MAP) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = if (selected) MaksColors.LavenderGlow else MaksColors.TextMuted,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                    Text(
                        text = labelText,
                        color = if (selected) MaksColors.TextPrimary else MaksColors.TextMuted,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }

        if (subTab == LikedSubTab.TASTE_MAP) {
            TasteMapStatsView(
                stats = player.listeningStats,
                accent = accent,
                onPlayArtist = onPlayArtist,
                onPlayGenreWave = onPlayGenreWave,
                modifier = Modifier.weight(1f),
            )
        } else {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Поиск по лайкам", color = MaksColors.TextMuted, fontSize = 14.sp) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = MaksColors.TextMuted) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Очистить", tint = MaksColors.TextMuted)
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaksColors.SpaceSurface,
                    unfocusedContainerColor = MaksColors.SpaceSurface,
                    focusedBorderColor = MaksColors.LikeRose,
                    unfocusedBorderColor = MaksColors.SpaceBorder,
                    focusedTextColor = MaksColors.TextPrimary,
                    unfocusedTextColor = MaksColors.TextPrimary,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            if (entries.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Список треков пуст",
                        color = MaksColors.TextMuted,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 12.dp),
                ) {
                    itemsIndexed(
                        entries,
                        key = { idx, item -> "${idx}_${item.artist}_${item.title}_${item.trackId}" },
                    ) { _, item ->
                        val resolved = tracksById[item.trackId]
                            ?: tracksByKey[MusicMemoryDb.trackKey(item.artist, item.title)]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaksColors.SpaceSurface.copy(alpha = 0.85f))
                                .border(1.dp, MaksColors.SpaceBorder, RoundedCornerShape(14.dp))
                                .clickable { onPlayEntry(item) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaksColors.LikeRose.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Favorite,
                                    contentDescription = null,
                                    tint = MaksColors.LikeRose,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    color = MaksColors.TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = item.artist.ifBlank { "Неизвестный исполнитель" },
                                    color = MaksColors.TextMuted,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (resolved != null) {
                                IconButton(
                                    onClick = { actionTargetTrack = resolved },
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = "Действия с треком",
                                        tint = MaksColors.TextMuted,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = "Играть",
                                    tint = accent,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    actionTargetTrack?.let { target ->
        TrackActionsBottomSheet(
            track = target,
            isLiked = target.id in player.likedTrackIds,
            accent = accent,
            onDismiss = { actionTargetTrack = null },
            onPlayNext = {
                actionTargetTrack = null
                onPlayNext(target)
            },
            onAddToQueueEnd = {
                actionTargetTrack = null
                onAddToQueueEnd(target)
            },
            onAddToPlaylist = {
                actionTargetTrack = null
                playlistPickerTracks = listOf(target)
            },
            onToggleLike = {
                onToggleLikeTrack(target)
                actionTargetTrack = null
            },
        )
    }

    playlistPickerTracks?.let { tracks ->
        AddToPlaylistBottomSheet(
            playlists = player.playlists,
            tracksToAdd = tracks,
            accent = accent,
            onDismiss = { playlistPickerTracks = null },
            onSelectPlaylist = { pl ->
                onAddTracksToPlaylist(pl.id, pl.name, tracks)
                playlistPickerTracks = null
            },
            onCreateNewPlaylist = { name ->
                onCreatePlaylist(name, tracks)
                playlistPickerTracks = null
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TasteMapStatsView(
    stats: MusicMemoryDb.ListeningStatsSnapshot,
    accent: Color,
    onPlayArtist: (String) -> Unit,
    onPlayGenreWave: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val finishRate = if (stats.totalPlays > 0) {
        ((stats.totalFinishes.toFloat() / stats.totalPlays.toFloat()) * 100f).toInt().coerceIn(0, 100)
    } else {
        0
    }
    val hasAnyActivity = stats.totalPlays > 0 || stats.topArtists.isNotEmpty() || stats.topGenres.isNotEmpty()

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        item(key = "taste_metrics_grid") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaksColors.SpaceSurface.copy(alpha = 0.90f))
                    .border(1.dp, MaksColors.SpaceBorderGlow, RoundedCornerShape(18.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "Сводка прослушиваний",
                        color = MaksColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TasteMetricTile(
                        value = "${stats.totalPlays}",
                        label = "Запусков (${stats.recentTracks7d} за 7 дн.)",
                        accent = accent,
                        modifier = Modifier.weight(1f),
                    )
                    TasteMetricTile(
                        value = formatListeningDuration(stats.totalListeningMinutes),
                        label = "Время в музыке",
                        accent = MaksColors.CyanAccent,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TasteMetricTile(
                        value = if (stats.totalPlays > 0) "$finishRate%" else "—",
                        label = "Дослушиваний (${stats.totalFinishes})",
                        accent = MaksColors.LavenderGlow,
                        modifier = Modifier.weight(1f),
                    )
                    TasteMetricTile(
                        value = localizedBucketLabel(stats.peakTimeBucket),
                        label = "Любимое время суток",
                        accent = MaksColors.LikeRose,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        if (!hasAnyActivity) {
            item(key = "taste_empty") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaksColors.SpaceSurface.copy(alpha = 0.78f))
                        .border(1.dp, MaksColors.SpaceBorder, RoundedCornerShape(16.dp))
                        .padding(20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Послушайте несколько треков, чтобы Макс собрал ваш профиль вкуса, любимых артистов и распределение жанров.",
                        color = MaksColors.TextMuted,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        val bucketEntries = listOf(
            "morning" to "Утро",
            "day" to "День",
            "evening" to "Вечер",
            "night" to "Ночь",
        )
        val totalBucketPlays = bucketEntries.sumOf { (k, _) -> stats.timeBucketCounts[k] ?: 0 }
        if (totalBucketPlays > 0) {
            item(key = "taste_time_buckets") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaksColors.SpaceSurface.copy(alpha = 0.88f))
                        .border(1.dp, MaksColors.SpaceBorder, RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Активность по времени суток",
                        color = MaksColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    bucketEntries.forEach { (key, label) ->
                        val count = stats.timeBucketCounts[key] ?: 0
                        val pct = ((count.toFloat() / totalBucketPlays.toFloat()) * 100f).toInt().coerceIn(0, 100)
                        val barFraction = (count.toFloat() / totalBucketPlays.toFloat()).coerceIn(0f, 1f)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(label, color = MaksColors.TextSecondary, fontSize = 12.sp)
                                Text("$pct% ($count)", color = MaksColors.TextMuted, fontSize = 12.sp)
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color.White.copy(alpha = 0.08f)),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(barFraction.coerceAtLeast(if (count > 0) 0.04f else 0f))
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Brush.horizontalGradient(listOf(MaksColors.VioletAccent, accent))),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (stats.topGenres.isNotEmpty()) {
            item(key = "taste_top_genres") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaksColors.SpaceSurface.copy(alpha = 0.88f))
                        .border(1.dp, MaksColors.SpaceBorder, RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Карта жанров (нажмите для запуска волны)",
                        color = MaksColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        stats.topGenres.forEach { genre ->
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaksColors.VioletAccent.copy(alpha = 0.16f))
                                    .border(1.dp, MaksColors.LavenderGlow.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                    .clickable { onPlayGenreWave(genre.genreKey) }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = genre.label,
                                    color = MaksColors.TextPrimary,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = "${genre.sharePercent}%",
                                    color = MaksColors.CyanAccent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (stats.topArtists.isNotEmpty()) {
            item(key = "taste_top_artists") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaksColors.SpaceSurface.copy(alpha = 0.88f))
                        .border(1.dp, MaksColors.SpaceBorder, RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Топ исполнители",
                        color = MaksColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    stats.topArtists.forEachIndexed { idx, art ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = 0.04f))
                                .clickable { onPlayArtist(art.artist) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "${idx + 1}",
                                color = accent,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.width(18.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = art.artist,
                                    color = MaksColors.TextPrimary,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${art.plays} прослуш. · ${art.likes} лайков",
                                    color = MaksColors.TextMuted,
                                    fontSize = 11.5.sp,
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Слушать",
                                tint = MaksColors.TextSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TasteMetricTile(
    value: String,
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.04f))
            .border(1.dp, MaksColors.SpaceBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = value,
            color = accent,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = label,
            color = MaksColors.TextMuted,
            fontSize = 11.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun LibraryTab(
    player: PlayerUiState,
    accent: Color,
    hasAudioPermission: Boolean,
    loadThumbnail: suspend (LocalTrack) -> Bitmap?,
    onRequestAudioPermission: () -> Unit,
    onPickMusicFolder: () -> Unit,
    onRefresh: () -> Unit,
    onPlayWave: () -> Unit,
    onPlayLiked: () -> Unit,
    onPlayArtist: (String) -> Unit,
    onPlayTrack: (List<LocalTrack>, Int, String) -> Unit,
    onToggleLikeTrack: (LocalTrack) -> Unit,
    onPlayNext: (LocalTrack) -> Unit = {},
    onPlayNextBatch: (List<LocalTrack>, String) -> Unit = { _, _ -> },
    onAddToQueueEnd: (LocalTrack) -> Unit = {},
    onAddBatchToQueueEnd: (List<LocalTrack>, String) -> Unit = { _, _ -> },
    onCreatePlaylist: (String, List<LocalTrack>) -> Unit = { _, _ -> },
    onRenamePlaylist: (Long, String) -> Unit = { _, _ -> },
    onDeletePlaylist: (Long, String) -> Unit = { _, _ -> },
    onAddTracksToPlaylist: (Long, String, List<LocalTrack>) -> Unit = { _, _, _ -> },
    onRemoveTrackFromPlaylist: (Long, Long) -> Unit = { _, _ -> },
    onMoveTrackInPlaylist: (Long, Int, Int) -> Unit = { _, _, _ -> },
    onPlayPlaylist: (Long, Int, Boolean) -> Unit = { _, _, _ -> },
    onPlaySmartMix: (String, Int, Boolean) -> Unit = { _, _, _ -> },
    onImportM3uUri: (Uri) -> Unit = {},
    onExportPlaylistM3u: (Long, Uri) -> Unit = { _, _ -> },
    yandexConnected: Boolean = false,
    onSearchYandex: suspend (String) -> List<YandexTrackMeta> = { emptyList() },
    onPlayYandexTrack: (YandexTrackMeta, List<YandexTrackMeta>, String, (Boolean) -> Unit) -> Unit = { _, _, _, done -> done(false) },
) {
    var searchQuery by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(LibraryFilter.ALL) }
    var selectedFolderPath by remember { mutableStateOf<String?>(null) }
    var selectedPlaylistId by remember { mutableStateOf<Long?>(null) }
    var selectedMixId by remember { mutableStateOf<String?>(null) }
    var exportTargetPlaylistId by remember { mutableStateOf<Long?>(null) }

    val m3uImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) onImportM3uUri(uri)
    }
    val m3uExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("audio/x-mpegurl"),
    ) { uri ->
        val pid = exportTargetPlaylistId
        exportTargetPlaylistId = null
        if (uri != null && pid != null) {
            onExportPlaylistM3u(pid, uri)
        }
    }

    var actionTargetTrack by remember { mutableStateOf<LocalTrack?>(null) }
    var playlistPickerTracks by remember { mutableStateOf<List<LocalTrack>?>(null) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var createPlaylistSeedTracks by remember { mutableStateOf<List<LocalTrack>>(emptyList()) }
    var createPlaylistSuggestedName by remember { mutableStateOf("") }
    var renameTargetPlaylist by remember { mutableStateOf<MusicMemoryDb.UserPlaylist?>(null) }
    var deleteTargetPlaylist by remember { mutableStateOf<MusicMemoryDb.UserPlaylist?>(null) }
    var addTracksTargetPlaylist by remember { mutableStateOf<MusicMemoryDb.UserPlaylist?>(null) }
    var folderMenuTarget by remember { mutableStateOf<Pair<String, List<LocalTrack>>?>(null) }
    var playlistMenuTarget by remember { mutableStateOf<MusicMemoryDb.UserPlaylist?>(null) }

    var yandexResults by remember { mutableStateOf<List<YandexTrackMeta>>(emptyList()) }
    var yandexLoading by remember { mutableStateOf(false) }
    var yandexSearchedQuery by remember { mutableStateOf("") }
    var manualYandexQuery by remember { mutableStateOf("") }
    var loadingYandexTrackId by remember { mutableStateOf<String?>(null) }

    BackHandler(
        enabled = (filter == LibraryFilter.FOLDERS && selectedFolderPath != null) ||
            (filter == LibraryFilter.PLAYLISTS && (selectedPlaylistId != null || selectedMixId != null)),
    ) {
        if (filter == LibraryFilter.FOLDERS) selectedFolderPath = null
        if (filter == LibraryFilter.PLAYLISTS) {
            if (selectedMixId != null) selectedMixId = null
            else selectedPlaylistId = null
        }
    }

    val trimmedQuery = searchQuery.trim()
    val (tracksById, tracksByKey) = remember(player.allTracks) {
        buildTrackLookupMaps(player.allTracks)
    }

    val filteredTracks = remember(player.allTracks, player.likedTrackIds, trimmedQuery, filter) {
        val base = when (filter) {
            LibraryFilter.LIKED -> player.allTracks.filter { it.id in player.likedTrackIds }
            else -> player.allTracks
        }
        val q = trimmedQuery.lowercase().replace('ё', 'е')
        if (q.isEmpty()) base
        else base.filter {
            it.title.lowercase().replace('ё', 'е').contains(q) ||
                it.artist.lowercase().replace('ё', 'е').contains(q) ||
                it.album.lowercase().replace('ё', 'е').contains(q) ||
                it.folderPath.lowercase().replace('ё', 'е').contains(q)
        }
    }

    val foldersGrouped = remember(player.allTracks, trimmedQuery) {
        val q = trimmedQuery.lowercase().replace('ё', 'е')
        player.allTracks
            .groupBy { it.folderPath.ifBlank { "Внутренняя память" } }
            .entries
            .filter { (path, list) ->
                q.isEmpty() ||
                    path.lowercase().replace('ё', 'е').contains(q) ||
                    list.any {
                        it.title.lowercase().replace('ё', 'е').contains(q) ||
                            it.artist.lowercase().replace('ё', 'е').contains(q)
                    }
            }
            .sortedWith(
                compareByDescending<Map.Entry<String, List<LocalTrack>>> { it.value.size }
                    .thenBy { it.key.lowercase() }
            )
    }

    val selectedFolderTracks = remember(player.allTracks, selectedFolderPath, trimmedQuery) {
        val folderKey = selectedFolderPath ?: return@remember emptyList()
        val raw = player.allTracks.filter {
            it.folderPath.ifBlank { "Внутренняя память" } == folderKey
        }
        val q = trimmedQuery.lowercase().replace('ё', 'е')
        if (q.isEmpty()) raw
        else raw.filter {
            it.title.lowercase().replace('ё', 'е').contains(q) ||
                it.artist.lowercase().replace('ё', 'е').contains(q) ||
                it.album.lowercase().replace('ё', 'е').contains(q)
        }
    }

    val filteredPlaylists = remember(player.playlists, trimmedQuery) {
        val q = trimmedQuery.lowercase().replace('ё', 'е')
        if (q.isEmpty()) player.playlists
        else player.playlists.filter { it.name.lowercase().replace('ё', 'е').contains(q) }
    }

    val selectedPlaylist = remember(player.playlists, selectedPlaylistId) {
        selectedPlaylistId?.let { id -> player.playlists.firstOrNull { it.id == id } }
    }

    val selectedMix = remember(player.smartMixes, selectedMixId) {
        selectedMixId?.let { id -> player.smartMixes.firstOrNull { it.id == id } }
    }

    LaunchedEffect(selectedPlaylistId, player.playlists) {
        if (selectedPlaylistId != null && selectedPlaylist == null) {
            selectedPlaylistId = null
        }
    }

    LaunchedEffect(selectedMixId, player.smartMixes) {
        if (selectedMixId != null && selectedMix == null) {
            selectedMixId = null
        }
    }

    val shouldAutoSearchYandex = yandexConnected &&
        trimmedQuery.length >= 2 &&
        filter != LibraryFilter.PLAYLISTS &&
        filter != LibraryFilter.FOLDERS &&
        filteredTracks.isEmpty()
    val shouldShowYandexFooterResults = yandexConnected &&
        trimmedQuery.length >= 2 &&
        manualYandexQuery == trimmedQuery

    LaunchedEffect(trimmedQuery, yandexConnected, shouldAutoSearchYandex, manualYandexQuery) {
        if (!yandexConnected || trimmedQuery.length < 2) {
            yandexResults = emptyList()
            yandexSearchedQuery = ""
            yandexLoading = false
            return@LaunchedEffect
        }
        val isManual = manualYandexQuery == trimmedQuery
        if (!shouldAutoSearchYandex && !isManual) {
            if (yandexSearchedQuery != trimmedQuery) {
                yandexResults = emptyList()
                yandexSearchedQuery = ""
            }
            yandexLoading = false
            return@LaunchedEffect
        }
        if (yandexSearchedQuery == trimmedQuery && !yandexLoading) return@LaunchedEffect
        if (!isManual) {
            delay(420L)
        }
        yandexLoading = true
        val res = runCatching { onSearchYandex(trimmedQuery) }.getOrDefault(emptyList())
        yandexResults = res
        yandexSearchedQuery = trimmedQuery
        yandexLoading = false
    }

    val artistsGrouped = remember(filteredTracks) {
        filteredTracks
            .groupBy { it.artist.ifBlank { "Неизвестный артист" } }
            .entries
            .sortedByDescending { it.value.size }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Медиатека",
                    color = MaksColors.TextPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "${player.libraryCount} треков · ${player.playlists.size} плейлистов",
                    color = MaksColors.TextMuted,
                    fontSize = 12.sp,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onPickMusicFolder) {
                    Icon(
                        imageVector = Icons.Rounded.FolderOpen,
                        contentDescription = "Выбрать папку с музыкой",
                        tint = MaksColors.LavenderGlow,
                    )
                }
                IconButton(onClick = onRefresh) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Обновить библиотеку",
                        tint = MaksColors.TextSecondary,
                    )
                }
            }
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = {
                val hint = when (filter) {
                    LibraryFilter.PLAYLISTS -> if (selectedPlaylist == null) "Поиск плейлиста" else "Поиск в плейлисте"
                    LibraryFilter.FOLDERS -> if (selectedFolderPath == null) "Поиск папки или трека" else "Поиск в папке"
                    else -> "Поиск трека, артиста или папки"
                }
                Text(hint, color = MaksColors.TextMuted, fontSize = 14.sp)
            },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = MaksColors.TextMuted) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Очистить", tint = MaksColors.TextMuted)
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaksColors.SpaceSurface,
                unfocusedContainerColor = MaksColors.SpaceSurface,
                focusedBorderColor = MaksColors.LavenderGlow,
                unfocusedBorderColor = MaksColors.SpaceBorder,
                focusedTextColor = MaksColors.TextPrimary,
                unfocusedTextColor = MaksColors.TextPrimary,
            ),
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LibraryFilter.entries.forEach { tab ->
                    val selected = filter == tab
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) MaksColors.VioletAccent.copy(alpha = 0.22f) else MaksColors.SpaceSurface)
                            .border(
                                1.dp,
                                if (selected) MaksColors.LavenderGlow else MaksColors.SpaceBorder,
                                RoundedCornerShape(12.dp),
                            )
                            .clickable {
                                if (filter == tab) {
                                    if (tab == LibraryFilter.FOLDERS) selectedFolderPath = null
                                    if (tab == LibraryFilter.PLAYLISTS) {
                                        selectedPlaylistId = null
                                        selectedMixId = null
                                    }
                                } else {
                                    filter = tab
                                }
                            }
                            .padding(horizontal = 13.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = tab.label,
                            color = if (selected) MaksColors.TextPrimary else MaksColors.TextMuted,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.horizontalGradient(listOf(MaksColors.VioletAccent, accent))
                    )
                    .clickable {
                        when (filter) {
                            LibraryFilter.LIKED -> onPlayLiked()
                            LibraryFilter.PLAYLISTS -> {
                                if (selectedMix != null) {
                                    onPlaySmartMix(selectedMix.id, 0, false)
                                } else if (selectedPlaylist != null) {
                                    onPlayPlaylist(selectedPlaylist.id, 0, false)
                                } else {
                                    createPlaylistSeedTracks = emptyList()
                                    createPlaylistSuggestedName = ""
                                    showCreatePlaylistDialog = true
                                }
                            }
                            LibraryFilter.FOLDERS -> {
                                val tracksNow = selectedFolderTracks
                                val folderName = selectedFolderPath?.substringAfterLast('/')?.ifBlank { "Папка" } ?: "Папка"
                                if (selectedFolderPath != null && tracksNow.isNotEmpty()) {
                                    onPlayTrack(tracksNow, 0, folderName)
                                } else {
                                    onPlayWave()
                                }
                            }
                            else -> onPlayWave()
                        }
                    }
                    .padding(horizontal = 13.dp, vertical = 8.dp),
            ) {
                Text(
                    text = when {
                        filter == LibraryFilter.LIKED -> "Слушать"
                        filter == LibraryFilter.PLAYLISTS && selectedMix == null && selectedPlaylist == null -> "+ Создать"
                        filter == LibraryFilter.PLAYLISTS -> "Играть"
                        filter == LibraryFilter.FOLDERS && selectedFolderPath != null -> "Слушать"
                        else -> "Волна"
                    },
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        if (filter == LibraryFilter.PLAYLISTS) {
            if (selectedMix != null) {
                SmartMixDetailSection(
                    mix = selectedMix,
                    player = player,
                    accent = accent,
                    loadThumbnail = loadThumbnail,
                    onBack = { selectedMixId = null },
                    onPlayAll = { onPlaySmartMix(selectedMix.id, 0, false) },
                    onPlayShuffled = { onPlaySmartMix(selectedMix.id, 0, true) },
                    onSaveAsPlaylist = {
                        createPlaylistSeedTracks = selectedMix.tracks
                        createPlaylistSuggestedName = selectedMix.title
                        showCreatePlaylistDialog = true
                    },
                    onPlayNextBatch = { onPlayNextBatch(selectedMix.tracks, selectedMix.title) },
                    onAddBatchToQueueEnd = { onAddBatchToQueueEnd(selectedMix.tracks, selectedMix.title) },
                    onPlayTrackAt = { idx -> onPlaySmartMix(selectedMix.id, idx, false) },
                    onToggleLike = onToggleLikeTrack,
                    onMoreTrack = { t -> actionTargetTrack = t },
                    modifier = Modifier.weight(1f),
                )
            } else if (selectedPlaylist != null) {
                val rawEntries = player.playlistTracksMap[selectedPlaylist.id].orEmpty()
                val resolvedTracks = remember(rawEntries, tracksById, tracksByKey) {
                    rawEntries.mapNotNull { entry ->
                        tracksById[entry.trackId]
                            ?: tracksByKey[MusicMemoryDb.trackKey(entry.artist, entry.title)]
                    }
                }
                val visibleEntries = remember(rawEntries, trimmedQuery) {
                    val q = trimmedQuery.lowercase().replace('ё', 'е')
                    if (q.isEmpty()) rawEntries
                    else rawEntries.filter {
                        it.title.lowercase().replace('ё', 'е').contains(q) ||
                            it.artist.lowercase().replace('ё', 'е').contains(q)
                    }
                }

                PlaylistDetailSection(
                    playlist = selectedPlaylist,
                    entries = visibleEntries,
                    allEntriesCount = rawEntries.size,
                    tracksById = tracksById,
                    tracksByKey = tracksByKey,
                    player = player,
                    accent = accent,
                    loadThumbnail = loadThumbnail,
                    onBack = { selectedPlaylistId = null },
                    onPlayAll = { onPlayPlaylist(selectedPlaylist.id, 0, false) },
                    onPlayShuffled = { onPlayPlaylist(selectedPlaylist.id, 0, true) },
                    onOpenAddTracks = { addTracksTargetPlaylist = selectedPlaylist },
                    onExportM3u = {
                        exportTargetPlaylistId = selectedPlaylist.id
                        val safeFileName = selectedPlaylist.name.replace(Regex("""[\\/:*?"<>|]"""), "_").ifBlank { "playlist" }
                        m3uExportLauncher.launch("$safeFileName.m3u8")
                    },
                    onRename = { renameTargetPlaylist = selectedPlaylist },
                    onDelete = { deleteTargetPlaylist = selectedPlaylist },
                    onPlayNextBatch = {
                        if (resolvedTracks.isNotEmpty()) {
                            onPlayNextBatch(resolvedTracks, selectedPlaylist.name)
                        }
                    },
                    onAddBatchToQueueEnd = {
                        if (resolvedTracks.isNotEmpty()) {
                            onAddBatchToQueueEnd(resolvedTracks, selectedPlaylist.name)
                        }
                    },
                    onPlayEntryAt = { rawIdx ->
                        onPlayPlaylist(selectedPlaylist.id, rawIdx, false)
                    },
                    onMoveEntry = { fromIdx, toIdx ->
                        onMoveTrackInPlaylist(selectedPlaylist.id, fromIdx, toIdx)
                    },
                    onRemoveEntry = { entry ->
                        onRemoveTrackFromPlaylist(selectedPlaylist.id, entry.entryId)
                    },
                    onMoreTrack = { track -> actionTargetTrack = track },
                    modifier = Modifier.weight(1f),
                )
            } else {
                PlaylistsListSection(
                    playlists = filteredPlaylists,
                    smartMixes = if (trimmedQuery.isEmpty()) player.smartMixes else player.smartMixes.filter {
                        it.title.lowercase().replace('ё', 'е').contains(trimmedQuery.lowercase().replace('ё', 'е'))
                    },
                    accent = accent,
                    onCreateClick = {
                        createPlaylistSeedTracks = emptyList()
                        createPlaylistSuggestedName = ""
                        showCreatePlaylistDialog = true
                    },
                    onImportM3uClick = {
                        m3uImportLauncher.launch(arrayOf("audio/x-mpegurl", "application/vnd.apple.mpegurl", "audio/mpegurl", "text/*", "*/*"))
                    },
                    onSelectMix = { mix -> selectedMixId = mix.id },
                    onPlayMix = { mix -> onPlaySmartMix(mix.id, 0, false) },
                    onSelectPlaylist = { pl -> selectedPlaylistId = pl.id },
                    onPlayPlaylist = { pl -> onPlayPlaylist(pl.id, 0, false) },
                    onMorePlaylist = { pl -> playlistMenuTarget = pl },
                    modifier = Modifier.weight(1f),
                )
            }
        } else if (player.allTracks.isEmpty() && !(yandexConnected && trimmedQuery.length >= 2)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(24.dp),
                ) {
                    if (player.isScanning) {
                        CircularProgressIndicator(
                            color = accent,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(40.dp),
                        )
                        Text(
                            text = "Сканируем медиатеку...",
                            color = MaksColors.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Ищем аудиофайлы и обновляем индекс треков.",
                            color = MaksColors.TextMuted,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.LibraryMusic,
                            contentDescription = null,
                            tint = MaksColors.TextMuted,
                            modifier = Modifier.size(44.dp),
                        )
                        Text(
                            text = if (!hasAudioPermission) "Нет доступа к аудиофайлам" else "Аудиофайлы пока не найдены",
                            color = MaksColors.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (!hasAudioPermission) {
                                "Выдайте разрешение на чтение аудио или укажите папку с музыкой вручную."
                            } else {
                                "Выберите папку с MP3 / FLAC на телефоне или нажмите обновить."
                            },
                            color = MaksColors.TextMuted,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(4.dp))
                        if (!hasAudioPermission) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaksColors.VioletAccent)
                                    .clickable { onRequestAudioPermission() }
                                    .padding(horizontal = 20.dp, vertical = 11.dp),
                            ) {
                                Text(
                                    text = "Разрешить доступ к музыке",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaksColors.SpaceSurface)
                            .border(1.dp, MaksColors.SpaceBorderGlow, RoundedCornerShape(14.dp))
                            .clickable { onPickMusicFolder() }
                            .padding(horizontal = 20.dp, vertical = 11.dp),
                    ) {
                        Text(
                            text = "Выбрать папку с музыкой",
                            color = MaksColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        } else if (filter == LibraryFilter.FOLDERS) {
            if (selectedFolderPath != null) {
                val folderPathNow = selectedFolderPath ?: ""
                val folderTitle = folderPathNow.substringAfterLast('/').ifBlank { folderPathNow }
                FoldersDetailSection(
                    folderPath = folderPathNow,
                    folderTitle = folderTitle,
                    tracks = selectedFolderTracks,
                    player = player,
                    accent = accent,
                    loadThumbnail = loadThumbnail,
                    onBack = { selectedFolderPath = null },
                    onPlayTrack = { idx -> onPlayTrack(selectedFolderTracks, idx, folderTitle) },
                    onPlayNextFolder = { onPlayNextBatch(selectedFolderTracks, folderTitle) },
                    onAddFolderToQueue = { onAddBatchToQueueEnd(selectedFolderTracks, folderTitle) },
                    onSaveFolderAsPlaylist = {
                        createPlaylistSeedTracks = selectedFolderTracks
                        showCreatePlaylistDialog = true
                    },
                    onToggleLike = onToggleLikeTrack,
                    onMoreTrack = { t -> actionTargetTrack = t },
                    modifier = Modifier.weight(1f),
                )
            } else {
                FoldersListSection(
                    folders = foldersGrouped,
                    accent = accent,
                    onOpenFolder = { path -> selectedFolderPath = path },
                    onPlayFolder = { path, list ->
                        val title = path.substringAfterLast('/').ifBlank { path }
                        onPlayTrack(list, 0, title)
                    },
                    onMoreFolder = { path, list -> folderMenuTarget = path to list },
                    modifier = Modifier.weight(1f),
                )
            }
        } else if (filter == LibraryFilter.ARTISTS && (artistsGrouped.isNotEmpty() || trimmedQuery.isEmpty())) {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                itemsIndexed(artistsGrouped, key = { _, item -> item.key }) { _, entry ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaksColors.SpaceSurface)
                            .border(1.dp, MaksColors.SpaceBorder, RoundedCornerShape(16.dp))
                            .clickable { onPlayArtist(entry.key) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(MaksColors.VioletAccent.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Person, contentDescription = null, tint = MaksColors.LavenderGlow)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.key,
                                color = MaksColors.TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${entry.value.size} треков",
                                color = MaksColors.TextMuted,
                                fontSize = 12.sp,
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Играть артиста",
                            tint = MaksColors.TextSecondary,
                        )
                    }
                }
            }
        } else if (filteredTracks.isEmpty() && trimmedQuery.isNotEmpty()) {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                item {
                    YandexSearchSectionHeader(
                        title = if (yandexConnected) "Поиск в Яндекс Музыке" else "Ничего не найдено",
                        subtitle = if (yandexConnected) {
                            "В локальной медиатеке нет «$trimmedQuery»"
                        } else {
                            "По запросу «$trimmedQuery» нет треков на устройстве"
                        },
                        isLoading = yandexLoading,
                    )
                }
                if (yandexConnected && !yandexLoading && yandexSearchedQuery == trimmedQuery && yandexResults.isEmpty()) {
                    item {
                        Text(
                            text = "В Яндекс Музыке по запросу «$trimmedQuery» тоже ничего не нашлось.",
                            color = MaksColors.TextMuted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
                        )
                    }
                } else if (yandexConnected && trimmedQuery.length < 2) {
                    item {
                        Text(
                            text = "Введите минимум 2 символа для поиска в Яндекс Музыке.",
                            color = MaksColors.TextMuted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                        )
                    }
                } else if (yandexConnected) {
                    itemsIndexed(yandexResults, key = { _, m -> "ya_res_${m.id}" }) { _, meta ->
                        YandexSearchResultRow(
                            meta = meta,
                            isDownloading = loadingYandexTrackId == meta.id,
                            accent = accent,
                            onClick = {
                                if (loadingYandexTrackId != null) return@YandexSearchResultRow
                                loadingYandexTrackId = meta.id
                                onPlayYandexTrack(meta, yandexResults, trimmedQuery) {
                                    loadingYandexTrackId = null
                                }
                            },
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                if (filter == LibraryFilter.ALL && trimmedQuery.isEmpty() && player.smartMixes.isNotEmpty()) {
                    item(key = "all_smart_mixes_strip") {
                        SmartMixHorizontalStrip(
                            mixes = player.smartMixes,
                            onSelectMix = { mix ->
                                filter = LibraryFilter.PLAYLISTS
                                selectedMixId = mix.id
                            },
                            onPlayMix = { mix -> onPlaySmartMix(mix.id, 0, false) },
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                }
                itemsIndexed(filteredTracks, key = { _, t -> t.id }) { index, track ->
                    val isCurrent = player.currentTrack?.id == track.id
                    val isLiked = track.id in player.likedTrackIds
                    TrackRow(
                        track = track,
                        isCurrent = isCurrent,
                        isPlaying = player.isPlaying,
                        isLiked = isLiked,
                        accent = accent,
                        loadThumbnail = loadThumbnail,
                        onClick = {
                            val label = if (filter == LibraryFilter.LIKED) "Мои лайки" else "Медиатека"
                            onPlayTrack(filteredTracks, index, label)
                        },
                        onToggleLike = { onToggleLikeTrack(track) },
                        onMoreClick = { actionTargetTrack = track },
                    )
                }

                if (yandexConnected && trimmedQuery.length >= 2) {
                    if (!shouldShowYandexFooterResults) {
                        item(key = "ya_footer_btn") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 10.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaksColors.SpaceSurface)
                                    .border(1.dp, MaksColors.CyanAccent.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                                    .clickable { manualYandexQuery = trimmedQuery }
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = null,
                                    tint = MaksColors.CyanAccent,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "Искать «$trimmedQuery» в Яндекс Музыке",
                                    color = MaksColors.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    } else {
                        item(key = "ya_footer_header") {
                            Spacer(Modifier.height(10.dp))
                            YandexSearchSectionHeader(
                                title = "Яндекс Музыка",
                                subtitle = "Результаты по запросу «$trimmedQuery»",
                                isLoading = yandexLoading,
                            )
                        }
                        if (!yandexLoading && yandexSearchedQuery == trimmedQuery && yandexResults.isEmpty()) {
                            item(key = "ya_footer_empty") {
                                Text(
                                    text = "Ничего дополнительного не нашлось.",
                                    color = MaksColors.TextMuted,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                                )
                            }
                        } else {
                            itemsIndexed(yandexResults, key = { _, m -> "ya_foot_${m.id}" }) { _, meta ->
                                YandexSearchResultRow(
                                    meta = meta,
                                    isDownloading = loadingYandexTrackId == meta.id,
                                    accent = accent,
                                    onClick = {
                                        if (loadingYandexTrackId != null) return@YandexSearchResultRow
                                        loadingYandexTrackId = meta.id
                                        onPlayYandexTrack(meta, yandexResults, trimmedQuery) {
                                            loadingYandexTrackId = null
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    actionTargetTrack?.let { target ->
        TrackActionsBottomSheet(
            track = target,
            isLiked = target.id in player.likedTrackIds,
            accent = accent,
            onDismiss = { actionTargetTrack = null },
            onPlayNext = {
                actionTargetTrack = null
                onPlayNext(target)
            },
            onAddToQueueEnd = {
                actionTargetTrack = null
                onAddToQueueEnd(target)
            },
            onAddToPlaylist = {
                actionTargetTrack = null
                playlistPickerTracks = listOf(target)
            },
            onToggleLike = {
                onToggleLikeTrack(target)
                actionTargetTrack = null
            },
        )
    }

    playlistPickerTracks?.let { tracks ->
        AddToPlaylistBottomSheet(
            playlists = player.playlists,
            tracksToAdd = tracks,
            accent = accent,
            onDismiss = { playlistPickerTracks = null },
            onSelectPlaylist = { pl ->
                onAddTracksToPlaylist(pl.id, pl.name, tracks)
                playlistPickerTracks = null
            },
            onCreateNewPlaylist = { name ->
                onCreatePlaylist(name, tracks)
                playlistPickerTracks = null
            },
        )
    }

    folderMenuTarget?.let { (folderPath, folderTracks) ->
        val folderTitle = folderPath.substringAfterLast('/').ifBlank { folderPath }
        CollectionActionsBottomSheet(
            title = folderTitle,
            subtitle = "$folderPath · ${folderTracks.size} треков",
            accent = accent,
            onDismiss = { folderMenuTarget = null },
            onPlayNow = {
                folderMenuTarget = null
                onPlayTrack(folderTracks, 0, folderTitle)
            },
            onPlayNext = {
                folderMenuTarget = null
                onPlayNextBatch(folderTracks, folderTitle)
            },
            onAddToQueueEnd = {
                folderMenuTarget = null
                onAddBatchToQueueEnd(folderTracks, folderTitle)
            },
            onSaveAsPlaylist = {
                folderMenuTarget = null
                createPlaylistSeedTracks = folderTracks
                createPlaylistSuggestedName = folderTitle
                showCreatePlaylistDialog = true
            },
        )
    }

    playlistMenuTarget?.let { pl ->
        val resolved = remember(pl.id, player.playlistTracksMap, player.allTracks) {
            player.playlistTracksMap[pl.id].orEmpty().mapNotNull { entry ->
                tracksById[entry.trackId] ?: tracksByKey[MusicMemoryDb.trackKey(entry.artist, entry.title)]
            }
        }
        PlaylistActionsBottomSheet(
            playlist = pl,
            accent = accent,
            onDismiss = { playlistMenuTarget = null },
            onPlayNow = {
                playlistMenuTarget = null
                onPlayPlaylist(pl.id, 0, false)
            },
            onPlayNext = {
                playlistMenuTarget = null
                if (resolved.isNotEmpty()) onPlayNextBatch(resolved, pl.name)
            },
            onAddToQueueEnd = {
                playlistMenuTarget = null
                if (resolved.isNotEmpty()) onAddBatchToQueueEnd(resolved, pl.name)
            },
            onExportM3u = {
                playlistMenuTarget = null
                exportTargetPlaylistId = pl.id
                val safeFileName = pl.name.replace(Regex("""[\\/:*?"<>|]"""), "_").ifBlank { "playlist" }
                m3uExportLauncher.launch("$safeFileName.m3u8")
            },
            onRename = {
                playlistMenuTarget = null
                renameTargetPlaylist = pl
            },
            onDelete = {
                playlistMenuTarget = null
                deleteTargetPlaylist = pl
            },
        )
    }

    if (showCreatePlaylistDialog) {
        val suggestedName = createPlaylistSuggestedName.ifBlank {
            if (createPlaylistSeedTracks.isNotEmpty()) {
                createPlaylistSeedTracks.firstOrNull()?.folderName?.takeIf { it != "Без папки" } ?: ""
            } else ""
        }
        PlaylistNameDialog(
            dialogTitle = "Новый плейлист",
            confirmLabel = "Создать",
            initialName = suggestedName,
            subtitle = if (createPlaylistSeedTracks.isNotEmpty()) {
                "Будет добавлено треков: ${createPlaylistSeedTracks.size}"
            } else null,
            accent = accent,
            onDismiss = {
                showCreatePlaylistDialog = false
                createPlaylistSeedTracks = emptyList()
                createPlaylistSuggestedName = ""
            },
            onConfirm = { name ->
                onCreatePlaylist(name, createPlaylistSeedTracks)
                showCreatePlaylistDialog = false
                createPlaylistSeedTracks = emptyList()
                createPlaylistSuggestedName = ""
            },
        )
    }

    renameTargetPlaylist?.let { pl ->
        PlaylistNameDialog(
            dialogTitle = "Переименовать плейлист",
            confirmLabel = "Сохранить",
            initialName = pl.name,
            subtitle = null,
            accent = accent,
            onDismiss = { renameTargetPlaylist = null },
            onConfirm = { newName ->
                onRenamePlaylist(pl.id, newName)
                renameTargetPlaylist = null
            },
        )
    }

    deleteTargetPlaylist?.let { pl ->
        AlertDialog(
            onDismissRequest = { deleteTargetPlaylist = null },
            containerColor = MaksColors.SpaceSurfaceElevated,
            title = {
                Text("Удалить плейлист?", color = MaksColors.TextPrimary, fontWeight = FontWeight.Bold)
            },
            text = {
                Text(
                    "Плейлист «${pl.name}» будет удалён. Файлы на телефоне останутся нетронутыми.",
                    color = MaksColors.TextSecondary,
                    fontSize = 13.5.sp,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeletePlaylist(pl.id, pl.name)
                        if (selectedPlaylistId == pl.id) selectedPlaylistId = null
                        deleteTargetPlaylist = null
                    }
                ) {
                    Text("Удалить", color = MaksColors.LikeRose, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTargetPlaylist = null }) {
                    Text("Отмена", color = MaksColors.TextMuted)
                }
            },
        )
    }

    addTracksTargetPlaylist?.let { pl ->
        val existingKeys = remember(pl.id, player.playlistTracksMap) {
            player.playlistTracksMap[pl.id].orEmpty()
                .flatMap { listOfNotNull(it.trackId.takeIf { id -> id.isNotBlank() }, MusicMemoryDb.trackKey(it.artist, it.title).takeIf { k -> k.isNotBlank() }) }
                .toSet()
        }
        AddTracksPickerDialog(
            playlistName = pl.name,
            allTracks = player.allTracks,
            alreadyPresentKeys = existingKeys,
            accent = accent,
            onDismiss = { addTracksTargetPlaylist = null },
            onConfirm = { chosen ->
                onAddTracksToPlaylist(pl.id, pl.name, chosen)
                addTracksTargetPlaylist = null
            },
        )
    }
}

@Composable
private fun FoldersListSection(
    folders: List<Map.Entry<String, List<LocalTrack>>>,
    accent: Color,
    onOpenFolder: (String) -> Unit,
    onPlayFolder: (String, List<LocalTrack>) -> Unit,
    onMoreFolder: (String, List<LocalTrack>) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (folders.isEmpty()) {
        Box(
            modifier = modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Папки с музыкой не найдены",
                color = MaksColors.TextMuted,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
            )
        }
        return
    }
    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 12.dp),
    ) {
        itemsIndexed(folders, key = { _, entry -> entry.key }) { _, entry ->
            val path = entry.key
            val tracks = entry.value
            val folderName = path.substringAfterLast('/').ifBlank { path }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaksColors.SpaceSurface)
                    .border(1.dp, MaksColors.SpaceBorder, RoundedCornerShape(16.dp))
                    .clickable { onOpenFolder(path) }
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaksColors.CyanAccent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Folder,
                        contentDescription = null,
                        tint = MaksColors.CyanAccent,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = folderName,
                        color = MaksColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${tracks.size} треков · $path",
                        color = MaksColors.TextMuted,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = { onPlayFolder(path, tracks) },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Играть папку",
                        tint = accent,
                    )
                }
                IconButton(
                    onClick = { onMoreFolder(path, tracks) },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "Действия с папкой",
                        tint = MaksColors.TextMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun FoldersDetailSection(
    folderPath: String,
    folderTitle: String,
    tracks: List<LocalTrack>,
    player: PlayerUiState,
    accent: Color,
    loadThumbnail: suspend (LocalTrack) -> Bitmap?,
    onBack: () -> Unit,
    onPlayTrack: (Int) -> Unit,
    onPlayNextFolder: () -> Unit,
    onAddFolderToQueue: () -> Unit,
    onSaveFolderAsPlaylist: () -> Unit,
    onToggleLike: (LocalTrack) -> Unit,
    onMoreTrack: (LocalTrack) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MaksColors.SpaceSurface.copy(alpha = 0.90f))
                .border(1.dp, MaksColors.SpaceBorderGlow, RoundedCornerShape(14.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Назад к папкам",
                    tint = MaksColors.TextPrimary,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = folderTitle,
                    color = MaksColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${tracks.size} треков · $folderPath",
                    color = MaksColors.TextMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onPlayNextFolder, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.PlaylistPlay,
                    contentDescription = "Папку следующей",
                    tint = MaksColors.LavenderGlow,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = onAddFolderToQueue, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.PlaylistAdd,
                    contentDescription = "Папку в очередь",
                    tint = MaksColors.CyanAccent,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = onSaveFolderAsPlaylist, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "Создать плейлист из папки",
                    tint = MaksColors.TextPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        if (tracks.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Text("В этой папке нет подходящих треков", color = MaksColors.TextMuted, fontSize = 13.5.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                itemsIndexed(tracks, key = { _, t -> t.id }) { index, track ->
                    TrackRow(
                        track = track,
                        isCurrent = player.currentTrack?.id == track.id,
                        isPlaying = player.isPlaying,
                        isLiked = track.id in player.likedTrackIds,
                        accent = accent,
                        loadThumbnail = loadThumbnail,
                        onClick = { onPlayTrack(index) },
                        onToggleLike = { onToggleLike(track) },
                        onMoreClick = { onMoreTrack(track) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SmartMixHorizontalStrip(
    mixes: List<SmartMix>,
    onSelectMix: (SmartMix) -> Unit,
    onPlayMix: (SmartMix) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = MaksColors.CyanAccent,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = "Авто-миксы дня",
                color = MaksColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(mixes, key = { _, m -> "mix_card_${m.id}" }) { _, mix ->
                val mixAccent = Color(mix.accentHex)
                Column(
                    modifier = Modifier
                        .width(184.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(mixAccent.copy(alpha = 0.24f), MaksColors.SpaceSurface),
                            )
                        )
                        .border(1.dp, mixAccent.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                        .clickable { onSelectMix(mix) }
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = mix.badge,
                            color = mixAccent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp,
                        )
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(mixAccent.copy(alpha = 0.28f))
                                .clickable { onPlayMix(mix) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Включить микс",
                                tint = Color.White,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                    Text(
                        text = mix.title,
                        color = MaksColors.TextPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = mix.subtitle,
                        color = MaksColors.TextMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun SmartMixDetailSection(
    mix: SmartMix,
    player: PlayerUiState,
    accent: Color,
    loadThumbnail: suspend (LocalTrack) -> Bitmap?,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onPlayShuffled: () -> Unit,
    onSaveAsPlaylist: () -> Unit,
    onPlayNextBatch: () -> Unit,
    onAddBatchToQueueEnd: () -> Unit,
    onPlayTrackAt: (Int) -> Unit,
    onToggleLike: (LocalTrack) -> Unit,
    onMoreTrack: (LocalTrack) -> Unit,
    modifier: Modifier = Modifier,
) {
    val mixAccent = Color(mix.accentHex)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(
                    Brush.linearGradient(
                        listOf(mixAccent.copy(alpha = 0.20f), MaksColors.SpaceSurface.copy(alpha = 0.92f)),
                    )
                )
                .border(1.dp, mixAccent.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Назад к плейлистам",
                        tint = MaksColors.TextPrimary,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = mix.badge,
                        color = mixAccent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = mix.title,
                        color = MaksColors.TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = mix.subtitle,
                        color = MaksColors.TextMuted,
                        fontSize = 11.5.sp,
                    )
                }
                IconButton(onClick = onSaveAsPlaylist, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Сохранить как плейлист",
                        tint = MaksColors.TextPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SmallActionChip(
                    label = "Слушать",
                    icon = Icons.Rounded.PlayArrow,
                    accent = mixAccent,
                    highlighted = true,
                    onClick = onPlayAll,
                )
                SmallActionChip(
                    label = "Перемешать",
                    icon = Icons.Rounded.Shuffle,
                    accent = MaksColors.LavenderGlow,
                    onClick = onPlayShuffled,
                )
                SmallActionChip(
                    label = "В плейлист",
                    icon = Icons.Rounded.Add,
                    accent = MaksColors.CyanAccent,
                    onClick = onSaveAsPlaylist,
                )
                SmallActionChip(
                    label = "Следующим",
                    icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
                    accent = MaksColors.TextSecondary,
                    onClick = onPlayNextBatch,
                )
                SmallActionChip(
                    label = "В очередь",
                    icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                    accent = MaksColors.TextSecondary,
                    onClick = onAddBatchToQueueEnd,
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            contentPadding = PaddingValues(bottom = 12.dp),
        ) {
            itemsIndexed(mix.tracks, key = { _, t -> "mix_${mix.id}_${t.id}" }) { index, track ->
                TrackRow(
                    track = track,
                    isCurrent = player.currentTrack?.id == track.id,
                    isPlaying = player.isPlaying,
                    isLiked = track.id in player.likedTrackIds,
                    accent = accent,
                    loadThumbnail = loadThumbnail,
                    onClick = { onPlayTrackAt(index) },
                    onToggleLike = { onToggleLike(track) },
                    onMoreClick = { onMoreTrack(track) },
                )
            }
        }
    }
}

@Composable
private fun PlaylistsListSection(
    playlists: List<MusicMemoryDb.UserPlaylist>,
    smartMixes: List<SmartMix>,
    accent: Color,
    onCreateClick: () -> Unit,
    onImportM3uClick: () -> Unit,
    onSelectMix: (SmartMix) -> Unit,
    onPlayMix: (SmartMix) -> Unit,
    onSelectPlaylist: (MusicMemoryDb.UserPlaylist) -> Unit,
    onPlayPlaylist: (MusicMemoryDb.UserPlaylist) -> Unit,
    onMorePlaylist: (MusicMemoryDb.UserPlaylist) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 12.dp),
    ) {
        if (smartMixes.isNotEmpty()) {
            item(key = "smart_mixes_section") {
                SmartMixHorizontalStrip(
                    mixes = smartMixes,
                    onSelectMix = onSelectMix,
                    onPlayMix = onPlayMix,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
        }

        item(key = "create_and_import_row") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaksColors.VioletAccent.copy(alpha = 0.16f))
                        .border(1.dp, MaksColors.LavenderGlow.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                        .clickable { onCreateClick() }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaksColors.VioletAccent.copy(alpha = 0.30f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    Column {
                        Text(
                            text = "Создать",
                            color = MaksColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Новый плейлист",
                            color = MaksColors.TextMuted,
                            fontSize = 11.sp,
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaksColors.SpaceSurface)
                        .border(1.dp, MaksColors.SpaceBorderGlow, RoundedCornerShape(16.dp))
                        .clickable { onImportM3uClick() }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaksColors.CyanAccent.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Upload,
                            contentDescription = null,
                            tint = MaksColors.CyanAccent,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Column {
                        Text(
                            text = "Импорт M3U",
                            color = MaksColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = ".m3u / .m3u8 файл",
                            color = MaksColors.TextMuted,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }

        if (playlists.isEmpty()) {
            item(key = "playlists_empty") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Своих плейлистов пока нет. Создайте новый, импортируйте .m3u/.m3u8 или сохраните любой авто-микс.",
                        color = MaksColors.TextMuted,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
            }
        } else {
            itemsIndexed(playlists, key = { _, pl -> pl.id }) { _, pl ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaksColors.SpaceSurface)
                        .border(1.dp, MaksColors.SpaceBorder, RoundedCornerShape(16.dp))
                        .clickable { onSelectPlaylist(pl) }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(accent.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = pl.name,
                            color = MaksColors.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${pl.trackCount} треков · ${formatPlaylistDuration(pl.totalDurationMs)}",
                            color = MaksColors.TextMuted,
                            fontSize = 12.sp,
                        )
                    }
                    IconButton(
                        onClick = { onPlayPlaylist(pl) },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Играть плейлист",
                            tint = accent,
                        )
                    }
                    IconButton(
                        onClick = { onMorePlaylist(pl) },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "Действия с плейлистом",
                            tint = MaksColors.TextMuted,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistDetailSection(
    playlist: MusicMemoryDb.UserPlaylist,
    entries: List<MusicMemoryDb.PlaylistTrackEntry>,
    allEntriesCount: Int,
    tracksById: Map<String, LocalTrack>,
    tracksByKey: Map<String, LocalTrack>,
    player: PlayerUiState,
    accent: Color,
    loadThumbnail: suspend (LocalTrack) -> Bitmap?,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onPlayShuffled: () -> Unit,
    onOpenAddTracks: () -> Unit,
    onExportM3u: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onPlayNextBatch: () -> Unit,
    onAddBatchToQueueEnd: () -> Unit,
    onPlayEntryAt: (Int) -> Unit,
    onMoveEntry: (Int, Int) -> Unit,
    onRemoveEntry: (MusicMemoryDb.PlaylistTrackEntry) -> Unit,
    onMoreTrack: (LocalTrack) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaksColors.SpaceSurface.copy(alpha = 0.90f))
                .border(1.dp, MaksColors.SpaceBorderGlow, RoundedCornerShape(16.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Назад к плейлистам",
                        tint = MaksColors.TextPrimary,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = playlist.name,
                        color = MaksColors.TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${playlist.trackCount} треков · ${formatPlaylistDuration(playlist.totalDurationMs)}",
                        color = MaksColors.TextMuted,
                        fontSize = 11.5.sp,
                    )
                }
                IconButton(onClick = onRename, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = "Переименовать",
                        tint = MaksColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Удалить плейлист",
                        tint = MaksColors.LikeRose,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SmallActionChip(
                    label = "Слушать",
                    icon = Icons.Rounded.PlayArrow,
                    accent = accent,
                    highlighted = true,
                    onClick = onPlayAll,
                )
                SmallActionChip(
                    label = "Перемешать",
                    icon = Icons.Rounded.Shuffle,
                    accent = MaksColors.LavenderGlow,
                    onClick = onPlayShuffled,
                )
                SmallActionChip(
                    label = "Добавить треки",
                    icon = Icons.Rounded.Add,
                    accent = MaksColors.CyanAccent,
                    onClick = onOpenAddTracks,
                )
                SmallActionChip(
                    label = "Экспорт M3U8",
                    icon = Icons.Rounded.Download,
                    accent = MaksColors.TextSecondary,
                    onClick = onExportM3u,
                )
                SmallActionChip(
                    label = "Следующим",
                    icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
                    accent = MaksColors.TextSecondary,
                    onClick = onPlayNextBatch,
                )
                SmallActionChip(
                    label = "В очередь",
                    icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                    accent = MaksColors.TextSecondary,
                    onClick = onAddBatchToQueueEnd,
                )
            }
        }

        if (entries.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (allEntriesCount == 0) {
                        "Плейлист пока пуст — нажмите «Добавить треки»"
                    } else {
                        "В этом плейлисте ничего не найдено"
                    },
                    color = MaksColors.TextMuted,
                    fontSize = 13.5.sp,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            val isFiltered = entries.size != allEntriesCount
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                itemsIndexed(entries, key = { _, e -> e.entryId }) { idx, entry ->
                    val resolved = tracksById[entry.trackId]
                        ?: tracksByKey[MusicMemoryDb.trackKey(entry.artist, entry.title)]
                    val isCurrent = resolved != null && player.currentTrack?.id == resolved.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isCurrent) MaksColors.VioletAccent.copy(alpha = 0.14f) else Color.Transparent)
                            .clickable(enabled = resolved != null) {
                                onPlayEntryAt(entry.position)
                            }
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "${entry.position + 1}",
                            color = if (isCurrent) accent else MaksColors.TextMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.width(20.dp),
                            textAlign = TextAlign.Center,
                        )
                        if (resolved != null) {
                            TrackThumbnailBox(
                                track = resolved,
                                isCurrent = isCurrent,
                                isPlaying = player.isPlaying,
                                accent = accent,
                                size = 40.dp,
                                loadThumbnail = loadThumbnail,
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaksColors.SpaceSurface),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = MaksColors.TextMuted, modifier = Modifier.size(18.dp))
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.title,
                                color = if (resolved == null) MaksColors.TextMuted else if (isCurrent) accent else MaksColors.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (resolved == null) "${entry.artist} · недоступен" else entry.artist.ifBlank { "Локальный файл" },
                                color = MaksColors.TextMuted,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (!isFiltered) {
                            IconButton(
                                onClick = { if (idx > 0) onMoveEntry(idx, idx - 1) },
                                enabled = idx > 0,
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowUp,
                                    contentDescription = "Выше",
                                    tint = if (idx > 0) MaksColors.TextSecondary else MaksColors.TextMuted.copy(alpha = 0.35f),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            IconButton(
                                onClick = { if (idx < entries.lastIndex) onMoveEntry(idx, idx + 1) },
                                enabled = idx < entries.lastIndex,
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = "Ниже",
                                    tint = if (idx < entries.lastIndex) MaksColors.TextSecondary else MaksColors.TextMuted.copy(alpha = 0.35f),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        if (resolved != null) {
                            IconButton(
                                onClick = { onMoreTrack(resolved) },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MoreVert,
                                    contentDescription = "Действия",
                                    tint = MaksColors.TextMuted,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }
                        IconButton(
                            onClick = { onRemoveEntry(entry) },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Убрать из плейлиста",
                                tint = MaksColors.TextMuted,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallActionChip(
    label: String,
    icon: ImageVector,
    accent: Color,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(11.dp))
            .background(
                if (highlighted) accent.copy(alpha = 0.24f) else MaksColors.SpaceSurfaceElevated
            )
            .border(
                1.dp,
                if (highlighted) accent.copy(alpha = 0.6f) else MaksColors.SpaceBorder,
                RoundedCornerShape(11.dp),
            )
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = if (highlighted) Color.White else accent, modifier = Modifier.size(15.dp))
        Text(
            text = label,
            color = if (highlighted) Color.White else MaksColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrackActionsBottomSheet(
    track: LocalTrack,
    isLiked: Boolean,
    accent: Color,
    onDismiss: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueueEnd: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onToggleLike: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF121526),
        contentColor = MaksColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(modifier = Modifier.padding(bottom = 8.dp)) {
                Text(
                    text = track.title,
                    color = MaksColors.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = buildString {
                        append(track.artist.ifBlank { "Неизвестный артист" })
                        if (track.folderPath.isNotBlank()) {
                            append(" · ${track.folderName}")
                        }
                    },
                    color = MaksColors.TextMuted,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            SheetActionRow(
                icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
                title = "Играть следующим",
                subtitle = "Вставить сразу после текущего трека",
                tint = accent,
                onClick = onPlayNext,
            )
            SheetActionRow(
                icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                title = "В конец очереди",
                subtitle = "Добавить в хвост текущей очереди",
                tint = MaksColors.CyanAccent,
                onClick = onAddToQueueEnd,
            )
            SheetActionRow(
                icon = Icons.AutoMirrored.Rounded.QueueMusic,
                title = "Добавить в плейлист",
                subtitle = "Выбрать или создать новый плейлист",
                tint = MaksColors.LavenderGlow,
                onClick = onAddToPlaylist,
            )
            SheetActionRow(
                icon = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                title = if (isLiked) "Убрать из «Мне нравится»" else "Добавить в «Мне нравится»",
                subtitle = "Обновить список избранных треков",
                tint = MaksColors.LikeRose,
                onClick = onToggleLike,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CollectionActionsBottomSheet(
    title: String,
    subtitle: String,
    accent: Color,
    onDismiss: () -> Unit,
    onPlayNow: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueueEnd: () -> Unit,
    onSaveAsPlaylist: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF121526),
        contentColor = MaksColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(modifier = Modifier.padding(bottom = 8.dp)) {
                Text(title, color = MaksColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = MaksColors.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            SheetActionRow(Icons.Rounded.PlayArrow, "Включить сейчас", "Заменить текущую очередь", accent, onPlayNow)
            SheetActionRow(Icons.AutoMirrored.Rounded.PlaylistPlay, "Играть следующим", "Поставить все треки после текущего", MaksColors.LavenderGlow, onPlayNext)
            SheetActionRow(Icons.AutoMirrored.Rounded.PlaylistAdd, "В конец очереди", "Добавить всю папку в конец очереди", MaksColors.CyanAccent, onAddToQueueEnd)
            SheetActionRow(Icons.Rounded.Add, "Сохранить как плейлист", "Создать плейлист из этих треков", MaksColors.TextPrimary, onSaveAsPlaylist)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaylistActionsBottomSheet(
    playlist: MusicMemoryDb.UserPlaylist,
    accent: Color,
    onDismiss: () -> Unit,
    onPlayNow: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueueEnd: () -> Unit,
    onExportM3u: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF121526),
        contentColor = MaksColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(modifier = Modifier.padding(bottom = 8.dp)) {
                Text(playlist.name, color = MaksColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${playlist.trackCount} треков · ${formatPlaylistDuration(playlist.totalDurationMs)}", color = MaksColors.TextMuted, fontSize = 12.sp)
            }
            SheetActionRow(Icons.Rounded.PlayArrow, "Слушать плейлист", "Запустить воспроизведение сначала", accent, onPlayNow)
            SheetActionRow(Icons.AutoMirrored.Rounded.PlaylistPlay, "Играть следующим", "Вставить после текущего трека", MaksColors.LavenderGlow, onPlayNext)
            SheetActionRow(Icons.AutoMirrored.Rounded.PlaylistAdd, "В конец очереди", "Добавить в хвост текущей очереди", MaksColors.CyanAccent, onAddToQueueEnd)
            SheetActionRow(Icons.Rounded.Download, "Экспорт в M3U8", "Сохранить файл плейлиста для других плееров", MaksColors.TextPrimary, onExportM3u)
            SheetActionRow(Icons.Rounded.Edit, "Переименовать", "Изменить название плейлиста", MaksColors.TextPrimary, onRename)
            SheetActionRow(Icons.Rounded.DeleteOutline, "Удалить плейлист", "Файлы на устройстве останутся", MaksColors.LikeRose, onDelete)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddToPlaylistBottomSheet(
    playlists: List<MusicMemoryDb.UserPlaylist>,
    tracksToAdd: List<LocalTrack>,
    accent: Color,
    onDismiss: () -> Unit,
    onSelectPlaylist: (MusicMemoryDb.UserPlaylist) -> Unit,
    onCreateNewPlaylist: (String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var newName by remember { mutableStateOf("") }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF121526),
        contentColor = MaksColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = if (tracksToAdd.size == 1) {
                    "Добавить «${tracksToAdd.first().title}» в плейлист"
                } else {
                    "Добавить ${tracksToAdd.size} треков в плейлист"
                },
                color = MaksColors.TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    placeholder = { Text("Название нового плейлиста", color = MaksColors.TextMuted, fontSize = 13.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaksColors.SpaceSurface,
                        unfocusedContainerColor = MaksColors.SpaceSurface,
                        focusedBorderColor = accent,
                        unfocusedBorderColor = MaksColors.SpaceBorder,
                        focusedTextColor = MaksColors.TextPrimary,
                        unfocusedTextColor = MaksColors.TextPrimary,
                    ),
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (newName.isNotBlank()) accent else MaksColors.SpaceSurface)
                        .clickable(enabled = newName.isNotBlank()) {
                            onCreateNewPlaylist(newName.trim())
                        }
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "Создать", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }

            if (playlists.isNotEmpty()) {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(playlists, key = { _, p -> p.id }) { _, pl ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(13.dp))
                                .background(MaksColors.SpaceSurface)
                                .border(1.dp, MaksColors.SpaceBorder, RoundedCornerShape(13.dp))
                                .clickable { onSelectPlaylist(pl) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(pl.name, color = MaksColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text("${pl.trackCount} треков", color = MaksColors.TextMuted, fontSize = 11.5.sp)
                            }
                            Icon(Icons.Rounded.Add, contentDescription = null, tint = MaksColors.TextSecondary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaksColors.SpaceSurface)
            .border(1.dp, MaksColors.SpaceBorder, RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = MaksColors.TextPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = MaksColors.TextMuted, fontSize = 11.5.sp)
        }
    }
}

@Composable
private fun PlaylistNameDialog(
    dialogTitle: String,
    confirmLabel: String,
    initialName: String,
    subtitle: String?,
    accent: Color,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaksColors.SpaceSurfaceElevated,
        title = { Text(dialogTitle, color = MaksColors.TextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, color = MaksColors.TextMuted, fontSize = 12.5.sp)
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text("Например: Для дороги", color = MaksColors.TextMuted) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaksColors.SpaceSurface,
                        unfocusedContainerColor = MaksColors.SpaceSurface,
                        focusedBorderColor = accent,
                        unfocusedBorderColor = MaksColors.SpaceBorder,
                        focusedTextColor = MaksColors.TextPrimary,
                        unfocusedTextColor = MaksColors.TextPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = text.isNotBlank(),
                onClick = { onConfirm(text.trim()) },
            ) {
                Text(
                    confirmLabel,
                    color = if (text.isNotBlank()) accent else MaksColors.TextMuted,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена", color = MaksColors.TextMuted)
            }
        },
    )
}

@Composable
private fun AddTracksPickerDialog(
    playlistName: String,
    allTracks: List<LocalTrack>,
    alreadyPresentKeys: Set<String>,
    accent: Color,
    onDismiss: () -> Unit,
    onConfirm: (List<LocalTrack>) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val selectedIds = remember { mutableStateListOf<String>() }

    val available = remember(allTracks, query, alreadyPresentKeys) {
        val q = query.trim().lowercase().replace('ё', 'е')
        allTracks.filter { t ->
            val k = MusicMemoryDb.trackKey(t.artist, t.title)
            val alreadyIn = t.id in alreadyPresentKeys || (k.isNotBlank() && k in alreadyPresentKeys)
            !alreadyIn && (
                q.isEmpty() ||
                    t.title.lowercase().replace('ё', 'е').contains(q) ||
                    t.artist.lowercase().replace('ё', 'е').contains(q) ||
                    t.folderPath.lowercase().replace('ё', 'е').contains(q)
                )
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaksColors.SpaceSurfaceElevated,
        title = {
            Text("В «$playlistName»", color = MaksColors.TextPrimary, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Найти треки...", color = MaksColors.TextMuted, fontSize = 13.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaksColors.SpaceSurface,
                        unfocusedContainerColor = MaksColors.SpaceSurface,
                        focusedBorderColor = accent,
                        unfocusedBorderColor = MaksColors.SpaceBorder,
                        focusedTextColor = MaksColors.TextPrimary,
                        unfocusedTextColor = MaksColors.TextPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (available.isEmpty()) {
                    Text(
                        text = "Нет подходящих треков для добавления",
                        color = MaksColors.TextMuted,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        itemsIndexed(available.take(250), key = { _, t -> t.id }) { _, track ->
                            val checked = track.id in selectedIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (checked) accent.copy(alpha = 0.14f) else Color.Transparent)
                                    .clickable {
                                        if (checked) selectedIds.remove(track.id) else selectedIds.add(track.id)
                                    }
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { isChecked ->
                                        if (isChecked) {
                                            if (track.id !in selectedIds) selectedIds.add(track.id)
                                        } else {
                                            selectedIds.remove(track.id)
                                        }
                                    },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = accent,
                                        uncheckedColor = MaksColors.TextMuted,
                                    ),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(track.title, color = MaksColors.TextPrimary, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(track.artist.ifBlank { "Локальный файл" }, color = MaksColors.TextMuted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selectedIds.isNotEmpty(),
                onClick = {
                    val chosenSet = selectedIds.toSet()
                    onConfirm(allTracks.filter { it.id in chosenSet })
                },
            ) {
                Text(
                    "Добавить (${selectedIds.size})",
                    color = if (selectedIds.isNotEmpty()) accent else MaksColors.TextMuted,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена", color = MaksColors.TextMuted)
            }
        },
    )
}

@Composable
private fun YandexSearchSectionHeader(
    title: String,
    subtitle: String,
    isLoading: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = MaksColors.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = subtitle,
                color = MaksColors.TextMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isLoading) {
            CircularProgressIndicator(
                color = MaksColors.CyanAccent,
                strokeWidth = 2.2.dp,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun YandexSearchResultRow(
    meta: YandexTrackMeta,
    isDownloading: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    val durText = if (meta.durationMs > 0L) {
        val totalSec = meta.durationMs / 1000L
        String.format(Locale.US, "%d:%02d", totalSec / 60L, totalSec % 60L)
    } else {
        ""
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaksColors.SpaceSurface)
            .border(
                1.dp,
                if (isDownloading) accent.copy(alpha = 0.65f) else MaksColors.SpaceBorder,
                RoundedCornerShape(14.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaksColors.WarningAmber.copy(alpha = 0.16f))
                .border(1.dp, MaksColors.WarningAmber.copy(alpha = 0.4f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (isDownloading) {
                CircularProgressIndicator(
                    color = accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp),
                )
            } else {
                Text(
                    text = "Я",
                    color = MaksColors.WarningAmber,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = meta.title.ifBlank { "Без названия" },
                color = MaksColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = meta.artist.ifBlank { "Неизвестный артист" },
                color = MaksColors.TextMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (durText.isNotEmpty()) {
            Text(
                text = durText,
                color = MaksColors.TextMuted,
                fontSize = 11.sp,
            )
        }
        Icon(
            imageVector = Icons.Rounded.PlayArrow,
            contentDescription = "Включить из Яндекс Музыки",
            tint = if (isDownloading) accent else MaksColors.TextSecondary,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
internal fun QueueTab(
    player: PlayerUiState,
    accent: Color,
    loadThumbnail: suspend (LocalTrack) -> Bitmap?,
    onPlayQueueIndex: (Int) -> Unit,
    onRebuildWave: () -> Unit,
    onOpenEq: () -> Unit,
    onRemoveFromQueue: (Int) -> Unit = {},
    onMoveQueueItem: (Int, Int) -> Unit = { _, _ -> },
    onPlayNext: (LocalTrack) -> Unit = {},
    onAddToQueueEnd: (LocalTrack) -> Unit = {},
    onToggleLikeTrack: (LocalTrack) -> Unit = {},
    onAddTracksToPlaylist: (Long, String, List<LocalTrack>) -> Unit = { _, _, _ -> },
    onCreatePlaylist: (String, List<LocalTrack>) -> Unit = { _, _ -> },
    onPlayHistoryEntry: (MusicMemoryDb.RecentPlayEntry) -> Unit = {},
    onClearHistory: () -> Unit = {},
) {
    var subTab by remember { mutableStateOf(QueueSubTab.QUEUE) }
    var showClearHistoryDialog by remember { mutableStateOf(false) }
    var actionTargetTrack by remember { mutableStateOf<LocalTrack?>(null) }
    var playlistPickerTracks by remember { mutableStateOf<List<LocalTrack>?>(null) }

    val (tracksById, tracksByKey) = remember(player.allTracks) {
        buildTrackLookupMaps(player.allTracks)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (subTab == QueueSubTab.QUEUE) "Очередь" else "История",
                    color = MaksColors.TextPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (subTab == QueueSubTab.QUEUE) {
                        "${player.modeLabel} · ${player.queue.size} треков"
                    } else {
                        "Недавно звучали · ${player.recentHistory.size}"
                    },
                    color = MaksColors.TextMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (subTab == QueueSubTab.QUEUE) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaksColors.SpaceSurface)
                            .border(1.dp, MaksColors.SpaceBorder, RoundedCornerShape(12.dp))
                            .clickable { onOpenEq() }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text("EQ", color = MaksColors.LavenderGlow, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaksColors.VioletAccent.copy(alpha = 0.22f))
                            .border(1.dp, MaksColors.SpaceBorderGlow, RoundedCornerShape(12.dp))
                            .clickable { onRebuildWave() }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text("Обновить волну", color = MaksColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                } else if (player.recentHistory.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaksColors.SpaceSurface)
                            .border(1.dp, MaksColors.LikeRose.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                            .clickable { showClearHistoryDialog = true }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text("Очистить", color = MaksColors.LikeRose, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QueueSubTab.entries.forEach { tab ->
                val selected = subTab == tab
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) MaksColors.VioletAccent.copy(alpha = 0.24f) else MaksColors.SpaceSurface)
                        .border(
                            1.dp,
                            if (selected) MaksColors.LavenderGlow else MaksColors.SpaceBorder,
                            RoundedCornerShape(12.dp),
                        )
                        .clickable { subTab = tab }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (tab == QueueSubTab.QUEUE) "Очередь (${player.queue.size})" else "История (${player.recentHistory.size})",
                        color = if (selected) MaksColors.TextPrimary else MaksColors.TextMuted,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }

        if (subTab == QueueSubTab.HISTORY) {
            if (player.recentHistory.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(24.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = null,
                            tint = MaksColors.TextMuted,
                            modifier = Modifier.size(38.dp),
                        )
                        Text(
                            text = "История прослушиваний пока пуста",
                            color = MaksColors.TextSecondary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "Запустите любой трек или Мою волну — все прослушивания появятся здесь.",
                            color = MaksColors.TextMuted,
                            fontSize = 12.5.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = PaddingValues(bottom = 12.dp),
                ) {
                    itemsIndexed(player.recentHistory, key = { _, item -> "hist_${item.id}" }) { _, entry ->
                        val resolved = tracksById[entry.trackId]
                            ?: tracksByKey[MusicMemoryDb.trackKey(entry.artist, entry.title)]
                        val isCurrent = resolved != null && player.currentTrack?.id == resolved.id
                        val timeText = formatRelativeHistoryTime(entry.ts)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (isCurrent) MaksColors.VioletAccent.copy(alpha = 0.14f) else Color.Transparent)
                                .clickable { onPlayHistoryEntry(entry) }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (resolved != null) {
                                TrackThumbnailBox(
                                    track = resolved,
                                    isCurrent = isCurrent,
                                    isPlaying = player.isPlaying,
                                    accent = accent,
                                    size = 40.dp,
                                    loadThumbnail = loadThumbnail,
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaksColors.SpaceSurface),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.MusicNote,
                                        contentDescription = null,
                                        tint = MaksColors.TextMuted,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = entry.title.ifBlank { "Без названия" },
                                    color = if (isCurrent) accent else MaksColors.TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = buildString {
                                        append(entry.artist.ifBlank { "Неизвестный артист" })
                                        if (timeText.isNotEmpty()) append(" · $timeText")
                                    },
                                    color = MaksColors.TextMuted,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (resolved != null) {
                                IconButton(
                                    onClick = { actionTargetTrack = resolved },
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = "Действия с треком",
                                        tint = MaksColors.TextMuted,
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = "Найти и включить",
                                    tint = MaksColors.TextMuted,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        } else if (player.queue.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Очередь пуста — запустите Мою волну или выберите трек в медиатеке",
                    color = MaksColors.TextMuted,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(24.dp),
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                itemsIndexed(player.queue, key = { idx, t -> "${idx}_${t.id}" }) { idx, track ->
                    val isCurrent = idx == player.currentIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isCurrent) MaksColors.VioletAccent.copy(alpha = 0.16f) else Color.Transparent)
                            .clickable { onPlayQueueIndex(idx) }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "${idx + 1}",
                            color = if (isCurrent) accent else MaksColors.TextMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.width(22.dp),
                            textAlign = TextAlign.Center,
                        )
                        TrackThumbnailBox(
                            track = track,
                            isCurrent = isCurrent,
                            isPlaying = player.isPlaying,
                            accent = accent,
                            size = 40.dp,
                            loadThumbnail = loadThumbnail,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = track.title,
                                color = if (isCurrent) accent else MaksColors.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = track.artist.ifBlank { "Локальный файл" },
                                color = MaksColors.TextMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (!isCurrent) {
                            IconButton(
                                onClick = { if (idx > 0) onMoveQueueItem(idx, idx - 1) },
                                enabled = idx > 0,
                                modifier = Modifier.size(26.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowUp,
                                    contentDescription = "Выше",
                                    tint = if (idx > 0) MaksColors.TextSecondary else MaksColors.TextMuted.copy(alpha = 0.35f),
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                            IconButton(
                                onClick = { onRemoveFromQueue(idx) },
                                modifier = Modifier.size(26.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Убрать из очереди",
                                    tint = MaksColors.TextMuted,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        } else {
                            Text(
                                text = formatTime(track.durationMs),
                                color = accent,
                                fontSize = 11.5.sp,
                            )
                        }
                        IconButton(
                            onClick = { actionTargetTrack = track },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = "Действия с треком",
                                tint = MaksColors.TextMuted,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (showClearHistoryDialog) {
        AlertDialog(
            onDismissRequest = { showClearHistoryDialog = false },
            containerColor = MaksColors.SpaceSurfaceElevated,
            title = {
                Text("Очистить историю?", color = MaksColors.TextPrimary, fontWeight = FontWeight.Bold)
            },
            text = {
                Text(
                    "Список недавних прослушиваний будет очищен. Лайки, плейлисты и файлы на устройстве сохранятся.",
                    color = MaksColors.TextSecondary,
                    fontSize = 13.5.sp,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearHistoryDialog = false
                        onClearHistory()
                    }
                ) {
                    Text("Очистить", color = MaksColors.LikeRose, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryDialog = false }) {
                    Text("Отмена", color = MaksColors.TextMuted)
                }
            },
        )
    }

    actionTargetTrack?.let { target ->
        TrackActionsBottomSheet(
            track = target,
            isLiked = target.id in player.likedTrackIds,
            accent = accent,
            onDismiss = { actionTargetTrack = null },
            onPlayNext = {
                actionTargetTrack = null
                onPlayNext(target)
            },
            onAddToQueueEnd = {
                actionTargetTrack = null
                onAddToQueueEnd(target)
            },
            onAddToPlaylist = {
                actionTargetTrack = null
                playlistPickerTracks = listOf(target)
            },
            onToggleLike = {
                onToggleLikeTrack(target)
                actionTargetTrack = null
            },
        )
    }

    playlistPickerTracks?.let { tracks ->
        AddToPlaylistBottomSheet(
            playlists = player.playlists,
            tracksToAdd = tracks,
            accent = accent,
            onDismiss = { playlistPickerTracks = null },
            onSelectPlaylist = { pl ->
                onAddTracksToPlaylist(pl.id, pl.name, tracks)
                playlistPickerTracks = null
            },
            onCreateNewPlaylist = { name ->
                onCreatePlaylist(name, tracks)
                playlistPickerTracks = null
            },
        )
    }
}

@Composable
internal fun TrackThumbnailBox(
    track: LocalTrack,
    isCurrent: Boolean,
    isPlaying: Boolean = false,
    accent: Color,
    size: Dp,
    loadThumbnail: suspend (LocalTrack) -> Bitmap?,
) {
    val thumb by produceState<Bitmap?>(initialValue = null, key1 = track.id) {
        value = loadThumbnail(track)
    }

    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(11.dp))
            .background(if (isCurrent) MaksColors.VioletAccent.copy(alpha = 0.25f) else MaksColors.SpaceSurface),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = thumb
        if (bmp != null && !bmp.isRecycled) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.MusicNote,
                contentDescription = null,
                tint = if (isCurrent) accent else MaksColors.TextMuted,
                modifier = Modifier.size(19.dp),
            )
        }

        if (isCurrent) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x88080A14)),
                contentAlignment = Alignment.Center,
            ) {
                MiniEqualizerBars(isPlaying = isPlaying, color = accent)
            }
        }
    }
}

@Composable
private fun MiniEqualizerBars(
    isPlaying: Boolean,
    color: Color,
) {
    val infinite = rememberInfiniteTransition(label = "mini_eq")
    val b1 by infinite.animateFloat(
        initialValue = 0.25f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(380),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "eq_b1",
    )
    val b2 by infinite.animateFloat(
        initialValue = 0.95f,
        targetValue = 0.30f,
        animationSpec = infiniteRepeatable(
            animation = tween(520),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "eq_b2",
    )
    val b3 by infinite.animateFloat(
        initialValue = 0.40f,
        targetValue = 0.90f,
        animationSpec = infiniteRepeatable(
            animation = tween(440),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "eq_b3",
    )

    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.Bottom,
        modifier = Modifier.height(16.dp),
    ) {
        listOf(
            if (isPlaying) b1 else 0.32f,
            if (isPlaying) b2 else 0.55f,
            if (isPlaying) b3 else 0.25f,
        ).forEach { frac ->
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height((16.dp * frac).coerceAtLeast(3.dp))
                    .clip(RoundedCornerShape(2.dp))
                    .background(color),
            )
        }
    }
}

@Composable
private fun TrackRow(
    track: LocalTrack,
    isCurrent: Boolean,
    isPlaying: Boolean,
    isLiked: Boolean,
    accent: Color,
    loadThumbnail: suspend (LocalTrack) -> Bitmap?,
    onClick: () -> Unit,
    onToggleLike: () -> Unit,
    onMoreClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (isCurrent) MaksColors.VioletAccent.copy(alpha = 0.14f) else Color.Transparent)
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        TrackThumbnailBox(
            track = track,
            isCurrent = isCurrent,
            isPlaying = isPlaying,
            accent = accent,
            size = 44.dp,
            loadThumbnail = loadThumbnail,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                color = if (isCurrent) accent else MaksColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = track.artist.ifBlank { "Локальный файл" },
                color = MaksColors.TextMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = formatTime(track.durationMs),
            color = MaksColors.TextMuted,
            fontSize = 11.5.sp,
        )
        IconButton(onClick = onToggleLike, modifier = Modifier.size(32.dp)) {
            Icon(
                imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = "Лайк",
                tint = if (isLiked) MaksColors.LikeRose else MaksColors.TextMuted,
                modifier = Modifier.size(18.dp),
            )
        }
        IconButton(onClick = onMoreClick, modifier = Modifier.size(32.dp)) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = "Действия с треком",
                tint = MaksColors.TextMuted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}