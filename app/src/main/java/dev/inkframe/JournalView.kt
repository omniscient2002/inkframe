package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.view.View
import android.content.res.ColorStateList
import java.time.format.TextStyle
import java.util.Locale
import android.widget.ScrollView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal object JournalColors {
    val background get() = HomeStyle.background
    val ink get() = HomeStyle.ink
    val muted get() = HomeStyle.muted
    val accent get() = HomeStyle.accent
    val hero get() = HomeStyle.surface
    val comicSurface get() = PaletteArea.COMICS.surface
    val comicInk get() = PaletteArea.COMICS.accent
    val mangaSurface get() = PaletteArea.MANGA.surface
    val mangaInk get() = PaletteArea.MANGA.accent
    val bookSurface get() = PaletteArea.BOOKS.surface
    val bookInk get() = PaletteArea.BOOKS.accent
    val videoSurface get() = PaletteArea.VIDEO.surface
    val videoInk get() = PaletteArea.VIDEO.accent
    val audioSurface get() = PaletteArea.AUDIO.surface
    val audioInk get() = PaletteArea.AUDIO.accent
}

internal class JournalView(
    private val activity: Activity,
    private val setGoal: (Int) -> Unit,
    private val edit: (ShelfEntry) -> Unit,
) : ScrollView(activity) {
    private var showingAchievements = false
    private val content = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(20), activity.dp(14), activity.dp(20), activity.dp(24))
    }

    init {
        isFillViewport = true
        setBackgroundColor(JournalColors.background)
        addView(content)
    }

    fun render(
        library: List<ShelfEntry>,
        history: List<JournalEntry>,
        week: List<ActivityDay>,
        goal: Int,
        streak: ActivityStreak = ActivityStreak(0, 0, 0),
        monthlyRecap: MonthlyRecap? = null,
        heatmapTotals: Map<LocalDate, Long> = emptyMap(),
    ) {
        content.removeAllViews()
        content.addView(activity.text("Activity", 37f, JournalColors.ink, "serif").apply {
            isAccessibilityHeading = true
        })
        if (!AppEdition.showCompetition) showingAchievements = false
        if (AppEdition.showCompetition) {
            val tabs = LinearLayout(activity)
            for ((label, achievements) in listOf("Overview" to false, "Achievements" to true)) {
                val selected = achievements == showingAchievements
                tabs.addView(activity.text(label, 14f, if (selected) JournalColors.accent else JournalColors.ink,
                    "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    isSelected = selected
                    if (selected) paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
                    isFocusable = true
                    background = activity.pressable(if (selected) JournalColors.hero else Color.TRANSPARENT, 6)
                    setOnClickListener {
                        if (!selected) {
                            showingAchievements = achievements
                            render(library, history, week, goal, streak, monthlyRecap, heatmapTotals)
                            scrollTo(0, 0)
                        }
                    }
                }, LinearLayout.LayoutParams(0, activity.dp(48), 1f))
            }
            content.addView(tabs, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
        }

        val year = LocalDate.now().year
        val yearStart = LocalDate.of(year, 1, 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val completed = history.filter { it.finishedAt >= yearStart }
        val todayMs = heatmapTotals[LocalDate.now()] ?: 0L
        val rewards = if (AppEdition.showCompetition) {
            InkRewardsEngine.snapshot(
                context = activity,
                library = library,
                history = history,
                completedThisYear = completed.size,
                yearlyGoal = goal,
                streak = streak,
                todayMinutes = (todayMs / 60_000L).toInt(),
            ).also { snap ->
                addRankAndQuestsHeader(snap, streak) {
                    render(library, history, week, goal, streak, monthlyRecap, heatmapTotals)
                }
            }
        } else null
        val wrappedStats = WrappedStats.compute(library, history, week, goal, year)
        val wrappedCard = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(activity.dp(16), activity.dp(14), activity.dp(16), activity.dp(14))
            background = activity.pressable(CommunityStyle.surface, 14)
            isFocusable = true
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(activity.text(
                    if (AppEdition.isPlayStore) "$year Inkframe Wrapped" else "✨ $year InkFrame Wrapped",
                    17f, CommunityStyle.accent, "sans-serif-medium",
                ))
                addView(activity.text("${wrappedStats.personaTitle} · ${wrappedStats.totalLibrary} items · Tap to preview & share",
                    13f, JournalColors.muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(2) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(activity.text("View ›", 15f, CommunityStyle.accent, "sans-serif-medium"))
            setOnClickListener { InkFrameWrapped.show(activity, wrappedStats) }
        }
        content.addView(wrappedCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(12) })
        if (AppEdition.showCloudSync) {
            val syncCard = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(activity.dp(16), activity.dp(12), activity.dp(16), activity.dp(12))
                background = activity.pressable(CommunityStyle.surface, 14)
                isFocusable = true
                addView(LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(activity.text("📡 E-Reader & Kobo Sync", 16f, CommunityStyle.accent, "sans-serif-medium"))
                    addView(activity.text("Kobo · KOReader · Kindle · PocketBook · Boox",
                        13f, JournalColors.muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(2) })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(activity.text("Sync ›", 15f, CommunityStyle.accent, "sans-serif-medium"))
                setOnClickListener { EreaderSync.showDialog(activity, library) }
            }
            content.addView(syncCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
        }
        val addonsCard = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(activity.dp(16), activity.dp(12), activity.dp(16), activity.dp(12))
            background = activity.pressable(CommunityStyle.surface, 14)
            isFocusable = true
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(activity.text(
                    if (AppEdition.isPlayStore) "Addons & Web Articles" else "🧩 Addons & Web Articles",
                    16f, CommunityStyle.accent, "sans-serif-medium",
                ))
                addView(activity.text(
                    if (AppEdition.showCloudSync) "OPDS · Podcasts · RSS Feeds · Read-It-Later → Kobo"
                    else "OPDS · Podcasts · RSS Feeds · Read-It-Later",
                    13f, JournalColors.muted,
                ), LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(2) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(activity.text("Open ›", 15f, CommunityStyle.accent, "sans-serif-medium"))
            setOnClickListener {
                InkFrameAddons.showHub(activity, onImportArticleUrl = { url ->
                    val reader = activity as? ReaderActivity
                    if (reader != null) {
                        reader.importWebArticleUrl(url, openWhenReady = false)
                    } else {
                        android.widget.Toast.makeText(activity, "Importing web article…", android.widget.Toast.LENGTH_SHORT).show()
                        Thread {
                            val res = runCatching {
                                val name = "media-${java.util.UUID.randomUUID()}.epub"
                                val out = java.io.File(activity.filesDir, name)
                                val title = WebArticleImporter.fetchAndConvertToEpub(url, activity.cacheDir, out)
                                LocalShelf(activity.getSharedPreferences("reader", Context.MODE_PRIVATE)).add(name, title)
                                title
                            }
                            activity.runOnUiThread {
                                res.fold(
                                    onSuccess = { t -> android.widget.Toast.makeText(activity, "Saved '$t' to Books!", android.widget.Toast.LENGTH_LONG).show() },
                                    onFailure = { e -> android.widget.Toast.makeText(activity, e.message ?: "Import failed", android.widget.Toast.LENGTH_LONG).show() },
                                )
                            }
                        }.start()
                    }
                }, onLibraryChanged = {
                    (activity as? ReaderActivity)?.refreshAfterExternalImport()
                })
            }
        }
        content.addView(addonsCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
        if (showingAchievements && rewards != null) {
            addAchievements(rewards)
            addGoal(completed.size, goal)
            return
        }
        addStreakAndRecap(streak, monthlyRecap, library, history)
        addHeatmapCard(heatmapTotals)
        addHeading("This week")
        val time = LinearLayout(activity)
        val totals = listOf(
            Triple(week.sumOf(ActivityDay::readingMs), "Reading", JournalColors.bookSurface to JournalColors.bookInk),
            Triple(week.sumOf(ActivityDay::listeningMs), "Listening", JournalColors.audioSurface to JournalColors.audioInk),
            Triple(week.sumOf(ActivityDay::watchingMs), "Watching", JournalColors.videoSurface to JournalColors.videoInk),
        )
        totals.forEachIndexed { index, (total, label, colors) ->
            time.addView(metric(duration(total), label, colors.first, colors.second),
                LinearLayout.LayoutParams(0, -2, 1f).apply { if (index > 0) marginStart = activity.dp(6) })
        }
        content.addView(time)
        addWeekChart(week)

        val hero = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = activity.surface(JournalColors.hero, 8)
            setPadding(activity.dp(18), activity.dp(12), activity.dp(18), activity.dp(15))
        }
        hero.addView(activity.text(completed.size.toString(), 40f, JournalColors.ink, "serif"))
        hero.addView(activity.text("Finished in $year", 16f, JournalColors.accent, "sans-serif-medium"))
        content.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(20) })

        val kinds = listOf(
            Triple(ActivityJournal.COMIC, "Comics", JournalColors.comicSurface to JournalColors.comicInk),
            Triple(ActivityJournal.MANGA, "Manga", JournalColors.mangaSurface to JournalColors.mangaInk),
            Triple(ActivityJournal.BOOK, "Books", JournalColors.bookSurface to JournalColors.bookInk),
            Triple(ActivityJournal.AUDIOBOOK, "Audiobooks", JournalColors.audioSurface to JournalColors.audioInk),
        )
        kinds.chunked(2).forEach { pair ->
            val row = LinearLayout(activity)
            pair.forEachIndexed { index, (kind, label, colors) ->
                row.addView(metric(completed.count { it.kind == kind }.toString(), label, colors.first, colors.second),
                    LinearLayout.LayoutParams(0, -2, 1f).apply { if (index > 0) marginStart = activity.dp(9) })
            }
            content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(9) })
        }

        addGoal(completed.size, goal)

        addHeading("Journal")
        val byId = library.associateBy { it.id }
        val logged = history.filter { it.finishedAt > 0 || it.rating > 0 || it.abandoned }
        if (logged.isEmpty()) {
            content.addView(activity.text("Mark a title finished or rate it from its reading log.", 14f, JournalColors.muted))
        }
        val date = DateTimeFormatter.ofPattern("d MMM yyyy")
        logged.forEach { log ->
            val item = byId[log.id] ?: return@forEach
            val details = buildList {
                if (log.finishedAt > 0) add("Finished " + date.format(Instant.ofEpochMilli(log.finishedAt).atZone(ZoneId.systemDefault())))
                if (log.abandoned) add("Did not finish")
                if (log.rating > 0) add(ActivityJournal.rating(log.rating) + " / 5")
            }
            row(comicDisplayTitle(item.title), details.joinToString(" · ")) { edit(item) }
        }
    }

    private fun addGoal(completed: Int, goal: Int) {
        addHeading("Yearly goal")
        row(if (goal > 0) "${completed} of $goal finished" else "Set a yearly goal",
            if (goal > 0) "Tap to edit goal" else "Choose how many titles you’d like to finish.") {
            activity.showReadingGoal(goal, setGoal)
        }

        if (goal > 0) {
            val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = goal
                progress = completed.coerceAtMost(goal)
                progressTintList = ColorStateList.valueOf(JournalColors.accent)
                progressBackgroundTintList = ColorStateList.valueOf(JournalColors.hero)
                contentDescription = "${completed} of $goal titles finished"
            }
            content.addView(bar, LinearLayout.LayoutParams(-1, activity.dp(8)).apply { topMargin = activity.dp(5) })
        }
    }

    private fun addStreakAndRecap(
        streak: ActivityStreak,
        recap: MonthlyRecap?,
        library: List<ShelfEntry>,
        history: List<JournalEntry>,
    ) {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(16), activity.dp(14), activity.dp(16), activity.dp(14))
            background = activity.surface(JournalColors.hero, 14)
        }
        val topRow = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        val streakHeadline = if (streak.currentDays > 0) {
            if (AppEdition.isPlayStore) "${streak.currentDays}-day streak" else "🔥 ${streak.currentDays}-day streak"
        } else {
            "Start a reading streak"
        }
        topRow.addView(activity.text(streakHeadline, 18f, JournalColors.ink, "serif"),
            LinearLayout.LayoutParams(0, -2, 1f))
        topRow.addView(activity.text("Shelfie PNG", 12f, JournalColors.ink, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(activity.dp(9), activity.dp(6), activity.dp(9), activity.dp(6))
            background = activity.pressable(JournalColors.background, 8)
            setOnClickListener { ShelfShareCard.showPreviewDialog(activity, library, streak, recap) }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = activity.dp(6) })
        topRow.addView(activity.text("Export Log", 12f, JournalColors.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(activity.dp(9), activity.dp(6), activity.dp(9), activity.dp(6))
            background = activity.pressable(JournalColors.background, 8)
            setOnClickListener { exportJournalDialog(library, history) }
        }, LinearLayout.LayoutParams(-2, -2))
        card.addView(topRow)

        val streakDetail = if (streak.longestDays > 0) {
            "Best: ${streak.longestDays} days · Active ${streak.activeDaysLast30} of last 30 days"
        } else {
            "Open any book, comic, audiobook, podcast, or video to log private on-device time."
        }
        card.addView(activity.text(streakDetail, 13f, JournalColors.muted),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(3) })

        if (recap != null) {
            card.addView(View(activity).apply { setBackgroundColor(HomeStyle.rule) },
                LinearLayout.LayoutParams(-1, activity.dp(1)).apply { topMargin = activity.dp(10); bottomMargin = activity.dp(10) })
            card.addView(activity.text("${recap.monthLabel} recap · Private on-device", 12f, JournalColors.accent, "sans-serif-medium"))
            val summary = "${duration(recap.totalMs)} total (${duration(recap.readingMs)} read · ${duration(recap.listeningMs)} listen · ${duration(recap.watchingMs)} watch) · ${recap.completedCount} finished"
            card.addView(activity.text(summary, 13f, JournalColors.ink),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(3) })
        }
        content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(10) })
    }

    private fun addHeatmapCard(dailyTotals: Map<LocalDate, Long>) {
        val weeks = 16
        val cells = ActivityHeatmap.buildGrid(dailyTotals, LocalDate.now(), weeks)
        val activeDays = cells.count { !it.future && it.durationMs > 0L }
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(14), activity.dp(12), activity.dp(14), activity.dp(12))
            background = activity.surface(JournalColors.hero, 14)
        }
        val headerRow = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        headerRow.addView(activity.text("16-Week Rhythm", 14f, JournalColors.ink, "sans-serif-medium"),
            LinearLayout.LayoutParams(0, -2, 1f))
        headerRow.addView(activity.text("$activeDays active days", 12f, JournalColors.accent, "sans-serif-medium"))
        card.addView(headerRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
        card.addView(ActivityHeatmapView(activity, cells, weeks), LinearLayout.LayoutParams(-1, -2))
        card.addView(activity.text("Mon–Sun · Darker squares = more reading, listening & watching", 11f, JournalColors.muted),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(6) })
        content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(10) })
    }

    private fun exportJournalDialog(library: List<ShelfEntry>, history: List<JournalEntry>) {
        val md = ActivityJournal.exportJournalMarkdown(library, history)
        AlertDialog.Builder(activity)
            .setTitle("Export Reading Journal")
            .setMessage("Share or copy your private reading & listening log as Markdown.")
            .setNegativeButton("Close", null)
            .setNeutralButton("Copy Markdown") { _, _ ->
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Inkframe Journal", md))
                activity.inkNotice("Copied journal Markdown to clipboard", DialogPalette.Journal)
            }
            .setPositiveButton("Share") { _, _ ->
                val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/markdown"
                    putExtra(android.content.Intent.EXTRA_SUBJECT, "Inkframe Reading & Listening Journal")
                    putExtra(android.content.Intent.EXTRA_TEXT, md)
                }
                activity.startActivity(android.content.Intent.createChooser(share, "Export reading journal"))
            }
            .inkShow(DialogPalette.Journal)
    }

    private fun addRankAndQuestsHeader(
        rewards: RewardsSnapshot,
        streak: ActivityStreak,
        onRefresh: () -> Unit,
    ) {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(16), activity.dp(14), activity.dp(16), activity.dp(14))
            background = activity.surface(JournalColors.hero, 14)
        }
        val topRow = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        topRow.addView(activity.text("Lv ${rewards.rank.current.level}", 12f, HomeStyle.onAccent, "sans-serif-medium").apply {
            setPadding(activity.dp(8), activity.dp(3), activity.dp(8), activity.dp(3))
            background = activity.surface(JournalColors.accent, 10)
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = activity.dp(8) })
        topRow.addView(activity.text(rewards.rank.current.title, 18f, JournalColors.ink, "serif"),
            LinearLayout.LayoutParams(0, -2, 1f))
        topRow.addView(activity.text("${rewards.rank.xp} XP", 13f, JournalColors.accent, "sans-serif-medium"))
        card.addView(topRow)

        val nextLabel = rewards.rank.next?.let { "${rewards.rank.xpForNext} XP to ${it.title}" } ?: "Max Rank Achieved"
        card.addView(activity.text("$nextLabel · 🔥 ${streak.currentDays}d · 🛡️ ${rewards.streakShields} shield${if (rewards.streakShields == 1) "" else "s"} · 🏆 ${rewards.unlockedCount}/${rewards.achievements.size}",
            12f, JournalColors.muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(5) })

        val xpBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = rewards.rank.progressPercent
            progressTintList = ColorStateList.valueOf(JournalColors.accent)
            progressBackgroundTintList = ColorStateList.valueOf(JournalColors.background)
        }
        card.addView(xpBar, LinearLayout.LayoutParams(-1, activity.dp(6)).apply { topMargin = activity.dp(7) })

        if (!showingAchievements) {
            card.addView(View(activity).apply { setBackgroundColor(HomeStyle.rule) },
                LinearLayout.LayoutParams(-1, activity.dp(1)).apply { topMargin = activity.dp(11); bottomMargin = activity.dp(9) })
            val doneCount = rewards.dailyQuests.count { it.completed }
            card.addView(activity.text("Today’s Quests ($doneCount/${rewards.dailyQuests.size})", 13f, JournalColors.accent, "sans-serif-medium"))
            rewards.dailyQuests.forEach { q ->
                val mark = if (q.completed) "✓" else "○"
                card.addView(activity.text("$mark ${q.title} (${q.current}/${q.target}) · +${q.xpReward} XP",
                    12.5f, if (q.completed) JournalColors.ink else JournalColors.muted),
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(4) })
            }
            if (rewards.chestReady) {
                card.addView(activity.text("🎁 Unwrap Daily Sweep Chest (+100–150 XP)", 13f, HomeStyle.onAccent, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    setPadding(activity.dp(12), activity.dp(9), activity.dp(12), activity.dp(9))
                    background = activity.pressable(JournalColors.accent, 10)
                    setOnClickListener {
                        InkRewardsEngine.claimDailyChest(activity)?.let { (xp, perk) ->
                            activity.inkNotice("Daily Chest: +$xp XP & $perk!", DialogPalette.Journal, long = true)
                            onRefresh()
                        }
                    }
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(10) })
            }
        }
        content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(10) })
    }

    private fun addAchievements(rewards: RewardsSnapshot) {
        addHeading("Achievements (${rewards.unlockedCount}/${rewards.achievements.size})")
        rewards.achievements.chunked(2).forEach { pair ->
            val row = LinearLayout(activity)
            pair.forEachIndexed { index, badge ->
                val hiddenSecret = badge.secret && !badge.unlocked
                val rarityColor = when {
                    hiddenSecret -> 0xFF10B981.toInt()
                    badge.rarity == AchievementRarity.BRONZE -> 0xFFD97706.toInt()
                    badge.rarity == AchievementRarity.SILVER -> 0xFF0EA5E9.toInt()
                    badge.rarity == AchievementRarity.GOLD -> 0xFFF59E0B.toInt()
                    else -> 0xFFA855F7.toInt()
                }
                val cardFill = androidx.core.graphics.ColorUtils.blendARGB(JournalColors.hero, rarityColor, if (badge.unlocked) 0.16f else 0.08f)
                val iconTint = if (badge.rarity == AchievementRarity.GOLD && !hiddenSecret) 0xFF1C1917.toInt() else Color.WHITE
                val item = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(activity.dp(8), activity.dp(12), activity.dp(8), activity.dp(12))
                    background = activity.surface(cardFill, 12, if (badge.unlocked) rarityColor else 0)
                }
                item.addView(activity.text("${if (hiddenSecret) "Secret" else badge.rarity.label} · +${badge.xpReward} XP", 10.5f, Color.WHITE, "sans-serif-medium").apply {
                    setPadding(activity.dp(8), activity.dp(2), activity.dp(8), activity.dp(2))
                    background = activity.surface(rarityColor, 12)
                })
                item.addView(ImageView(activity).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageDrawable(InkIconDrawable(badge.icon, iconTint, activity.dp(24)))
                    background = activity.surface(rarityColor, 30)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(activity.dp(48), activity.dp(48)).apply { topMargin = activity.dp(8) })
                item.addView(activity.text(if (hiddenSecret) "??? Secret" else badge.title, 16.5f, JournalColors.ink, "serif").apply {
                    gravity = Gravity.CENTER
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(6) })
                item.addView(activity.text(if (hiddenSecret) badge.secretHint else badge.description, 12f, JournalColors.muted).apply { gravity = Gravity.CENTER },
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(2) })
                val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    progress = badge.progressPercent
                    progressTintList = ColorStateList.valueOf(rarityColor)
                    progressBackgroundTintList = ColorStateList.valueOf(JournalColors.background)
                }
                item.addView(bar, LinearLayout.LayoutParams(-1, activity.dp(6)).apply { topMargin = activity.dp(6) })
                item.addView(activity.text(if (badge.unlocked) "Unlocked ✓" else "${badge.current}/${badge.target}", 11.5f, rarityColor, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(3) })
                row.addView(item, LinearLayout.LayoutParams(0, -1, 1f).apply {
                    if (index > 0) marginStart = activity.dp(8)
                })
            }
            content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
        }
    }

    private fun addHeading(label: String) {
        content.addView(activity.text(label, 24f, JournalColors.ink, "serif").apply { isAccessibilityHeading = true },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(22); bottomMargin = activity.dp(8) })
    }

    private fun addWeekChart(week: List<ActivityDay>) {
        val peak = (week.maxOfOrNull { it.readingMs + it.listeningMs + it.watchingMs } ?: return)
            .coerceAtLeast(1L)
        val strip = LinearLayout(activity).apply {
            gravity = Gravity.BOTTOM
            setPadding(activity.dp(8), activity.dp(10), activity.dp(8), activity.dp(7))
            background = activity.surface(JournalColors.hero, 12)
        }
        week.forEach { day ->
            val label = day.day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
            val item = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                contentDescription = "$label, ${duration(day.readingMs)} reading, ${duration(day.listeningMs)} listening, ${duration(day.watchingMs)} watching"
            }
            val frame = FrameLayout(activity)
            val bars = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            for ((duration, color) in listOf(
                day.watchingMs to JournalColors.videoInk,
                day.listeningMs to JournalColors.audioInk,
                day.readingMs to JournalColors.bookInk,
            )) {
                if (duration <= 0) continue
                val height = (duration.toDouble() / peak * activity.dp(55)).toInt().coerceAtLeast(activity.dp(2))
                bars.addView(View(activity).apply { setBackgroundColor(color) }, LinearLayout.LayoutParams(-1, height))
            }
            frame.addView(bars, FrameLayout.LayoutParams(activity.dp(14), -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
            item.addView(frame, LinearLayout.LayoutParams(-1, activity.dp(58)))
            item.addView(activity.text(label, 10f, JournalColors.muted).apply {
                gravity = Gravity.CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(4) })
            strip.addView(item, LinearLayout.LayoutParams(0, -2, 1f))
        }
        content.addView(strip, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(10) })
    }

    private fun metric(value: String, label: String, fill: Int, foreground: Int) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(8), activity.dp(10), activity.dp(6), activity.dp(10))
        background = activity.surface(fill, 11)
        addView(activity.text(value, 25f, foreground, "serif"))
        addView(activity.text(label, 13f, foreground, "sans-serif-medium"))
    }

    private fun row(title: String, subtitle: String, action: () -> Unit) {
        val item = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(11), activity.dp(9), activity.dp(11), activity.dp(9))
            background = activity.pressable(Color.TRANSPARENT, 8)
            isFocusable = true
            setOnClickListener { action() }
        }
        item.addView(activity.text(title, 16f, JournalColors.ink))
        item.addView(activity.text(subtitle, 13f, JournalColors.muted))
        content.addView(item)
    }

    private fun duration(milliseconds: Long): String {
        val minutes = milliseconds / 60_000
        return when {
            milliseconds == 0L -> "0 min"
            minutes == 0L -> "<1 min"
            minutes < 60 -> "$minutes min"
            else -> "${minutes / 60}h ${minutes % 60}m"
        }
    }
}

