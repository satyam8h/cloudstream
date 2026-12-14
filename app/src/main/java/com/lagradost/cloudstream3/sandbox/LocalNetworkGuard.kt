package com.lagradost.cloudstream3.sandbox

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.databind.node.TextNode
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.net.UnknownHostException

/**
 * Keeps extensions away from this phone and the home network (router, TV, NAS, other devices).
 *
 * Used in three places:
 * - The sandbox's own web requests (SandboxNetwork).
 * - Everything an extension hands back (video links, subtitles, posters): addresses that point
 *   at this phone or the home network are wiped before the app ever uses them.
 * - The app's own connections while the sandbox is on: a web address whose name secretly points
 *   at the home network (DNS rebinding) is refused. Addresses written as numbers, such as the
 *   built-in torrent player's 127.0.0.1, are not affected by this part.
 */
object LocalNetworkGuard {
    private val ipv4Literal = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

    /** Odd number-only host forms (2130706433, 0x7f.1, 0177.0.0.1) that some systems read as IPs */
    private val numericHost = Regex("^(0x[0-9a-f]+|\\d+)(\\.(0x[0-9a-f]+|\\d+))*$")

    /** Address kinds an extension may never hand to the app */
    private val blockedSchemes = setOf(
        "file", "content", "android.resource", "intent", "android-app", "javascript",
        "jar", "ftp", "smb", "nfs", "chrome", "about", "vbscript",
    )

