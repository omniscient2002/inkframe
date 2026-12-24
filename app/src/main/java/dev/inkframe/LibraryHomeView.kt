package dev.inkframe

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils.blendARGB
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.rippleForeground
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text

internal data class HomeStatusRibbon(
    val streakDays: Int = 0,
    val dueCards: Int = 0,
    val unreadFeeds: Int = 0,
    val todayFocusMinutes: Int = 0,
    val activeFocusPhaseLabel: String = "",
    val activeFocusEndAtMs: Long = 0L,
) {
    val hasAny: Boolean get() = streakDays > 0 || dueCards > 0 || unreadFeeds > 0 || todayFocusMinutes > 0
    val hasLiveFocusTimer: Boolean get() = activeFocusPhaseLabel.isNotBlank() && activeFocusEndAtMs > System.currentTimeMillis()
}

internal fun continueShelf(items: List<LibrarySearchHit>, excludedReading: Set<String>): List<LibrarySearchHit> =
    items.asSequence().filter { it.inProgress && (it.readingEntry == null || it.id !in excludedReading) }
        .sortedByDescending(LibrarySearchHit::lastOpened).take(5).toList()

internal class LibraryHomeView(
    context: Context,
    private val covers: ShelfCovers,
    private val open: (LibrarySearchHit, Boolean) -> Unit,
    private val openSection: (LibrarySearchKind) -> Unit,
    private val loadCover: (LibrarySearchHit, ImageView) -> Unit,
    private val import: () -> Unit,
    private val collections: () -> Unit,
    private val shared: () -> Unit,
    private val settings: () -> Unit,
    private val openAmbience: () -> Unit = {},
    private val openFocusStudio: () -> Unit = {},
    private val openJournal: () -> Unit = {},
    private val openFlashcards: () -> Unit = {},
    private val openFreeLibrary: () -> Unit = {},
    private val openBookstore: () -> Unit = {},
    private val openSupport: () -> Unit = {},
) : LinearLayout(context) {
    private val targets = mutableListOf<ImageView>()
    private var liveTimerTick: Runnable? = null

    private val preset get() = ReaderStyle.preset

    init { orientation = VERTICAL }

    override fun onDetachedFromWindow() {
        stopLiveTimerTick()
        super.onDetachedFromWindow()
    }

    private fun stopLiveTimerTick() {
        liveTimerTick?.let(::removeCallbacks)
        liveTimerTick = null
    }

    fun render(
        items: List<LibrarySearchHit>,
        excludedReading: Set<String>,
        ribbon: HomeStatusRibbon = HomeStatusRibbon(),
    ) {
        stopLiveTimerTick()
        targets.forEach(covers::unbind)
        targets.clear()
        removeAllViews()
        fun sectionLabel(title: String) = context.text(
            title.uppercase(), 11f, HomeStyle.muted, "sans-serif-medium",
        ).apply {
            letterSpacing = 0.09f
            isAccessibilityHeading = true
        }
        addView(context.text("Library", 33f, HomeStyle.ink, face = ReaderStyle.activeHeadingFace).apply {
            letterSpacing = -0.03f
            isAccessibilityHeading = true
        }, LayoutParams(-1, -2).apply { topMargin = context.dp(6); bottomMargin = context.dp(10) })

        val strip = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        fun pill(label: String, highlight: Boolean = false, click: () -> Unit) {
            val fg = if (highlight) HomeStyle.accent else HomeStyle.ink
            strip.addView(context.text(label, 12f, fg, "sans-serif-medium").apply {
                setPadding(context.dp(12), context.dp(6), context.dp(12), context.dp(6))
                background = context.pressable(HomeStyle.surface, 16)
                isFocusable = true
                setOnClickListener { click() }
            }, LayoutParams(-2, -2).apply { marginEnd = context.dp(6) })
        }
        if (AppEdition.showCompetition) {
            val quickRewards = InkRewardsEngine.quickRibbonSummary(context, ribbon.todayFocusMinutes)
            val statusSummary = buildString {
                append("Lv ${quickRewards.rank.current.level}")
                if (ribbon.streakDays > 0) append(" · ${ribbon.streakDays}d streak")
                append(" · ")
                append(if (quickRewards.chestReady) "Chest ready" else "${quickRewards.questsCompleted}/${quickRewards.questsTotal} today")
            }
            pill(statusSummary, highlight = true, click = openJournal)
            pill("Daily Spark") { showDailySparkDialog(items, excludedReading, ribbon, 0) }
        }
        if (ribbon.todayFocusMinutes > 0) pill("${ribbon.todayFocusMinutes}m focused", click = openFocusStudio)
        if (ribbon.dueCards > 0) pill("${ribbon.dueCards} cards due", highlight = true, click = openFlashcards)
        if (ribbon.unreadFeeds > 0) pill("${ribbon.unreadFeeds} unread", click = { openSection(LibrarySearchKind.FEED) })
        if (strip.childCount > 0) {
            addView(android.widget.HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(strip)
            }, LayoutParams(-1, -2).apply { bottomMargin = context.dp(12) })
        }

        val resume = continueShelf(items, excludedReading)
        if (resume.isNotEmpty()) {
            addView(hero(resume.first()), LayoutParams(-1, -2))
            if (resume.size > 1) {
                addView(link("Recently opened") { showContinueList(resume) },
                    LayoutParams(-1, context.dp(42)).apply { topMargin = context.dp(4) })
            }
        } else {
            val empty = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(context.dp(18), context.dp(18), context.dp(18), context.dp(18))
                background = context.surface(HomeStyle.surface, 20, HomeStyle.rule)
                addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(ImageView(context).apply {
                        scaleType = ImageView.ScaleType.CENTER
                        setImageDrawable(InkIconDrawable(InkIcon.SPARKLE, HomeStyle.accent, context.dp(13)))
                        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LayoutParams(context.dp(15), context.dp(15)))
                    addView(context.text("YOUR QUIET STUDIO", 11f, HomeStyle.muted, "sans-serif-medium").apply {
                        letterSpacing = 0.08f
                    }, LayoutParams(-2, -2).apply { marginStart = context.dp(6) })
                })
                addView(context.text(
                    if (items.isEmpty()) "Your library is empty" else "Start a title to see it here",
                    20f, HomeStyle.ink, ReaderStyle.activeHeadingFace,
                ).apply {
                    letterSpacing = -0.02f
                }, LayoutParams(-1, -2).apply { topMargin = context.dp(8) })
                addView(context.text(
                    if (items.isEmpty()) "Add books, comics, audiobooks, or music — or explore thousands of free classics."
                    else "Pick any shelf below to begin reading.",
                    13.5f, HomeStyle.muted,
                ), LayoutParams(-1, -2).apply { topMargin = context.dp(5) })
                val ctaRow = LinearLayout(context).apply {
                    val primaryBtn = LinearLayout(context).apply {
                        gravity = Gravity.CENTER
                        background = context.pressable(HomeStyle.accent, 12)
                        isFocusable = true
                        setOnClickListener { import() }
                        addView(ImageView(context).apply {
                            scaleType = ImageView.ScaleType.CENTER
                            setImageDrawable(InkIconDrawable(InkIcon.ADD, HomeStyle.onAccent, context.dp(14)))
                            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                        }, LayoutParams(context.dp(15), context.dp(15)))
                        addView(context.text("Add files", 13.5f, HomeStyle.onAccent, "sans-serif-medium"),
                            LayoutParams(-2, -2).apply { marginStart = context.dp(6) })
                    }
                    val secondaryBtn = LinearLayout(context).apply {
                        gravity = Gravity.CENTER
                        background = context.surface(HomeStyle.background, 12, HomeStyle.rule)
                        foreground = context.rippleForeground(12)
                        clipToOutline = true
                        isFocusable = true
                        setOnClickListener { openFreeLibrary() }
                        addView(ImageView(context).apply {
                            scaleType = ImageView.ScaleType.CENTER
                            setImageDrawable(InkIconDrawable(InkIcon.BOOK, HomeStyle.ink, context.dp(14)))
                            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                        }, LayoutParams(context.dp(15), context.dp(15)))
                        addView(context.text("Free Library", 13.5f, HomeStyle.ink, "sans-serif-medium"),
                            LayoutParams(-2, -2).apply { marginStart = context.dp(6) })
                    }
                    if (items.isEmpty()) {
                        addView(primaryBtn, LayoutParams(0, context.dp(42), 1f).apply { marginEnd = context.dp(8) })
                    }
                    addView(secondaryBtn, LayoutParams(0, context.dp(42), 1f))
                }
                addView(ctaRow, LayoutParams(-1, -2).apply { topMargin = context.dp(14) })
            }
            addView(empty, LayoutParams(-1, -2))
        }

        addView(sectionLabel("Shelves"), LayoutParams(-1, -2).apply { topMargin = context.dp(18); bottomMargin = context.dp(8) })
        val sections = items.groupBy(LibrarySearchHit::kind)
        val kinds = LibrarySearchKind.entries.filter { it != LibrarySearchKind.ALL && it != LibrarySearchKind.NOTES }
        val columns = 3
        val tileHeight = if (context.resources.configuration.screenWidthDp >= 600) 86 else 90
        for ((rowIdx, rowKinds) in kinds.chunked(columns).withIndex()) addView(LinearLayout(context).apply {
            for (kind in rowKinds) {
                val spacing = if (childCount > 0) context.dp(10) else 0
                addView(category(kind, sections[kind].orEmpty()), LayoutParams(0, -1, 1f).apply {
                    marginStart = spacing
                })
            }
        }, LayoutParams(-1, context.dp(tileHeight)).apply { if (rowIdx > 0) topMargin = context.dp(10) })

        addView(sectionLabel("Discover"), LayoutParams(-1, -2).apply { topMargin = context.dp(18); bottomMargin = context.dp(8) })
        val neutralTiles = preset == ColorPreset.MONOCHROME
        val discoverStrip = LinearLayout(context).apply {
            fun discoveryCard(title: String, subtitle: String, badge: String, accentArea: PaletteArea, click: () -> Unit): View {
                val fill = if (neutralTiles) {
                    blendARGB(HomeStyle.surface, HomeStyle.ink, if (ReaderStyle.light) 0.04f else 0.08f)
                } else {
                    blendARGB(HomeStyle.surface, accentArea.marker, if (ReaderStyle.light) 0.14f else 0.22f)
                }
                val border = if (neutralTiles) HomeStyle.rule else androidx.core.graphics.ColorUtils.setAlphaComponent(accentArea.marker, if (ReaderStyle.light) 52 else 68)
                val ink = readableOn(fill)
                val badgeBg = if (neutralTiles) {
                    blendARGB(fill, HomeStyle.ink, if (ReaderStyle.light) 0.08f else 0.14f)
                } else {
                    blendARGB(fill, accentArea.marker, 0.22f)
                }
                return LinearLayout(context).apply {
                    orientation = VERTICAL
                    setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
                    background = context.surface(fill, 16, border)
                    foreground = context.rippleForeground(16)
                    clipToOutline = true
                    isFocusable = true
                    setOnClickListener { click() }
                    val topRow = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
                    topRow.addView(ImageView(context).apply {
                        scaleType = ImageView.ScaleType.CENTER
                        setImageDrawable(InkIconDrawable(InkIcon.BOOK, if (neutralTiles) HomeStyle.accent else accentArea.accent, context.dp(16)))
                        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LayoutParams(context.dp(18), context.dp(18)))
                    topRow.addView(context.text(title, 16f, ink, ReaderStyle.activeHeadingFace).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    }, LayoutParams(0, -2, 1f).apply { marginStart = context.dp(8) })
                    topRow.addView(context.text(badge, 10.5f, ink, "sans-serif-medium").apply {
                        setPadding(context.dp(8), context.dp(3), context.dp(8), context.dp(3))
                        background = context.surface(badgeBg, 10)
                    })
                    addView(topRow)
                    addView(context.text(subtitle, 12.5f, if (neutralTiles) HomeStyle.muted else ink).apply {
                        if (!neutralTiles) alpha = 0.80f
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    }, LayoutParams(-1, -2).apply { topMargin = context.dp(5) })
                }
            }
            if (AppEdition.showBookstore) {
                addView(
                    discoveryCard("Free Library", "Classics, comics & audio", "Free", PaletteArea.BOOKS, openFreeLibrary),
                    LayoutParams(0, -2, 1f),
                )
                addView(
                    discoveryCard("Bookstore", "New releases & indie originals", "Store", PaletteArea.COMICS, openBookstore),
                    LayoutParams(0, -2, 1f).apply { marginStart = context.dp(10) },
                )
            } else {
                addView(
                    discoveryCard("Free Library", "Public-domain books, comics, audiobooks & cinema", "Free", PaletteArea.BOOKS, openFreeLibrary),
                    LayoutParams(-1, -2),
                )
            }
        }
        addView(discoverStrip, LayoutParams(-1, -2))
        if (ribbon.hasLiveFocusTimer) {
            val endAtMs = ribbon.activeFocusEndAtMs
            val phaseLabel = ribbon.activeFocusPhaseLabel
            val initialLeft = (endAtMs - System.currentTimeMillis()).coerceAtLeast(0L)
            val timerText = context.text(
                "Focus session · ${FocusTimerEngine.formatClock(initialLeft)} left",
                13f,
                HomeStyle.ink,
                "sans-serif-medium",
            ).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val timerPill = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(context.dp(12), context.dp(9), context.dp(12), context.dp(9))
                background = context.pressable(HomeStyle.surface, 10)
                isFocusable = true
                setOnClickListener { openFocusStudio() }
                addView(timerText, LayoutParams(0, -2, 1f))
                addView(context.text("Open ›", 13f, HomeStyle.accent, "sans-serif-medium"))
            }
            addView(timerPill, LayoutParams(-1, -2).apply { topMargin = context.dp(8) })
            val tick = object : Runnable {
                override fun run() {
                    if (!isAttachedToWindow) return
                    val left = endAtMs - System.currentTimeMillis()
                    if (left > 0L) {
                        timerText.text = "Focus session · ${FocusTimerEngine.formatClock(left)} left"
                        postDelayed(this, 1_000L)
                    } else {
                        timerText.text = "$phaseLabel complete"
                        liveTimerTick = null
                    }
                }
            }
            liveTimerTick = tick
            postDelayed(tick, 1_000L)
        }
        val activeAmbience = AmbientSoundscapeEngine.activePresetLabel()
        if (activeAmbience != null) {
            val pill = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(context.dp(12), context.dp(9), context.dp(12), context.dp(9))
                background = context.pressable(HomeStyle.surface, 10)
                isFocusable = true
                setOnClickListener { openAmbience() }
                addView(ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageDrawable(InkIconDrawable(InkIcon.AMBIENCE, HomeStyle.accent, context.dp(18)))
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LayoutParams(context.dp(24), context.dp(24)))
                addView(context.text("Focus ambience: $activeAmbience", 13f, HomeStyle.ink, "sans-serif-medium").apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LayoutParams(0, -2, 1f).apply { marginStart = context.dp(8) })
                addView(context.text("Adjust ›", 13f, HomeStyle.accent, "sans-serif-medium"))
            }
            addView(pill, LayoutParams(-1, -2).apply { topMargin = context.dp(8) })
        }
        fun utilityCard(label: String, icon: InkIcon, click: () -> Unit) = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            background = context.surface(HomeStyle.surface, 14, HomeStyle.rule)
            foreground = context.rippleForeground(14)
            clipToOutline = true
            isFocusable = true
            setOnClickListener { click() }
            addView(ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(InkIconDrawable(icon, HomeStyle.accent, context.dp(17)))
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LayoutParams(context.dp(18), context.dp(18)))
            addView(context.text(label, 11.5f, HomeStyle.ink, "sans-serif-medium").apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LayoutParams(-2, -2).apply { topMargin = context.dp(4) })
        }
        val utilities = LinearLayout(context).apply {
            addView(utilityCard("Focus", InkIcon.TIMER, openFocusStudio), LayoutParams(0, context.dp(56), 1f).apply { marginEnd = context.dp(8) })
            addView(utilityCard("Collections", InkIcon.FOLDER, collections), LayoutParams(0, context.dp(56), 1f).apply { marginEnd = context.dp(8) })
            addView(
                if (AppEdition.showSharedLibrary) utilityCard("Shared", InkIcon.SHARE, shared)
                else utilityCard("Support", InkIcon.HEART, openSupport),
                LayoutParams(0, context.dp(56), 1f).apply { marginEnd = context.dp(8) },
            )
            addView(utilityCard("Settings", InkIcon.EQ, settings), LayoutParams(0, context.dp(56), 1f))
        }
        addView(utilities, LayoutParams(-1, -2).apply { topMargin = context.dp(14); bottomMargin = context.dp(12) })
        post { covers.loadVisible() }
    }

    private fun hero(hit: LibrarySearchHit) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        val fill = blendARGB(HomeStyle.surface, HomeStyle.accent, if (ReaderStyle.light) .10f else .16f)
        val foregroundColor = readableOn(fill)
        background = context.surface(fill, 20, HomeStyle.rule)
        foreground = context.rippleForeground(20)
        clipToOutline = true
        isFocusable = true
        setOnClickListener { open(hit, true) }
        setPadding(context.dp(12), context.dp(12), context.dp(12), context.dp(12))
        val cropHeroArt = hit.kind == LibrarySearchKind.VIDEO || hit.kind == LibrarySearchKind.MUSIC ||
            hit.kind == LibrarySearchKind.AUDIOBOOK || hit.kind == LibrarySearchKind.PODCAST
        addView(art(hit.kind, hit, crop = cropHeroArt), LayoutParams(context.dp(76), context.dp(102)))
        addView(heroCopy(hit, foregroundColor), LayoutParams(0, -2, 1f).apply { marginStart = context.dp(14) })
    }

    private fun heroCopy(hit: LibrarySearchHit, color: Int) =
        LinearLayout(context).apply {
            orientation = VERTICAL
            addView(context.text("CONTINUE READING", 10.5f, HomeStyle.accent, "sans-serif-medium").apply {
                letterSpacing = 0.07f
            })
            addView(context.text(hit.title, 20f, color, ReaderStyle.activeHeadingFace).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                letterSpacing = -0.02f
            }, LayoutParams(-1, -2).apply { topMargin = context.dp(3) })
            hit.progressPercent?.let { percent ->
                addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(android.widget.ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = 100
                        progress = percent
                        progressTintList = ColorStateList.valueOf(color)
                        progressBackgroundTintList = ColorStateList.valueOf(androidx.core.graphics.ColorUtils.setAlphaComponent(color, 55))
                        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LayoutParams(0, context.dp(5), 1f))
                    addView(context.text("$percent%", 12.5f, color, "sans-serif-medium"),
                        LayoutParams(-2, -2).apply { marginStart = context.dp(8) })
                }, LayoutParams(-1, -2).apply { topMargin = context.dp(8) })
            }
            addView(context.text(hit.subtitle.ifBlank { hit.kind.label }, 13f, HomeStyle.muted).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }, LayoutParams(-1, -2).apply { topMargin = context.dp(4) })
        }

    private fun category(kind: LibrarySearchKind, section: List<LibrarySearchHit>): View {
        val palette = when (kind) {
            LibrarySearchKind.COMIC -> PaletteArea.COMICS
            LibrarySearchKind.BOOK -> PaletteArea.BOOKS
            LibrarySearchKind.AUDIOBOOK -> PaletteArea.AUDIO
            LibrarySearchKind.MUSIC -> PaletteArea.MUSIC
            LibrarySearchKind.VIDEO -> PaletteArea.VIDEO
            LibrarySearchKind.PODCAST -> PaletteArea.AUDIO
            LibrarySearchKind.RADIO -> PaletteArea.MUSIC
            LibrarySearchKind.FEED -> PaletteArea.FEEDS
            LibrarySearchKind.NOTES -> PaletteArea.NOTES
            LibrarySearchKind.ALL -> error("Only media sections have a category tile")
        }
        val neutralTiles = preset == ColorPreset.MONOCHROME
        val fill = when {
            preset.solidHomeTiles -> palette.marker
            neutralTiles -> blendARGB(HomeStyle.surface, HomeStyle.ink, if (ReaderStyle.light) 0.03f else 0.06f)
            else -> blendARGB(HomeStyle.surface, palette.marker, if (ReaderStyle.light) 0.14f else 0.20f)
        }
        val border = if (neutralTiles) HomeStyle.rule
        else androidx.core.graphics.ColorUtils.setAlphaComponent(palette.marker, if (ReaderStyle.light) 48 else 64)
        val color = readableOn(fill)
        val iconTint = if (neutralTiles) palette.accent else color
        return FrameLayout(context).apply {
            background = context.surface(fill, preset.tileRadius, border)
            foreground = context.rippleForeground(preset.tileRadius)
            clipToOutline = true
            isFocusable = true
            setOnClickListener { openSection(kind) }
            section.firstOrNull { it.readingEntry != null || it.artworkSource != null }?.let { hit ->
                addView(art(kind, hit, crop = true).apply { alpha = .42f },
                    FrameLayout.LayoutParams(context.dp(80), -1, Gravity.END))
                addView(View(context).apply {
                    val direction = if (layoutDirection == LAYOUT_DIRECTION_RTL) {
                        GradientDrawable.Orientation.RIGHT_LEFT
                    } else GradientDrawable.Orientation.LEFT_RIGHT
                    background = GradientDrawable(direction, intArrayOf(fill, Color.TRANSPARENT))
                }, FrameLayout.LayoutParams(context.dp(80), -1, Gravity.END))
            }
            if (section.isNotEmpty()) {
                val countBadge = context.text(section.size.toString(), 11f, if (neutralTiles) HomeStyle.muted else color, "sans-serif-medium").apply {
                    alpha = 0.75f
                    setPadding(context.dp(10), context.dp(8), context.dp(10), context.dp(4))
                }
                addView(countBadge, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END))
            }
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.BOTTOM or Gravity.START
                setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(10))
                addView(ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageDrawable(InkIconDrawable(kind.icon, iconTint, context.dp(20)))
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LayoutParams(context.dp(22), context.dp(22)))
                addView(context.text(kind.label, 14.5f, color, ReaderStyle.activeHeadingFace).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LayoutParams(-1, -2).apply { topMargin = context.dp(6) })
            }, FrameLayout.LayoutParams(-1, -1))
        }
    }

    private fun showDailySparkDialog(
        items: List<LibrarySearchHit>,
        excludedReading: Set<String>,
        ribbon: HomeStatusRibbon,
        offset: Int,
    ) {
        val spark = InkRewardsEngine.dailySpark(context, offset)
        android.app.AlertDialog.Builder(context)
            .setTitle("✨ Daily Spark · ${spark.kind}")
            .setMessage("“${spark.quote}”\n\n— ${spark.source}")
            .setNeutralButton("Another") { _, _ ->
                showDailySparkDialog(items, excludedReading, ribbon, offset + 1)
            }
            .setNegativeButton("Close", null)
            .setPositiveButton("✓ Keep & Reflect (+25 XP)") { _, _ ->
                InkRewardsEngine.recordEvent(context, "spark_review", 25)
                render(items, excludedReading, ribbon)
            }
            .inkShow(DialogPalette.Home)
    }

    private fun showContinueList(resume: List<LibrarySearchHit>) {
        android.app.AlertDialog.Builder(context).setTitle("Continue")
            .setItems(resume.map { "${it.title}\n${it.kind.label}" }.toTypedArray()) { _, index ->
                open(resume[index], true)
            }
            .setNegativeButton("Close", null).inkShow(DialogPalette.Home)
    }

    private fun art(kind: LibrarySearchKind, item: LibrarySearchHit?, crop: Boolean = false) = ImageView(context).apply {
        val fill = when (kind) {
            LibrarySearchKind.BOOK -> BookStyle.surface
            LibrarySearchKind.AUDIOBOOK, LibrarySearchKind.PODCAST -> AudioStyle.surface
            LibrarySearchKind.MUSIC, LibrarySearchKind.RADIO -> MusicColors.surface
            LibrarySearchKind.VIDEO -> VideoColors.surface
            LibrarySearchKind.COMIC -> ReaderStyle.SURFACE
            LibrarySearchKind.FEED -> FeedsStyle.surface
            LibrarySearchKind.NOTES -> NotesStyle.surface
            else -> HomeStyle.surface
        }
        val tint = when (kind) {
            LibrarySearchKind.BOOK -> BookStyle.accent
            LibrarySearchKind.AUDIOBOOK, LibrarySearchKind.PODCAST -> AudioStyle.accent
            LibrarySearchKind.MUSIC, LibrarySearchKind.RADIO -> MusicColors.accent
            LibrarySearchKind.VIDEO -> VideoColors.accent
            LibrarySearchKind.COMIC -> ReaderStyle.ACCENT
            LibrarySearchKind.FEED -> FeedsStyle.accent
            LibrarySearchKind.NOTES -> NotesStyle.accent
            else -> HomeStyle.ink
        }
        background = context.surface(fill, 6)
        clipToOutline = true
        scaleType = if (crop) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
        setImageDrawable(InkIconDrawable(kind.icon, tint, context.dp(24)))
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        val entry = item?.readingEntry
        if (entry != null) {
            covers.bind(entry, this)
            targets += this
        } else if (item != null) loadCover(item, this)
    }

    private fun link(label: String, run: () -> Unit) = context.text(label, 14f, HomeStyle.accent, "sans-serif-medium").apply {
        gravity = Gravity.CENTER
        setPadding(context.dp(9), 0, context.dp(9), 0)
        background = context.pressable(HomeStyle.background, 5)
        isFocusable = true
        setOnClickListener { run() }
    }
}
