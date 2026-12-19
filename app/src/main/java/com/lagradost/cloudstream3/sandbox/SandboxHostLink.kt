package com.lagradost.cloudstream3.sandbox

import android.util.Log
import com.lagradost.cloudstream3.mvvm.safe
import com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData

/** Sandbox side. Passes the app actions an extension asks for to the app. */
object SandboxHostLink {
    @Volatile
    var host: ISandboxHost? = null

    /** Sends one line to the app's sandbox log. Never throws. */
    fun log(line: String) {
        Log.i(SandboxService.TAG, line)
        val link = host ?: return
        try {
            link.log(line.take(600))
        } catch (_: Throwable) {
        }
    }

    /** Short form of an error: type, message and where it happened */
    fun describe(t: Throwable): String {
        val where = t.stackTrace.take(4).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        val cause = t.cause?.let { " | cause ${it.javaClass.simpleName}: ${it.message}" } ?: ""
        return "${t.javaClass.simpleName}: ${t.message}$cause @ $where"
    }

    fun addRepository(repository: RepositoryData) {
        val link = host ?: run {
            Log.w(SandboxService.TAG, "No app link yet, dropped repository ${repository.url}")
            return
        }
        log("Extension asks to add repository ${repository.url}")
        safe {
            link.addRepository(
                SandboxProtocol.write(
                    SandboxProtocol.RepositoryMessage(repository.name, repository.url, repository.iconUrl)
                )
            )
        }
    }
}
