package com.lagradost.cloudstream3.ui.music

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.sandbox.SandboxManager
import com.lagradost.cloudstream3.utils.BaseComposeFragment
import com.lagradost.cloudstream3.utils.UIHelper.navigate

/**
 * Synka's lossless music, as the 4th bottom tab: the song library, a floating mini player
 * and the full-screen Now Playing view, playing through [MusicPlaybackService].
 */
class MusicFragment : BaseComposeFragment() {
    /** Bumped on resume, so a sandbox change shows up when coming back */
    private var resumeCount by mutableIntStateOf(0)

    override fun onResume() {
        super.onResume()
        resumeCount++
    }

    @Composable
    override fun Content() {
        val context = LocalContext.current
        val colors = LocalSynkaColors.current
        val sandboxOn = remember(resumeCount) {
            SandboxManager.keepsExtensionsFromLocalMedia(context)
        }
        var showNowPlaying by rememberSaveable { mutableStateOf(false) }

        Box(Modifier.fillMaxSize()) {
            SynkaAmbientBackground(Modifier.fillMaxSize())
            if (!sandboxOn) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp)
                ) {
                    Text(
                        text = stringResource(R.string.music_needs_sandbox),
                        color = colors.primaryText,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(18.dp))
                    Text(
                        text = stringResource(R.string.local_media_open_sandbox_setting),
                        color = SynkaPalette.Ink,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .synkaAccentFill(colors)
                            .clickable { activity?.navigate(R.id.navigation_settings_providers) }
                            .padding(horizontal = 22.dp, vertical = 12.dp)
                    )
                }
            } else {
                val music = rememberMusicPlayerState()
                MusicLibraryScreen(
                    music = music,
                    onOpenNowPlaying = { showNowPlaying = true },
                )
                NowPlayingOverlay(
                    visible = showNowPlaying,
                    music = music,
                    onClose = { showNowPlaying = false }
                )
            }
        }
    }
}
