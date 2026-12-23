package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class InkRewardsEngineTest {
    @Test
    fun ranksProgressMonotonicallyAcrossAllTenTiers() {
        assertEquals(10, InkRewardsEngine.ranks.size)
        for (i in 1 until InkRewardsEngine.ranks.size) {
            assertTrue(InkRewardsEngine.ranks[i].minXp > InkRewardsEngine.ranks[i - 1].minXp)
        }
        val lv1 = InkRewardsEngine.rankForXp(0)
        assertEquals(1, lv1.current.level)
        assertEquals("Novice Reader", lv1.current.title)
        assertEquals(150, lv1.xpForNext)

        val lv3 = InkRewardsEngine.rankForXp(500)
        assertEquals(3, lv3.current.level)
        assertEquals("Ink Apprentice", lv3.current.title)
        assertEquals(300, lv3.xpForNext)
        assertEquals(25, lv3.progressPercent)

        val maxRank = InkRewardsEngine.rankForXp(12000)
        assertEquals(10, maxRank.current.level)
        assertEquals("Inkframe Luminary", maxRank.current.title)
        assertNull(maxRank.next)
        assertEquals(100, maxRank.progressPercent)
    }

    @Test
    fun evaluatesTwentyOneTieredAndSecretAchievementsAccurately() {
        val fresh = InkRewardsEngine.evaluateAchievements(
            libraryCount = 0, finishedComics = 0, finishedBooks = 0, finishedAudiobooks = 0,
            ratedCount = 0, completedThisYear = 0, yearlyGoal = 0, longestStreak = 0,
            distinctMediaKinds = 0, feedReads = 0, notesAndBookmarks = 0, focusSessions = 0,
            communityActions = 0, totalSweeps = 0, nightOrDawnSessions = 0,
            openFullTextOrEpub = 0, focusWithAmbience = 0,
        )
        assertEquals(21, fresh.size)
        assertEquals(3, fresh.count { it.secret })
        assertTrue(fresh.none { it.unlocked })

        val active = InkRewardsEngine.evaluateAchievements(
            libraryCount = 2, finishedComics = 1, finishedBooks = 5, finishedAudiobooks = 5,
            ratedCount = 3, completedThisYear = 12, yearlyGoal = 12, longestStreak = 30,
            distinctMediaKinds = 4, feedReads = 3, notesAndBookmarks = 6, focusSessions = 2,
            communityActions = 10, totalSweeps = 3, nightOrDawnSessions = 1,
            openFullTextOrEpub = 1, focusWithAmbience = 1,
        )
        assertEquals(21, active.count { it.unlocked })
        assertTrue(active.all { it.progressPercent == 100 })
    }

    @Test
    fun dailyQuestsRotateDeterministicallyAndTrackCompletion() {
        val dayEven = LocalDate.ofEpochDay(20808)
        val dayOdd = LocalDate.ofEpochDay(20809)
        val qEven = InkRewardsEngine.buildDailyQuests(dayEven, 0, 1, 1, 1)
        val qOdd = InkRewardsEngine.buildDailyQuests(dayOdd, 6, 0, 0, 0)
        assertEquals(3, qEven.size)
        assertEquals(3, qOdd.size)
        assertTrue(qEven.first().id != qOdd.first().id)
        assertTrue(qEven.all { it.completed })
        assertTrue(qOdd.first().completed)
        assertFalse(qOdd[1].completed)
    }

    @Test
    fun growthEngineEnforcesStrongPasswordsAndRecurringPlansOnly() {
        assertEquals("REF-LIKHIT26", InkGrowthEngine.deriveReferralCode("likhith"))
        assertEquals("REF-MAYA26", InkGrowthEngine.deriveReferralCode("maya"))
        assertEquals("REF-INK26", InkGrowthEngine.deriveReferralCode(""))

        // Password policy
        assertTrue(InkGrowthEngine.validatePasswordStrength("short1!") != null)
        assertTrue(InkGrowthEngine.validatePasswordStrength("inkframe123") != null)
        assertTrue(InkGrowthEngine.validatePasswordStrength("likhith@2026!", "likhith@inkframe.app") != null)
        assertNull(InkGrowthEngine.validatePasswordStrength("Inkframe@2026!", "likhith@inkframe.app", "likhith"))
        assertNull(InkGrowthEngine.validatePasswordStrength("quiet reading afternoon lamp"))

        // Recurring-only tiers — strictly NO lifetime offer
        assertEquals(listOf("monthly", "annual"), InkGrowthEngine.supportedBillingCycles)
        assertFalse(InkGrowthEngine.supportedBillingCycles.contains("lifetime"))
        assertEquals(listOf("free", "plus", "atelier"), InkGrowthEngine.availableTiers.map { it.id })

        val m0 = InkGrowthEngine.referralMilestones(0)
        assertEquals(3, m0.size)
        assertTrue(m0.none { it.reached })
        val m3 = InkGrowthEngine.referralMilestones(3)
        assertEquals(2, m3.count { it.reached })
        val m5 = InkGrowthEngine.referralMilestones(5)
        assertTrue(m5.all { it.reached })
    }
}
