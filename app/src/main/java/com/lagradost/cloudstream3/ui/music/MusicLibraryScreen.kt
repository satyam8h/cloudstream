package com.lagradost.cloudstream3.ui.music

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import com.lagradost.cloudstream3.R
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.launch

private enum class LibraryTab(val label: String) {
    LOSSLESS("Lossless"),
    ALL_AUDIO("All songs")
}

private tailrec fun Context.findMediaLifecycleOwner(): LifecycleOwner? = when (this) {
    is LifecycleOwner -> this
    is ContextWrapper -> baseContext.findMediaLifecycleOwner()
    else -> null
}

// Music needs audio access specifically: a video-only grant (from the Video home)
// must not make this screen think it can scan songs.
private fun hasAudioReadPermission(context: Context): Boolean {
    val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
    return ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
}

/**
 * Music tab: the library is the screen. Big title, artwork-led song rows, and a
 * floating glass mini player that blurs the list scrolling underneath it.
 * Tapping the mini player opens the full-screen Now Playing view (drawn by the shell).
 */
@Composable
fun MusicLibraryScreen(
    music: MusicPlayerState,
    onOpenNowPlaying: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val colors = LocalSynkaColors.current
    val lifecycleOwner = remember(context) { context.findMediaLifecycleOwner() }
    val scope = rememberCoroutineScope()

    var selectedTab by remember { mutableStateOf(LibraryTab.LOSSLESS) }
    var didAutoSelectTab by remember { mutableStateOf(false) }
    var library by remember { mutableStateOf(LocalMediaLibrary()) }
    var isScanning by remember { mutableStateOf(false) }
    var hasScannedOnce by remember { mutableStateOf(false) }
    var permissionRequestedOnce by remember { mutableStateOf(false) }
    var hasPermission by remember { mutableStateOf(hasAudioReadPermission(context)) }

    val requiredPermissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    val refreshLibrary: () -> Unit = {
        scope.launch {
            isScanning = true
            val scanned = runCatching { MusicScanner.scanLibrary(context) }
                .getOrDefault(LocalMediaLibrary())
            library = scanned
            if (!didAutoSelectTab) {
                didAutoSelectTab = true
                if (scanned.losslessAudioTracks.isEmpty() && scanned.audioTracks.isNotEmpty()) {
                    selectedTab = LibraryTab.ALL_AUDIO
                }
            }
            isScanning = false
            hasScannedOnce = true
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissionRequestedOnce = true
        hasPermission = hasAudioReadPermission(context)
        if (hasPermission) refreshLibrary()
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { picked ->
        val uri = picked ?: return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val name = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "Local file"
        if (music.playSingleUri(uri, name)) {
            onOpenNowPlaying()
        } else {
            Toast.makeText(context, "Music service is still starting. Try again.", Toast.LENGTH_SHORT).show()
        }
    }

    DisposableEffect(lifecycleOwner) {
        if (lifecycleOwner == null) return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val now = hasAudioReadPermission(context)
                val became = now && !hasPermission
                hasPermission = now
                if (became) refreshLibrary()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(hasPermission) {
        if (hasPermission) refreshLibrary()
    }

    val tracks = when (selectedTab) {
        LibraryTab.LOSSLESS -> library.losslessAudioTracks
        LibraryTab.ALL_AUDIO -> library.audioTracks
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize(),
            contentPadding = PaddingValues(bottom = if (music.hasTrack) 100.dp else 20.dp)
        ) {
            item(key = "header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 14.dp, top = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Music",
                        color = colors.primaryText,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    GlassIconButton(
                        icon = painterResource(R.drawable.ic_baseline_folder_open_24),
                        description = "Open a music file",
                        onClick = { filePicker.launch(arrayOf("audio/*")) }
                    )
                    Spacer(Modifier.width(8.dp))
                    GlassIconButton(
                        icon = painterResource(R.drawable.ic_refresh),
                        description = "Rescan music",
                        onClick = {
                            if (hasPermission) refreshLibrary() else permissionLauncher.launch(requiredPermissions)
                        }
                    )
                }
            }

            item(key = "summary") {
                Text(
                    text = when {
                        !hasPermission -> "Your songs, in full quality"
                        isScanning && !hasScannedOnce -> "Looking for songs…"
                        else -> "${library.losslessAudioTracks.size} lossless · ${library.audioTracks.size} songs"
                    },
                    color = colors.secondaryText,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(start = 20.dp, top = 2.dp, bottom = 14.dp)
                )
            }

            item(key = "tabs") {
                Row(
                    modifier = Modifier
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 10.dp)
                        .height(38.dp)
                        .synkaGlass(shape = RoundedCornerShape(50))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    LibraryTab.entries.forEach { tab ->
                        val selected = tab == selectedTab
                        val count = when (tab) {
                            LibraryTab.LOSSLESS -> library.losslessAudioTracks.size
                            LibraryTab.ALL_AUDIO -> library.audioTracks.size
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(50))
                                .then(if (selected) Modifier.synkaAccentFill(colors) else Modifier)
                                .clickable { selectedTab = tab }
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (hasScannedOnce) "${tab.label}  $count" else tab.label,
                                color = if (selected) SynkaPalette.Ink else colors.primaryText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            val banner = music.connectionError ?: music.playbackError
            if (banner != null) {
                item(key = "banner") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .synkaGlass(shape = RoundedCornerShape(16.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_baseline_warning_24),
                            contentDescription = null,
                            tint = Color(0xFFF2A37A),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = banner,
                            color = colors.primaryText,
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f)
                        )
                        if (music.connectionError != null) {
                            Text(
                                text = "Retry",
                                color = colors.activeAccent,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable { music.retryConnection() }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            when {
                !hasPermission -> item(key = "permission") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 40.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Allow music access to see your FLAC, WAV and other songs here.",
                            color = colors.secondaryText,
                            fontSize = 15.sp
                        )
                        Spacer(Modifier.height(18.dp))
                        PillButton(
                            text = "Allow music access",
                            onClick = { permissionLauncher.launch(requiredPermissions) }
                        )
                        if (permissionRequestedOnce) {
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "Open Settings",
                                color = colors.activeAccent,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable {
                                        val intent = Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.fromParts("package", context.packageName, null)
                                        )
                                        runCatching { context.startActivity(intent) }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }
                    }
                }

                hasScannedOnce && tracks.isEmpty() -> item(key = "empty") {
                    Text(
                        text = if (selectedTab == LibraryTab.LOSSLESS) {
                            "No FLAC or WAV files found. Try All songs, or open a file with the folder button."
                        } else {
                            "No songs found on this phone. Open a file with the folder button."
                        },
                        color = colors.secondaryText,
                        fontSize = 15.sp,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 40.dp)
                    )
                }

                else -> itemsIndexed(tracks, key = { _, t -> "song_${t.id}" }) { index, track ->
                    SongRow(
                        track = track,
                        isCurrent = music.currentUri == track.uri,
                        isPlaying = music.isPlaying,
                        onClick = {
                            val started = music.playQueue(
                                tracks = tracks,
                                index = index,
                                sourceLabel = if (selectedTab == LibraryTab.LOSSLESS) "Lossless" else "All songs"
                            )
                            if (!started) {
                                Toast.makeText(
                                    context,
                                    "Music service is still starting. Try again.",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    )
                }
            }
        }

        if (music.hasTrack) {
            MusicMiniPlayer(
                music = music,
                onOpen = onOpenNowPlaying,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }
}

@Composable
private fun SongRow(
    track: LocalMediaTrack,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalSynkaColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ArtworkImage(
            uri = track.uri,
            size = 52.dp,
            shape = RoundedCornerShape(10.dp)
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                color = if (isCurrent) colors.activeAccentStrong else colors.primaryText,
                fontSize = 16.sp,
                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (track.isLosslessContainer) {
                    Text(
                        text = track.formatTag,
                        color = colors.primaryText.copy(alpha = 0.75f),
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.White.copy(alpha = 0.12f))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    text = listOf(track.artist, formatDuration(track.durationMs))
                        .filter { it.isNotBlank() }
                        .joinToString(" · "),
                    color = colors.secondaryText,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (isCurrent) {
            Spacer(Modifier.width(10.dp))
            PlayingBars(
                animate = isPlaying,
                color = colors.activeAccentStrong,
                modifier = Modifier.size(width = 16.dp, height = 14.dp)
            )
        }
    }
}

/** Floating glass mini player: artwork, title, play/pause, next, thin progress line. */
@Composable
fun MusicMiniPlayer(
    music: MusicPlayerState,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalSynkaColors.current
    val shape = RoundedCornerShape(20.dp)
    val progress = if (music.durationMs > 0L) {
        (music.positionMs.toFloat() / music.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .synkaGlass(shape = shape, strong = true)
            .clickable(onClick = onOpen)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 6.dp, top = 8.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ArtworkImage(uri = music.currentUri, size = 46.dp, shape = RoundedCornerShape(10.dp))
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = music.title.ifBlank { "Not playing" },
                    color = colors.primaryText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = music.artist,
                    color = colors.secondaryText,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable { music.togglePlayPause() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = if (music.isPlaying) painterResource(R.drawable.ic_baseline_pause_24) else painterResource(R.drawable.ic_baseline_play_arrow_24),
                    contentDescription = if (music.isPlaying) "Pause" else "Play",
                    tint = colors.primaryText,
                    modifier = Modifier.size(30.dp)
                )
            }
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable { music.next() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_baseline_skip_next_24),
                    contentDescription = "Next",
                    tint = colors.primaryText,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
        // Thin progress line along the bottom edge
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = 18.dp)
                .fillMaxWidth()
                .height(2.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.12f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress)
                    .fillMaxHeight()
                    .background(colors.activeAccentStrong)
            )
        }
    }
}

@Composable
private fun GlassIconButton(
    icon: Painter,
    description: String,
    onClick: () -> Unit
) {
    val colors = LocalSynkaColors.current
    Box(
        modifier = Modifier
            .size(40.dp)
            .synkaGlass(shape = CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = icon,
            contentDescription = description,
            tint = colors.primaryText,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun PillButton(text: String, onClick: () -> Unit) {
    val colors = LocalSynkaColors.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .synkaAccentFill(colors)
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 12.dp)
    ) {
        Text(text = text, color = SynkaPalette.Ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
}

/** Three little bars that bounce while the current song plays. */
@Composable
internal fun PlayingBars(animate: Boolean, color: Color, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "playingBars")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
        label = "playingBarsPhase"
    )
    Canvas(modifier = modifier) {
        val barW = size.width / 5f
        val gap = barW
        for (i in 0 until 3) {
            val p = if (animate) {
                val t = (phase + i * 0.33f) % 1f
                0.3f + 0.7f * kotlin.math.abs(kotlin.math.sin(t * Math.PI.toFloat()))
            } else {
                0.35f
            }
            val h = size.height * p
            drawRoundRect(
                color = color,
                topLeft = Offset(i * (barW + gap), size.height - h),
                size = Size(barW, h),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}

internal fun formatDuration(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSec = ms / 1000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
