package com.lagradost.cloudstream3.ui.localmedia

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.lagradost.cloudstream3.CloudStreamApp.Companion.getActivity
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.sandbox.SandboxManager
import com.lagradost.cloudstream3.ui.player.OfflinePlaybackHelper
import com.lagradost.cloudstream3.utils.BaseComposeFragment
import com.lagradost.cloudstream3.utils.UIHelper.navigate
import com.mihon.material.AppBar
import com.mihon.material.Scaffold
import com.mihon.presentation.LocalBackPress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The local videos part of the Files tab: an MX Player style list of folders with their
 * video counts, then the videos in a folder. Videos play in the app's own player.
 * The Files tab shows [LocalVideosBody] as its first page; this screen keeps the same list
 * reachable as a page of its own.
 */
class LocalFoldersFragment : BaseComposeFragment() {
    /** Bumped on resume, so a permission or sandbox change made in system settings shows up */
    private var resumeCount by mutableIntStateOf(0)

    override fun onResume() {
        super.onResume()
        resumeCount++
    }

    @Composable
    override fun Content() {
        val handleBack = LocalBackPress.current
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                AppBar(
                    title = stringResource(R.string.local_folders),
                    navigateUp = { handleBack?.invoke() },
                    scrollBehavior = it,
                )
            },
        ) { contentPadding ->
            LocalVideosBody(
                resumeKey = resumeCount,
                active = true,
                modifier = Modifier.padding(contentPadding)
            )
        }
    }

    companion object {
        fun videoPermission(): String =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.READ_MEDIA_VIDEO
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            }

        fun hasVideoPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, videoPermission()) ==
                    PackageManager.PERMISSION_GRANTED

        fun videoCount(context: Context, count: Int): String =
            context.resources.getQuantityString(R.plurals.local_video_count, count, count)

        fun formatDuration(ms: Long): String {
            val totalSec = ms / 1000
            val h = totalSec / 3600
            val m = (totalSec % 3600) / 60
            val s = totalSec % 60
            return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
        }
    }
}

/**
 * Folder list, then the videos of the opened folder, with the permission and sandbox messages.
 * [resumeKey] changes when the screen comes back, so a permission granted in system settings
 * shows up. [active] is false while another page of the Files tab is showing, so the back
 * button isn't taken from that page.
 */
@Composable
fun LocalVideosBody(resumeKey: Int, active: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val activity = context.getActivity()
    var openFolderId by rememberSaveable { mutableStateOf<String?>(null) }
    var permissionAsked by rememberSaveable { mutableStateOf(false) }

    val sandboxOn = remember(resumeKey) {
        SandboxManager.keepsExtensionsFromLocalMedia(context)
    }
    var hasPermission by remember(resumeKey) {
        mutableStateOf(LocalFoldersFragment.hasVideoPermission(context))
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        permissionAsked = true
        hasPermission = granted
    }

    val folders by produceState<List<LocalVideoFolder>?>(
        initialValue = null,
        sandboxOn, hasPermission, resumeKey
    ) {
        value = if (sandboxOn && hasPermission) {
            withContext(Dispatchers.IO) { LocalVideoScanner.scanFolders(context) }
        } else {
            emptyList()
        }
    }

    val openFolder = folders?.firstOrNull { it.id == openFolderId }
    BackHandler(enabled = active && openFolder != null) { openFolderId = null }

    Column(modifier = modifier.fillMaxSize()) {
        if (openFolder != null) {
            FolderHeader(
                name = openFolder.name,
                count = LocalFoldersFragment.videoCount(context, openFolder.videos.size),
                onBack = { openFolderId = null }
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            when {
                !sandboxOn -> Message(
                    text = stringResource(R.string.local_media_needs_sandbox),
                    button = stringResource(R.string.local_media_open_sandbox_setting),
                    onClick = { activity.navigate(R.id.navigation_settings_providers) },
                )

                !hasPermission -> Message(
                    text = stringResource(
                        if (permissionAsked) R.string.local_media_permission_denied
                        else R.string.local_media_permission
                    ),
                    button = stringResource(R.string.local_media_allow),
                    onClick = { permissionLauncher.launch(LocalFoldersFragment.videoPermission()) },
                )

                folders == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))

                folders.isNullOrEmpty() -> Message(
                    text = stringResource(R.string.local_media_empty),
                    button = null,
                    onClick = {},
                )

                openFolder != null -> VideoList(openFolder.videos) { video ->
                    activity?.let { OfflinePlaybackHelper.playUri(it, video.uri) }
                }

                else -> FolderList(folders.orEmpty()) { openFolderId = it.id }
            }
        }
    }
}

@Composable
private fun FolderHeader(name: String, count: String, onBack: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onBack)
            .padding(horizontal = 8.dp, vertical = 8.dp)
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_baseline_arrow_back_24),
            contentDescription = stringResource(R.string.go_back_img_des),
            modifier = Modifier
                .padding(8.dp)
                .size(24.dp)
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = count,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FolderList(folders: List<LocalVideoFolder>, onOpen: (LocalVideoFolder) -> Unit) {
    val context = LocalContext.current
    LazyColumn(
        contentPadding = PaddingValues(vertical = 8.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(folders, key = { it.id }) { folder ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpen(folder) }
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f))
                ) {
                    Icon(
                        painter = painterResource(R.drawable.folder_24px),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(32.dp)
                    )
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = folder.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = LocalFoldersFragment.videoCount(context, folder.videos.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoList(videos: List<LocalVideo>, onPlay: (LocalVideo) -> Unit) {
    val context = LocalContext.current
    LazyColumn(
        contentPadding = PaddingValues(vertical = 8.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(videos, key = { it.id }) { video ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPlay(video) }
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(112.dp)
                        .height(63.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    val thumbnail by produceState<Bitmap?>(null, video.id) {
                        value = withContext(Dispatchers.IO) {
                            LocalVideoScanner.loadThumbnail(context, video)
                        }
                    }
                    thumbnail?.let {
                        Image(
                            bitmap = it.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Text(
                        text = LocalFoldersFragment.formatDuration(video.durationMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = androidx.compose.ui.graphics.Color.White,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(4.dp)
                            .background(
                                androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.6f),
                                RoundedCornerShape(4.dp)
                            )
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = video.title,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val details = listOfNotNull(
                        if (video.height > 0) "${minOf(video.width, video.height)}p" else null,
                        if (video.sizeBytes > 0) Formatter.formatShortFileSize(
                            context, video.sizeBytes
                        ) else null
                    ).joinToString(" · ")
                    if (details.isNotEmpty()) {
                        Text(
                            text = details,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Message(text: String, button: String?, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        if (button != null) {
            Spacer(Modifier.height(16.dp))
            Button(onClick = onClick) { Text(button) }
        }
    }
}

