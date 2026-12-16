package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.EditText
import android.widget.LinearLayout
import dev.inkframe.ReaderStyle.dp

internal data class SnapshotFeedEntry(val title: String, val feedUrl: String)
internal data class SnapshotPodcastEntry(
    val title: String,
    val feedUrl: String,
    val introSkipSec: Int = 0,
    val outroSkipSec: Int = 0,
)
internal data class SnapshotCollectionEntry(val name: String, val items: List<CrossMediaRef>)

internal data class SnapshotPreferences(
    val colorPreset: String = ColorPreset.MONOCHROME.name,
    val themeMode: String = "system",
    val oledBlack: Boolean = false,
    val customAccent: String = "",
    val customHeadingFace: String = "",
    val volumePageKeys: Boolean = false,
    val epubBionic: Boolean = false,
    val epubRuler: Boolean = false,
    val journalGoal: Int = 0,
)

internal data class WorkspaceSnapshotData(
    val version: Int = 1,
    val exportedAtMs: Long = System.currentTimeMillis(),
    val preferences: SnapshotPreferences = SnapshotPreferences(),
    val feeds: List<SnapshotFeedEntry> = emptyList(),
    val podcasts: List<SnapshotPodcastEntry> = emptyList(),
    val podcastSnips: List<PodcastSnip> = emptyList(),
    val quickNotes: List<VaultItem> = emptyList(),
    val flashcards: List<FlashcardSchedule> = emptyList(),
    val collections: List<SnapshotCollectionEntry> = emptyList(),
    val radioFavorites: List<RadioStation> = emptyList(),
)

internal data class SnapshotRestoreSummary(
    val feedsAdded: Int,
    val podcastsAdded: Int,
    val snipsAdded: Int,
    val notesAdded: Int,
    val flashcardsMerged: Int,
    val collectionsMerged: Int,
    val themeChanged: Boolean,
)

/**
 * Pure-Kotlin portable Workspace Brain Snapshot (.json) codec and non-destructive merge engine.
 * Preserves a user's RSS subscriptions, Podcast shows + skip offsets + snips, Notes Vault,
 * SM-2 Flashcards, Cross-Media Collections, Reading Goal, and Custom Theme Studio settings
 * independently of heavy media files.
 */
internal object WorkspaceSnapshot {
    private const val SIGNATURE = "inkframe-workspace-snapshot"
    private const val MAX_BYTES = 4 * 1024 * 1024

    fun encode(data: WorkspaceSnapshotData): String = buildString {
        append('{')
        append("\"signature\":\"").append(SIGNATURE).append("\",")
        append("\"version\":").append(data.version).append(',')
        append("\"exportedAtMs\":").append(data.exportedAtMs).append(',')

        append("\"preferences\":[{")
        val p = data.preferences
        append("\"colorPreset\":\"").append(MiniJson.escape(p.colorPreset)).append("\",")
        append("\"themeMode\":\"").append(MiniJson.escape(p.themeMode)).append("\",")
        append("\"oledBlack\":").append(p.oledBlack).append(',')
        append("\"customAccent\":\"").append(MiniJson.escape(p.customAccent)).append("\",")
        append("\"customHeadingFace\":\"").append(MiniJson.escape(p.customHeadingFace)).append("\",")
        append("\"volumePageKeys\":").append(p.volumePageKeys).append(',')
        append("\"epubBionic\":").append(p.epubBionic).append(',')
        append("\"epubRuler\":").append(p.epubRuler).append(',')
        append("\"journalGoal\":").append(p.journalGoal)
        append("}],")

        append("\"feeds\":[")
        data.feeds.forEachIndexed { idx, f ->
            if (idx > 0) append(',')
            append("{\"title\":\"").append(MiniJson.escape(f.title))
                .append("\",\"feedUrl\":\"").append(MiniJson.escape(f.feedUrl)).append("\"}")
        }
        append("],")

        append("\"podcasts\":[")
        data.podcasts.forEachIndexed { idx, pod ->
            if (idx > 0) append(',')
            append("{\"title\":\"").append(MiniJson.escape(pod.title))
                .append("\",\"feedUrl\":\"").append(MiniJson.escape(pod.feedUrl))
                .append("\",\"introSkipSec\":").append(pod.introSkipSec)
                .append(",\"outroSkipSec\":").append(pod.outroSkipSec).append('}')
        }
        append("],")

        append("\"podcastSnips\":").append(PodcastEngine.encodeSnips(data.podcastSnips)).append(',')

        append("\"quickNotes\":[")
        data.quickNotes.forEachIndexed { idx, n ->
            if (idx > 0) append(',')
            append("{\"id\":\"").append(MiniJson.escape(n.id))
                .append("\",\"title\":\"").append(MiniJson.escape(n.sourceTitle))
                .append("\",\"location\":\"").append(MiniJson.escape(n.locationLabel))
                .append("\",\"quote\":\"").append(MiniJson.escape(n.quote))
                .append("\",\"note\":\"").append(MiniJson.escape(n.note))
                .append("\",\"color\":\"").append(MiniJson.escape(n.color))
                .append("\",\"createdAt\":").append(n.createdAt).append('}')
        }
        append("],")

        append("\"flashcards\":").append(FlashcardEngine.encodeSchedules(data.flashcards)).append(',')

        append("\"collections\":[")
        data.collections.forEachIndexed { idx, col ->
            if (idx > 0) append(',')
            append("{\"name\":\"").append(MiniJson.escape(col.name))
                .append("\",\"refsJson\":\"").append(MiniJson.escape(CrossMediaCollections.encodeRefs(col.items)))
                .append("\"}")
        }
        append("],")

        append("\"radioFavorites\":").append(RadioEngine.encodeStations(data.radioFavorites))
        append('}')
    }

