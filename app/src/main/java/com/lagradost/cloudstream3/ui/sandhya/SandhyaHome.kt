package com.lagradost.cloudstream3.ui.sandhya

import android.content.Context
import android.content.Intent
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LifecycleOwner
import coil3.compose.AsyncImage
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.mvvm.Resource
import com.lagradost.cloudstream3.ui.home.HomeViewModel
import com.lagradost.cloudstream3.ui.music.SynkaAmbientBackground

/** What the new Home shows. Filled from [HomeViewModel] by [attachSandhyaHome]. */
class SandhyaHomeState {
    var resume by mutableStateOf<List<SearchResponse>>(emptyList())
    var rows by mutableStateOf<List<HomePageList>>(emptyList())
    var loading by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    var sourceName by mutableStateOf<String?>(null)
}

/**
 * Phase 1b: puts the new Home over the old one, only when the New UI switch is on. The old
 * Home keeps running underneath and keeps loading data, so switching the flag off brings
 * everything back with no other change. Both use the same [HomeViewModel].
 */
fun attachSandhyaHome(
    root: ViewGroup,
    owner: LifecycleOwner,
    viewModel: HomeViewModel,
    glassSetting: GlassSetting,
    onOpen: (SearchResponse) -> Unit,
    onRetry: () -> Unit,
    onChangeSource: () -> Unit,
) {
    val state = SandhyaHomeState()

    viewModel.apiName.observe(owner) { state.sourceName = it }

    viewModel.resumeWatching.observe(owner) { state.resume = it ?: emptyList() }
    viewModel.page.observe(owner) { resource ->
        when (resource) {
            is Resource.Success -> {
                state.rows = resource.value.values.map { it.list }.filter { it.list.isNotEmpty() }
                state.loading = false
                state.error = null
            }
            is Resource.Failure -> {
                state.loading = false
                state.error = resource.errorString
            }
            is Resource.Loading -> state.loading = true
        }
    }

    val view = ComposeView(root.context).apply {
        // Taps on empty space must not fall through to the old Home underneath
        isClickable = true
        importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
        setContent {
            SandhyaTheme(glassSetting = glassSetting) {
                SandhyaHomeScreen(state, onOpen, onRetry, onChangeSource, onOpenGallery = {
                    openDesignGallery(root.context)
                })
            }
        }
    }
    // Hide the old Home from screen readers, so only the new one is announced
    for (i in 0 until root.childCount) {
        root.getChildAt(i).importantForAccessibility =
            android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }
    root.addView(
        view,
        ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SandhyaHomeScreen(
    state: SandhyaHomeState,
    onOpen: (SearchResponse) -> Unit,
    onRetry: () -> Unit,
    onChangeSource: () -> Unit,
    onOpenGallery: () -> Unit,
) {
    val c = Sandhya.colors
    val hero = state.rows.firstOrNull()?.list?.firstOrNull { !it.posterUrl.isNullOrBlank() }

    Box(Modifier.fillMaxSize().background(c.canvas)) {
        SynkaAmbientBackground(Modifier.fillMaxSize())
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, top = 16.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Synka",
                        color = c.text,
                        style = SandhyaType.display,
                        modifier = Modifier
                            .weight(1f)
                            .combinedClickable(onClick = {}, onLongClick = onOpenGallery),
                    )
                    // The old Home's "change source" button, as a quiet pill
                    Row(
                        Modifier
                            .clip(SandhyaShapes.pill)
                            .background(c.ink)
                            .clickable(onClick = onChangeSource)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            state.sourceName ?: "Source",
                            color = c.text,
                            style = SandhyaType.caption,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 140.dp),
                        )
                        Text("  \u25BE", color = c.accent, style = SandhyaType.caption)
                    }
                }
            }

            // 1. Continue Watching comes first
            if (state.resume.isNotEmpty()) {
                item {
                    PosterRow("Continue watching", state.resume, 124.dp, SandhyaShapes.POSTER_RATIO, onOpen)
                }
            }

            // 2. One quiet hero: no autoplay, no rotating carousel
            if (hero != null) {
                item { Hero(hero, onOpen) }
            }

            // 3. Rows from the installed extensions
            if (state.loading && state.rows.isEmpty()) {
                items(3) { SkeletonRow() }
            }
            state.error?.let { message ->
                item { ErrorChip(message, onRetry) }
            }
            // Nothing to show yet: usually no source picked, or the picked one has no home page
            if (!state.loading && state.error == null && state.rows.isEmpty()) {
                item { EmptyHome(state.sourceName, onChangeSource) }
            }
            itemsIndexed(state.rows) { _, row ->
                val wide = row.isHorizontalImages
                PosterRow(
                    row.name,
                    row.list,
                    if (wide) 220.dp else 124.dp,
                    if (wide) 16f / 9f else SandhyaShapes.POSTER_RATIO,
                    onOpen,
                )
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.items(
    count: Int,
    content: @Composable () -> Unit,
) {
    for (i in 0 until count) item { content() }
}

@Composable
private fun PosterRow(
    title: String,
    list: List<SearchResponse>,
    width: Dp,
    ratio: Float,
    onOpen: (SearchResponse) -> Unit,
) {
    val c = Sandhya.colors
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            title,
            color = c.text,
            style = SandhyaType.title,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(list) { _, item -> PosterCard(item, width, ratio, onOpen) }
        }
    }
}

