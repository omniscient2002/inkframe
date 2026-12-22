package dev.inkframe

import android.content.Context
import java.time.LocalDate
import java.time.ZoneId

internal data class ReaderRank(
    val level: Int,
    val title: String,
    val minXp: Int,
)

internal data class RankProgress(
    val current: ReaderRank,
    val next: ReaderRank?,
    val xp: Int,
    val xpForNext: Int,
    val progressPercent: Int,
)

internal enum class AchievementRarity(val label: String) {
    BRONZE("Bronze"),
    SILVER("Silver"),
    GOLD("Gold"),
    OBSIDIAN("Obsidian"),
}

internal data class TieredAchievement(
    val id: String,
    val icon: InkIcon,
    val title: String,
    val description: String,
    val category: String,
    val rarity: AchievementRarity,
    val xpReward: Int,
    val current: Int,
    val target: Int,
    val unlocked: Boolean,
    val secret: Boolean = false,
    val secretHint: String = "",
) {
    val progressPercent: Int
        get() = if (target <= 0) 0 else ((current.coerceAtMost(target) * 100) / target).coerceIn(0, 100)
}

internal data class DailyQuest(
    val id: String,
    val title: String,
    val subtitle: String,
    val current: Int,
    val target: Int,
    val xpReward: Int,
) {
    val completed: Boolean get() = current >= target
}

internal data class DailySpark(
    val kind: String,
    val source: String,
    val quote: String,
)

internal data class QuickRibbonRewards(
    val rank: RankProgress,
    val shields: Int,
    val questsCompleted: Int,
    val questsTotal: Int,
    val chestReady: Boolean,
)

internal data class RewardsSnapshot(
    val rank: RankProgress,
    val achievements: List<TieredAchievement>,
    val dailyQuests: List<DailyQuest>,
    val chestReady: Boolean,
    val chestClaimed: Boolean,
    val streakShields: Int,
    val totalSweeps: Int,
    val boostActive: Boolean,
) {
    val unlockedCount: Int get() = achievements.count { it.unlocked }
}

/**
 * Unified cross-platform progression engine (mirrors web/src/services/rewardsEngine.js 1:1):
 * - 10 Editorial Reader Ranks (Lv 1 Novice Reader -> Lv 10 Inkframe Luminary)
 * - 21 Achievements (18 tiered Bronze/Silver/Gold/Obsidian + 3 Secret Mystery badges) with honest progress bars
 * - 3 Rotating Daily Quests + Interactive Variable-Reward Daily Sweep Chest
 * - Auto-Equipping Streak Shields (preventing catastrophic streak loss after 1 busy day)
 */
internal object InkRewardsEngine {
    private const val PREFS = "inkframe-rewards"

    val ranks: List<ReaderRank> = listOf(
        ReaderRank(1, "Novice Reader", 0),
        ReaderRank(2, "Page Explorer", 150),
        ReaderRank(3, "Ink Apprentice", 400),
        ReaderRank(4, "Chapter Keeper", 800),
        ReaderRank(5, "Shelf Archivist", 1400),
        ReaderRank(6, "Polymath Curator", 2200),
        ReaderRank(7, "Lore Master", 3300),
        ReaderRank(8, "Grand Bibliophile", 4800),
        ReaderRank(9, "Chronicle Weaver", 6800),
        ReaderRank(10, "Inkframe Luminary", 9500),
    )

    fun rankForXp(xp: Int): RankProgress {
        val safe = xp.coerceAtLeast(0)
        var current = ranks.first()
        var next: ReaderRank? = ranks.getOrNull(1)
        for (i in ranks.indices) {
            if (safe >= ranks[i].minXp) {
                current = ranks[i]
                next = ranks.getOrNull(i + 1)
            }
        }
        val span = (next?.minXp?.minus(current.minXp) ?: 1).coerceAtLeast(1)
        val into = if (next != null) (safe - current.minXp).coerceIn(0, span) else span
        val pct = if (next != null) ((into * 100) / span).coerceIn(0, 100) else 100
        return RankProgress(
            current = current,
            next = next,
            xp = safe,
            xpForNext = next?.let { (it.minXp - safe).coerceAtLeast(0) } ?: 0,
            progressPercent = pct,
        )
    }

