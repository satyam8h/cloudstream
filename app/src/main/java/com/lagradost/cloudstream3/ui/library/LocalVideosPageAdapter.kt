package com.lagradost.cloudstream3.ui.library

import android.view.ViewGroup
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.recyclerview.widget.RecyclerView
import com.lagradost.cloudstream3.ui.localmedia.LocalVideosBody
import com.lagradost.cloudstream4.compose.CloudStreamThemeAppSettings

/**
 * The first page of the Files tab: the phone's own videos as an MX Player style folder list.
 * One page only, placed before the library lists (Watching, Completed and the rest).
 */
class LocalVideosPageAdapter : RecyclerView.Adapter<LocalVideosPageAdapter.Holder>() {
    class Holder(val view: ComposeView) : RecyclerView.ViewHolder(view)

    /** False while another page shows, so back closes a folder only on this page */
    var active by mutableStateOf(true)
    private var resumeKey by mutableIntStateOf(0)

    /** Re-checks the media permission and the sandbox setting when the screen comes back */
    fun onResume() {
        resumeKey++
    }

    override fun getItemCount(): Int = 1

    override fun getItemViewType(position: Int): Int = VIEW_TYPE

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = ComposeView(parent.context).apply {
            // ViewPager2 needs every page to fill it
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setContent {
                CloudStreamThemeAppSettings {
                    LocalVideosBody(resumeKey = resumeKey, active = active)
                }
            }
        }
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) = Unit

    companion object {
        private const val VIEW_TYPE = 0x5157_4C56
    }
}
