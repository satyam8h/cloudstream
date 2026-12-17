package com.lagradost.cloudstream3.sandbox

import android.util.Log
import com.lagradost.cloudstream3.mvvm.safe
import com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData

/** Sandbox side. Passes the app actions an extension asks for to the app. */
object SandboxHostLink {
    @Volatile
    var host: ISandboxHost? = null

    fun addRepository(repository: RepositoryData) {
        val link = host ?: run {
            Log.w(SandboxService.TAG, "No app link yet, dropped repository ${repository.url}")
            return
        }
        safe {
            link.addRepository(
                SandboxProtocol.write(
                    SandboxProtocol.RepositoryMessage(repository.name, repository.url, repository.iconUrl)
                )
            )
        }
    }
}
