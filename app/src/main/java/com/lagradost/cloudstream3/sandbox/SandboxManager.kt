package com.lagradost.cloudstream3.sandbox

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.preference.PreferenceManager
import com.lagradost.cloudstream3.CloudStreamApp
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.ProviderType
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SearchResponseList
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.VPNStatus
import com.lagradost.cloudstream3.mvvm.logError
import com.lagradost.cloudstream3.mvvm.safe
import com.lagradost.cloudstream3.newSearchResponseList
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.utils.ExtractorLink
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Tells whether this process is the extension sandbox, which must skip normal app start-up */
object SandboxProcess {
    const val SUFFIX = ":ext_sandbox"

    /**
     * True inside the extension sandbox. The sandbox is an isolated process, and Android gives
     * every isolated process a user ID in a reserved range (99000 to 99999 within each user),
     * which is the most reliable sign. Reading the process name, as this used to do, returned
     * false inside the sandbox on real devices, so sandbox-only code never ran there.
     */
    val isSandbox: Boolean by lazy {
        isIsolatedUid(android.os.Process.myUid()) || processNameIsSandbox()
    }

    /** Android's isolated range: app ID 99000 to 99999 (uid modulo 100000) */
    fun isIsolatedUid(uid: Int): Boolean {
        val appId = uid % 100_000
        return appId in 99_000..99_999
    }

    private fun processNameIsSandbox(): Boolean = try {
        val name = if (android.os.Build.VERSION.SDK_INT >= 28) {
            android.app.Application.getProcessName()
        } else {
            File("/proc/self/cmdline").readText().trimEnd('\u0000')
        }
        name.endsWith(SUFFIX)
    } catch (t: Throwable) {
        false
    }
}

/**
 * App side. Starts the sandbox process, sends it extension files, and carries calls back and
 * forth. If the sandbox crashes, the next call starts a new one and reloads the extensions.
 */
object SandboxManager {
    private const val TAG = "SandboxManager"
    private const val CONNECT_TIMEOUT_MS = 15_000L

    /** Largest answer the app accepts from the sandbox */
    private const val MAX_RESULT_BYTES = 16 * 1024 * 1024

    /** Most video links and subtitles one call may hand over */
    private const val MAX_ITEMS_PER_CALL = 1000

    @Volatile
    private var sandbox: ISandbox? = null
    private var connection: ServiceConnection? = null
    private val connectLock = Mutex()
    private val network by lazy { SandboxNetwork() }
    private val host by lazy { SandboxHost() }
    private val reader = Executors.newCachedThreadPool()

    /** Extensions running in the sandbox: path to file, so they can be reloaded after a crash */
    private val loaded = ConcurrentHashMap<String, File>()

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O

    /**
     * On by default: Synka reads the user's own music and videos, and Android gives that
     * permission to the whole app. Only the sandbox keeps extension code away from those files.
     * A user who switched it off before keeps their choice.
     */
    fun isEnabled(context: Context): Boolean {
        if (!isSupported()) return false
        return PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(context.getString(R.string.sandbox_extensions_key), true)
    }

    /**
     * True when extension code can't read the phone's local media even if the app has the
     * media permission. False when extensions run inside the app (sandbox off, or Android 7
     * and older, where the sandbox can't run). Local media features must check this.
     */
    fun keepsExtensionsFromLocalMedia(context: Context): Boolean = isEnabled(context)

    private fun alive(s: ISandbox?): ISandbox? = s?.takeIf { it.asBinder().isBinderAlive }

    private fun dropConnection(context: Context) {
        sandbox = null
        connection?.let { safe { context.unbindService(it) } }
        connection = null
    }

