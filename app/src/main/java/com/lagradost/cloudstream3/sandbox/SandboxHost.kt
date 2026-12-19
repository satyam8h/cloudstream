package com.lagradost.cloudstream3.sandbox

import android.util.Log
import com.lagradost.cloudstream3.CommonActivity.showToast
import com.lagradost.cloudstream3.mvvm.logError
import com.lagradost.cloudstream3.plugins.RepositoryManager
import com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData
import com.lagradost.cloudstream3.utils.Coroutines.ioSafe
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * App side. Carries out the few app actions extensions in the sandbox may ask for, after
 * checking each one. Today that is only adding a repository, which extensions like MegaRepo
 * use to add every known repository at once.
 *
 * Adding a repository installs nothing: its extensions still have to be downloaded by the
 * user, and they run in the sandbox too.
 */
class SandboxHost : ISandboxHost.Stub() {
    private companion object {
        const val TAG = "SandboxHost"

        /** Most repositories the extensions may add while the app runs */
        const val MAX_REPOSITORIES = 1000
        const val MAX_URL_LENGTH = 2048
        const val MAX_NAME_LENGTH = 80
    }

    private val requests = AtomicInteger(0)
    private val added = AtomicInteger(0)
    private val timer = Executors.newSingleThreadScheduledExecutor()

    @Volatile
    private var pendingToast: ScheduledFuture<*>? = null

    /** A plain web address that isn't on this phone or the home network, or null */
    private fun safeWebUrl(value: String?): String? {
        val text = value?.trim() ?: return null
        if (text.isEmpty() || text.length > MAX_URL_LENGTH) return null
        val url = text.toHttpUrlOrNull() ?: return null
        if (url.scheme != "https" && url.scheme != "http") return null
        if (LocalNetworkGuard.isUnsafeUrl(text)) return null
        return text
    }

    override fun log(line: String?) {
        if (line.isNullOrBlank()) return
        SandboxDiagnostics.add("sandbox", line)
    }

    override fun addRepository(json: String?) {
        Log.i(TAG, "Repository request from the sandbox")
        if (json == null || json.length > 8 * 1024) return
        if (requests.incrementAndGet() > MAX_REPOSITORIES) return
        val message = try {
            SandboxProtocol.readUntrusted<SandboxProtocol.RepositoryMessage>(json)
        } catch (t: Throwable) {
            logError(t)
            return
        }
        val url = safeWebUrl(message.url) ?: run {
            Log.w(TAG, "Refused a repository address from an extension")
            SandboxDiagnostics.add("app", "Refused repository address: ${message.url.take(120)}")
            return
        }
        val name = message.name
            ?.filter { !it.isISOControl() }
            ?.trim()
            ?.take(MAX_NAME_LENGTH)
            ?.takeIf { it.isNotBlank() }
            ?: url.toHttpUrlOrNull()?.host
            ?: "Repository"
        val icon = safeWebUrl(message.iconUrl)

        ioSafe {
            // Keep what the user already has; only add new ones
            if (RepositoryManager.getRepositories().any { it.url == url }) {
                SandboxDiagnostics.add("app", "Already have repository $url")
                return@ioSafe
            }
            RepositoryManager.addRepository(RepositoryData(icon, name, url))
            Log.i(TAG, "Added repository $name")
            SandboxDiagnostics.add("app", "Added repository $name")
            added.incrementAndGet()
            scheduleToast()
        }
    }

    /** One short message after a burst of additions, not one per repository */
    private fun scheduleToast() {
        pendingToast?.cancel(false)
        pendingToast = timer.schedule({
            val count = added.getAndSet(0)
            if (count > 0) {
                showToast("An extension added $count repositories. Open Extensions to see them.")
            }
        }, 2, TimeUnit.SECONDS)
    }
}
