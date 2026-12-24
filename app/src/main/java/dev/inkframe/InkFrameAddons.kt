package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal data class InkAddon(
    val id: String,
    val name: String,
    val category: String,
    val description: String,
    val endpoint: String = "",
    val enabled: Boolean = false,
)

/**
 * Modular Addon & Catalog Hub for InkFrame.
 * Manages live connectors (OPDS / Calibre / Kavita / Komga catalog browsing,
 * Podcasts RSS destination, Read-It-Later Web Articles, Jellyfin, Audiobookshelf,
 * TMDB, OpenSubtitles) and custom JSON manifest URLs.
 */
internal object InkFrameAddons {
    private const val PREFS = "inkframe-addons"

    val defaultCatalog = listOf(
        InkAddon("kavita", "Kavita / Komga / Calibre (OPDS)", "Comics & Books", "Browse and download comics, manga & EPUBs via OPDS 1.2 / 2.0."),
        InkAddon("podcasts_rss", "Podcasts (RSS & OPML)", "Audio", "Subscribe to any open RSS podcast feed & download episodes offline."),
        InkAddon("jellyfin", "Jellyfin Cinema", "Video & Audio", "Stream 4K movies & shows from your self-hosted Jellyfin server."),
        InkAddon("audiobookshelf", "Audiobookshelf", "Audiobooks & Podcasts", "Stream audiobooks & podcasts with progress sync."),
        InkAddon("tmdb", "TMDB Poster Wall", "Cinema Metadata", "Auto-fetch movie posters, cast & episode titles for InkFrame Cinema."),
        InkAddon("opensubtitles", "OpenSubtitles", "Subtitles", "One-tap online subtitle search for any downloaded movie."),
    )

