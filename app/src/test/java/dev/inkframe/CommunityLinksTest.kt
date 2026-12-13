package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CommunityLinksTest {
    @Test fun accountRoutesStayInsideTheConfiguredInstallation() {
        val site = CommunityLinks.site("https://community.example/install/")
        assertEquals("https://community.example/install/user/account/delete", CommunityLinks.deleteAccount(site).toASCIIString())
        assertEquals("https://community.example/install/user/account/edit-settings", CommunityLinks.account(site).toASCIIString())
        assertEquals("https://community.example/install/notification/user", CommunityLinks.notificationSettings(site).toASCIIString())
    }

    @Test fun bundledCommunityAppliesOnlyWithoutAnExplicitSetting() {
        val hosted = "https://community.example/inkframe"
        assertEquals(hosted, CommunityLinks.configuredSite(null, hosted)?.toASCIIString())
        assertEquals("https://custom.example", CommunityLinks.configuredSite("https://custom.example", hosted)?.toASCIIString())
        assertEquals(null, CommunityLinks.configuredSite("", hosted))
        assertEquals(null, CommunityLinks.configuredSite(null, ""))
        assertEquals(null, CommunityLinks.configuredSite("http://invalid.example", hosted))
    }

    @Test fun clubShortcutMayUseExplicitDefaultPortAndAHostedSubdirectory() {
        val origin = CommunityLinks.site(" https://clubs.example/inkframe ")
        val club = CommunityLinks.club("https://clubs.example:443/inkframe/s/comics/", origin)
        assertEquals("/inkframe/s/comics/", club.path)
    }

    @Test fun acceptsPrettyAndClassicHumHubPostLinks() {
        val origin = CommunityLinks.site("https://clubs.example/inkframe")
        for (path in listOf("/inkframe/content/perma/?id=6", "/inkframe/index.php?r=content%2Fperma&id=6")) {
            val address = "https://clubs.example$path"
            assertEquals(address, CommunityLinks.club(address, origin).toASCIIString())
        }
    }

    @Test fun opensTheHumHubDirectoryForRootSubdirectoryAndClassicInstalls() {
        val routes = mapOf(
            "https://clubs.example" to "https://clubs.example/space/spaces",
            "https://clubs.example:8443/my%20club/" to "https://clubs.example:8443/my%20club/space/spaces",
            "https://clubs.example/inkframe/index.php" to "https://clubs.example/inkframe/index.php?r=space%2Fspaces",
        )
        routes.forEach { (address, expected) ->
            assertEquals(expected, CommunityLinks.directory(CommunityLinks.site(address)).toASCIIString())
        }
    }

    @Test fun opensPeopleInTheConnectedInstallation() {
        val origin = CommunityLinks.site("https://clubs.example/inkframe/")
        assertEquals("https://clubs.example/inkframe/user/people", CommunityLinks.people(origin).toASCIIString())
    }

    @Test fun attachmentRoutesStayOnTheConfiguredInstallation() {
        val pretty = CommunityLinks.site("https://clubs.example/inkframe/")
        val classic = CommunityLinks.site("https://clubs.example:8443/inkframe/index.php")
        assertEquals("https://clubs.example/inkframe/inkframe/discussion/attachment?id=12&file=15",
            CommunityLinks.attachment(pretty, 12, 15).toASCIIString())
        assertEquals("https://clubs.example:8443/inkframe/index.php?r=inkframe%2Fdiscussion%2Fattachment&id=12&file=15",
            CommunityLinks.attachment(classic, 12, 15).toASCIIString())
        assertThrows(IllegalArgumentException::class.java) { CommunityLinks.attachment(pretty, 12, 0) }
    }

    @Test fun refusesCredentialsNonHttpsAndOtherOrigins() {
        val origin = CommunityLinks.site("https://clubs.example")
        for (link in listOf(
            "https://unrelated.example/s/comics",
            "https://clubs.example:8443/s/comics",
            "https://user:token@clubs.example/s/comics",
            "https://clubs.example/s/comics?invite=secret",
            "http://clubs.example/s/comics",
            "javascript:alert(1)",
        )) {
            assertThrows(IllegalArgumentException::class.java) { CommunityLinks.club(link, origin) }
        }
    }
}
