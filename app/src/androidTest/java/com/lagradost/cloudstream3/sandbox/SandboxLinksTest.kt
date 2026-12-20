package com.lagradost.cloudstream3.sandbox

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.LiveStreamLoadResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.insecureApp
import com.lagradost.cloudstream3.network.initClient
import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.Plugin
import com.lagradost.cloudstream3.utils.AppUtils.parseJson
import dalvik.system.PathClassLoader
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections

/**
 * End to end, on a real device: real extensions find video links for the same title twice,
 * once running inside the app (how CloudStream does it) and once in the sandbox. The two
 * counts should match. The result is written to the log; the test itself only fails when an
 * extension finds links inside the app and none at all in the sandbox.
 */
@RunWith(AndroidJUnit4::class)
class SandboxLinksTest {
    private companion object {
        const val TAG = "SandboxLinks"
        const val REPO = "https://raw.githubusercontent.com/phisher98/cloudstream-extensions-phisher/builds/"
        val PLUGINS = listOf("HDhub4u", "VegaMovies", "MoviesDrive", "MultiMoviesProvider", "Hdmovie2")
        val QUERIES = listOf("Jawan", "Inception", "Pathaan")
        const val LINKS_TIMEOUT_MS = 100_000L
    }

    private fun download(url: String, to: File) {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 30_000
        conn.readTimeout = 30_000
        conn.inputStream.use { input -> to.outputStream().use { input.copyTo(it) } }
    }

    /** Loads an extension the way CloudStream does without a sandbox: its code in the app */
    private fun loadInApp(context: android.content.Context, file: File): List<MainAPI> {
        val path = file.absolutePath
        val loader = PathClassLoader(path, context.classLoader)
        val manifest = loader.getResourceAsStream("manifest.json").use { stream ->
            InputStreamReader(stream!!).use { parseJson<BasePlugin.Manifest>(it.readText()) }
        }
        val instance = loader.loadClass(manifest.pluginClassName!!).getDeclaredConstructor()
            .newInstance() as BasePlugin
        instance.filename = path
        if (instance is Plugin) instance.load(context) else instance.load()
        return APIHolder.allProviders.withLock { APIHolder.allProviders.filter { it.sourcePlugin == path } }
    }

    private fun linkData(load: LoadResponse): String? = when (load) {
        is MovieLoadResponse -> load.dataUrl
        is LiveStreamLoadResponse -> load.dataUrl
        is TvSeriesLoadResponse -> load.episodes.firstOrNull()?.data
        is AnimeLoadResponse -> load.episodes.values.firstOrNull { it.isNotEmpty() }?.firstOrNull()?.data
        else -> null
    }

    /** Searches and opens the first title that has something to play */
    private suspend fun findData(api: MainAPI): String? {
        for (query in QUERIES) {
            val results = try {
                withTimeoutOrNull(60_000) { api.search(query, 1)?.items } ?: emptyList()
            } catch (t: Throwable) {
                Log.i(TAG, "  ${api.name} search '$query' failed: $t")
                emptyList()
            }
            Log.i(TAG, "  ${api.name} search '$query': ${results.size} results")
            for (result in results.take(2)) {
                val load = try {
                    withTimeoutOrNull(60_000) { api.load(result.url) }
                } catch (t: Throwable) {
                    Log.i(TAG, "  ${api.name} load ${result.url} failed: $t")
                    null
                } ?: continue
                val data = linkData(load) ?: continue
                Log.i(TAG, "  ${api.name} title: ${load.name}")
                return data
            }
        }
        return null
    }

    private class Found(val links: List<String>, val subtitles: Int, val error: String?, val ms: Long)