    private suspend fun connect(): ISandbox {
        alive(sandbox)?.let { return it }
        return connectLock.withLock {
            alive(sandbox)?.let { return@withLock it }
            val context = CloudStreamApp.context?.applicationContext
                ?: throw IOException("App is not ready")
            dropConnection(context)

            val ready = CompletableDeferred<ISandbox>()
            val conn = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    if (service == null) return
                    ready.complete(ISandbox.Stub.asInterface(service))
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    Log.w(TAG, "Extension sandbox stopped")
                    SandboxDiagnostics.add("app", "Sandbox stopped or crashed")
                    if (connection === this) dropConnection(context)
                }

                override fun onBindingDied(name: ComponentName?) {
                    if (connection === this) dropConnection(context)
                }
            }
            connection = conn
            val bound = context.bindService(
                Intent(context, SandboxService::class.java),
                conn,
                Context.BIND_AUTO_CREATE
            )
            if (!bound) {
                dropConnection(context)
                throw IOException("Could not start the extension sandbox")
            }
            val fresh = try {
                withTimeout(CONNECT_TIMEOUT_MS) { ready.await() }
            } catch (t: Throwable) {
                dropConnection(context)
                throw t
            }
            fresh.setNetwork(network)
            try {
                fresh.setHost(host)
            } catch (t: Throwable) {
                SandboxDiagnostics.add("app", "Could not link the sandbox to the app: $t")
            }
            SandboxDiagnostics.add("app", "Sandbox started")
            sandbox = fresh

            // Coming back after a crash: start the extensions again
            for ((path, file) in loaded) {
                try {
                    val result = send(fresh, path, file)
                    if (result.error != null) Log.e(TAG, "Reload of $path failed: ${result.error}")
                } catch (t: Throwable) {
                    logError(t)
                }
            }
            fresh
        }
    }

    private fun readLimited(input: java.io.InputStream): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > MAX_RESULT_BYTES) throw IOException("Extension answer too large")
        }
        return out.toByteArray()
    }

    private fun send(s: ISandbox, path: String, file: File): SandboxProtocol.LoadPluginResult {
        val json = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            s.loadPlugin(path, pfd)
        }
        return SandboxProtocol.readUntrusted(json)
    }

    /** Loads an extension file into the sandbox. Its code never runs in the app. */
    suspend fun loadPlugin(file: File): SandboxProtocol.LoadPluginResult = withContext(Dispatchers.IO) {
        val path = file.absolutePath
        val result = send(connect(), path, file)
        if (result.error == null) loaded[path] = file
        result
    }

    fun unloadPlugin(path: String) {
        loaded.remove(path)
        safe { alive(sandbox)?.unloadPlugin(path) }
    }

    suspend fun call(
        apiName: String,
        method: String,
        args: SandboxProtocol.CallArgs,
        linkHandler: ((ExtractorLink) -> Unit)? = null,
        subtitleHandler: ((SubtitleFile) -> Unit)? = null,
    ): SandboxProtocol.CallResult = withContext(Dispatchers.IO) {
        val s = connect()
        val callId = UUID.randomUUID().toString()
        val items = java.util.concurrent.atomic.AtomicInteger(0)
        val callback = if (linkHandler == null && subtitleHandler == null) null else object : ISandboxCallback.Stub() {
            override fun onLink(json: String?) {
                if (json == null || linkHandler == null) return
                if (items.incrementAndGet() > MAX_ITEMS_PER_CALL) return
                try {
                    val link = SandboxProtocol.readUntrusted<SandboxProtocol.LinkMessage>(json).link
                    // Wiped because it pointed at the phone or home network
                    if (link.url.isBlank()) {
                        Log.w(TAG, "Dropped an unsafe link from $apiName")
                        return
                    }
                    linkHandler(link)
                } catch (t: Throwable) {
                    logError(t)
                }
            }

            override fun onSubtitle(json: String?) {
                if (json == null || subtitleHandler == null) return
                if (items.incrementAndGet() > MAX_ITEMS_PER_CALL) return
                try {
                    val message = SandboxProtocol.readUntrusted<SandboxProtocol.SubtitleMessage>(json)
                    if (message.url.isBlank()) {
                        Log.w(TAG, "Dropped an unsafe subtitle from $apiName")
                        return
                    }
                    val file = runBlocking {
                        newSubtitleFile(message.lang, message.url) { headers = message.headers }
                    }
                    subtitleHandler(file)
                } catch (t: Throwable) {
                    logError(t)
                }
            }
        }

        val pipe = s.call(callId, apiName, method, SandboxProtocol.write(args), callback)
            ?: throw IOException("Extension sandbox gave no answer")

        val text = suspendCancellableCoroutine<String> { cont ->
            cont.invokeOnCancellation { safe { s.cancel(callId) } }
            reader.execute {
                try {
                    val bytes = ParcelFileDescriptor.AutoCloseInputStream(pipe).use { readLimited(it) }
                    if (cont.isActive) cont.resume(bytes.toString(Charsets.UTF_8))
                } catch (t: Throwable) {
                    if (cont.isActive) cont.resumeWithException(t)
                }
            }
        }
        if (text.isEmpty()) throw IOException("Extension sandbox stopped during the call")
        val result = SandboxProtocol.readUntrusted<SandboxProtocol.CallResult>(text, ownerApi = apiName)
        result.error?.let { throw ErrorLoadingException(it) }
        result
    }
}

