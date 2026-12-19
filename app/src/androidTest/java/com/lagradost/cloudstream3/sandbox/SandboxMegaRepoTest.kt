package com.lagradost.cloudstream3.sandbox

import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lagradost.cloudstream3.plugins.PluginData
import com.lagradost.cloudstream3.plugins.PluginManager
import com.lagradost.cloudstream3.plugins.RepositoryManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * End to end, on a real device: the actual MegaProvider extension is loaded the same way the
 * app loads a downloaded extension, with the sandbox on, and must add repositories to the app.
 */
@RunWith(AndroidJUnit4::class)
class SandboxMegaRepoTest {
    private companion object {
        const val TAG = "SandboxE2E"
        const val PLUGIN_URL = "https://raw.githubusercontent.com/self-similarity/MegaRepo/builds/MegaProvider.cs3"
    }

    private fun download(url: String, to: File) {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 30_000
        conn.readTimeout = 30_000
        conn.inputStream.use { input -> to.outputStream().use { input.copyTo(it) } }
    }

    @Test
    fun megaRepoAddsRepositories() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        Log.i(TAG, "SDK ${Build.VERSION.SDK_INT}, sandbox on: ${SandboxManager.isEnabled(context)}")
        val before = RepositoryManager.getRepositories().size
        Log.i(TAG, "Repositories before: $before")

        val file = File(context.filesDir, "e2e/MegaProvider.cs3").apply { parentFile?.mkdirs() }
        download(PLUGIN_URL, file)
        Log.i(TAG, "Downloaded MegaProvider: ${file.length()} bytes")

        val data = PluginData("MegaProvider", PLUGIN_URL, true, file.absolutePath, 2)
        val loaded = PluginManager.loadPlugin(context, file, data)
        Log.i(TAG, "PluginManager.loadPlugin returned $loaded")

        var count = before
        val deadline = System.currentTimeMillis() + 240_000
        while (System.currentTimeMillis() < deadline) {
            count = RepositoryManager.getRepositories().size
            Log.i(TAG, "Waiting: repositories now $count")
            if (count >= before + 10) break
            delay(3_000)
        }
        Log.i(TAG, "RESULT repositories before=$before after=$count")
        val log = SandboxDiagnostics.snapshot()
        log.forEach { Log.i(TAG, "LOG $it") }
        assertTrue(
            "Sandbox did not recognise itself:\n" + log.take(5).joinToString("\n"),
            log.any { "sandbox check true" in it }
        )
        assertTrue(
            "MegaProvider added no repositories (before $before, after $count). Sandbox log:\n" +
                log.takeLast(60).joinToString("\n"),
            count > before
        )
    }
}
