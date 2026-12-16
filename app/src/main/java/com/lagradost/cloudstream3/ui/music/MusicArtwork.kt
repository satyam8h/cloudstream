package com.lagradost.cloudstream3.ui.music

import androidx.compose.ui.res.painterResource
import com.lagradost.cloudstream3.R

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max

/**
 * Album artwork for local songs: MediaStore thumbnail first (fast, cached by Android),
 * then the picture embedded in the file. Two caches: small list thumbnails and a few
 * large covers for Now Playing.
 */
object MusicArtwork {
    const val THUMB_PX = 192
    const val COVER_PX = 1080

    private val thumbs = LruCache<String, Bitmap>(220)
    private val covers = LruCache<String, Bitmap>(4)
    private val missing = HashSet<String>()

    private fun key(uri: Uri, px: Int) = "$px|$uri"

    @Synchronized
    fun cached(uri: Uri, px: Int): Bitmap? =
        (if (px > THUMB_PX) covers else thumbs).get(key(uri, px))

    @Synchronized
    private fun put(uri: Uri, px: Int, bmp: Bitmap) {
        (if (px > THUMB_PX) covers else thumbs).put(key(uri, px), bmp)
    }

    @Synchronized
    private fun isMissing(uri: Uri): Boolean = uri.toString() in missing

    @Synchronized
    private fun markMissing(uri: Uri) {
        missing += uri.toString()
    }

    suspend fun load(context: Context, uri: Uri, px: Int): Bitmap? {
        cached(uri, px)?.let { return it }
        if (isMissing(uri)) return null
        val bmp = withContext(Dispatchers.IO) {
            val big = px > THUMB_PX
            // For the big cover the embedded picture is sharper than MediaStore's thumbnail.
            if (big) {
                embedded(context, uri, px) ?: thumbnail(context, uri, px)
            } else {
                thumbnail(context, uri, px) ?: embedded(context, uri, px)
            }
        }
        if (bmp != null) put(uri, px, bmp) else markMissing(uri)
        return bmp
    }

    private fun thumbnail(context: Context, uri: Uri, px: Int): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching { context.contentResolver.loadThumbnail(uri, Size(px, px), null) }.getOrNull()
    }

    private fun embedded(context: Context, uri: Uri, px: Int): Bitmap? = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val bytes = retriever.embeddedPicture ?: return@runCatching null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            val longest = max(bounds.outWidth, bounds.outHeight)
            while (longest / (sample * 2) >= px) sample *= 2
            BitmapFactory.decodeByteArray(
                bytes, 0, bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample }
            )
        } finally {
            runCatching { retriever.release() }
        }
    }.getOrNull()

    /** Stable, pleasant colour pair for songs without artwork. */
    fun placeholderColors(seed: String): Pair<Color, Color> {
        val palette = listOf(
            Color(0xFF3A2D5C) to Color(0xFF8B5CF6),
            Color(0xFF5C3A1E) to Color(0xFFEDB04A),
            Color(0xFF1E3F5C) to Color(0xFF4FA3E0),
            Color(0xFF5C1E3A) to Color(0xFFE0608A),
            Color(0xFF1E5C4A) to Color(0xFF3FC7A0),
            Color(0xFF4A4A5C) to Color(0xFFB8C0CC)
        )
        return palette[abs(seed.hashCode()) % palette.size]
    }
}

@Composable
fun rememberArtwork(uri: Uri?, px: Int): ImageBitmap? {
    val context = LocalContext.current
    val art by produceState<ImageBitmap?>(
        initialValue = uri?.let { MusicArtwork.cached(it, px)?.asImageBitmap() },
        key1 = uri,
        key2 = px
    ) {
        value = uri?.let { MusicArtwork.load(context, it, px)?.asImageBitmap() }
    }
    return art
}

/** Square artwork with a soft placeholder when the file has no picture. */
@Composable
fun ArtworkImage(
    uri: Uri?,
    size: Dp,
    shape: Shape,
    modifier: Modifier = Modifier,
    px: Int = MusicArtwork.THUMB_PX
) {
    val art = rememberArtwork(uri, px)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape),
        contentAlignment = Alignment.Center
    ) {
        if (art != null) {
            Image(
                bitmap = art,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.High,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            val (dark, light) = MusicArtwork.placeholderColors(uri?.toString().orEmpty())
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.linearGradient(listOf(light.copy(alpha = 0.85f), dark))),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.music_note_24px),
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(size * 0.42f)
                )
            }
        }
    }
}