    fun decode(raw: String): WorkspaceSnapshotData {
        require(raw.length in 20..MAX_BYTES) { "Snapshot file is empty or exceeds the 4 MB limit." }
        require(raw.contains("\"$SIGNATURE\"")) { "Not a valid Inkframe Workspace Snapshot." }
        val version = Regex("\"version\"\\s*:\\s*(\\d+)").find(raw)?.groupValues?.get(1)?.toIntOrNull()
        require(version == 1) { "Unsupported Workspace Snapshot version." }
        val exportedAt = Regex("\"exportedAtMs\"\\s*:\\s*(\\d+)").find(raw)?.groupValues?.get(1)?.toLongOrNull() ?: 0L

        val prefMap = extractRootArray(raw, "preferences")?.let(MiniJson::parseObjectsArray)?.firstOrNull().orEmpty()
        val prefs = SnapshotPreferences(
            colorPreset = prefMap["colorPreset"].orEmpty().ifBlank { ColorPreset.MONOCHROME.name },
            themeMode = prefMap["themeMode"].orEmpty().ifBlank { "system" },
            oledBlack = prefMap["oledBlack"] == "true",
            customAccent = prefMap["customAccent"].orEmpty(),
            customHeadingFace = prefMap["customHeadingFace"].orEmpty(),
            volumePageKeys = prefMap["volumePageKeys"] == "true",
            epubBionic = prefMap["epubBionic"] == "true",
            epubRuler = prefMap["epubRuler"] == "true",
            journalGoal = prefMap["journalGoal"]?.toIntOrNull()?.coerceIn(0, 1000) ?: 0,
        )

        val feeds = extractRootArray(raw, "feeds")?.let(MiniJson::parseObjectsArray).orEmpty().mapNotNull { m ->
            val url = m["feedUrl"]?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
                ?: return@mapNotNull null
            SnapshotFeedEntry(m["title"].orEmpty().ifBlank { url }, url)
        }

        val podcasts = extractRootArray(raw, "podcasts")?.let(MiniJson::parseObjectsArray).orEmpty().mapNotNull { m ->
            val url = m["feedUrl"]?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
                ?: return@mapNotNull null
            SnapshotPodcastEntry(
                title = m["title"].orEmpty().ifBlank { url },
                feedUrl = url,
                introSkipSec = m["introSkipSec"]?.toIntOrNull()?.coerceIn(0, 600) ?: 0,
                outroSkipSec = m["outroSkipSec"]?.toIntOrNull()?.coerceIn(0, 600) ?: 0,
            )
        }

        val snips = extractRootArray(raw, "podcastSnips")?.let(PodcastEngine::decodeSnips).orEmpty()

        val quickNotes = extractRootArray(raw, "quickNotes")?.let(MiniJson::parseObjectsArray).orEmpty().mapNotNull { m ->
            val id = m["id"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val quote = m["quote"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            VaultItem(
                id = id,
                kind = VaultSourceKind.QUICK_NOTE,
                sourceId = id,
                sourceTitle = m["title"].orEmpty().ifBlank { "Quick Note" },
                locationLabel = m["location"].orEmpty().ifBlank { "Personal Note" },
                quote = quote,
                note = m["note"].orEmpty(),
                color = HighlightTone.fromId(m["color"]).id,
                tags = KnowledgeVault.extractTags("$quote ${m["note"].orEmpty()}"),
                createdAt = m["createdAt"]?.toLongOrNull() ?: 0L,
            )
        }

        val flashcards = extractRootArray(raw, "flashcards")?.let(FlashcardEngine::decodeSchedules)?.values?.toList().orEmpty()

        val collections = extractRootArray(raw, "collections")?.let(MiniJson::parseObjectsArray).orEmpty().mapNotNull { m ->
            val name = m["name"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val refs = CrossMediaCollections.decodeRefs(m["refsJson"])
            SnapshotCollectionEntry(name, refs)
        }

        val radioFavorites = extractRootArray(raw, "radioFavorites")?.let(RadioEngine::decodeStations).orEmpty()

        return WorkspaceSnapshotData(
            version = 1,
            exportedAtMs = exportedAt,
            preferences = prefs,
            feeds = feeds,
            podcasts = podcasts,
            podcastSnips = snips,
            quickNotes = quickNotes,
            flashcards = flashcards,
            collections = collections,
            radioFavorites = radioFavorites,
        )
    }

    /** Depth-aware JSON root key array extractor safe from nested keys with identical names. */
    internal fun extractRootArray(json: String, key: String): String? {
        var i = 0
        val n = json.length
        var braceDepth = 0
        var bracketDepth = 0
        var inString = false
        while (i < n) {
            val c = json[i]
            if (inString) {
                if (c == '\\') i++ else if (c == '"') inString = false
                i++
                continue
            }
            when (c) {
                '{' -> braceDepth++
                '}' -> braceDepth--
                '[' -> bracketDepth++
                ']' -> bracketDepth--
                '"' -> {
                    val start = i + 1
                    var j = start
                    while (j < n) {
                        if (json[j] == '\\') j += 2
                        else if (json[j] == '"') break
                        else j++
                    }
                    val token = if (j <= n) json.substring(start, j) else ""
                    if (braceDepth == 1 && bracketDepth == 0 && token == key) {
                        var k = j + 1
                        while (k < n && json[k].isWhitespace()) k++
                        if (k < n && json[k] == ':') {
                            k++
                            while (k < n && json[k].isWhitespace()) k++
                            if (k < n && json[k] == '[') {
                                val arrStart = k
                                var depth = 0
                                var str = false
                                while (k < n) {
                                    val ch = json[k]
                                    if (str) {
                                        if (ch == '\\') k++ else if (ch == '"') str = false
                                    } else {
                                        when (ch) {
                                            '"' -> str = true
                                            '[' -> depth++
                                            ']' -> {
                                                depth--
                                                if (depth == 0) return json.substring(arrStart, k + 1)
                                            }
                                        }
                                    }
                                    k++
                                }
                            }
                        }
                    }
                    i = j
                }
            }
            i++
        }
        return null
    }

    fun capture(context: Context): WorkspaceSnapshotData {
        val prefs = context.getSharedPreferences("reader", Context.MODE_PRIVATE)
        val feedStore = FeedStore(context)
        val podStore = PodcastStore(context)
        val quickStore = QuickNotesStore(context)
        val cardStore = FlashcardStore(context)

        val snapPrefs = SnapshotPreferences(
            colorPreset = prefs.getString(ColorPreset.preference, ColorPreset.MONOCHROME.name).orEmpty(),
            themeMode = prefs.getString("theme", "system").orEmpty(),
            oledBlack = prefs.getBoolean(ThemeStudio.PREF_OLED_BLACK, false),
            customAccent = prefs.getString(ThemeStudio.PREF_CUSTOM_ACCENT, "").orEmpty(),
            customHeadingFace = prefs.getString(ThemeStudio.PREF_HEADING_FACE, "").orEmpty(),
            volumePageKeys = prefs.getBoolean("volume-page-keys", false),
            epubBionic = prefs.getBoolean("epub-bionic", false),
            epubRuler = prefs.getBoolean("epub-ruler", false),
            journalGoal = prefs.getInt("journal-goal", 0),
        )
        val feeds = feedStore.loadSources().map { SnapshotFeedEntry(it.title, it.feedUrl) }
        val podcasts = podStore.loadShows().map {
            SnapshotPodcastEntry(
                title = it.title,
                feedUrl = it.feedUrl,
                introSkipSec = podStore.introSkipSeconds(it.feedUrl),
                outroSkipSec = podStore.outroSkipSeconds(it.feedUrl),
            )
        }
        val collections = CrossMediaCollections.loadAll(context).map { SnapshotCollectionEntry(it.name, it.items) }

        return WorkspaceSnapshotData(
            version = 1,
            exportedAtMs = System.currentTimeMillis(),
            preferences = snapPrefs,
            feeds = feeds,
            podcasts = podcasts,
            podcastSnips = podStore.loadSnips(),
            quickNotes = quickStore.loadAll(),
            flashcards = cardStore.loadAll().values.toList(),
            collections = collections,
            radioFavorites = RadioStore(context).loadFavorites(),
        )
    }

    fun applyMerge(context: Context, data: WorkspaceSnapshotData): SnapshotRestoreSummary {
        val prefs = context.getSharedPreferences("reader", Context.MODE_PRIVATE)
        val prevPreset = prefs.getString(ColorPreset.preference, ColorPreset.MONOCHROME.name)
        val prevOled = prefs.getBoolean(ThemeStudio.PREF_OLED_BLACK, false)
        val prevAccent = prefs.getString(ThemeStudio.PREF_CUSTOM_ACCENT, "").orEmpty()

        val p = data.preferences
        val validPreset = ColorPreset.from(p.colorPreset).name
        val validTheme = if (p.themeMode in setOf("system", "light", "dark")) p.themeMode else "system"
        val validAccent = ThemeStudio.parseHexRgb(p.customAccent)?.let(ThemeStudio::formatHexRgb)
        val validFace = p.customHeadingFace.takeIf(ThemeStudio::isValidHeadingFace).orEmpty()

        val ed = prefs.edit()
            .putString(ColorPreset.preference, validPreset)
            .putString("theme", validTheme)
            .putBoolean(ThemeStudio.PREF_OLED_BLACK, p.oledBlack)
            .putBoolean("volume-page-keys", p.volumePageKeys)
            .putBoolean("epub-bionic", p.epubBionic)
            .putBoolean("epub-ruler", p.epubRuler)
        if (p.journalGoal > 0) ed.putInt("journal-goal", p.journalGoal)
        if (validAccent != null) ed.putString(ThemeStudio.PREF_CUSTOM_ACCENT, validAccent) else ed.remove(ThemeStudio.PREF_CUSTOM_ACCENT)
        if (validFace.isNotBlank()) ed.putString(ThemeStudio.PREF_HEADING_FACE, validFace) else ed.remove(ThemeStudio.PREF_HEADING_FACE)
        ed.apply()

        val feedStore = FeedStore(context)
        val existingFeeds = feedStore.loadSources().mapTo(HashSet()) { it.feedUrl.lowercase() }
        var feedsAdded = 0
        for (f in data.feeds) {
            if (existingFeeds.add(f.feedUrl.lowercase())) {
                feedStore.saveSource(FeedSource(feedUrl = f.feedUrl, title = f.title))
                feedsAdded++
            }
        }

        val podStore = PodcastStore(context)
        val existingPods = podStore.loadShows().mapTo(HashSet()) { it.feedUrl.lowercase() }
        var podcastsAdded = 0
        for (pod in data.podcasts) {
            if (existingPods.add(pod.feedUrl.lowercase())) {
                podStore.saveShow(PodcastShow(feedUrl = pod.feedUrl, title = pod.title))
                podcastsAdded++
            }
            if (pod.introSkipSec > 0) podStore.setIntroSkipSeconds(pod.feedUrl, pod.introSkipSec)
            if (pod.outroSkipSec > 0) podStore.setOutroSkipSeconds(pod.feedUrl, pod.outroSkipSec)
        }

        val existingSnipIds = podStore.loadSnips().mapTo(HashSet()) { it.id }
        var snipsAdded = 0
        for (snip in data.podcastSnips) {
            if (existingSnipIds.add(snip.id)) {
                podStore.addSnip(snip)
                snipsAdded++
            }
        }

        val notesAdded = QuickNotesStore(context).mergeNotes(data.quickNotes)

        val cardMap = data.flashcards.associateBy(FlashcardSchedule::itemId)
        FlashcardStore(context).mergeAll(cardMap)

        val existingCols = CrossMediaCollections.loadAll(context).associateBy { it.name }
        var colsMerged = 0
        for (col in data.collections) {
            val existing = existingCols[col.name]?.items.orEmpty()
            val merged = (existing + col.items).distinctBy { "${it.kind.name}:${it.id}" }
            CrossMediaCollections.saveCollection(context, col.name, merged)
            colsMerged++
        }
        RadioStore(context).addFavorites(data.radioFavorites)

        val themeChanged = validPreset != prevPreset || p.oledBlack != prevOled || (validAccent ?: "") != prevAccent
        return SnapshotRestoreSummary(
            feedsAdded = feedsAdded,
            podcastsAdded = podcastsAdded,
            snipsAdded = snipsAdded,
            notesAdded = notesAdded,
            flashcardsMerged = cardMap.size,
            collectionsMerged = colsMerged,
            themeChanged = themeChanged,
        )
    }

    fun showExportDialog(activity: Activity) {
        val snap = capture(activity)
        val json = encode(snap)
        val detail = buildString {
            appendLine("Includes your portable Inkframe brain:")
            appendLine("• ${snap.feeds.size} RSS feeds & ${snap.podcasts.size} podcasts")
            appendLine("• ${snap.quickNotes.size} quick notes & ${snap.podcastSnips.size} podcast snips")
            appendLine("• ${snap.flashcards.size} SM-2 flashcards & ${snap.collections.size} collections")
            append("• Theme Studio palette, typography & ergonomics")
        }
        AlertDialog.Builder(activity)
            .setTitle("Export Workspace Brain Snapshot")
            .setMessage(detail)
            .setNegativeButton("Close", null)
            .setNeutralButton("Copy JSON") { _, _ ->
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Inkframe Workspace Snapshot", json))
                activity.inkNotice("Copied Workspace Snapshot JSON to clipboard", DialogPalette.Ink)
            }
            .setPositiveButton("Share .json") { _, _ ->
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "application/json"
                    putExtra(Intent.EXTRA_SUBJECT, "inkframe-workspace-snapshot.json")
                    putExtra(Intent.EXTRA_TEXT, json)
                }
                activity.startActivity(Intent.createChooser(share, "Export Inkframe Workspace Snapshot"))
            }
            .inkShow(DialogPalette.Ink)
    }

    fun showRestoreDialog(activity: Activity, onRestored: (SnapshotRestoreSummary) -> Unit) {
        val input = EditText(activity).apply {
            hint = "Paste Workspace Snapshot JSON here…"
            minLines = 5
            maxLines = 10
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(20), activity.dp(8), activity.dp(20), activity.dp(4))
            addView(input, LinearLayout.LayoutParams(-1, -2))
        }
        AlertDialog.Builder(activity)
            .setTitle("Restore Workspace Snapshot")
            .setMessage("Merges feeds, podcasts, notes, flashcards, collections, and Theme Studio preferences without deleting existing items.")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Merge & Restore") { _, _ ->
                val raw = input.text?.toString().orEmpty().trim()
                val res = runCatching {
                    val decoded = decode(raw)
                    applyMerge(activity, decoded)
                }
                res.fold(
                    onSuccess = { summary ->
                        val msg = "Restored ${summary.feedsAdded} feeds, ${summary.podcastsAdded} podcasts, ${summary.notesAdded} notes, ${summary.collectionsMerged} collections."
                        activity.inkNotice(msg, DialogPalette.Ink, long = true)
                        onRestored(summary)
                    },
                    onFailure = { err ->
                        activity.inkNotice(err.message ?: "Invalid snapshot JSON.", DialogPalette.Ink, long = true)
                    },
                )
            }
            .inkShow(DialogPalette.Ink)
    }
}
