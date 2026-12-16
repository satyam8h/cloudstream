package com.lagradost.cloudstream3.ui.music

import android.content.ComponentName
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.delay
import java.util.concurrent.CancellationException

/**
 * One MediaController connection to [MusicPlaybackService], shared by the music library,
 * the floating mini player and the full-screen Now Playing view.
 *
 * Every queued item carries its content Uri as the mediaId, because MediaController does
 * not reliably receive `localConfiguration`; the Uri is what artwork loading needs.
 */
@Stable
class MusicPlayerState {
    var controller by mutableStateOf<MediaController?>(null)
        internal set
    var connectionError by mutableStateOf<String?>(null)
        internal set
    var playbackError by mutableStateOf<String?>(null)
        internal set
    internal var reconnectNonce by mutableIntStateOf(0)

    var isPlaying by mutableStateOf(false)
        internal set
    var title by mutableStateOf("")
        internal set
    var artist by mutableStateOf("")
        internal set
    var currentUri by mutableStateOf<Uri?>(null)
        internal set
    var positionMs by mutableLongStateOf(0L)
        internal set
    var durationMs by mutableLongStateOf(0L)
        internal set
    var shuffleOn by mutableStateOf(false)
        internal set
    var repeatMode by mutableIntStateOf(Player.REPEAT_MODE_OFF)
        internal set
    /** Which library list started the current queue, shown as "Playing from …". */
    var queueSource by mutableStateOf("Your library")
        internal set

    val hasTrack: Boolean get() = currentUri != null

    fun retryConnection() {
        reconnectNonce++
    }

    fun playQueue(tracks: List<LocalMediaTrack>, index: Int, sourceLabel: String): Boolean {
        val ctrl = controller ?: return false
        if (tracks.isEmpty()) return false
        playbackError = null
        val items = tracks.map { track ->
            MediaItem.Builder()
                .setMediaId(track.uri.toString())
                .setUri(track.uri)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(track.title)
                        .setArtist(track.artist)
                        .setAlbumTitle(track.album)
                        .build()
                )
                .build()
        }
        val safeIndex = index.coerceIn(0, items.lastIndex)
        queueSource = sourceLabel
        // Show the tapped song immediately; the listener confirms it a moment later.
        currentUri = tracks[safeIndex].uri
        title = tracks[safeIndex].title
        artist = tracks[safeIndex].artist
        ctrl.setMediaItems(items, safeIndex, 0L)
        ctrl.prepare()
        ctrl.play()
        return true
    }

    fun playSingleUri(uri: Uri, name: String): Boolean {
        val ctrl = controller ?: return false
        playbackError = null
        val item = MediaItem.Builder()
            .setMediaId(uri.toString())
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(name)
                    .setArtist("Local file")
                    .build()
            )
            .build()
        queueSource = "A file you opened"
        currentUri = uri
        title = name
        artist = "Local file"
        ctrl.setMediaItem(item)
        ctrl.prepare()
        ctrl.play()
        return true
    }

    fun togglePlayPause() {
        val ctrl = controller ?: return
        if (ctrl.isPlaying) ctrl.pause() else ctrl.play()
    }

    fun next() {
        controller?.seekToNextMediaItem()
    }

    /** Like every big player: restart the song if more than 3 s in, otherwise go back. */
    fun previous() {
        controller?.seekToPrevious()
    }

    fun seekTo(ms: Long) {
        val ctrl = controller ?: return
        ctrl.seekTo(ms.coerceAtLeast(0L))
        positionMs = ms.coerceAtLeast(0L)
    }

    fun toggleShuffle() {
        val ctrl = controller ?: return
        ctrl.shuffleModeEnabled = !ctrl.shuffleModeEnabled
    }

    fun cycleRepeat() {
        val ctrl = controller ?: return
        ctrl.repeatMode = when (ctrl.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    internal fun syncFrom(mc: Player) {
        isPlaying = mc.isPlaying
        durationMs = mc.duration.coerceAtLeast(0L)
        positionMs = mc.currentPosition.coerceAtLeast(0L)
        shuffleOn = mc.shuffleModeEnabled
        repeatMode = mc.repeatMode
        syncItem(mc.currentMediaItem)
        syncMetadata(mc.mediaMetadata)
    }

    internal fun syncItem(item: MediaItem?) {
        val id = item?.mediaId.orEmpty()
        currentUri = if (id.startsWith("content://") || id.startsWith("file://")) Uri.parse(id) else null
        item?.mediaMetadata?.let { syncMetadata(it) }
    }

    internal fun syncMetadata(md: MediaMetadata) {
        md.title?.toString()?.takeIf { it.isNotBlank() }?.let { title = it }
        md.artist?.toString()?.takeIf { it.isNotBlank() }?.let { artist = it }
    }
}

@Composable
fun rememberMusicPlayerState(): MusicPlayerState {
    val context = LocalContext.current
    val state = remember { MusicPlayerState() }

    DisposableEffect(context, state.reconnectNonce) {
        state.connectionError = null
        val token = SessionToken(context, ComponentName(context, MusicPlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        var bound: MediaController? = null
        var listener: Player.Listener? = null

        future.addListener(
            {
                runCatching { future.get() }
                    .onSuccess { mc ->
                        bound = mc
                        state.controller = mc
                        state.connectionError = null
                        state.syncFrom(mc)
                        val l = object : Player.Listener {
                            override fun onIsPlayingChanged(isPlaying: Boolean) {
                                state.isPlaying = isPlaying
                            }

                            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                                state.syncItem(mediaItem)
                                state.positionMs = mc.currentPosition.coerceAtLeast(0L)
                                state.durationMs = mc.duration.coerceAtLeast(0L)
                            }

                            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                                state.syncMetadata(mediaMetadata)
                            }

                            override fun onPlaybackStateChanged(playbackState: Int) {
                                state.durationMs = mc.duration.coerceAtLeast(0L)
                                if (playbackState == Player.STATE_READY) state.playbackError = null
                            }

                            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                                state.shuffleOn = shuffleModeEnabled
                            }

                            override fun onRepeatModeChanged(repeatMode: Int) {
                                state.repeatMode = repeatMode
                            }

                            override fun onPlayerError(error: PlaybackException) {
                                state.playbackError = "Couldn't play this file (${error.errorCodeName})."
                            }
                        }
                        listener = l
                        mc.addListener(l)
                    }
                    .onFailure { err ->
                        if (err !is CancellationException) {
                            state.connectionError = "Music service didn't start: " +
                                (err.cause?.message ?: err.message ?: "unknown error")
                        }
                    }
            },
            ContextCompat.getMainExecutor(context)
        )

        onDispose {
            listener?.let { bound?.removeListener(it) }
            state.controller = null
            MediaController.releaseFuture(future)
        }
    }

    // Progress ticks only while something is actually playing.
    LaunchedEffect(state.controller, state.isPlaying) {
        while (state.isPlaying) {
            state.controller?.let { mc ->
                state.positionMs = mc.currentPosition.coerceAtLeast(0L)
                state.durationMs = mc.duration.coerceAtLeast(0L)
            }
            delay(250L)
        }
    }

    return state
}
