package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioEngineTest {
    @Test fun curatedStationsAllHaveValidHttpsUrlsAndUniqueIds() {
        assertTrue(RadioEngine.curatedStations.size >= 10)
        assertEquals(RadioEngine.curatedStations.size, RadioEngine.curatedStations.map { it.id }.toSet().size)
        for (st in RadioEngine.curatedStations) {
            assertTrue(st.streamUrl.startsWith("https://"))
            assertTrue(st.name.isNotBlank())
        }
    }

    @Test fun parsesAndExportsM3uAndPlsPlaylistsCleanly() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1,Groove Salad
            https://ice2.somafm.com/groovesalad-128-mp3
            #EXTINF:-1,Drone Zone
            https://ice2.somafm.com/dronezone-128-mp3
            https://ice2.somafm.com/groovesalad-128-mp3
        """.trimIndent()
        val parsed = RadioEngine.parseM3u(m3u)
        assertEquals(2, parsed.size)
        assertEquals("Groove Salad", parsed[0].name)
        assertEquals("Drone Zone", parsed[1].name)

        val exported = RadioEngine.exportM3u(parsed)
        val roundTrip = RadioEngine.parseM3u(exported)
        assertEquals(parsed.map { it.streamUrl }, roundTrip.map { it.streamUrl })

        val pls = """
            [playlist]
            File1=https://stream.nightride.fm/nightride.mp3
            Title1=Nightride FM
            File2=https://icecast.radiofrance.fr/fip-midfi.mp3
            Title2=FIP Paris
            NumberOfEntries=2
        """.trimIndent()
        val plsStations = RadioEngine.parsePls(pls)
        assertEquals(2, plsStations.size)
        assertEquals("Nightride FM", plsStations[0].name)
        assertEquals("FIP Paris", plsStations[1].name)
    }

    @Test fun parsesRadioBrowserDirectoryJsonAndEncodesStations() {
        val apiJson = """
            [
              {"name":"KEXP 90.3","url_resolved":"https://kexp.example/live.mp3","tags":"indie,alternative","countrycode":"US","bitrate":128},
              {"name":"Broken","url_resolved":"ftp://invalid.example/live","tags":"bad"}
            ]
        """.trimIndent()
        val found = RadioEngine.parseRadioBrowserJson(apiJson)
        assertEquals(1, found.size)
        assertEquals("KEXP 90.3", found[0].name)
        assertEquals("Indie", found[0].genre)
        assertEquals("US", found[0].country)
        assertEquals(128, found[0].bitrateKbps)

        val rt = RadioEngine.decodeStations(RadioEngine.encodeStations(found))
        assertEquals(found.first().streamUrl, rt.first().streamUrl)
        assertEquals(found.first().name, rt.first().name)
    }
}