internal fun Context.showReadingLog(
    item: ShelfEntry,
    entry: JournalEntry,
    onStatus: (Int) -> Unit,
    onRating: (Int) -> Unit,
    onKind: (String) -> Unit,
) {
    val status = when {
        entry.finishedAt > 0 -> "Finished"
        entry.abandoned -> "Did not finish"
        else -> "In progress"
    }
    val options = mutableListOf("Status · $status",
        if (entry.rating > 0) "Rating · ${ActivityJournal.rating(entry.rating)} / 5" else "Add rating")
    if (!item.audiobook && !item.ebook) options.add(if (entry.kind == ActivityJournal.MANGA) "Format · Manga" else "Format · Comic")
    AlertDialog.Builder(this).setTitle("Reading log").setItems(options.toTypedArray()) { _, which ->
        when (which) {
            0 -> AlertDialog.Builder(this).setTitle("Reading status")
                .setSingleChoiceItems(arrayOf("In progress", "Finished", "Did not finish"),
                    if (entry.finishedAt > 0) 1 else if (entry.abandoned) 2 else 0) { dialog, index ->
                    dialog.dismiss()
                    onStatus(index)
                }.setNegativeButton("Cancel", null).inkShow(DialogPalette.Journal)
            1 -> AlertDialog.Builder(this).setTitle("Your rating")
                .setSingleChoiceItems(Array(11) { n -> if (n == 0) "Unrated" else "${ActivityJournal.rating(n)} / 5" },
                    entry.rating) { dialog, rating ->
                    dialog.dismiss()
                    onRating(rating)
                }.setNegativeButton("Cancel", null).inkShow(DialogPalette.Journal)
            2 -> AlertDialog.Builder(this).setTitle("Format")
                .setSingleChoiceItems(arrayOf("Comic", "Manga"), if (entry.kind == ActivityJournal.MANGA) 1 else 0) {
                    dialog, selected ->
                    dialog.dismiss()
                    onKind(if (selected == 1) ActivityJournal.MANGA else ActivityJournal.COMIC)
                }.setNegativeButton("Cancel", null).inkShow(DialogPalette.Journal)
        }
    }.setNegativeButton("Close", null).inkShow(DialogPalette.Journal)
}