    fun buildDailyQuests(
        today: LocalDate,
        todayMinutes: Int,
        todayFeedReads: Int,
        todayReflections: Int,
        todayCommunityActions: Int,
    ): List<DailyQuest> {
        val variant = (kotlin.math.abs(today.toEpochDay()) % 2L).toInt()
        val q1 = if (variant == 0) {
            DailyQuest(
                id = "q-read",
                title = "Read 1 Daily Reading story",
                subtitle = "Explore Science, Ideas, Tech, or World",
                current = todayFeedReads.coerceAtMost(1),
                target = 1,
                xpReward = 60,
            )
        } else {
            DailyQuest(
                id = "q-minutes",
                title = "Spend 5+ minutes with your library",
                subtitle = "Read, listen, watch, or run Deep Focus",
                current = todayMinutes.coerceAtMost(5),
                target = 5,
                xpReward = 60,
            )
        }
        val q2 = DailyQuest(
            id = "q-reflect",
            title = "Spark, note, or bookmark 1 idea",
            subtitle = "Save a sticky note, highlight, or bookmark",
            current = todayReflections.coerceAtMost(1),
            target = 1,
            xpReward = 50,
        )
        val q3 = DailyQuest(
            id = "q-community",
            title = "Join in Community once",
            subtitle = "React, vote on a poll, reply, or answer Today’s Question",
            current = todayCommunityActions.coerceAtMost(1),
            target = 1,
            xpReward = 50,
        )
        return listOf(q1, q2, q3)
    }

