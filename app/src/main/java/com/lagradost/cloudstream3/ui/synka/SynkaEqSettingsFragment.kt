package com.lagradost.cloudstream3.ui.synka

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.utils.BaseComposeFragment
import com.mihon.material.AppBar
import com.mihon.material.Scaffold
import com.mihon.presentation.LocalBackPress

/**
 * Settings > Synka EQ. Synka's EQ capsule (Display EQ | EQ) moved here from its bottom dock.
 * The settings are the same ones the player's Synka EQ button changes, so both stay in step.
 */
class SynkaEqSettingsFragment : BaseComposeFragment() {
    @Composable
    override fun Content() {
        val context = LocalContext.current
        SynkaFx.init(context)
        val handleBack = LocalBackPress.current
        var displaySelected by rememberSaveable { mutableStateOf(false) }

        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                AppBar(
                    title = stringResource(R.string.synka_eq),
                    navigateUp = { handleBack?.invoke() },
                    scrollBehavior = it,
                )
            },
        ) { contentPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(contentPadding)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                SynkaEqCapsule(
                    displaySelected = displaySelected,
                    onSelectDisplay = { displaySelected = it }
                )
                Text(
                    text = stringResource(R.string.synka_eq_settings_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 8.dp)
                )
                val panelModifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                if (displaySelected) {
                    VideoColorEqPanel(onClose = { handleBack?.invoke() }, modifier = panelModifier)
                } else {
                    VideoSoundEqPanel(onClose = { handleBack?.invoke() }, modifier = panelModifier)
                }
            }
        }
    }
}