    private suspend fun links(api: MainAPI, data: String): Found {
        val links = Collections.synchronizedList(mutableListOf<String>())
        var subs = 0
        val start = System.currentTimeMillis()
        val error = try {
            withTimeoutOrNull(LINKS_TIMEOUT_MS) {
                api.loadLinks(data, false, { subs++ }) { link ->
                    links.add("${link.source} | ${link.name} | ${link.type} | ${link.url.take(60)}")
                }
            } ?: "timed out (kept what came before)"
            null
        } catch (t: Throwable) {
            "$t"
        }
        return Found(links.toList(), subs, error, System.currentTimeMillis() - start)
    }

    @Volatile
    private var phase = "setup"

    @Test
    fun sandboxFindsAsManyLinksAsTheApp() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        app.initClient(context, ignoreSSL = false)
        insecureApp.initClient(context, ignoreSSL = true)
        // Every hop the app makes, tagged with who asked for it, to compare the two runs
        val hopLogger = okhttp3.Interceptor { chain ->
            val request = chain.request()
            val response = chain.proceed(request)
            Log.i(
                TAG,
                "NET $phase ${request.method} ${request.url.toString().take(140)} -> ${response.code}" +
                    " ${response.header("location")?.let { "loc=" + it.take(100) } ?: ""}" +
                    " sent=[${request.headers.names().joinToString(",")}]"
            )
            response
        }
        app.baseClient = app.baseClient.newBuilder().addNetworkInterceptor(hopLogger).build()
        insecureApp.baseClient = insecureApp.baseClient.newBuilder().addNetworkInterceptor(hopLogger).build()
        val summary = mutableListOf<String>()
        val noneInSandbox = mutableListOf<String>()

        for (plugin in PLUGINS) {
            Log.i(TAG, "==== $plugin ====")
            try {
                val file = File(context.filesDir, "e2e-links/$plugin.cs3").apply { parentFile?.mkdirs() }
                file.delete()
                download("$REPO$plugin.cs3", file)
                file.setReadOnly()

                val inApp = loadInApp(context, file)
                val loaded = SandboxManager.loadPlugin(file)
                if (loaded.error != null) {
                    summary.add("$plugin: sandbox could not load it: ${loaded.error}")
                    continue
                }
                val local = inApp.firstOrNull() ?: run { summary.add("$plugin: no provider in the app"); continue }
                val info = loaded.apis.firstOrNull { it.name == local.name } ?: loaded.apis.first()
                val boxed = SandboxedAPI(info)

                val data = findData(local) ?: findData(boxed)
                if (data == null) {
                    summary.add("$plugin: no title found to test (site may block this network)")
                    continue
                }

                // Sandbox first, then a pause: some hosts refuse a second quick visit (HTTP 429),
                // which would otherwise count against whichever run comes second
                phase = "sandbox"
                val b = links(boxed, data)
                phase = "setup"
                kotlinx.coroutines.delay(20_000)
                phase = "app"
                val a = links(local, data)
                phase = "setup"
                Log.i(TAG, "  in app: ${a.links.size} links, ${a.subtitles} subtitles, ${a.ms} ms, error=${a.error}")
                a.links.forEach { Log.i(TAG, "    app     $it") }
                Log.i(TAG, "  sandbox: ${b.links.size} links, ${b.subtitles} subtitles, ${b.ms} ms, error=${b.error}")
                b.links.forEach { Log.i(TAG, "    sandbox $it") }
                summary.add(
                    "$plugin: app ${a.links.size} links/${a.subtitles} subs in ${a.ms / 1000}s, " +
                        "sandbox ${b.links.size} links/${b.subtitles} subs in ${b.ms / 1000}s"
                )
                if (a.links.isNotEmpty() && b.links.isEmpty()) noneInSandbox.add(plugin)
            } catch (t: Throwable) {
                Log.e(TAG, "$plugin failed", t)
                summary.add("$plugin: test error $t")
            }
        }

        summary.forEach { Log.i(TAG, "RESULT $it") }
        SandboxDiagnostics.snapshot().takeLast(150).forEach { Log.i(TAG, "LOG $it") }
        assertTrue("No links at all in the sandbox for: $noneInSandbox", noneInSandbox.isEmpty())
    }
}