    fun evaluateAchievements(
        libraryCount: Int,
        finishedComics: Int,
        finishedBooks: Int,
        finishedAudiobooks: Int,
        ratedCount: Int,
        completedThisYear: Int,
        yearlyGoal: Int,
        longestStreak: Int,
        distinctMediaKinds: Int,
        feedReads: Int,
        notesAndBookmarks: Int,
        focusSessions: Int,
        communityActions: Int,
        totalSweeps: Int,
        nightOrDawnSessions: Int,
        openFullTextOrEpub: Int,
        focusWithAmbience: Int,
    ): List<TieredAchievement> {
        val activeSessions = feedReads + focusSessions + (if (longestStreak > 0) 1 else 0) + (if (finishedComics + finishedBooks + finishedAudiobooks > 0) 1 else 0)
        val list = listOf(
            // Day-1 Quick Wins
            TieredAchievement("first_spark", InkIcon.TIMER, "First Spark", "Complete your first reading, listening, or focus session.", "Streaks", AchievementRarity.BRONZE, 50, activeSessions.coerceAtMost(1), 1, activeSessions >= 1),
            TieredAchievement("daily_reader", InkIcon.BOOK, "Daily Reader", "Read your first story in Essential Daily Reading.", "Discovery", AchievementRarity.BRONZE, 60, feedReads.coerceAtMost(1), 1, feedReads >= 1),
            TieredAchievement("thought_catcher", InkIcon.NOTES, "Thought Catcher", "Save your first Sticky Note or highlight.", "Reading", AchievementRarity.BRONZE, 50, notesAndBookmarks.coerceAtMost(1), 1, notesAndBookmarks >= 1),
            TieredAchievement("voice_in_club", InkIcon.COMMUNITY, "Voice in the Club", "React, vote, reply, or answer a prompt in Community.", "Community", AchievementRarity.BRONZE, 60, communityActions.coerceAtMost(1), 1, communityActions >= 1),
            TieredAchievement("focus_starter", InkIcon.TIMER, "Deep Focus Starter", "Complete 1 Deep Focus timer session.", "Streaks", AchievementRarity.BRONZE, 60, focusSessions.coerceAtMost(1), 1, focusSessions >= 1),
            TieredAchievement("shelf_starter", InkIcon.BOOK, "Shelf Starter", "Add a title to your library or bookmark a story.", "Reading", AchievementRarity.BRONZE, 60, (libraryCount + notesAndBookmarks).coerceAtMost(1), 1, (libraryCount + notesAndBookmarks) >= 1),

            // Habit & Mastery Milestones
            TieredAchievement("consistent_habit", InkIcon.JOURNAL, "Consistent Habit", "Keep a 3-day reading or listening streak.", "Streaks", AchievementRarity.SILVER, 120, longestStreak.coerceAtMost(3), 3, longestStreak >= 3),
            TieredAchievement("dedicated_week", InkIcon.TIMER, "Dedicated Week", "Reach a 7-day active streak.", "Streaks", AchievementRarity.GOLD, 250, longestStreak.coerceAtMost(7), 7, longestStreak >= 7),
            TieredAchievement("unbroken_flame", InkIcon.JOURNAL, "Unbroken Flame", "Reach a 30-day active streak.", "Streaks", AchievementRarity.OBSIDIAN, 500, longestStreak.coerceAtMost(30), 30, longestStreak >= 30),
            TieredAchievement("quest_streaker", InkIcon.TIMER, "Daily Sweeper", "Unwrap 3 Daily Quest Sweep Chests.", "Streaks", AchievementRarity.SILVER, 150, totalSweeps.coerceAtMost(3), 3, totalSweeps >= 3),
            TieredAchievement("first_graphic", InkIcon.PAGES, "First Graphic Novel", "Finish one comic or manga volume.", "Reading", AchievementRarity.SILVER, 120, finishedComics.coerceAtMost(1), 1, finishedComics >= 1),
            TieredAchievement("bookworm", InkIcon.BOOK, "Bookworm", "Finish five books.", "Reading", AchievementRarity.GOLD, 250, finishedBooks.coerceAtMost(5), 5, finishedBooks >= 5),
            TieredAchievement("audio_explorer", InkIcon.HEADPHONES, "Audio Explorer", "Finish five audiobooks.", "Reading", AchievementRarity.GOLD, 250, finishedAudiobooks.coerceAtMost(5), 5, finishedAudiobooks >= 5),
            TieredAchievement("omni_curator", InkIcon.FOLDER, "Omni-Media Curator", "Explore 3 or more Inkframe media types.", "Discovery", AchievementRarity.SILVER, 150, distinctMediaKinds.coerceAtMost(3), 3, distinctMediaKinds >= 3),
            TieredAchievement("thoughtful_critic", InkIcon.HEART_FILLED, "Thoughtful Critic", "Rate 3 titles in your reading journal.", "Reading", AchievementRarity.SILVER, 120, ratedCount.coerceAtMost(3), 3, ratedCount >= 3),
            TieredAchievement("vault_collector", InkIcon.NOTES, "Vault Collector", "Collect 5 notes, highlights, or bookmarked stories.", "Discovery", AchievementRarity.SILVER, 140, notesAndBookmarks.coerceAtMost(5), 5, notesAndBookmarks >= 5),
            TieredAchievement("club_pillar", InkIcon.COMMUNITY, "Club Pillar", "Take 10 social actions in Community.", "Community", AchievementRarity.GOLD, 220, communityActions.coerceAtMost(10), 10, communityActions >= 10),
            TieredAchievement("yearly_goal", InkIcon.SAVED, "Yearly Goal", "Reach your yearly reading goal.", "Reading", AchievementRarity.OBSIDIAN, 400, if (yearlyGoal > 0) completedThisYear.coerceAtMost(yearlyGoal) else 0, if (yearlyGoal > 0) yearlyGoal else 1, yearlyGoal > 0 && completedThisYear >= yearlyGoal),

            // Secret Mystery Milestones
            TieredAchievement("secret_night_owl", InkIcon.TIMER, "Night Owl & Dawn Reader", "Enjoyed a quiet session after 10 PM or before 6 AM.", "Streaks", AchievementRarity.GOLD, 150, nightOrDawnSessions.coerceAtMost(1), 1, nightOrDawnSessions >= 1, secret = true, secretHint = "Read, listen, or reflect late at night or early dawn."),
            TieredAchievement("secret_deep_scholar", InkIcon.BOOK, "Deep Scholar", "Loaded an open full-text essay or saved an article to Books.", "Discovery", AchievementRarity.GOLD, 160, openFullTextOrEpub.coerceAtMost(1), 1, openFullTextOrEpub >= 1, secret = true, secretHint = "Dive deeper inside Essential Daily Reading."),
            TieredAchievement("secret_soundscape", InkIcon.HEADPHONES, "Soundscape Architect", "Paired Deep Focus with an ambient soundscape.", "Discovery", AchievementRarity.SILVER, 120, focusWithAmbience.coerceAtMost(1), 1, focusWithAmbience >= 1, secret = true, secretHint = "Combine Deep Focus with atmosphere."),
        )
        return list
    }

