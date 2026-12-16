package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPOutputStream

class CommunityResponseCacheTest {
    @Test fun freshnessAndStaleWindowsEnforceBoundaries() {
        val now = 1_000_000L
        assertTrue(CommunityCacheLogic.isFresh(cachedAtMs = now - 5_000L, ttlMs = 15_000L, nowMs = now))
        assertTrue(CommunityCacheLogic.isFresh(cachedAtMs = now - 15_000L, ttlMs = 15_000L, nowMs = now))
        assertFalse(CommunityCacheLogic.isFresh(cachedAtMs = now - 15_001L, ttlMs = 15_000L, nowMs = now))
        assertFalse(CommunityCacheLogic.isFresh(cachedAtMs = 0L, ttlMs = 15_000L, nowMs = now))
        assertFalse(CommunityCacheLogic.isFresh(cachedAtMs = now + 100L, ttlMs = 15_000L, nowMs = now))

        assertTrue(CommunityCacheLogic.isUsableStale(cachedAtMs = now - 10L * 60_000L, nowMs = now))
        assertFalse(CommunityCacheLogic.isUsableStale(cachedAtMs = now - 31L * 60_000L, nowMs = now))
    }

    @Test fun cacheKeyIsDeterministicNormalizedAndDistinct() {
        val a = CommunityCacheLogic.cacheKey("http://127.0.0.1:18766/inkframe/feed?sort=new")
        val b = CommunityCacheLogic.cacheKey("  http://127.0.0.1:18766/inkframe/feed?sort=new  ")
        val c = CommunityCacheLogic.cacheKey("http://127.0.0.1:18766/inkframe/feed?sort=hot")
        assertEquals(32, a.length)
        assertEquals(a, b)
        assertNotEquals(a, c)
    }

    @Test fun loopbackHostAllowsOnlyLocalhostAndRejectsRemoteHosts() {
        assertTrue(CommunityCacheLogic.isLoopbackHost("127.0.0.1"))
        assertTrue(CommunityCacheLogic.isLoopbackHost("localhost"))
        assertTrue(CommunityCacheLogic.isLoopbackHost("LOCALHOST"))
        assertFalse(CommunityCacheLogic.isLoopbackHost("192.168.1.5"))
        assertFalse(CommunityCacheLogic.isLoopbackHost("community.example"))
        assertFalse(CommunityCacheLogic.isLoopbackHost("127.0.0.1.evil.example"))
        assertFalse(CommunityCacheLogic.isLoopbackHost(null))
        assertFalse(CommunityCacheLogic.isLoopbackHost(""))
    }

    @Test fun decodesPlainAndGzipStreamsAndEnforcesSizeLimit() {
        val payload = """{"version":1,"posts":[{"id":1,"title":"Reading Notes — Inkframe"}]}"""
        val plain = CommunityCacheLogic.decodeResponseStream(
            ByteArrayInputStream(payload.toByteArray(StandardCharsets.UTF_8)),
            contentEncoding = null,
        )
        assertEquals(payload, plain)

        val gzOut = ByteArrayOutputStream()
        GZIPOutputStream(gzOut).use { it.write(payload.toByteArray(StandardCharsets.UTF_8)) }
        val decodedGzip = CommunityCacheLogic.decodeResponseStream(
            ByteArrayInputStream(gzOut.toByteArray()),
            contentEncoding = "gzip",
        )
        assertEquals(payload, decodedGzip)

        assertThrows(IllegalStateException::class.java) {
            CommunityCacheLogic.decodeResponseStream(
                ByteArrayInputStream("x".repeat(2048).toByteArray(StandardCharsets.UTF_8)),
                contentEncoding = null,
                maxBytes = 512,
            )
        }
    }

    @Test fun communityLinksAllowLoopbackDevServerWhileBlockingRemoteHttp() {
        val dev = CommunityLinks.site("http://127.0.0.1:18766")
        assertEquals("http://127.0.0.1:18766/inkframe/feed", CommunityLinks.feed(dev).toASCIIString())
        assertTrue(CommunityLinks.sameOrigin(URI("http://127.0.0.1:18766/s/comics"), dev))
        assertFalse(CommunityLinks.sameOrigin(URI("http://127.0.0.1:9999/s/comics"), dev))
        assertFalse(CommunityLinks.sameOrigin(URI("https://127.0.0.1:18766/s/comics"), dev))

        assertEquals("localhost", CommunityLinks.site("http://localhost:18766").host)
        assertEquals("http://127.0.0.1:18766", CommunityLinks.site("127.0.0.1:18766").toASCIIString())
        assertEquals("http://localhost:18766", CommunityLinks.site("localhost:18766").toASCIIString())
        assertThrows(IllegalArgumentException::class.java) { CommunityLinks.site("http://example.com") }
        assertThrows(IllegalArgumentException::class.java) { CommunityLinks.site("http://192.168.1.10:18766") }
    }

    @Test fun homeStatusRibbonDetectsLiveFocusTimer() {
        val future = System.currentTimeMillis() + 60_000L
        val active = HomeStatusRibbon(activeFocusPhaseLabel = "Deep Focus", activeFocusEndAtMs = future)
        assertTrue(active.hasLiveFocusTimer)

        val expired = HomeStatusRibbon(activeFocusPhaseLabel = "Deep Focus", activeFocusEndAtMs = System.currentTimeMillis() - 1_000L)
        assertFalse(expired.hasLiveFocusTimer)

        val empty = HomeStatusRibbon(activeFocusPhaseLabel = "", activeFocusEndAtMs = future)
        assertFalse(empty.hasLiveFocusTimer)
    }
}
