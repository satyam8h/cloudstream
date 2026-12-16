package com.lagradost.cloudstream3.ui.music

import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import com.lagradost.cloudstream3.R
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import kotlin.math.roundToInt

/**
 * Full-screen Now Playing, drawn by the app shell above everything (dock included).
 *
 * The song's own artwork becomes the room: a heavily blurred, colour-rich backdrop
 * with the sharp cover floating above it. Controls are plain white glyphs on that
 * atmosphere; the technical audio details live behind one small quality chip.
 */
@Composable
fun NowPlayingOverlay(
    visible: Boolean,
    music: MusicPlayerState,
    onClose: () -> Unit
) {
    AnimatedVisibility(
        visible = visible && music.hasTrack,
        enter = slideInVertically(animationSpec = tween(340)) { it } + fadeIn(tween(240)),
        exit = slideOutVertically(animationSpec = tween(280)) { it } + fadeOut(tween(200))
    ) {
        NowPlayingScreen(music = music, onClose = onClose)
    }
}

@Composable
private fun NowPlayingScreen(
    music: MusicPlayerState,
    onClose: () -> Unit
) {
    var showDetails by remember { mutableStateOf(false) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val closeThresholdPx = with(density) { 140.dp.toPx() }

    BackHandler {
        if (showDetails) showDetails = false else onClose()
    }

    val cover = rememberArtwork(music.currentUri, MusicArtwork.COVER_PX)
    val atmosphere = remember(cover) { cover?.let { tinyCopy(it) } }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .offset { IntOffset(0, dragOffsetPx.roundToInt().coerceAtLeast(0)) }
            .background(Color(0xFF0B0B10))
            // Swallow taps so nothing underneath receives them.
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
    ) {
        Atmosphere(atmosphere = atmosphere, seed = music.currentUri?.toString().orEmpty())

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 26.dp)
                // Pull down anywhere to close, like every major player.
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            if (dragOffsetPx > closeThresholdPx) onClose()
                            dragOffsetPx = 0f
                        },
                        onDragCancel = { dragOffsetPx = 0f },
                        onVerticalDrag = { _, dy ->
                            dragOffsetPx = (dragOffsetPx + dy).coerceAtLeast(0f)
                        }
                    )
                }
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RoundGlyphButton(
                    icon = painterResource(R.drawable.ic_baseline_keyboard_arrow_down_24),
                    description = "Close",
                    size = 40.dp,
                    iconSize = 28.dp,
                    glass = true,
                    onClick = onClose
                )
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "PLAYING FROM",
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 10.5.sp,
                        letterSpacing = 1.2.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = music.queueSource,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(40.dp))
            }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                // Cover: as big as the screen allows, gently shrinks when paused.
                val coverScale by animateFloatAsState(
                    targetValue = if (music.isPlaying) 1f else 0.88f,
                    animationSpec = spring(dampingRatio = 0.72f, stiffness = 260f),
                    label = "coverScale"
                )
                val fit = if (maxWidth < maxHeight) maxWidth else maxHeight
                val side = (fit - 24.dp).coerceAtLeast(120.dp)
                Box(
                    modifier = Modifier
                        .size(side)
                        .graphicsLayer {
                            scaleX = coverScale
                            scaleY = coverScale
                        }
                        .shadow(elevation = 28.dp, shape = RoundedCornerShape(18.dp), clip = false)
                ) {
                    ArtworkImage(
                        uri = music.currentUri,
                        size = side,
                        shape = RoundedCornerShape(18.dp),
                        px = MusicArtwork.COVER_PX
                    )
                }
            }

            // Title + quality chip
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = music.title.ifBlank { "Unknown song" },
                        color = Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = music.artist.ifBlank { "Unknown artist" },
                        color = Color.White.copy(alpha = 0.68f),
                        fontSize = 18.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(12.dp))
                QualityChip(onClick = { showDetails = true })
            }

            Spacer(Modifier.height(22.dp))

            Scrubber(
                positionMs = music.positionMs,
                durationMs = music.durationMs,
                onSeek = { music.seekTo(it) }
            )

            Spacer(Modifier.height(18.dp))

            // Transport
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                RoundGlyphButton(
                    icon = painterResource(R.drawable.baseline_skip_previous_24),
                    description = "Previous",
                    size = 64.dp,
                    iconSize = 44.dp,
                    onClick = { music.previous() }
                )
                RoundGlyphButton(
                    icon = if (music.isPlaying) painterResource(R.drawable.ic_baseline_pause_24) else painterResource(R.drawable.ic_baseline_play_arrow_24),
                    description = if (music.isPlaying) "Pause" else "Play",
                    size = 84.dp,
                    iconSize = 64.dp,
                    onClick = { music.togglePlayPause() }
                )
                RoundGlyphButton(
                    icon = painterResource(R.drawable.ic_baseline_skip_next_24),
                    description = "Next",
                    size = 64.dp,
                    iconSize = 44.dp,
                    onClick = { music.next() }
                )
            }

            Spacer(Modifier.height(14.dp))

            // Shuffle / repeat
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 18.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ToggleGlyph(
                    icon = painterResource(R.drawable.shuffle_24px),
                    description = "Shuffle",
                    active = music.shuffleOn,
                    onClick = { music.toggleShuffle() }
                )
                ToggleGlyph(
                    icon = if (music.repeatMode == Player.REPEAT_MODE_ONE) painterResource(R.drawable.repeat_one_24px) else painterResource(R.drawable.repeat_24px),
                    description = "Repeat",
                    active = music.repeatMode != Player.REPEAT_MODE_OFF,
                    onClick = { music.cycleRepeat() }
                )
            }
        }

        AnimatedVisibility(
            visible = showDetails,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(160))
        ) {
            AudioDetailsPanel(onDismiss = { showDetails = false })
        }
    }
}