@Composable
private fun PosterCard(
    item: SearchResponse,
    width: Dp,
    ratio: Float,
    onOpen: (SearchResponse) -> Unit,
) {
    val c = Sandhya.colors
    Column(
        Modifier.width(width).clickable { onOpen(item) },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(ratio)
                .clip(SandhyaShapes.poster)
                .background(c.ink),
        ) {
            if (!item.posterUrl.isNullOrBlank()) {
                AsyncImage(
                    model = item.posterUrl,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        // Titles from extensions always use the system font
        Text(
            item.name,
            color = c.textQuiet,
            style = SandhyaType.caption,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Hero(item: SearchResponse, onOpen: (SearchResponse) -> Unit) {
    val c = Sandhya.colors
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(380.dp)
            .clip(SandhyaShapes.card)
            .background(c.ink)
            .clickable { onOpen(item) },
    ) {
        AsyncImage(
            model = item.posterUrl,
            contentDescription = item.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        // Scrim so the title and button always keep their contrast over any artwork
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.35f to Color.Transparent,
                        1f to c.canvas.copy(alpha = 0.96f),
                    ),
                ),
        )
        Column(
            Modifier.align(Alignment.BottomStart).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                item.name,
                color = c.text,
                style = SandhyaType.title,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                Modifier
                    .clip(SandhyaShapes.pill)
                    .sandhyaAccentFill()
                    .clickable { onOpen(item) }
                    .padding(horizontal = 28.dp, vertical = 12.dp),
            ) {
                Text("Play", color = c.canvas, style = SandhyaType.bodyStrong)
            }
        }
    }
}

@Composable
private fun SkeletonRow() {
    val c = Sandhya.colors
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier
                .padding(horizontal = 16.dp)
                .width(140.dp)
                .height(18.dp)
                .clip(SandhyaShapes.pill)
                .background(c.ink),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(List(4) { it }) { _, _ ->
                Box(
                    Modifier
                        .width(124.dp)
                        .aspectRatio(SandhyaShapes.POSTER_RATIO)
                        .clip(SandhyaShapes.poster)
                        .background(c.ink),
                )
            }
        }
    }
}

@Composable
private fun ErrorChip(message: String, onRetry: () -> Unit) {
    val c = Sandhya.colors
    val spec = rememberGlass(GlassStrength.Solid)
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .sandhyaSurface(SandhyaShapes.card, spec)
            .clickable(onClick = onRetry)
            .padding(16.dp),
    ) {
        Text("This source failed to load. Tap to retry.", color = c.text, style = SandhyaType.bodyStrong)
        Spacer(Modifier.height(4.dp))
        Text(message, color = c.textQuiet, style = SandhyaType.caption, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Opens the debug-only design gallery. Release builds do not contain it, so nothing happens
 * there. Kept so the old UI can still be switched back on while the redesign is in progress.
 */
private fun openDesignGallery(context: Context) {
    if (!com.lagradost.cloudstream3.BuildConfig.DEBUG) return
    val intent = Intent().setClassName(
        context.packageName,
        "com.lagradost.cloudstream3.ui.sandhya.SandhyaGalleryActivity"
    )
    runCatching { context.startActivity(intent) }
}

@Composable
private fun EmptyHome(sourceName: String?, onChangeSource: () -> Unit) {
    val c = Sandhya.colors
    val spec = rememberGlass(GlassStrength.Solid)
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .sandhyaSurface(SandhyaShapes.card, spec)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Pick a source to fill Home", color = c.text, style = SandhyaType.title)
        Text(
            if (sourceName.isNullOrBlank() || sourceName.equals("none", ignoreCase = true))
                "Home shows posters from one of your installed extensions."
            else
                "$sourceName has no home page. Pick another source, or use Search.",
            color = c.textQuiet,
            style = SandhyaType.body,
        )
        Box(
            Modifier
                .clip(SandhyaShapes.pill)
                .sandhyaAccentFill()
                .clickable(onClick = onChangeSource)
                .padding(horizontal = 22.dp, vertical = 12.dp),
        ) {
            Text("Choose source", color = c.canvas, style = SandhyaType.bodyStrong)
        }
    }
}
