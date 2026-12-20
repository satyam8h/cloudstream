package com.lagradost.cloudstream3.sandbox

import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.annotation.RequiresApi
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.UnsafeSSL
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.insecureApp
import com.lagradost.cloudstream3.mvvm.safe
import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.Plugin
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.extractorApis
import com.lagradost.cloudstream3.utils.newExtractorLink
import dalvik.system.InMemoryDexClassLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import com.lagradost.nicehttp.ignoreAllSSLErrors
import okhttp3.OkHttpClient
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

/**
 * Runs extension code in an isolated process.
 *
 * Android gives an isolated process its own empty user: it cannot read the app's files,
 * settings, history or accounts, has no internet permission, and holds no other permissions.
 * Extension code is loaded from memory here, and every web request it makes is handed to the
 * app through [INetwork], which decides what is allowed.
 */
@RequiresApi(Build.VERSION_CODES.O)
class SandboxService : Service() {
    companion object {
        const val TAG = "ExtSandbox"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val calls = ConcurrentHashMap<String, Job>()
    private val loadedPlugins = ConcurrentHashMap<String, BasePlugin>()

    @Volatile
    private var network: INetwork? = null

    @OptIn(UnsafeSSL::class)
    private fun installNetwork(net: INetwork) {
        network = net
        // Every http client the extensions get routes through the app
        val client = OkHttpClient.Builder()
            .addInterceptor(SandboxNetInterceptor { network })
            .build()
        app.baseClient = client
        // Certificate checks happen in the app. Extensions that use insecureApp asked for them to
        // be off; the bridge sees that on this client and tells the app.
        insecureApp.baseClient = client.newBuilder().ignoreAllSSLErrors().build()
    }

    private class PluginFile(val manifest: String?, val dexes: List<ByteArray>)

    private fun readPluginFile(pfd: ParcelFileDescriptor): PluginFile {
        var manifest: String? = null
        val dexes = mutableListOf<Pair<String, ByteArray>>()
        ZipInputStream(ParcelFileDescriptor.AutoCloseInputStream(pfd)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                if (name == "manifest.json") {
                    manifest = zip.readBytes().toString(Charsets.UTF_8)
                } else if (name.startsWith("classes") && name.endsWith(".dex") && !name.contains('/')) {
                    dexes.add(name to zip.readBytes())
                }
            }
        }
        // classes.dex, classes2.dex, ... in order
        val sorted = dexes.sortedBy { (name, _) ->
            name.removePrefix("classes").removeSuffix(".dex").toIntOrNull() ?: 1
        }.map { it.second }
        return PluginFile(manifest, sorted)
    }

    private fun loadPlugin(path: String, pfd: ParcelFileDescriptor): SandboxProtocol.LoadPluginResult {
        if (network == null) return SandboxProtocol.LoadPluginResult(error = "Sandbox has no network")
        val file = readPluginFile(pfd)
        val manifest = file.manifest?.let {
            SandboxProtocol.mapper.readValue(it, BasePlugin.Manifest::class.java)
        } ?: return SandboxProtocol.LoadPluginResult(error = "No manifest")
        // Extensions that ship their own resources use them for their settings screen, which
        // can't be shown from the sandbox anyway. Their providers don't need them, so load the
        // code without resources instead of refusing the whole extension. If the extension does
        // need its resources while loading, the error below says so.
        if (manifest.requiresResources) {
            Log.w(TAG, "${manifest.name} asks for its own resources; loading it without them")
        }
        val className = manifest.pluginClassName
            ?: return SandboxProtocol.LoadPluginResult(error = "No plugin class")
        if (file.dexes.isEmpty()) return SandboxProtocol.LoadPluginResult(error = "No code in extension")

        val buffers = file.dexes.map { ByteBuffer.wrap(it) }
        val loader = if (buffers.size > 1 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            InMemoryDexClassLoader(buffers.toTypedArray(), classLoader)
        } else {
            InMemoryDexClassLoader(buffers.first(), classLoader)
        }

        SandboxHostLink.log("Loading ${manifest.name} ($className)")
        val instance = loader.loadClass(className).getDeclaredConstructor().newInstance() as BasePlugin
        instance.filename = path
        try {
            if (instance is Plugin) instance.load(SandboxContext(this)) else instance.load()
        } catch (t: Throwable) {
            SandboxHostLink.log("${manifest.name} failed while loading: ${SandboxHostLink.describe(t)}")
            // Remove whatever it registered before failing, so no half-loaded provider stays
            safe { unloadProvidersOf(path) }
            val hint = if (manifest.requiresResources) " (it needs its own resources, which the sandbox can't give it yet)" else ""
            return SandboxProtocol.LoadPluginResult(error = "${t.javaClass.simpleName}: ${t.message}$hint")
        }
        loadedPlugins[path] = instance

        val apis = APIHolder.allProviders.filter { it.sourcePlugin == path }
            .map { SandboxProtocol.ApiInfo.from(it) }
        SandboxHostLink.log("Loaded ${manifest.name} with ${apis.size} providers")
        return SandboxProtocol.LoadPluginResult(apis = apis)
    }

    private fun unloadPlugin(path: String) {
        val plugin = loadedPlugins.remove(path) ?: return
        safe { plugin.beforeUnload() }
        unloadProvidersOf(path)
    }