/** The blurred artwork "room" plus a scrim that keeps white text readable. */
@Composable
private fun Atmosphere(atmosphere: ImageBitmap?, seed: String) {
    Box(modifier = Modifier.fillMaxSize()) {
        if (atmosphere != null) {
            // A 16-px copy scaled up with bilinear filtering is already a soft colour
            // field on every Android version; Android 12+ also gets a true blur on top.
            Image(
                bitmap = atmosphere,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.High,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = 1.25f
                        scaleY = 1.25f
                    }
                    .then(
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(48.dp) else Modifier
                    )
            )
        } else {
            val (dark, light) = MusicArtwork.placeholderColors(seed)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(light.copy(alpha = 0.75f), dark, Color(0xFF0B0B10))))
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.18f),
                        0.45f to Color.Black.copy(alpha = 0.28f),
                        1f to Color.Black.copy(alpha = 0.62f)
                    )
                )
        )
    }
}

private fun tinyCopy(cover: ImageBitmap): ImageBitmap? = runCatching {
    var src = cover.asAndroidBitmap()
    // Hardware bitmaps can't be scaled on the CPU; take a software copy first.
    if (src.config == Bitmap.Config.HARDWARE) src = src.copy(Bitmap.Config.ARGB_8888, false)
    Bitmap.createScaledBitmap(src, 16, 16, true).asImageBitmap()
}.getOrNull()