    fun isLocalNetwork(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress
        ) return true
        val b = address.address
        if (b.size == 4) {
            val first = b[0].toInt() and 0xff
            val second = b[1].toInt() and 0xff
            if (first == 0) return true
            if (first == 10) return true
            if (first == 100 && second in 64..127) return true // carrier-grade NAT
            if (first == 169 && second == 254) return true
            if (first == 172 && second in 16..31) return true
            if (first == 192 && second == 168) return true
            if (first == 198 && (second == 18 || second == 19)) return true // benchmarking
            if (first >= 224) return true
        } else if (b.size == 16) {
            val first = b[0].toInt() and 0xff
            val second = b[1].toInt() and 0xff
            if ((first and 0xfe) == 0xfc) return true // unique local
            if (first == 0xfe && (second and 0xc0) == 0x80) return true // link local
            if (first == 0xfe && (second and 0xc0) == 0xc0) return true // old site local
            val zeroPrefix = (0 until 10).all { b[it] == 0.toByte() }
            val mapped = zeroPrefix && b[10] == 0xff.toByte() && b[11] == 0xff.toByte()
            val compat = zeroPrefix && b[10] == 0.toByte() && b[11] == 0.toByte()
            if (mapped || compat) return isLocalNetwork(InetAddress.getByAddress(b.copyOfRange(12, 16)))
            // NAT64 (64:ff9b::/96 and the local-use 64:ff9b:1::/48) wraps an IPv4 address too
            if (first == 0x00 && second == 0x64 && b[2] == 0xff.toByte() && b[3] == 0x9b.toByte()) {
                if (b[4] == 0.toByte() && b[5] == 1.toByte()) return true
                return isLocalNetwork(InetAddress.getByAddress(b.copyOfRange(12, 16)))
            }
            // 6to4 (2002::/16) carries an IPv4 address in bytes 2..5
            if (first == 0x20 && second == 0x02) {
                return isLocalNetwork(InetAddress.getByAddress(b.copyOfRange(2, 6)))
            }
        }
        return isOnOwnNetwork(address)
    }

    @Volatile
    private var ownPrefixes: List<Pair<ByteArray, Int>> = emptyList()

    @Volatile
    private var ownPrefixesAt = 0L

    /**
     * True when the address is on the same network as this phone. With IPv6, home devices often
     * have public addresses, so the private ranges above aren't enough to cover them.
     */
    private fun isOnOwnNetwork(address: InetAddress): Boolean {
        val now = System.currentTimeMillis()
        if (now - ownPrefixesAt > 30_000L) {
            ownPrefixes = try {
                NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().flatMap { nif ->
                    nif.interfaceAddresses.mapNotNull { ia ->
                        val a = ia.address ?: return@mapNotNull null
                        a.address to ia.networkPrefixLength.toInt()
                    }
                }
            } catch (t: Throwable) {
                emptyList()
            }
            ownPrefixesAt = now
        }
        val target = address.address
        return ownPrefixes.any { (bytes, length) ->
            bytes.size == target.size && length in 1..(bytes.size * 8) && samePrefix(bytes, target, length)
        }
    }

    private fun samePrefix(a: ByteArray, b: ByteArray, bits: Int): Boolean {
        var left = bits
        var i = 0
        while (left > 0) {
            val mask = if (left >= 8) 0xff else (0xff shl (8 - left)) and 0xff
            if ((a[i].toInt() and mask) != (b[i].toInt() and mask)) return false
            left -= 8
            i++
        }
        return true
    }

    fun isBlockedHost(host: String): Boolean {
        val lower = host.lowercase().trim().trimEnd('.').removePrefix("[").removeSuffix("]")
        if (lower.isEmpty()) return true
        if (lower == "localhost" || lower.endsWith(".localhost") || lower.endsWith(".local") ||
            lower.endsWith(".lan") || lower.endsWith(".home.arpa") || lower.endsWith(".internal")
        ) return true
        // IP written directly in the address: check it without any lookup
        if (ipv4Literal.matches(lower) || lower.contains(':')) {
            return try {
                isLocalNetwork(InetAddress.getByName(lower))
            } catch (e: Exception) {
                true
            }
        }
        // Number tricks are never a real website name
        if (numericHost.matches(lower)) return true
        return false
    }

    /**
     * True for an address an extension must not hand to the app: a blocked kind (file, content,
     * intent...) or a web address pointing at this phone or the home network.
     */
    fun isUnsafeUrl(value: String): Boolean {
        val text = value.trim()
        val colon = text.indexOf(':')
        if (colon <= 0 || colon > 20) return false
        val scheme = text.substring(0, colon).lowercase()
        if (!scheme.all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }) return false
        if (scheme in blockedSchemes) return true
        if (scheme == "http" || scheme == "https") {
            // Backslashes are read as slashes by some loaders
            val url = text.replace('\\', '/').toHttpUrlOrNull() ?: return true
            return isBlockedHost(url.host)
        }
        // ws and wss go to a host too
        if (scheme == "ws" || scheme == "wss") {
            val url = ("http" + text.substring(scheme.length - 2).replace('\\', '/')).toHttpUrlOrNull()
                ?: return true
            return isBlockedHost(url.host)
        }
        return false
    }

    /** Wipes every unsafe address anywhere in a message from the sandbox */
    fun sanitize(node: JsonNode): Int {
        var removed = 0
        when (node) {
            is ObjectNode -> {
                val fields = node.fields().asSequence().toList()
                for ((key, child) in fields) {
                    if (child is TextNode) {
                        if (isUnsafeUrl(child.textValue())) {
                            node.set<JsonNode>(key, TextNode(""))
                            removed++
                        }
                    } else {
                        removed += sanitize(child)
                    }
                }
            }

            is ArrayNode -> {
                for (i in 0 until node.size()) {
                    val child = node.get(i)
                    if (child is TextNode) {
                        if (isUnsafeUrl(child.textValue())) {
                            node.set(i, TextNode(""))
                            removed++
                        }
                    } else {
                        removed += sanitize(child)
                    }
                }
            }

            else -> Unit
        }
        return removed
    }

    /** DNS that drops answers pointing at the home network */
    fun dns(base: Dns): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            if (isBlockedHost(hostname)) throw UnknownHostException("$hostname is on the local network")
            val all = base.lookup(hostname)
            val safe = all.filterNot { isLocalNetwork(it) }
            if (safe.isEmpty()) throw UnknownHostException("$hostname is on the local network")
            return safe
        }
    }

    /** Checks every hop, redirects included, right before data is sent */
    val networkInterceptor = Interceptor { chain ->
        val url = chain.request().url
        if (isBlockedHost(url.host)) throw IOException("Blocked local address ${url.host}")
        val route = chain.connection()?.route()
        val address = route?.socketAddress?.address
        if (route?.proxy?.type() == Proxy.Type.DIRECT && address != null && isLocalNetwork(address)) {
            throw IOException("Blocked local address ${url.host}")
        }
        chain.proceed(chain.request())
    }

    /**
     * For the app's own connections while the sandbox is on. Names that resolve into the home
     * network are refused; numeric addresses (the app's own torrent server) still work.
     */
    fun guardAppClient(client: OkHttpClient): OkHttpClient =
        client.newBuilder()
            .dns(dns(client.dns))
            .addNetworkInterceptor(appInterceptor)
            .build()

    /** Port of the app's own torrent server on this phone, the one local address the app needs */
    @Volatile
    var allowedLoopbackPort: Int = -1

    private fun isOwnTorrentServer(host: String, port: Int): Boolean =
        allowedLoopbackPort > 0 && port == allowedLoopbackPort && host == "127.0.0.1"

    /** Same as networkInterceptor, except the app's own torrent server is allowed */
    private val appInterceptor = Interceptor { chain ->
        val url = chain.request().url
        if (!isOwnTorrentServer(url.host, url.port)) {
            if (isBlockedHost(url.host)) throw IOException("Blocked local address ${url.host}")
            val route = chain.connection()?.route()
            val address = route?.socketAddress?.address
            if (route?.proxy?.type() == Proxy.Type.DIRECT && address != null && isLocalNetwork(address)) {
                throw IOException("Blocked local address ${url.host}")
            }
        }
        chain.proceed(chain.request())
    }
}
