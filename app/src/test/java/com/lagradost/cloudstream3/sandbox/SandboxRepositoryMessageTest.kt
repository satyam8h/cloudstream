package com.lagradost.cloudstream3.sandbox

import org.junit.Assert.assertEquals
import org.junit.Test

/** A repository request from an extension reaches the app intact, minus unsafe addresses. */
class SandboxRepositoryMessageTest {
    @Test
    fun repositoryRoundTrip() {
        val sent = SandboxProtocol.RepositoryMessage(
            name = "Phisher Repo",
            url = "https://raw.githubusercontent.com/phisher98/CXXX/builds/CXXX.json",
            iconUrl = "https://example.com/icon.png",
        )
        val got = SandboxProtocol.readUntrusted<SandboxProtocol.RepositoryMessage>(SandboxProtocol.write(sent))
        assertEquals(sent, got)
    }

    @Test
    fun homeNetworkAddressIsWiped() {
        val sent = SandboxProtocol.RepositoryMessage(
            name = "Router",
            url = "http://192.168.1.1/repo.json",
            iconUrl = "file:///data/data/x",
        )
        val got = SandboxProtocol.readUntrusted<SandboxProtocol.RepositoryMessage>(SandboxProtocol.write(sent))
        assertEquals("", got.url)
        assertEquals("", got.iconUrl)
    }
}