    fun recordEvent(context: Context, event: String, xpDelta: Int = 15) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = LocalDate.now().toString()
        val boosted = prefs.getLong("boost_until_ms", 0L) > System.currentTimeMillis()
        val gain = if (boosted) xpDelta * 2 else xpDelta
        val ed = prefs.edit()
        ed.putInt("xp", prefs.getInt("xp", 0) + gain)
        when (event) {
            "feed_read" -> {
                ed.putInt("c_feed_reads", prefs.getInt("c_feed_reads", 0) + 1)
                ed.putInt("d:$today:feed", prefs.getInt("d:$today:feed", 0) + 1)
            }
            "community" -> {
                ed.putInt("c_community", prefs.getInt("c_community", 0) + 1)
                ed.putInt("d:$today:comm", prefs.getInt("d:$today:comm", 0) + 1)
            }
            "note" -> {
                ed.putInt("c_notes", prefs.getInt("c_notes", 0) + 1)
                ed.putInt("d:$today:reflect", prefs.getInt("d:$today:reflect", 0) + 1)
            }
            "spark_review" -> {
                ed.putInt("c_sparks", prefs.getInt("c_sparks", 0) + 1)
                ed.putInt("d:$today:reflect", prefs.getInt("d:$today:reflect", 0) + 1)
            }
            "focus" -> {
                ed.putInt("c_focus", prefs.getInt("c_focus", 0) + 1)
            }
            "focus_ambience" -> {
                ed.putInt("c_focus_ambience", prefs.getInt("c_focus_ambience", 0) + 1)
            }
            "open_full_text" -> {
                ed.putInt("c_open_full", prefs.getInt("c_open_full", 0) + 1)
            }
        }
        val hour = java.time.LocalTime.now().hour
        if (hour >= 22 || hour < 6) {
            ed.putInt("c_night", prefs.getInt("c_night", 0) + 1)
        }
        ed.apply()
    }

    fun claimDailyChest(context: Context, today: LocalDate = LocalDate.now()): Pair<Int, String>? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = "chest:${today}"
        if (prefs.getBoolean(key, false)) return null
        val seed = kotlin.math.abs(today.toEpochDay()).toInt()
        val bonusXp = 100 + ((seed % 3) * 25)
        val shields = prefs.getInt("shields", 1)
        val ed = prefs.edit()
            .putBoolean(key, true)
            .putInt("sweeps", prefs.getInt("sweeps", 0) + 1)
            .putInt("xp", prefs.getInt("xp", 0) + bonusXp)
        val perk = if (shields < 3 && (seed % 2 == 0 || shields == 0)) {
            ed.putInt("shields", shields + 1)
            "+1 Streak Shield · +15 Coins"
        } else {
            ed.putLong("boost_until_ms", System.currentTimeMillis() + 30L * 60_000L)
            "2× Reading XP Boost (30 min) · +15 Coins"
        }
        ed.apply()
        InkGrowthEngine.addCoins(context, 15)
        return bonusXp to perk
    }

    fun snapshot(
        context: Context,
        library: List<ShelfEntry>,
        history: List<JournalEntry>,
        completedThisYear: Int,
        yearlyGoal: Int,
        streak: ActivityStreak,
        todayMinutes: Int = 0,
    ): RewardsSnapshot {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = LocalDate.now()
        val todayKey = today.toString()

        val finished = history.filter { it.finishedAt > 0 }
        val ratedCount = history.count { it.rating > 0 }
        val vaultCount = runCatching { KnowledgeVault.loadAll(context).size }.getOrDefault(0)
        val feedBookmarks = runCatching { FeedStore(context).bookmarkedIds().size }.getOrDefault(0)
        val feedHistory = runCatching { FeedStore(context).readingHistory(50).size }.getOrDefault(0)

        val distinctMediaKinds = buildSet {
            if (library.any { !it.ebook && !it.audiobook }) add("comic")
            if (library.any { it.ebook }) add("book")
            if (library.any { it.audiobook }) add("audio")
            if (context.getSharedPreferences("video-library", Context.MODE_PRIVATE).getStringSet("files", emptySet()).orEmpty().isNotEmpty()) add("video")
            if (context.getSharedPreferences("music-library", Context.MODE_PRIVATE).getStringSet("tracks", emptySet()).orEmpty().isNotEmpty()) add("music")
            if (runCatching { PodcastStore(context).loadShows().isNotEmpty() }.getOrDefault(false)) add("podcast")
            if (runCatching { RadioStore(context).loadFavorites().isNotEmpty() }.getOrDefault(false)) add("radio")
            if (feedHistory > 0 || feedBookmarks > 0) add("feeds")
            if (vaultCount > 0) add("notes")
        }.size

        val feedReads = maxOf(prefs.getInt("c_feed_reads", 0), feedHistory)
        val notesTotal = maxOf(prefs.getInt("c_notes", 0), vaultCount) + feedBookmarks
        val focusSessions = prefs.getInt("c_focus", 0)
        val communityActions = prefs.getInt("c_community", 0)
        val totalSweeps = prefs.getInt("sweeps", 0)

        val achievements = evaluateAchievements(
            libraryCount = library.size,
            finishedComics = finished.count { it.kind == ActivityJournal.COMIC || it.kind == ActivityJournal.MANGA },
            finishedBooks = finished.count { it.kind == ActivityJournal.BOOK },
            finishedAudiobooks = finished.count { it.kind == ActivityJournal.AUDIOBOOK },
            ratedCount = ratedCount,
            completedThisYear = completedThisYear,
            yearlyGoal = yearlyGoal,
            longestStreak = streak.longestDays,
            distinctMediaKinds = distinctMediaKinds,
            feedReads = feedReads,
            notesAndBookmarks = notesTotal,
            focusSessions = focusSessions,
            communityActions = communityActions,
            totalSweeps = totalSweeps,
            nightOrDawnSessions = prefs.getInt("c_night", 0),
            openFullTextOrEpub = prefs.getInt("c_open_full", 0),
            focusWithAmbience = prefs.getInt("c_focus_ambience", 0),
        )

        val achievementXp = achievements.filter { it.unlocked }.sumOf { it.xpReward }
        val storedXp = prefs.getInt("xp", 0)
        val effectiveXp = maxOf(storedXp, achievementXp + (streak.activeDaysLast30 * 15))

        val quests = buildDailyQuests(
            today = today,
            todayMinutes = todayMinutes,
            todayFeedReads = prefs.getInt("d:$todayKey:feed", 0),
            todayReflections = prefs.getInt("d:$todayKey:reflect", 0),
            todayCommunityActions = prefs.getInt("d:$todayKey:comm", 0),
        )
        val chestClaimed = prefs.getBoolean("chest:$todayKey", false)
        val chestReady = quests.all { it.completed } && !chestClaimed

        return RewardsSnapshot(
            rank = rankForXp(effectiveXp),
            achievements = achievements,
            dailyQuests = quests,
            chestReady = chestReady,
            chestClaimed = chestClaimed,
            streakShields = prefs.getInt("shields", 1),
            totalSweeps = totalSweeps,
            boostActive = prefs.getLong("boost_until_ms", 0L) > System.currentTimeMillis(),
        )
    }

    fun quickSummaryForProfile(context: Context): Pair<RankProgress, Int> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val xp = prefs.getInt("xp", 0)
        val shields = prefs.getInt("shields", 1)
        return rankForXp(xp) to shields
    }

    fun quickRibbonSummary(context: Context, todayMinutes: Int = 0): QuickRibbonRewards {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = LocalDate.now()
        val key = today.toString()
        val xp = prefs.getInt("xp", 0)
        val shields = prefs.getInt("shields", 1)
        val quests = buildDailyQuests(
            today = today,
            todayMinutes = todayMinutes,
            todayFeedReads = prefs.getInt("d:$key:feed", 0),
            todayReflections = prefs.getInt("d:$key:reflect", 0),
            todayCommunityActions = prefs.getInt("d:$key:comm", 0),
        )
        val done = quests.count { it.completed }
        val chestClaimed = prefs.getBoolean("chest:$key", false)
        return QuickRibbonRewards(
            rank = rankForXp(xp),
            shields = shields,
            questsCompleted = done,
            questsTotal = quests.size,
            chestReady = done == quests.size && !chestClaimed,
        )
    }

    private val curatedSparks: List<DailySpark> = listOf(
        DailySpark("Reading Spark", "Marcus Aurelius · Meditations", "The impediment to action advances action. What stands in the way becomes the way."),
        DailySpark("Reading Spark", "Rabindranath Tagore · Gitanjali", "Let my thoughts come to you, when I am gone, like the afterglow of sunset at the margin of starry silence."),
        DailySpark("Reading Spark", "Mary Shelley · Frankenstein", "Nothing is so painful to the human mind as a great and sudden change — yet curiosity draws us ever onward."),
        DailySpark("Reading Spark", "Arthur Conan Doyle · Sherlock Holmes", "You see, but you do not observe. The distinction is clear."),
        DailySpark("Reading Spark", "Hermann Hesse · Siddhartha", "Wisdom cannot be imparted. Wisdom that a wise man attempts to impart always sounds like foolishness to someone else."),
        DailySpark("Reading Spark", "Jane Austen · Pride and Prejudice", "I declare after all there is no enjoyment like reading! How much sooner one tires of any thing than of a book!"),
    )

    fun dailySpark(context: Context, offset: Int = 0): DailySpark {
        val pool = mutableListOf<DailySpark>()
        runCatching { KnowledgeVault.loadAll(context) }.getOrDefault(emptyList())
            .asSequence()
            .filter { (it.quote.ifBlank { it.note }).trim().length >= 8 }
            .take(10)
            .forEach { item ->
                val text = item.quote.ifBlank { item.note }.trim()
                pool += DailySpark(
                    kind = "Your Note",
                    source = item.sourceTitle.ifBlank { item.locationLabel.ifBlank { "Personal Note" } },
                    quote = text.take(260),
                )
            }
        pool.addAll(curatedSparks)
        val daySeed = LocalDate.now().toEpochDay().toInt()
        val idx = kotlin.math.abs(daySeed + offset) % pool.size
        return pool[idx]
    }
}
