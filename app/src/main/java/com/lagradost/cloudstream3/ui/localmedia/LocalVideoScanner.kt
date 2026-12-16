package com.lagradost.cloudstream3.ui.localmedia

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import com.lagradost.cloudstream3.mvvm.logError

/** One video on the device, read from MediaStore (based on Synka's LocalMediaScanner) */
data class LocalVideo(
    val id: Long,
    val uri: Uri,
    val title: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val dateAddedSec: Long,
)

/** A folder that holds videos, like MX Player's folder list */
data class LocalVideoFolder(
    val id: String,
    val name: String,
    val videos: List<LocalVideo>,
)

object LocalVideoScanner {
    /** Returns every folder with videos in it, biggest first. Call this off the main thread. */
    fun scanFolders(context: Context): List<LocalVideoFolder> {
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.BUCKET_ID,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
        )
        val byFolder = linkedMapOf<String, Pair<String, MutableList<LocalVideo>>>()
        try {
            context.contentResolver.query(
                collection,
                projection,
                "${MediaStore.Video.Media.DURATION} >= ?",
                arrayOf("1000"),
                "${MediaStore.Video.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val widthCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                val heightCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                val bucketIdCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_ID)
                val bucketNameCol =
                    cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val video = LocalVideo(
                        id = id,
                        uri = ContentUris.withAppendedId(collection, id),
                        title = cursor.getString(nameCol) ?: "",
                        durationMs = cursor.getLong(durationCol),
                        sizeBytes = cursor.getLong(sizeCol),
                        width = cursor.getInt(widthCol),
                        height = cursor.getInt(heightCol),
                        dateAddedSec = cursor.getLong(dateCol),
                    )
                    val bucketId = cursor.getString(bucketIdCol) ?: "0"
                    val bucketName = cursor.getString(bucketNameCol) ?: "Internal storage"
                    byFolder.getOrPut(bucketId) { bucketName to mutableListOf() }.second.add(video)
                }
            }
        } catch (t: Throwable) {
            // A missing permission or a broken media provider should never crash the Files tab
            logError(t)
        }
        return byFolder.map { (id, value) -> LocalVideoFolder(id, value.first, value.second) }
            .sortedWith(compareByDescending<LocalVideoFolder> { it.videos.size }.thenBy { it.name.lowercase() })
    }

    /** A small frame of the video for its row. Call this off the main thread. */
    fun loadThumbnail(context: Context, video: LocalVideo): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.contentResolver.loadThumbnail(video.uri, Size(320, 180), null)
        } else {
            @Suppress("DEPRECATION")
            MediaStore.Video.Thumbnails.getThumbnail(
                context.contentResolver,
                video.id,
                MediaStore.Video.Thumbnails.MINI_KIND,
                null
            )
        }
    } catch (t: Throwable) {
        null
    }
}