    fun load(context: Context): List<InkAddon> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString("custom_addons", null)
        val custom = if (raw.isNullOrBlank()) emptyList() else runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                InkAddon(
                    o.getString("id"), o.getString("name"),
                    o.optString("category", "Custom"), o.optString("description", ""),
                    o.optString("endpoint", ""), o.optBoolean("enabled", true),
                )
            }
        }.getOrDefault(emptyList())

        val defaults = defaultCatalog
            .filter { !AppEdition.isPlayStore || it.id == "kavita" || it.id == "podcasts_rss" }
            .map { base ->
                base.copy(
                    enabled = prefs.getBoolean("enabled:${base.id}", false),
                    endpoint = if (AppEdition.isPlayStore && base.id == "kavita") "" else prefs.getString("endpoint:${base.id}", "") ?: "",
                )
            }
        return if (AppEdition.isPlayStore) defaults else defaults + custom
    }

    fun saveState(context: Context, addon: InkAddon, auth: String? = null) {
        val ed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("enabled:${addon.id}", addon.enabled)
            .putString("endpoint:${addon.id}", addon.endpoint)
        if (auth != null) {
            if (auth.isBlank()) ed.remove("auth:${addon.id}") else ed.putString("auth:${addon.id}", auth)
        }
        ed.apply()
    }

    fun savedAuth(context: Context, addonId: String): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("auth:$addonId", null)

    fun parseManifestJson(json: String, manifestUrl: String): InkAddon {
        fun field(key: String): String? =
            Regex("\"$key\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").find(json)?.groupValues?.get(1)
                ?.replace("\\\"", "\"")?.replace("\\\\", "\\")
        val name = runCatching { JSONObject(json).getString("name") }.getOrNull()
            ?: field("name")
            ?: throw IllegalArgumentException("Manifest missing name")
        val id = runCatching { JSONObject(json).optString("id", "") }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: field("id")?.takeIf { it.isNotBlank() }
            ?: "custom-${manifestUrl.hashCode()}"
        val category = runCatching { JSONObject(json).optString("category", "") }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: field("category")?.takeIf { it.isNotBlank() }
            ?: "Addon"
        val description = runCatching { JSONObject(json).optString("description", "") }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: field("description")?.takeIf { it.isNotBlank() }
            ?: manifestUrl
        return InkAddon(
            id = id,
            name = name,
            category = category,
            description = description,
            endpoint = manifestUrl,
            enabled = true,
        )
    }

    fun openOpdsPicker(activity: Activity, onImported: ((ShelfEntry) -> Unit)? = null) {
        val kavita = load(activity).firstOrNull { it.id == "kavita" }
        val entries = mutableListOf<Triple<String, String, String?>>()
        if (kavita != null && kavita.endpoint.isNotBlank()) {
            entries += Triple("My OPDS Server (${kavita.endpoint})", kavita.endpoint, savedAuth(activity, "kavita"))
        }
        OpdsCatalogBrowser.publicPresets.forEach { preset ->
            entries += Triple("${preset.name} — ${preset.subtitle}", preset.url, null)
        }
        val labels = if (AppEdition.isPlayStore) {
            entries.map { it.first }
        } else {
            entries.map { it.first } + "Configure personal OPDS server URL…"
        }
        AlertDialog.Builder(activity)
            .setTitle("OPDS Book & Comic Catalogs")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which < entries.size) {
                    val (name, url, auth) = entries[which]
                    OpdsCatalogBrowser.openDialog(activity, url, name.substringBefore(" —"), auth, onImported)
                } else {
                    val base = kavita ?: defaultCatalog.first()
                    configureAddon(activity, base) {
                        val updated = load(activity).firstOrNull { it.id == "kavita" }
                        if (updated != null && updated.endpoint.isNotBlank()) {
                            OpdsCatalogBrowser.openDialog(activity, updated.endpoint, updated.name, savedAuth(activity, "kavita"), onImported)
                        }
                    }
                }
            }
            .setNegativeButton("Close", null)
            .inkShow(DialogPalette.Home)
    }

    fun showHub(
        activity: Activity,
        onImportArticleUrl: ((String) -> Unit)? = null,
        onLibraryChanged: (() -> Unit)? = null,
    ) {
        val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        fun render() {
            listBox.removeAllViews()
            if (onImportArticleUrl != null) {
                val webCard = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
                    background = activity.surface(CommunityStyle.surfaceAlt, 12, CommunityStyle.accent)
                    addView(LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(activity.homeText(
                            if (AppEdition.isPlayStore) "Read-It-Later Web Article → EPUB" else "🌐 Read-It-Later Web Article → EPUB",
                            14f, CommunityStyle.accent, "sans-serif-medium",
                        ))
                        addView(activity.homeText("Readability extractor · share from browser or paste URL", 12f, CommunityStyle.muted))
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(activity.homeText("Import ›", 13f, CommunityStyle.accent, "sans-serif-medium"))
                    setOnClickListener { promptArticleUrl(activity, onImportArticleUrl) }
                }
                listBox.addView(webCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
            }

            val opdsQuickCard = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
                background = activity.surface(CommunityStyle.surfaceAlt, 12, CommunityStyle.accent)
                addView(LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(activity.homeText(
                        if (AppEdition.isPlayStore) "Browse OPDS Catalogs" else "📚 Browse OPDS Catalogs",
                        14f, CommunityStyle.accent, "sans-serif-medium",
                    ))
                    addView(activity.homeText(
                        if (AppEdition.isPlayStore) "Standard Ebooks · Project Gutenberg"
                        else "Standard Ebooks · Gutenberg · Calibre · Kavita · Komga",
                        12f, CommunityStyle.muted,
                    ))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(activity.homeText("Browse ›", 13f, CommunityStyle.accent, "sans-serif-medium"))
                setOnClickListener { openOpdsPicker(activity) { onLibraryChanged?.invoke() } }
            }
            listBox.addView(opdsQuickCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(10) })

            for (addon in load(activity)) {
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
                    background = activity.surface(
                        CommunityStyle.surfaceAlt, 12,
                        if (addon.enabled) CommunityStyle.accent else CommunityStyle.rule,
                    )
                    val top = LinearLayout(activity).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(activity.homeText(addon.name, 15f, CommunityStyle.ink, "sans-serif-medium"),
                            LinearLayout.LayoutParams(0, -2, 1f))
                        val badgeLabel = when {
                            addon.id == "podcasts_rss" -> "Open ›"
                            addon.id == "kavita" && addon.endpoint.isNotBlank() -> "Browse ›"
                            addon.enabled -> "✓ Active"
                            else -> "Configure"
                        }
                        addView(activity.homeText(badgeLabel, 12f,
                            if (addon.enabled || addon.id in setOf("podcasts_rss", "kavita")) CommunityStyle.accent else CommunityStyle.muted,
                            "sans-serif-medium"))
                    }
                    addView(top)
                    addView(activity.homeText("${addon.category} · ${addon.description}", 12f, CommunityStyle.muted),
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(3) })
                    if (addon.endpoint.isNotBlank()) {
                        addView(activity.homeText(addon.endpoint, 11f, CommunityStyle.accent),
                            LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(3) })
                    }
                    setOnClickListener {
                        when (addon.id) {
                            "podcasts_rss" -> {
                                val intent = Intent(activity, PodcastLibraryActivity::class.java)
                                if (addon.endpoint.startsWith("http", true)) {
                                    intent.putExtra(PodcastLibraryActivity.ADD_FEED_URL, addon.endpoint)
                                }
                                activity.startActivity(intent)
                            }
                            "kavita" -> {
                                if (addon.endpoint.isNotBlank()) {
                                    AlertDialog.Builder(activity).setTitle(addon.name)
                                        .setItems(arrayOf("Browse OPDS catalog", "Configure server URL / credentials")) { _, idx ->
                                            if (idx == 0) {
                                                OpdsCatalogBrowser.openDialog(activity, addon.endpoint, addon.name, savedAuth(activity, addon.id)) {
                                                    onLibraryChanged?.invoke()
                                                }
                                            } else {
                                                configureAddon(activity, addon) { render() }
                                            }
                                        }.setNegativeButton("Close", null).inkShow(DialogPalette.Home)
                                } else {
                                    openOpdsPicker(activity) { onLibraryChanged?.invoke() }
                                }
                            }
                            else -> configureAddon(activity, addon) { render() }
                        }
                    }
                }
                listBox.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
            }
        }

        render()
        val root = ScrollView(activity).apply {
            setPadding(activity.dp(16), activity.dp(8), activity.dp(16), activity.dp(8))
            addView(listBox)
        }
        val builder = AlertDialog.Builder(activity)
            .setTitle("InkFrame Addon Hub")
            .setView(root)
            .setPositiveButton("Done", null)
        if (!AppEdition.isPlayStore) {
            builder.setNeutralButton("Install Manifest URL") { _, _ ->
                promptManifestInstall(activity) { render() }
            }
        }
        builder.inkShow(DialogPalette.Home)
    }

    private fun configureAddon(activity: Activity, addon: InkAddon, onSaved: () -> Unit) {
        val input = EditText(activity).apply {
            hint = if (addon.id == "kavita") "OPDS URL (e.g. https://books.home/opds)" else "Server URL or API key (e.g. https://...)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(addon.endpoint)
        }
        val authInput = if (addon.id == "kavita") EditText(activity).apply {
            hint = "Optional Basic Auth (username:password)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(savedAuth(activity, addon.id).orEmpty())
        } else null
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(18), activity.dp(8), activity.dp(18), activity.dp(4))
            addView(activity.homeText(addon.description, 13f, CommunityStyle.muted))
            addView(input, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(10) })
            authInput?.let { addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(8) }) }
        }
        AlertDialog.Builder(activity)
            .setTitle(addon.name)
            .setView(box)
            .setNegativeButton("Disable") { _, _ ->
                saveState(activity, addon.copy(enabled = false))
                onSaved()
            }
            .setPositiveButton("Enable & Save") { _, _ ->
                saveState(activity, addon.copy(enabled = true, endpoint = input.text.toString().trim()), authInput?.text?.toString()?.trim())
                Toast.makeText(activity, "${addon.name} enabled!", Toast.LENGTH_SHORT).show()
                onSaved()
            }
            .inkShow(DialogPalette.Home)
    }

    private fun promptArticleUrl(activity: Activity, onImport: (String) -> Unit) {
        val input = EditText(activity).apply {
            hint = "https://example.com/article"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val box = LinearLayout(activity).apply {
            setPadding(activity.dp(18), activity.dp(8), activity.dp(18), activity.dp(4))
            addView(input, LinearLayout.LayoutParams(-1, -2))
        }
        AlertDialog.Builder(activity)
            .setTitle("Import Web Article as EPUB")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Import") { _, _ ->
                val url = input.text.toString().trim()
                if (url.isNotEmpty()) onImport(url)
            }
            .inkShow(DialogPalette.Home)
    }

    private fun promptManifestInstall(activity: Activity, onDone: () -> Unit) {
        val input = EditText(activity).apply {
            hint = "https://addon.example.com/manifest.json"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val box = LinearLayout(activity).apply {
            setPadding(activity.dp(18), activity.dp(8), activity.dp(18), activity.dp(4))
            addView(input, LinearLayout.LayoutParams(-1, -2))
        }
        AlertDialog.Builder(activity)
            .setTitle("Install JSON Addon Manifest")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Install") { _, _ ->
                val url = input.text.toString().trim()
                if (url.startsWith("https://")) {
                    Thread {
                        val ok = runCatching {
                            val conn = URL(url).openConnection() as HttpURLConnection
                            conn.connectTimeout = 8000
                            val body = conn.inputStream.bufferedReader().use { it.readText() }
                            val addon = parseManifestJson(body, url)
                            val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                            val arr = JSONArray(prefs.getString("custom_addons", "[]"))
                            arr.put(JSONObject().apply {
                                put("id", addon.id); put("name", addon.name)
                                put("category", addon.category); put("description", addon.description)
                                put("endpoint", addon.endpoint); put("enabled", true)
                            })
                            prefs.edit().putString("custom_addons", arr.toString()).apply()
                            true
                        }.getOrDefault(false)
                        activity.runOnUiThread {
                            Toast.makeText(activity, if (ok) "Addon installed!" else "Couldn’t load manifest.json", Toast.LENGTH_SHORT).show()
                            if (ok) onDone()
                        }
                    }.start()
                }
            }
            .inkShow(DialogPalette.Home)
    }
}
