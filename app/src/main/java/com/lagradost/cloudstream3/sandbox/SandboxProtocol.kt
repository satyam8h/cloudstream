package com.lagradost.cloudstream3.sandbox

import com.fasterxml.jackson.annotation.JsonTypeInfo
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.databind.json.JsonMapper
import com.fasterxml.jackson.databind.jsontype.BasicPolymorphicTypeValidator
import com.fasterxml.jackson.module.kotlin.kotlinModule
import com.fasterxml.jackson.module.kotlin.jacksonTypeRef
import com.fasterxml.jackson.module.kotlin.readValue
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageData
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.ProviderType
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.VPNStatus
import com.lagradost.cloudstream3.utils.ExtractorLink

/**
 * Shared by the app and the sandbox: the messages that cross between the two processes.
 *
 * Everything is plain data (JSON). No code, objects or callbacks from an extension ever reach
 * the app process. Polymorphic types (search results, load results, links) carry their class
 * name, and only classes from the app's own package are accepted when reading them back.
 */
object SandboxProtocol {
    const val METHOD_MAIN_PAGE = "mainPage"
    const val METHOD_SEARCH = "search"
    const val METHOD_QUICK_SEARCH = "quickSearch"
    const val METHOD_LOAD = "load"
    const val METHOD_LOAD_LINKS = "loadLinks"
    const val METHOD_VERIFIER = "extractorVerifierJob"

    // Network request and response keys
    const val NET_URL = "url"
    const val NET_METHOD = "method"
    const val NET_HEADER_NAMES = "headerNames"
    const val NET_HEADER_VALUES = "headerValues"
    const val NET_BODY = "body"
    const val NET_CONTENT_TYPE = "contentType"
    const val NET_CODE = "code"
    const val NET_MESSAGE = "message"
    const val NET_PROTOCOL = "protocol"
    const val NET_FINAL_URL = "finalUrl"
    const val NET_BODY_PIPE = "bodyPipe"
    const val NET_CONTENT_LENGTH = "contentLength"
    const val NET_ERROR = "error"
    const val NET_ERROR_KIND = "errorKind"

    // How the extension asked for the request to be made (its own client settings)
    const val NET_FOLLOW_REDIRECTS = "followRedirects"
    const val NET_FOLLOW_SSL_REDIRECTS = "followSslRedirects"
    const val NET_IGNORE_SSL = "ignoreSsl"
    const val NET_CONNECT_TIMEOUT_MS = "connectTimeoutMs"
    const val NET_READ_TIMEOUT_MS = "readTimeoutMs"
    const val NET_WRITE_TIMEOUT_MS = "writeTimeoutMs"
    const val NET_CALL_TIMEOUT_MS = "callTimeoutMs"

    /** Largest request body an extension may send (form posts, json), 4 MB */
    const val MAX_REQUEST_BODY = 4 * 1024 * 1024

    val ALLOWED_TYPES: Set<String> = setOf(
        "com.lagradost.cloudstream3.AnimeSearchResponse",
        "com.lagradost.cloudstream3.TorrentSearchResponse",
        "com.lagradost.cloudstream3.MovieSearchResponse",
        "com.lagradost.cloudstream3.LiveSearchResponse",
        "com.lagradost.cloudstream3.TvSeriesSearchResponse",
        "com.lagradost.cloudstream3.TorrentLoadResponse",
        "com.lagradost.cloudstream3.AnimeLoadResponse",
        "com.lagradost.cloudstream3.LiveStreamLoadResponse",
        "com.lagradost.cloudstream3.MovieLoadResponse",
        "com.lagradost.cloudstream3.TvSeriesLoadResponse",
        "com.lagradost.cloudstream3.utils.ExtractorLink",
        "com.lagradost.cloudstream3.utils.ExtractorLinkPlayList",
        "com.lagradost.cloudstream3.utils.DrmExtractorLink",
    )

    @JsonTypeInfo(use = JsonTypeInfo.Id.CLASS, include = JsonTypeInfo.As.PROPERTY, property = "@sbx")
    interface PolyMixin