/** Stands in for a sandboxed extension in the app's list of installed plugins */
class SandboxedPlugin : BasePlugin() {
    override fun beforeUnload() {
        filename?.let { SandboxManager.unloadPlugin(it) }
    }
}

/**
 * Stands in for one provider that runs in the sandbox. The app talks to this like any other
 * provider; every call is sent to the sandbox and only plain data comes back.
 */
class SandboxedAPI(info: SandboxProtocol.ApiInfo) : MainAPI() {
    /** The name inside the sandbox, which stays the same even if the app renames the provider */
    private val remoteName = info.name

    private companion object {
        // The same ceiling the app uses for every provider (APIRepository: 4 x 2 minutes)
        const val MAX_TIMEOUT_MS = 480_000L
    }

    override var name = info.name
    override var mainUrl = info.mainUrl
    override var lang = info.lang
    override val supportedTypes: Set<TvType> = info.supportedTypes.toSet()
    override val hasMainPage = info.hasMainPage
    override val hasQuickSearch = info.hasQuickSearch
    override val mainPage = info.mainPage
    override val instantLinkLoading = info.instantLinkLoading
    override val hasChromecastSupport = info.hasChromecastSupport
    override val hasDownloadSupport = info.hasDownloadSupport
    override val usesWebView = info.usesWebView
    override val vpnStatus: VPNStatus = info.vpnStatus
    override val providerType: ProviderType = info.providerType
    override var sequentialMainPage = info.sequentialMainPage
    override var sequentialMainPageDelay = info.sequentialMainPageDelay
    override var sequentialMainPageScrollDelay = info.sequentialMainPageScrollDelay
    // Time limits are the extension's choice, but never more than 8 minutes, as without the sandbox
    override val loadLinksTimeoutMs = info.loadLinksTimeoutMs?.coerceIn(1_000L, MAX_TIMEOUT_MS)
    override val getMainPageTimeoutMs = info.getMainPageTimeoutMs?.coerceIn(1_000L, MAX_TIMEOUT_MS)
    override val searchTimeoutMs = info.searchTimeoutMs?.coerceIn(1_000L, MAX_TIMEOUT_MS)
    override val quickSearchTimeoutMs = info.quickSearchTimeoutMs?.coerceIn(1_000L, MAX_TIMEOUT_MS)
    override val loadTimeoutMs = info.loadTimeoutMs?.coerceIn(1_000L, MAX_TIMEOUT_MS)

    private suspend fun call(
        method: String,
        args: SandboxProtocol.CallArgs,
        onLink: ((ExtractorLink) -> Unit)? = null,
        onSubtitle: ((SubtitleFile) -> Unit)? = null,
    ) = SandboxManager.call(remoteName, method, args, onLink, onSubtitle)

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse? =
        call(SandboxProtocol.METHOD_MAIN_PAGE, SandboxProtocol.CallArgs(page = page, request = request)).home

    override suspend fun search(query: String, page: Int): SearchResponseList? =
        call(SandboxProtocol.METHOD_SEARCH, SandboxProtocol.CallArgs(query = query, page = page))
            .search?.let { newSearchResponseList(it.items, it.hasNext) }

    override suspend fun search(query: String): List<SearchResponse>? = search(query, 1)?.items

    override suspend fun quickSearch(query: String): List<SearchResponse>? =
        call(SandboxProtocol.METHOD_QUICK_SEARCH, SandboxProtocol.CallArgs(query = query)).searchList

    override suspend fun load(url: String): LoadResponse? =
        call(SandboxProtocol.METHOD_LOAD, SandboxProtocol.CallArgs(url = url)).load

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean = call(
        SandboxProtocol.METHOD_LOAD_LINKS,
        SandboxProtocol.CallArgs(data = data, isCasting = isCasting),
        onLink = callback,
        onSubtitle = subtitleCallback,
    ).bool ?: false

    override suspend fun extractorVerifierJob(extractorData: String?) {
        call(SandboxProtocol.METHOD_VERIFIER, SandboxProtocol.CallArgs(data = extractorData))
    }
}
