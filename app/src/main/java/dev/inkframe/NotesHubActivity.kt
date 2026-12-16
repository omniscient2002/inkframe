package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text

/**
 * Unified Cross-Library Notes & Highlights Studio:
 * aggregates highlights, notes, vocabulary definitions, audiobook bookmarks,
 * podcast snips, and cinema scene bookmarks with Readwise-style Daily Review,
 * `#tag` filtering, Editorial Quote Card PNG export, and full Obsidian Markdown export.
 */
internal class NotesHubActivity : Activity() {
    companion object {
        const val EXTRA_TAB = "notes_tab"
    }

    private enum class Tab(val label: String) { VAULT("All"), REVIEW("Review"), CARDS("Cards"), QUICK("Stickies") }

    private val quickStore by lazy { QuickNotesStore(this) }
    private val flashcardStore by lazy { FlashcardStore(this) }
    private val uiHandler = Handler(Looper.getMainLooper())
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "InkframeNotesBg").apply { isDaemon = true }
    }
    private var loadGeneration = 0
    private var allItems: List<VaultItem> = emptyList()
    private var activeTab = Tab.VAULT
    private var searchQuery = ""
    private var kindFilter: VaultSourceKind? = null
    private var tagFilter: String? = null
    private var reviewIndex = 0
    private var dailyDeck: List<VaultItem> = emptyList()
    private var dueDeck: List<Pair<VaultItem, FlashcardSchedule>> = emptyList()
    private var cardRevealed = false

    private lateinit var root: LinearLayout
    private lateinit var tabBar: LinearLayout
    private lateinit var contentList: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        loadAppAppearance()
        super.onCreate(savedInstanceState)
        MediaCategoryMotion.configureClose(this)
        applyAppSystemBars()

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(NotesStyle.background)
            if (Build.VERSION.SDK_INT >= 30) {
                setOnApplyWindowInsetsListener { v, insets ->
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                    insets
                }
            }
        }

        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(6))
            addView(ReaderIcon(this@NotesHubActivity, ReaderIcon.Glyph.LIBRARY, "Back") { finish() }.apply {
                tintOverride = NotesStyle.ink
                background = pressable(NotesStyle.surface, 12)
            }, LinearLayout.LayoutParams(dp(44), dp(44)))

            addView(text("Notes & Highlights", 22f, NotesStyle.ink, "serif").apply {
                setPadding(dp(12), 0, dp(8), 0)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                isAccessibilityHeading = true
            }, LinearLayout.LayoutParams(0, -2, 1f))

            addView(text("+ Note", 14f, NotesStyle.onAccent, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(dp(14), 0, dp(14), 0)
                background = pressable(NotesStyle.accent, 20)
                setOnClickListener { promptQuickNote() }
            }, LinearLayout.LayoutParams(-2, dp(40)))
        }
        root.addView(header)

        tabBar = LinearLayout(this).apply { setPadding(dp(14), dp(2), dp(14), dp(6)) }
        root.addView(tabBar)

        contentList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(28))
        }
        root.addView(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(contentList)
        }, LinearLayout.LayoutParams(-1, 0, 1f))

        setContentView(root)
        intent.getStringExtra(EXTRA_TAB)?.let { requested ->
            Tab.entries.firstOrNull { it.name.equals(requested, ignoreCase = true) }?.let { activeTab = it }
        }
        reloadData()
    }

    private fun reloadData() {
        val gen = ++loadGeneration
        worker.execute {
            val loaded = KnowledgeVault.loadAll(applicationContext)
            val daily = KnowledgeVault.selectDailyReview(loaded)
            val due = FlashcardEngine.dueCards(loaded, flashcardStore.loadAll())
            uiHandler.post {
                if (isDestroyed || gen != loadGeneration) return@post
                allItems = loaded
                dailyDeck = daily
                dueDeck = due
                reviewIndex = 0
                cardRevealed = false
                render()
            }
        }
    }

    private fun render() {
        renderTabs()
        contentList.removeAllViews()
        when (activeTab) {
            Tab.VAULT -> renderVaultTab(quickOnly = false)
            Tab.REVIEW -> renderDailyReviewTab()
            Tab.CARDS -> renderFlashcardsTab()
            Tab.QUICK -> renderVaultTab(quickOnly = true)
        }
    }

    private fun renderTabs() {
        tabBar.removeAllViews()
        Tab.entries.forEachIndexed { idx, tab ->
            val active = tab == activeTab
            val label = when (tab) {
                Tab.VAULT -> "All (${allItems.size})"
                Tab.REVIEW -> if (dailyDeck.isNotEmpty()) "Review (${dailyDeck.size})" else "Review"
                Tab.CARDS -> if (dueDeck.isNotEmpty()) "Cards (${dueDeck.size})" else "Cards"
                Tab.QUICK -> "Stickies (${allItems.count { it.kind == VaultSourceKind.QUICK_NOTE }})"
            }
            tabBar.addView(text(label, 12f, if (active) NotesStyle.onAccent else NotesStyle.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                background = pressable(if (active) NotesStyle.accent else NotesStyle.surface, 10)
                setOnClickListener {
                    activeTab = tab
                    cardRevealed = false
                    render()
                }
            }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { if (idx > 0) marginStart = dp(6) })
        }
    }

    private fun renderFlashcardsTab() {
        if (allItems.isEmpty()) {
            contentList.addView(surfaceCard {
                addView(text("Study Flashcards", 20f, NotesStyle.ink, "serif"))
                addView(text("Save highlights, new words, or sticky notes to review and remember them here.",
                    14f, NotesStyle.muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            })
            return
        }
        if (dueDeck.isEmpty()) {
            contentList.addView(surfaceCard {
                addView(text("✓ All due cards mastered for today!", 21f, NotesStyle.accent, "serif"))
                addView(text("Your SM-2 spaced-repetition queue is clear across ${allItems.size} vault cards. Come back tomorrow, or export an Anki-ready TSV deck.",
                    14f, NotesStyle.muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
                addView(text("Export Anki Deck (.tsv)", 14f, NotesStyle.onAccent, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    background = pressable(NotesStyle.accent, 10)
                    setOnClickListener { exportAnkiDeck() }
                }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(14) })
            })
            return
        }

        val (item, schedule) = dueDeck.first()
        val prompt = FlashcardEngine.buildPrompt(item)

        val topStatus = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        topStatus.addView(text("${dueDeck.size} DUE TODAY · SM-2 ACTIVE RECALL", 11f, NotesStyle.accent, "sans-serif-medium"),
            LinearLayout.LayoutParams(0, -2, 1f))
        topStatus.addView(text("Anki .tsv", 12f, NotesStyle.accent, "sans-serif-medium").apply {
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = pressable(NotesStyle.surface, 8)
            setOnClickListener { exportAnkiDeck() }
        })
        contentList.addView(topStatus, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        contentList.addView(surfaceCard {
            addView(text(prompt.frontLabel, 11f, NotesStyle.accent, "sans-serif-medium"))
            addView(text(prompt.frontText, 19f, NotesStyle.ink, "serif").apply {
                setLineSpacing(dp(4).toFloat(), 1.15f)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

            if (cardRevealed) {
                addView(View(this@NotesHubActivity).apply { setBackgroundColor(NotesStyle.rule) },
                    LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(14); bottomMargin = dp(14) })
                addView(text("ANSWER", 11f, NotesStyle.accent, "sans-serif-medium"))
                addView(text(prompt.backText, 17f, NotesStyle.ink, "serif").apply {
                    setLineSpacing(dp(3).toFloat(), 1.15f)
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
                if (prompt.backNote.isNotBlank()) {
                    addView(text(prompt.backNote, 13f, NotesStyle.muted).apply {
                        setTypeface(typeface, Typeface.ITALIC)
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
                }
            }
        })

        if (!cardRevealed) {
            contentList.addView(text("Show Answer", 15f, NotesStyle.onAccent, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                background = pressable(NotesStyle.accent, 12)
                setOnClickListener {
                    cardRevealed = true
                    render()
                }
            }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(14) })
        } else {
            val row = LinearLayout(this).apply { setPadding(0, dp(14), 0, 0) }
            RecallRating.entries.forEachIndexed { idx, rating ->
                val intervalText = FlashcardEngine.previewIntervalLabel(schedule, rating)
                val primary = rating == RecallRating.GOOD
                row.addView(text("${rating.label}\n$intervalText", 12f,
                    if (primary) NotesStyle.onAccent else NotesStyle.ink, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    background = pressable(if (primary) NotesStyle.accent else NotesStyle.surface, 10)
                    setOnClickListener {
                        val next = FlashcardEngine.review(schedule, rating)
                        flashcardStore.save(next)
                        dueDeck = if (rating == RecallRating.AGAIN) {
                            dueDeck.drop(1) + (item to next)
                        } else {
                            dueDeck.drop(1)
                        }
                        cardRevealed = false
                        render()
                    }
                }, LinearLayout.LayoutParams(0, dp(52), 1f).apply { if (idx > 0) marginStart = dp(6) })
            }
            contentList.addView(row)
        }
    }

    private fun exportAnkiDeck() {
        val tsv = FlashcardEngine.exportAnkiTsv(allItems)
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/tab-separated-values"
            putExtra(Intent.EXTRA_SUBJECT, "Inkframe Flashcards (Anki TSV)")
            putExtra(Intent.EXTRA_TEXT, tsv)
        }
        startActivity(Intent.createChooser(share, "Export Anki Deck (.tsv)"))
    }

    private fun renderDailyReviewTab() {
        if (allItems.isEmpty()) {
            contentList.addView(surfaceCard {
                addView(text("Daily Review awaits your first highlight", 20f, NotesStyle.ink, "serif"))
                addView(text("Highlight any passage in Books or Feeds, save a Podcast snip or Cinema scene, or write a Quick Note. Each day Inkframe resurfaces 5 gems so you never forget what moved you.",
                    14f, NotesStyle.muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            })
            return
        }
        if (dailyDeck.isEmpty() || reviewIndex >= dailyDeck.size) {
            contentList.addView(surfaceCard {
                addView(text("✨ Daily Review complete!", 22f, NotesStyle.accent, "serif"))
                addView(text("You reviewed today’s resurfaced highlights. Come back tomorrow for a fresh spaced-repetition deck, or browse all ${allItems.size} items in Vault.",
                    14f, NotesStyle.muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
                addView(text("Review another set", 14f, NotesStyle.onAccent, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    background = pressable(NotesStyle.accent, 10)
                    setOnClickListener {
                        dailyDeck = allItems.shuffled().take(5)
                        reviewIndex = 0
                        render()
                    }
                }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(14) })
            })
            return
        }

        val item = dailyDeck[reviewIndex]
        contentList.addView(text("CARD ${reviewIndex + 1} OF ${dailyDeck.size} · DAILY REVIEW", 11f, NotesStyle.accent, "sans-serif-medium"),
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        contentList.addView(surfaceCard {
            addView(text("${item.kind.label} · ${item.sourceTitle}", 12f, NotesStyle.accent, "sans-serif-medium"))
            if (item.locationLabel.isNotBlank()) {
                addView(text(item.locationLabel, 11f, NotesStyle.muted))
            }
            addView(text("“${item.quote}”", 20f, NotesStyle.ink, "serif").apply {
                setLineSpacing(dp(4).toFloat(), 1.15f)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
            if (item.note.isNotBlank()) {
                addView(text(item.note, 14f, NotesStyle.muted).apply {
                    setTypeface(typeface, Typeface.ITALIC)
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            }
            if (item.tags.isNotEmpty()) {
                addView(text(item.tags.joinToString("  ") { "#$it" }, 12f, NotesStyle.accent),
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            }
        })

        val actions = LinearLayout(this).apply { setPadding(0, dp(12), 0, 0) }
        actions.addView(text(if (item.favorite) "★ Starred" else "☆ Star", 13f, NotesStyle.ink, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(NotesStyle.surface, 10)
            setOnClickListener {
                KnowledgeVault.toggleFavorite(this@NotesHubActivity, item.id)
                allItems = KnowledgeVault.loadAll(this@NotesHubActivity)
                dailyDeck = dailyDeck.map { if (it.id == item.id) it.copy(favorite = !it.favorite) else it }
                render()
            }
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(6) })

        actions.addView(text("🎨 Quote Card", 13f, NotesStyle.ink, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(NotesStyle.surface, 10)
            setOnClickListener { QuoteCardRenderer.showPreviewDialog(this@NotesHubActivity, item) }
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(6) })

        actions.addView(text("Keep & Next ›", 13f, NotesStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(NotesStyle.accent, 10)
            setOnClickListener {
                KnowledgeVault.markReviewedToday(this@NotesHubActivity, item.id)
                reviewIndex++
                render()
            }
        }, LinearLayout.LayoutParams(0, dp(44), 1.2f))
        contentList.addView(actions)
    }

    private fun renderVaultTab(quickOnly: Boolean) {
        val searchBox = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val queryField = EditText(this).apply {
            hint = "Search quotes, notes, books, #tags…"
            isSingleLine = true
            setText(searchQuery)
            setSelection(length())
            setTextColor(NotesStyle.ink)
            setHintTextColor(NotesStyle.muted)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = surface(NotesStyle.surface, 10)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun afterTextChanged(s: Editable?) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    val next = s?.toString().orEmpty()
                    if (next != searchQuery) {
                        searchQuery = next
                        renderItemsSection(quickOnly)
                    }
                }
            })
        }
        searchBox.addView(queryField, LinearLayout.LayoutParams(0, dp(44), 1f))
        searchBox.addView(text("Export .md", 12f, NotesStyle.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), 0)
            background = pressable(NotesStyle.surface, 10)
            setOnClickListener { exportVaultDialog() }
        }, LinearLayout.LayoutParams(-2, dp(44)).apply { marginStart = dp(6) })
        contentList.addView(searchBox)

        if (!quickOnly) {
            val chipScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val chipRow = LinearLayout(this)
            val kinds: List<VaultSourceKind?> = listOf(null) + VaultSourceKind.entries
            kinds.forEach { k ->
                val selected = kindFilter == k
                chipRow.addView(text(k?.label ?: "All", 12f, if (selected) NotesStyle.onAccent else NotesStyle.ink, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(6), dp(12), dp(6))
                    background = pressable(if (selected) NotesStyle.accent else NotesStyle.surface, 14)
                    setOnClickListener {
                        kindFilter = k
                        render()
                    }
                }, LinearLayout.LayoutParams(-2, dp(34)).apply { marginEnd = dp(6) })
            }
            chipScroll.addView(chipRow)
            contentList.addView(chipScroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }

        val tags = KnowledgeVault.allTags(allItems)
        if (tags.isNotEmpty()) {
            val tagScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val tagRow = LinearLayout(this)
            tags.take(12).forEach { (tag, count) ->
                val active = tagFilter == tag
                tagRow.addView(text("#$tag ($count)", 11f, if (active) NotesStyle.onAccent else NotesStyle.accent, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    background = pressable(if (active) NotesStyle.accent else NotesStyle.surface, 12)
                    setOnClickListener {
                        tagFilter = if (active) null else tag
                        render()
                    }
                }, LinearLayout.LayoutParams(-2, dp(30)).apply { marginEnd = dp(6) })
            }
            tagScroll.addView(tagRow)
            contentList.addView(tagScroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }

        val itemsHolder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            tag = "vault-items-holder"
        }
        contentList.addView(itemsHolder)
        renderItemsSection(quickOnly)
    }

    private fun renderItemsSection(quickOnly: Boolean) {
        val holder = contentList.findViewWithTag<LinearLayout>("vault-items-holder") ?: return
        holder.removeAllViews()
        val effectiveKind = if (quickOnly) VaultSourceKind.QUICK_NOTE else kindFilter
        val filtered = KnowledgeVault.searchAndFilter(allItems, searchQuery, effectiveKind, tagFilter)
        if (filtered.isEmpty()) {
            holder.addView(text(
                if (allItems.isEmpty()) "No highlights or notes yet. Select text in any book or RSS article, or tap + Note above."
                else "No notes match your search or filter.",
                14f, NotesStyle.muted,
            ), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            return
        }
        filtered.forEach { item ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = pressable(NotesStyle.surface, 12)
                setOnClickListener { openVaultItemActions(item) }
                val meta = listOfNotNull(
                    item.kind.label,
                    item.sourceTitle,
                    item.locationLabel.takeIf { it.isNotBlank() },
                    if (item.favorite) "★" else null,
                ).joinToString(" · ")
                addView(text(meta, 11f, NotesStyle.accent, "sans-serif-medium").apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                addView(text("“${item.quote}”", 15f, NotesStyle.ink, "serif").apply {
                    maxLines = 5
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
                if (item.note.isNotBlank()) {
                    addView(text(item.note, 13f, NotesStyle.muted).apply {
                        maxLines = 3
                        ellipsize = TextUtils.TruncateAt.END
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
                }
                if (item.tags.isNotEmpty()) {
                    addView(text(item.tags.joinToString(" ") { "#$it" }, 11f, NotesStyle.accent),
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
                }
            }
            holder.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
    }

    private fun openVaultItemActions(item: VaultItem) {
        val actions = mutableListOf<Pair<String, () -> Unit>>(
            "🎨 Create Editorial Quote Card PNG" to { QuoteCardRenderer.showPreviewDialog(this, item) },
            (if (item.favorite) "Remove star" else "★ Star for Daily Review") to {
                KnowledgeVault.toggleFavorite(this, item.id)
                reloadData()
            },
            "Copy quote" to {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Quote", item.quote))
                inkNotice("Copied quote", DialogPalette.Notes)
            },
        )
        if (item.kind == VaultSourceKind.QUICK_NOTE) {
            actions.add(0, "✎ Open in Markdown Note Studio" to {
                MarkdownNoteTools.showEditorDialog(this, existing = item) { reloadData() }
            })
            actions += "Delete quick note" to {
                quickStore.deleteNote(item.id)
                reloadData()
            }
        }
        AlertDialog.Builder(this).setTitle(item.sourceTitle)
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
            .setNegativeButton("Close", null).inkShow(DialogPalette.Notes)
    }

    private fun promptQuickNote() {
        MarkdownNoteTools.showEditorDialog(this, existing = null) { reloadData() }
    }

    private fun exportVaultDialog() {
        val md = KnowledgeVault.exportVaultMarkdown(allItems)
        AlertDialog.Builder(this)
            .setTitle("Export Notes (${allItems.size})")
            .setMessage("Save or share all your sticky notes, highlights, and bookmarks as clean readable text.")
            .setNegativeButton("Close", null)
            .setNeutralButton("Copy All") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Inkframe Notes", md))
                inkNotice("Copied all notes", DialogPalette.Notes)
            }
            .setPositiveButton("Share") { _, _ ->
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/markdown"
                    putExtra(Intent.EXTRA_SUBJECT, "Inkframe Notes")
                    putExtra(Intent.EXTRA_TEXT, md)
                }
                startActivity(Intent.createChooser(share, "Share Notes"))
            }.inkShow(DialogPalette.Notes)
    }

    private fun surfaceCard(build: LinearLayout.() -> Unit): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(18), dp(18), dp(18))
        background = surface(NotesStyle.surface, 16)
        build()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        MediaCategoryMotion.finishLegacy(this)
    }
}