    val mapper: JsonMapper = JsonMapper.builder()
        .addModule(kotlinModule())
        // Only the exact result types an extension normally returns may be created from a type
        // name in the JSON. App-internal types (resume-watching cards, library items...) can't.
        .polymorphicTypeValidator(
            BasicPolymorphicTypeValidator.builder()
                .allowIfSubType(
                    java.util.regex.Pattern.compile(
                        ALLOWED_TYPES.joinToString("|") { java.util.regex.Pattern.quote(it) }
                    )
                )
                .build()
        )
        .addMixIn(SearchResponse::class.java, PolyMixin::class.java)
        .addMixIn(LoadResponse::class.java, PolyMixin::class.java)
        .addMixIn(ExtractorLink::class.java, PolyMixin::class.java)
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        .configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false)
        .build()

    fun write(value: Any): String = mapper.writeValueAsString(value)
    inline fun <reified T> read(json: String): T = mapper.readValue(json)

    /**
     * Reads a message that came from the sandbox. Any address in it that points at this phone or
     * the home network, or is a file, content or intent address, is wiped first.
     */
    inline fun <reified T> readUntrusted(json: String, ownerApi: String? = null): T {
        val tree = mapper.readTree(json)
        LocalNetworkGuard.sanitize(tree)
        // Results always belong to the extension that made them, whatever they claim
        if (ownerApi != null) setOwner(tree, ownerApi)
        return mapper.readerFor(jacksonTypeRef<T>()).readValue(tree)
    }

    fun setOwner(node: com.fasterxml.jackson.databind.JsonNode, owner: String) {
        if (node is com.fasterxml.jackson.databind.node.ObjectNode) {
            if (node.has("apiName")) node.put("apiName", owner)
        }
        node.forEach { setOwner(it, owner) }
    }

    /** What the app needs to know about an extension to show it, without running its code */
    data class ApiInfo(
        val name: String,
        val mainUrl: String,
        val lang: String,
        val supportedTypes: List<TvType>,
        val hasMainPage: Boolean,
        val hasQuickSearch: Boolean,
        val mainPage: List<MainPageData>,
        val instantLinkLoading: Boolean,
        val hasChromecastSupport: Boolean,
        val hasDownloadSupport: Boolean,
        val usesWebView: Boolean,
        val vpnStatus: VPNStatus,
        val providerType: ProviderType,
        val sequentialMainPage: Boolean,
        val sequentialMainPageDelay: Long,
        val sequentialMainPageScrollDelay: Long,
        val loadLinksTimeoutMs: Long?,
        val getMainPageTimeoutMs: Long?,
        val searchTimeoutMs: Long?,
        val quickSearchTimeoutMs: Long?,
        val loadTimeoutMs: Long?,
    ) {
        companion object {
            fun from(api: MainAPI) = ApiInfo(
                name = api.name,
                mainUrl = api.mainUrl,
                lang = api.lang,
                supportedTypes = api.supportedTypes.toList(),
                hasMainPage = api.hasMainPage,
                hasQuickSearch = api.hasQuickSearch,
                mainPage = api.mainPage,
                instantLinkLoading = api.instantLinkLoading,
                hasChromecastSupport = api.hasChromecastSupport,
                hasDownloadSupport = api.hasDownloadSupport,
                usesWebView = api.usesWebView,
                vpnStatus = api.vpnStatus,
                providerType = api.providerType,
                sequentialMainPage = api.sequentialMainPage,
                sequentialMainPageDelay = api.sequentialMainPageDelay,
                sequentialMainPageScrollDelay = api.sequentialMainPageScrollDelay,
                loadLinksTimeoutMs = api.loadLinksTimeoutMs,
                getMainPageTimeoutMs = api.getMainPageTimeoutMs,
                searchTimeoutMs = api.searchTimeoutMs,
                quickSearchTimeoutMs = api.quickSearchTimeoutMs,
                loadTimeoutMs = api.loadTimeoutMs,
            )
        }
    }

    data class LoadPluginResult(
        val apis: List<ApiInfo> = emptyList(),
        val error: String? = null,
    )

    data class CallArgs(
        val page: Int = 1,
        val request: MainPageRequest? = null,
        val query: String? = null,
        val url: String? = null,
        val data: String? = null,
        val isCasting: Boolean = false,
    )

    data class SearchResult(
        val items: List<SearchResponse>,
        val hasNext: Boolean,
    )

    /** The answer to one call. Exactly one field is set, or error. */
    data class CallResult(
        val error: String? = null,
        val home: HomePageResponse? = null,
        val search: SearchResult? = null,
        val searchList: List<SearchResponse>? = null,
        val load: LoadResponse? = null,
        val bool: Boolean? = null,
    )

    data class LinkMessage(val link: ExtractorLink)

    /** An extension asking the app to add a repository */
    data class RepositoryMessage(
        val name: String? = null,
        val url: String = "",
        val iconUrl: String? = null,
    )

    data class SubtitleMessage(
        val lang: String,
        val url: String,
        val headers: Map<String, String>?,
    )
}
