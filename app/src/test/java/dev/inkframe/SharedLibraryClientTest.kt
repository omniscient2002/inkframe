package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SharedLibraryClientTest {
    @Test fun pinsRequestsToAnExplicitHttpsOrigin() {
        assertEquals("https://library.example", SharedLibraryClient.validateOrigin(" https://library.example/ "))
        assertEquals("https://library.example:8443", SharedLibraryClient.validateOrigin("https://library.example:8443"))
        for (url in listOf(
            "http://library.example",
            "https://library.example@unrelated.example",
            "https://library.example/redirect",
            "https://library.example?destination=unrelated.example",
            "https://library.example#fragment",
            "https://library.example:65536",
        )) {
            assertThrows(IllegalArgumentException::class.java) { SharedLibraryClient.validateOrigin(url) }
        }
    }
    @Test fun appendsOnlyAnExactRangeForTheExpectedVersion() {
        val tag = "current"
        assertEquals(50L, SharedLibraryClient.resumeOffset(206, "bytes 50-99/100", tag, tag, 50, 100))
        assertEquals(0L, SharedLibraryClient.resumeOffset(200, null, "other", tag, 50, 100))
        for ((range, etag) in listOf("bytes 49-99/100" to tag, "bytes 50-98/100" to tag,
            "bytes 50-99/100" to "other")
        ) {
            assertThrows(java.io.IOException::class.java) {
                SharedLibraryClient.resumeOffset(206, range, etag, tag, 50, 100)
            }
        }
    }
}
