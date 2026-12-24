package dev.inkframe

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayStoreEditionTest {

    @After
    fun resetEditionOverride() {
        AppEdition.playStoreOverride = null
    }

    @Test
    fun playStoreEditionDisablesAllOnlineStoreAndCompetitionFeatures() {
        AppEdition.playStoreOverride = true
        assertTrue(AppEdition.isPlayStore)
        assertFalse(AppEdition.showCommunity)
        assertFalse(AppEdition.showAuthGate)
        assertFalse(AppEdition.showBookstore)
        assertFalse(AppEdition.showSharedLibrary)
        assertFalse(AppEdition.showCompetition)
        assertFalse(AppEdition.showMembership)
        assertFalse(AppEdition.showCloudSync)
        assertTrue(AppEdition.showSupportPage)
    }

    @Test
    fun studioEditionPreservesFullFeatureSet() {
        AppEdition.playStoreOverride = false
        assertFalse(AppEdition.isPlayStore)
        assertTrue(AppEdition.showCommunity)
        assertTrue(AppEdition.showAuthGate)
        assertTrue(AppEdition.showBookstore)
        assertTrue(AppEdition.showSharedLibrary)
        assertTrue(AppEdition.showCompetition)
        assertTrue(AppEdition.showMembership)
        assertTrue(AppEdition.showCloudSync)
        assertFalse(AppEdition.showSupportPage)
    }

    @Test
    fun supportCopyUsesMaintenanceFramingAndNoDonationLanguage() {
        val allText = buildString {
            appendLine(SupportPolicyCopy.title)
            appendLine(SupportPolicyCopy.subtitle)
            SupportPolicyCopy.principles.forEach { (h, b) ->
                appendLine(h)
                appendLine(b)
            }
            SupportPolicyCopy.tiers.forEach { (t, d) ->
                appendLine(t)
                appendLine(d)
            }
            appendLine(SupportPolicyCopy.disclosure)
        }.lowercase()

        assertTrue("Expected maintenance framing", allText.contains("maintenance"))
        assertTrue("Expected support framing", allText.contains("support"))
        assertTrue("Expected offline guarantee", allText.contains("offline"))
        assertTrue("Expected zero unlocked perks disclosure", allText.contains("does not unlock any features"))
        assertFalse("Must not use charity 'donate' wording", allText.contains("donate"))
        assertFalse("Must not use charity 'donation' wording", allText.contains("donation"))
    }

    @Test
    fun configuredLegalAndSupportUrlsUseHttps() {
        assertTrue(
            "PRIVACY_POLICY_URL must be HTTPS",
            BuildConfig.PRIVACY_POLICY_URL.startsWith("https://"),
        )
        assertTrue(
            "SUPPORT_URL must be HTTPS",
            BuildConfig.SUPPORT_URL.startsWith("https://"),
        )
    }
}
