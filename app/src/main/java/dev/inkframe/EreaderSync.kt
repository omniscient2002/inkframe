package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.view.Gravity
import android.webkit.CookieManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Toast
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

internal data class SyncedProgressRecord(
    val document: String,
    val title: String,
    val percentage: Double,
    val progress: String,
    val device: String,
    val timestamp: Long,
)

internal object EreaderSync {
    fun showDialog(activity: Activity, library: List<ShelfEntry>) {
        val site = activity.connectedCommunity()
        if (site == null) {
            Toast.makeText(activity, "Connect your InkFrame server in Community first.", Toast.LENGTH_SHORT).show()
            return
        }
        val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val statusText = activity.homeText("Loading synced e-reader progress…", 14f, CommunityStyle.muted)
        val deviceName = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}".trim()
        val localHashes = mutableMapOf<String, Pair<ShelfEntry, Int>>()
        val shelf = LocalShelf(activity.getSharedPreferences("reader", Context.MODE_PRIVATE))

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(18), activity.dp(8), activity.dp(18), activity.dp(8))
            addView(activity.homeText(
                "Sync reading progress across Kobo (Stock Nickel & KOReader), Kindle, PocketBook, Boox E-Ink, Android & iOS.",
                14f, CommunityStyle.muted,
            ))
            val quickRow = LinearLayout(activity).apply {
                setPadding(0, activity.dp(10), 0, activity.dp(10))
                val copyKoSync = activity.homeText("Copy KoSync URL", 13f, CommunityStyle.accent, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    setPadding(activity.dp(10), activity.dp(8), activity.dp(10), activity.dp(8))
                    background = activity.pressable(CommunityStyle.surfaceAlt, 10)
                    setOnClickListener {
                        copyText(activity, "KoSync Server URL", site.toASCIIString().trimEnd('/'))
                    }
                }
                val copyKobo = activity.homeText("Copy Kobo Config", 13f, CommunityStyle.accent, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    setPadding(activity.dp(10), activity.dp(8), activity.dp(10), activity.dp(8))
                    background = activity.pressable(CommunityStyle.surfaceAlt, 10)
                    setOnClickListener {
                        val line = "[OneStoreServices]\napi_endpoint=${site.toASCIIString().trimEnd('/')}/kobo/inkframe-sync-token"
                        copyText(activity, "Kobo eReader.conf", line)
                    }
                }
                addView(copyKoSync, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = activity.dp(8) })
                addView(copyKobo, LinearLayout.LayoutParams(0, -2, 1f))
            }
            addView(quickRow)
            addView(statusText, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
            addView(ScrollView(activity).apply {
                addView(listBox)
            }, LinearLayout.LayoutParams(-1, activity.dp(260)))
        }

        fun renderRecords(records: List<SyncedProgressRecord>) {
            listBox.removeAllViews()
            if (records.isEmpty()) {
                statusText.text = "No synced e-reader records yet. Tap Sync Now!"
                return
            }
            statusText.text = "${records.size} books synced across your devices"
            for (rec in records) {
                val pct = (rec.percentage * 100.0).toInt().coerceIn(0, 100)
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
                    background = activity.surface(CommunityStyle.surfaceAlt, 12, CommunityStyle.rule)
                    addView(activity.homeText(rec.title, 15f, CommunityStyle.ink, "sans-serif-medium"))
                    addView(activity.homeText("$pct%  ·  ${rec.device}", 13f, CommunityStyle.accent, "sans-serif-medium"),
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(2) })
                    if (rec.progress.isNotBlank()) {
                        addView(activity.homeText(rec.progress, 12f, CommunityStyle.muted),
                            LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(2) })
                    }
                    addView(ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = 100
                        progress = pct
                        progressTintList = android.content.res.ColorStateList.valueOf(CommunityStyle.accent)
                    }, LinearLayout.LayoutParams(-1, activity.dp(6)).apply { topMargin = activity.dp(6) })
                    localHashes[rec.document]?.let { (localItem, totalChapters) ->
                        val localFile = File(activity.filesDir, localItem.id)
                        val parsed = EpubXPathMapper.parseLocator(
                            locator = rec.progress,
                            percentage = rec.percentage,
                            isEpub = localItem.ebook,
                            totalChaptersOrPages = totalChapters,
                            chapterParagraphCount = if (localItem.ebook && localFile.exists()) { ch ->
                                runCatching { EpubXPathMapper.extractParagraphXPaths(ch, EpubBook(localFile).rawChapterHtml(ch)).size }.getOrDefault(20)
                            } else null,
                        )
                        val label = if (localItem.ebook) {
                            val paraSuffix = parsed.paragraphIndex?.let { " · ¶$it" }.orEmpty()
                            "Apply to Pixel (Ch ${parsed.chapterOrPage + 1}/$totalChapters$paraSuffix)"
                        } else {
                            "Apply to Pixel (Page ${parsed.chapterOrPage + 1})"
                        }
                        val applyBtn = activity.homeText(label, 13f,
                            CommunityStyle.onAccent, "sans-serif-medium").apply {
                            gravity = Gravity.CENTER
                            setPadding(activity.dp(10), activity.dp(6), activity.dp(10), activity.dp(6))
                            background = activity.pressable(CommunityStyle.accent, 10)
                            setOnClickListener {
                                if (localItem.ebook) {
                                    val estOffset = (parsed.chapterFraction * 6000f).toInt().coerceAtLeast(0)
                                    shelf.rememberBook(localItem.id, parsed.chapterOrPage, estOffset)
                                } else {
                                    shelf.rememberScroll(localItem.id, parsed.chapterOrPage, 0f)
                                }
                                Toast.makeText(activity, "Synced ${localItem.displayTitle}!", Toast.LENGTH_SHORT).show()
                            }
                        }
                        addView(applyBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
                    }
                }
                listBox.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
            }
        }

        fun refreshSync(pushLocal: Boolean) {
            statusText.text = if (pushLocal) "Syncing local library & e-readers…" else "Fetching synced progress…"
            Thread {
                val result = runCatching {
                    for (item in library.take(15)) {
                        val file = File(activity.filesDir, item.id)
                        if (!file.exists()) continue
                        val hash = DocumentFingerprint.partialMd5(file)
                        val totalChapters = if (item.ebook) {
                            runCatching { EpubBook(file).chapterCount.coerceAtLeast(1) }.getOrDefault(12)
                        } else maxOf(10, item.page + 1)
                        localHashes[hash] = item to totalChapters
                        if (pushLocal) {
                            val chapterFrac = (item.bookOffset.toFloat() / 6000f).coerceIn(0f, 0.95f)
                            val pct = ((item.page + chapterFrac.toDouble()) / totalChapters.toDouble()).coerceIn(0.01, 1.0)
                            val locator = if (item.ebook) {
                                runCatching {
                                    EpubXPathMapper.toKoReaderXPath(item.page, chapterFrac, EpubBook(file).rawChapterHtml(item.page))
                                }.getOrDefault("/body/DocFragment[${item.page + 1}]/body")
                            } else "${item.page + 1}"
                            pushProgress(site, hash, item.displayTitle, pct, locator, deviceName)
                        }
                    }
                    fetchAll(site)
                }
                activity.runOnUiThread {
                    if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                    result.fold(
                        onSuccess = ::renderRecords,
                        onFailure = { statusText.text = "Couldn’t reach sync server. Check connection." },
                    )
                }
            }.start()
        }

        val dialog = AlertDialog.Builder(activity)
            .setTitle("E-Reader & Kobo Sync")
            .setView(root)
            .setNegativeButton("Close", null)
            .setPositiveButton("Sync Now", null)
            .inkShow(DialogPalette.Home)

        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            refreshSync(pushLocal = true)
        }
        refreshSync(pushLocal = false)
    }

    private fun copyText(activity: Activity, label: String, text: String) {
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(activity, "Copied $label!", Toast.LENGTH_SHORT).show()
    }

    fun fetchAll(site: URI): List<SyncedProgressRecord> {
        val endpoint = CommunityLinks.syncProgress(site).toASCIIString()
        val conn = URL(endpoint).openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        CookieManager.getInstance().getCookie(endpoint)?.let { conn.setRequestProperty("Cookie", it) }
        val text = conn.inputStream.bufferedReader().use { it.readText() }
        val json = JSONObject(text)
        val arr = json.optJSONArray("records") ?: return emptyList()
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            SyncedProgressRecord(
                document = o.getString("document"),
                title = o.optString("title", o.getString("document")),
                percentage = o.optDouble("percentage", 0.0),
                progress = o.optString("progress"),
                device = o.optString("device", "E-Reader"),
                timestamp = o.optLong("timestamp"),
            )
        }
    }

    fun pushProgress(site: URI, document: String, title: String, percentage: Double, locator: String, device: String) {
        val endpoint = CommunityLinks.syncProgress(site).toASCIIString()
        val conn = URL(endpoint).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
        CookieManager.getInstance().getCookie(endpoint)?.let { conn.setRequestProperty("Cookie", it) }
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        val body = "document=${enc(document)}&title=${enc(title)}&percentage=${String.format(Locale.US, "%.4f", percentage)}&locator=${enc(locator)}&device=${enc(device)}"
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        conn.responseCode
        conn.disconnect()
    }
}