    private fun unloadProvidersOf(path: String) {
        APIHolder.apis.filter { it.sourcePlugin == path }.forEach { APIHolder.removePluginMapping(it) }
        APIHolder.allProviders.withLock { APIHolder.allProviders.removeAll { it.sourcePlugin == path } }
        extractorApis.withLock { extractorApis.removeAll { it.sourcePlugin == path } }
    }

    private fun findApi(name: String): MainAPI? =
        APIHolder.allProviders.withLock { APIHolder.allProviders.firstOrNull { it.name == name } }

    /** Links may be of a class the extension made itself, which the app cannot read. Copy those
     * into a plain link. */
    private suspend fun plainLink(link: ExtractorLink): ExtractorLink {
        if (link.javaClass.classLoader == SandboxService::class.java.classLoader) return link
        return newExtractorLink(link.source, link.name, link.url, link.type) {
            referer = link.referer
            quality = link.quality
            headers = link.headers
            extractorData = link.extractorData
            audioTracks = link.audioTracks
        }
    }

    private suspend fun runCall(
        apiName: String,
        method: String,
        argsJson: String,
        callback: ISandboxCallback?,
    ): SandboxProtocol.CallResult {
        val api = findApi(apiName) ?: return SandboxProtocol.CallResult(error = "Unknown provider $apiName")
        val args = SandboxProtocol.read<SandboxProtocol.CallArgs>(argsJson)
        return when (method) {
            SandboxProtocol.METHOD_MAIN_PAGE -> SandboxProtocol.CallResult(
                home = api.getMainPage(args.page, args.request ?: return SandboxProtocol.CallResult(error = "No request"))
            )

            SandboxProtocol.METHOD_SEARCH -> {
                val result = api.search(args.query ?: "", args.page)
                SandboxProtocol.CallResult(
                    search = result?.let { SandboxProtocol.SearchResult(it.items, it.hasNext) }
                )
            }

            SandboxProtocol.METHOD_QUICK_SEARCH ->
                SandboxProtocol.CallResult(searchList = api.quickSearch(args.query ?: ""))

            SandboxProtocol.METHOD_LOAD -> SandboxProtocol.CallResult(load = api.load(args.url ?: ""))

            SandboxProtocol.METHOD_LOAD_LINKS -> {
                val found = api.loadLinks(
                    args.data ?: "",
                    args.isCasting,
                    subtitleCallback = { sub ->
                        safe {
                            callback?.onSubtitle(
                                SandboxProtocol.write(SandboxProtocol.SubtitleMessage(sub.lang, sub.url, sub.headers))
                            )
                        }
                    },
                    callback = { link ->
                        safe {
                            val plain = runBlocking { plainLink(link) }
                            callback?.onLink(SandboxProtocol.write(SandboxProtocol.LinkMessage(plain)))
                        }
                    }
                )
                SandboxProtocol.CallResult(bool = found)
            }

            SandboxProtocol.METHOD_VERIFIER -> {
                api.extractorVerifierJob(args.data)
                SandboxProtocol.CallResult(bool = true)
            }

            else -> SandboxProtocol.CallResult(error = "Unknown method $method")
        }
    }

    private val binder = object : ISandbox.Stub() {
        override fun setNetwork(network: INetwork?) {
            if (network != null) installNetwork(network)
        }

        override fun loadPlugin(pluginPath: String, file: ParcelFileDescriptor): String {
            val result = try {
                this@SandboxService.loadPlugin(pluginPath, file)
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to load $pluginPath", t)
                SandboxProtocol.LoadPluginResult(error = "${t.javaClass.simpleName}: ${t.message}")
            }
            return SandboxProtocol.write(result)
        }

        override fun unloadPlugin(pluginPath: String) {
            safe { this@SandboxService.unloadPlugin(pluginPath) }
        }

        override fun call(
            callId: String,
            apiName: String,
            method: String,
            argsJson: String,
            callback: ISandboxCallback?,
        ): ParcelFileDescriptor {
            val (read, write) = ParcelFileDescriptor.createPipe()
            val job = scope.launch {
                val result = try {
                    runCall(apiName, method, argsJson, callback)
                } catch (t: Throwable) {
                    SandboxProtocol.CallResult(error = "${t.javaClass.simpleName}: ${t.message}")
                }
                val json = try {
                    SandboxProtocol.write(result)
                } catch (t: Throwable) {
                    SandboxProtocol.write(SandboxProtocol.CallResult(error = "Could not send result: ${t.message}"))
                }
                safe {
                    ParcelFileDescriptor.AutoCloseOutputStream(write).use {
                        it.write(json.toByteArray(Charsets.UTF_8))
                    }
                }
            }
            calls[callId] = job
            job.invokeOnCompletion {
                calls.remove(callId)
                // If cancelled before writing, close the pipe so the app stops waiting
                safe { write.close() }
            }
            return read
        }

        override fun cancel(callId: String) {
            calls.remove(callId)?.cancel()
        }

        override fun setHost(host: ISandboxHost?) {
            SandboxHostLink.host = host
            // Errors that extensions swallow (inside ioSafe and similar) go to the app's log too
            com.lagradost.cloudstream3.mvvm.logErrorHook = { t ->
                SandboxHostLink.log("Error inside an extension: ${SandboxHostLink.describe(t)}")
            }
            SandboxHostLink.log(
                "Sandbox ready (Android ${Build.VERSION.SDK_INT}, uid ${android.os.Process.myUid()}, " +
                    "sandbox check ${SandboxProcess.isSandbox})"
            )
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder
}