/** Thin Apple-style scrubber: no thumb, the bar thickens while you drag it. */
@Composable
private fun Scrubber(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit
) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val liveFraction = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val fraction = if (dragging) dragFraction else liveFraction
    val barHeight by animateFloatAsState(
        targetValue = if (dragging) 10f else 5f,
        animationSpec = tween(140),
        label = "scrubHeight"
    )

    Column {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
                .pointerInput(durationMs) {
                    detectTapGestures { offset ->
                        if (durationMs > 0L) {
                            val f = (offset.x / size.width).coerceIn(0f, 1f)
                            onSeek((f * durationMs).toLong())
                        }
                    }
                }
                .pointerInput(durationMs) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            dragging = true
                            dragFraction = (offset.x / size.width).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            if (durationMs > 0L) onSeek((dragFraction * durationMs).toLong())
                            dragging = false
                        },
                        onDragCancel = { dragging = false },
                        onHorizontalDrag = { change, _ ->
                            dragFraction = (change.position.x / size.width).coerceIn(0f, 1f)
                        }
                    )
                },
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(barHeight.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.22f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(barHeight.dp)
                        .background(Color.White.copy(alpha = if (dragging) 1f else 0.85f))
                )
            }
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            val shownPos = if (dragging) (dragFraction * durationMs).toLong() else positionMs
            Text(
                text = formatDuration(shownPos),
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 12.sp,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "-" + formatDuration((durationMs - shownPos).coerceAtLeast(0L)),
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun RoundGlyphButton(
    icon: Painter,
    description: String,
    size: androidx.compose.ui.unit.Dp,
    iconSize: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
    glass: Boolean = false
) {
    Box(
        modifier = Modifier
            .size(size)
            .then(if (glass) Modifier.synkaGlass(shape = CircleShape) else Modifier.clip(CircleShape))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = icon,
            contentDescription = description,
            tint = Color.White,
            modifier = Modifier.size(iconSize)
        )
    }
}

@Composable
private fun ToggleGlyph(
    icon: Painter,
    description: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (active) Color.White.copy(alpha = 0.16f) else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = icon,
            contentDescription = description,
            tint = if (active) Color.White else Color.White.copy(alpha = 0.55f),
            modifier = Modifier.size(24.dp)
        )
    }
}

/** Small glass chip: "Lossless" or "Hi-Res" plus the format. Tap for full details. */
@Composable
private fun QualityChip(onClick: () -> Unit) {
    val telemetry by MusicPlaybackService.telemetry.collectAsState()
    val hiRes = telemetry.sampleRateHz > 48_000 ||
        telemetry.bitDepthLabel == "24-bit" ||
        telemetry.bitDepthLabel == "32-bit Int"
    val label = when {
        telemetry.isBitPerfectActive -> "Bit-Perfect"
        telemetry.isLosslessSource && hiRes -> "Hi-Res Lossless"
        telemetry.isLosslessSource -> "Lossless"
        telemetry.codecLabel != "Idle" -> telemetry.codecLabel
        else -> "Audio"
    }
    Row(
        modifier = Modifier
            .synkaGlass(shape = RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            painter = if (telemetry.usbDacName != null) painterResource(R.drawable.usb_24px) else painterResource(R.drawable.ic_baseline_equalizer_24),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(14.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

/** Everything technical, out of the way until asked for. */
@Composable
private fun AudioDetailsPanel(onDismiss: () -> Unit) {
    val telemetry by MusicPlaybackService.telemetry.collectAsState()
    val outputMode by MusicPlaybackService.outputMode.collectAsState()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(12.dp)
                .widthIn(max = 560.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(Color(0xF0141419))
                .synkaGlass(shape = RoundedCornerShape(26.dp))
                // Taps inside the panel must not dismiss it.
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .padding(20.dp)
        ) {
            Text("Audio quality", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                text = telemetry.formattedSpecLine(),
                color = Color.White.copy(alpha = 0.75f),
                fontSize = 14.sp
            )
            Spacer(Modifier.height(16.dp))
            DetailLine("Output", telemetry.outputRouteLabel)
            DetailLine("Path", telemetry.statusNote)
            Spacer(Modifier.height(16.dp))
            Text(
                text = "OUTPUT MODE",
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 11.sp,
                letterSpacing = 1.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AudioOutputMode.entries.forEach { mode ->
                    val selected = mode == outputMode
                    Text(
                        text = if (mode == AudioOutputMode.STUDIO_FLOAT_LOSSLESS) "32-bit Float" else "USB Bit-Perfect",
                        color = if (selected) Color(0xFF0E0E14) else Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (selected) Color.White else SynkaGlass.FillStrong)
                            .clickable { MusicPlaybackService.setRequestedOutputMode(mode) }
                            .padding(horizontal = 14.dp, vertical = 9.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Column(modifier = Modifier.padding(vertical = 5.dp)) {
        Text(label, color = Color.White.copy(alpha = 0.55f), fontSize = 12.sp)
        Text(value, color = Color.White, fontSize = 14.sp)
    }
}
