package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.webkit.CookieManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Toast
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal data class SyncedProgressRecord(
    val document: String,
    val title: String,
    val percentage: Double,
    val progress: String,
    val device: String,
    val timestamp: Long,
)

internal data class EreaderQueueBook(
    val uuid: String,
    val title: String,
    val author: String,
    val format: String,
)

internal data class EreaderHubSnapshot(
    val koboConfBlock: String,
    val opdsUrl: String,
    val kosyncUrl: String,
    val inboxUrl: String,
    val pairCode: String,
    val autoSend: Boolean,
    val kindleEmail: String,
    val pocketbookEmail: String,
    val books: List<EreaderQueueBook>,
)

internal object EreaderSync {
    private const val PREF_AUTO_SEND = "ereader_auto_send"
    private const val PREF_SYNC_MODE = "ereader_sync_mode" // new_only | all | manual
    private const val PREF_SYNCED_KEYS = "ereader_synced_offline_keys"
    private const val MAX_UPLOAD_BYTES = 50L * 1024L * 1024L
    private val ALLOWED_EXTS = setOf(
        "epub", "pdf", "cbz", "cbr", "zip", "txt", "md", "markdown", "html", "htm", "fb2", "rtf", "docx", "mobi", "azw3",
    )
    private val backgroundSyncRunning = java.util.concurrent.atomic.AtomicBoolean(false)

    fun getSyncMode(context: Context): String {
        val prefs = context.getSharedPreferences("reader", Context.MODE_PRIVATE)
        val saved = prefs.getString(PREF_SYNC_MODE, null)
        if (saved in setOf("new_only", "all", "manual")) return saved!!
        return if (prefs.getBoolean(PREF_AUTO_SEND, true)) "new_only" else "manual"
    }

    fun setSyncMode(context: Context, mode: String) {
        val clean = if (mode in setOf("new_only", "all", "manual")) mode else "new_only"
        context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit()
            .putString(PREF_SYNC_MODE, clean)
            .putBoolean(PREF_AUTO_SEND, clean != "manual")
            .apply()
    }

    fun isAutoSendEnabled(context: Context): Boolean = AppEdition.showCloudSync && getSyncMode(context) != "manual"

    fun setAutoSendEnabled(context: Context, enabled: Boolean) {
        setSyncMode(context, if (enabled) "new_only" else "manual")
    }

    private fun syncKey(file: File): String = "${file.name}:${file.length()}"

    private fun syncedKeys(context: Context): Set<String> =
        context.getSharedPreferences("reader", Context.MODE_PRIVATE)
            .getStringSet(PREF_SYNCED_KEYS, emptySet())
            .orEmpty()

    private fun markSynced(context: Context, file: File) {
        val prefs = context.getSharedPreferences("reader", Context.MODE_PRIVATE)
        val next = syncedKeys(context).toMutableSet()
        next.add(syncKey(file))
        prefs.edit().putStringSet(PREF_SYNCED_KEYS, next).apply()
    }

    fun isOfflineBookSyncable(file: File): Boolean =
        file.exists() && file.isFile && file.length() in 1L..MAX_UPLOAD_BYTES &&
            file.extension.lowercase(Locale.ROOT) in ALLOWED_EXTS

    fun autoDeliverLocalBook(context: Context, file: File, title: String, author: String = "My Offline Book") {
        if (!AppEdition.showCloudSync) return
        if (!isAutoSendEnabled(context)) return
        if (!isOfflineBookSyncable(file)) return
        val site = context.connectedCommunity() ?: return
        Thread({
            runCatching {
                if (uploadLocalBook(site, file, title, author, externalId = "android:${file.name}")) {
                    markSynced(context, file)
                }
            }
        }, "InkframeEreaderUpload").apply { isDaemon = true }.start()
    }

    /**
     * Background offline-first sync: mirrors ANY existing or newly-imported offline book on the user's phone
     * (including books added while offline or before today) to Kobo Clara BW, Kindle, PocketBook, OPDS & Inbox.
     */
    fun syncAllOfflineShelfBooks(context: Context, forceAll: Boolean = false) {
        if (!AppEdition.showCloudSync) return
        if (!forceAll && getSyncMode(context) != "all") return
        val site = context.connectedCommunity() ?: return
        if (!backgroundSyncRunning.compareAndSet(false, true)) return
        Thread({
            try {
                val shelf = LocalShelf(context.getSharedPreferences("reader", Context.MODE_PRIVATE))
                val already = if (forceAll) emptySet() else syncedKeys(context)
                for (entry in shelf.entries()) {
                    if (entry.audiobook) continue
                    val file = File(context.filesDir, entry.id)
                    if (!isOfflineBookSyncable(file)) continue
                    if (!forceAll && syncKey(file) in already) continue
                    val ok = runCatching {
                        uploadLocalBook(site, file, entry.displayTitle, "My Offline Book", externalId = "android:${entry.id}")
                    }.getOrDefault(false)
                    if (ok) markSynced(context, file)
                }
            } finally {
                backgroundSyncRunning.set(false)
            }
        }, "InkframeOfflineAutoSync").apply { isDaemon = true }.start()
    }

    fun sendSingleShelfBook(activity: Activity, entry: ShelfEntry) {
        val site = activity.connectedCommunity()
        if (site == null) {
            Toast.makeText(activity, "Connect your InkFrame server in Community first.", Toast.LENGTH_SHORT).show()
            return
        }
        val file = File(activity.filesDir, entry.id)
        if (!isOfflineBookSyncable(file)) {
            Toast.makeText(activity, "Only offline books up to 50 MB (EPUB/PDF/CBZ/FB2/HTML/TXT) can sync to eReaders.", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(activity, "Sending “${entry.displayTitle}” to Kobo & eReaders…", Toast.LENGTH_SHORT).show()
        Thread({
            val ok = runCatching {
                uploadLocalBook(site, file, entry.displayTitle, "My Offline Book", externalId = "android:${entry.id}")
            }.getOrDefault(false)
            if (ok) markSynced(activity.applicationContext, file)
            activity.runOnUiThread {
                if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                Toast.makeText(
                    activity,
                    if (ok) "Sent “${entry.displayTitle}” to Kobo Clara BW, OPDS & Inbox!" else "Couldn’t reach sync server — will retry automatically when online.",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }, "InkframeSingleSend").apply { isDaemon = true }.start()
    }

    fun autoDeliverRemoteBook(
        context: Context,
        title: String,
        author: String,
        sourceUrl: String,
        coverUrl: String = "",
        format: String = "epub",
        description: String = "",
        genre: String = "Books",
        externalId: String = "",
        sizeBytes: Long = 0L,
    ) {
        if (!AppEdition.showCloudSync) return
        if (!isAutoSendEnabled(context)) return
        if (!sourceUrl.startsWith("https://", ignoreCase = true)) return
        val site = context.connectedCommunity() ?: return
        Thread({
            runCatching {
                queueRemoteBook(site, title, author, sourceUrl, coverUrl, format, description, genre, externalId, sizeBytes)
            }
        }, "InkframeEreaderQueue").apply { isDaemon = true }.start()
    }

    fun showDialog(activity: Activity, library: List<ShelfEntry>) {
        val site = activity.connectedCommunity()
        if (site == null) {
            Toast.makeText(activity, "Connect your InkFrame server in Community first.", Toast.LENGTH_SHORT).show()
            return
        }
        val baseUrl = site.toASCIIString().trimEnd('/')
        val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val statusText = activity.homeText("Loading eReader sync hub & progress…", 13.5f, CommunityStyle.muted)
        val queueSummary = activity.homeText("Checking Kobo Clara BW, OPDS & Inbox queue…", 13f, CommunityStyle.ink, "sans-serif-medium")
        val deviceName = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}".trim()
        val localHashes = mutableMapOf<String, Pair<ShelfEntry, Int>>()
        val shelf = LocalShelf(activity.getSharedPreferences("reader", Context.MODE_PRIVATE))

        var latestHub: EreaderHubSnapshot? = null
        var syncMode = getSyncMode(activity)

        val autoToggleBtn = activity.homeText(
            "",
            13f,
            CommunityStyle.onAccent,
            "sans-serif-medium",
        ).apply {
            gravity = Gravity.CENTER
            setPadding(activity.dp(12), activity.dp(9), activity.dp(12), activity.dp(9))
            background = activity.pressable(CommunityStyle.accent, 10)
        }

        fun refreshAutoToggleUi() {
            val label = when (syncMode) {
                "all" -> "Sync Mode: All Offline Books · Tap to switch"
                "manual" -> "Sync Mode: Manual Only · Tap to switch"
                else -> "Sync Mode: New Books Only (No Double-Sync)"
            }
            val active = syncMode != "manual"
            autoToggleBtn.text = label
            autoToggleBtn.setTextColor(if (active) CommunityStyle.onAccent else CommunityStyle.ink)
            autoToggleBtn.background = activity.pressable(if (active) CommunityStyle.accent else CommunityStyle.surfaceAlt, 10)
        }
        refreshAutoToggleUi()

        autoToggleBtn.setOnClickListener {
            syncMode = when (syncMode) {
                "new_only" -> "all"
                "all" -> "manual"
                else -> "new_only"
            }
            setSyncMode(activity, syncMode)
            refreshAutoToggleUi()
            Thread {
                runCatching { saveConfig(site, syncMode = syncMode) }
            }.start()
            val msg = when (syncMode) {
                "all" -> "Sync Mode: All Offline Books"
                "manual" -> "Sync Mode: Manual Only"
                else -> "Sync Mode: New Books Only (previous books won’t double-sync)"
            }
            Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
        }

        val kindleInput = EditText(activity).apply {
            hint = "Kindle email (name@kindle.com)"
            setSingleLine()
            textSize = 13.5f
            setTextColor(CommunityStyle.ink)
            setHintTextColor(CommunityStyle.muted)
            setPadding(activity.dp(10), activity.dp(8), activity.dp(10), activity.dp(8))
            background = activity.surface(CommunityStyle.surfaceAlt, 10, CommunityStyle.rule)
        }
        val pbInput = EditText(activity).apply {
            hint = "PocketBook email (name@pbsync.com)"
            setSingleLine()
            textSize = 13.5f
            setTextColor(CommunityStyle.ink)
            setHintTextColor(CommunityStyle.muted)
            setPadding(activity.dp(10), activity.dp(8), activity.dp(10), activity.dp(8))
            background = activity.surface(CommunityStyle.surfaceAlt, 10, CommunityStyle.rule)
        }

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(16), activity.dp(8), activity.dp(16), activity.dp(8))
            addView(activity.homeText(
                "Auto-deliver DRM-free books & sync progress across Kobo Clara BW (Wi-Fi Sync & Browser), Kindle, PocketBook, KOReader/OPDS, Boox & any Wi-Fi eReader.",
                13.5f, CommunityStyle.muted,
            ))
            addView(autoToggleBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(10) })
            addView(queueSummary, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })

            fun pillBtn(label: String, onClick: () -> Unit) =
                activity.homeText(label, 12.5f, CommunityStyle.accent, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    setPadding(activity.dp(8), activity.dp(8), activity.dp(8), activity.dp(8))
                    background = activity.pressable(CommunityStyle.surfaceAlt, 10)
                    setOnClickListener { onClick() }
                }

            val row1 = LinearLayout(activity).apply {
                setPadding(0, activity.dp(8), 0, activity.dp(4))
                addView(pillBtn("Kobo Clara BW Config") {
                    val conf = latestHub?.koboConfBlock ?: "[OneStoreServices]\napi_endpoint=$baseUrl/kobo/inkframe-sync-token"
                    copyText(activity, "Kobo eReader.conf", conf)
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = activity.dp(6) })
                addView(pillBtn("OPDS (KOReader/Boox)") {
                    copyText(activity, "OPDS 1.2 Catalog URL", latestHub?.opdsUrl ?: "$baseUrl/opds")
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            val row2 = LinearLayout(activity).apply {
                setPadding(0, activity.dp(2), 0, activity.dp(8))
                addView(pillBtn("Wireless Inbox URL") {
                    val code = latestHub?.pairCode ?: "K7M4"
                    copyText(activity, "Wireless Inbox (Code $code)", latestHub?.inboxUrl ?: "$baseUrl/ereader")
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = activity.dp(6) })
                addView(pillBtn("KoSync Progress URL") {
                    copyText(activity, "KoSync Server URL", latestHub?.kosyncUrl ?: "$baseUrl/kosync")
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            addView(row1)
            addView(row2)

            addView(kindleInput, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(6) })
            addView(pbInput, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(6) })
            val saveEmailBtn = activity.homeText("Save Kindle / PocketBook Emails", 12.5f, CommunityStyle.accent, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(activity.dp(10), activity.dp(7), activity.dp(10), activity.dp(7))
                background = activity.pressable(CommunityStyle.surfaceAlt, 10)
                setOnClickListener {
                    val ke = kindleInput.text.toString().trim()
                    val pe = pbInput.text.toString().trim()
                    Thread {
                        val ok = runCatching { saveConfig(site, kindleEmail = ke, pocketbookEmail = pe) }.isSuccess
                        activity.runOnUiThread {
                            Toast.makeText(activity, if (ok) "Saved eReader emails!" else "Enter a valid email address.", Toast.LENGTH_SHORT).show()
                        }
                    }.start()
                }
            }
            addView(saveEmailBtn, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
            addView(statusText, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(6) })
            addView(ScrollView(activity).apply {
                addView(listBox)
            }, LinearLayout.LayoutParams(-1, activity.dp(210)))
        }

        lateinit var refreshSyncFn: (Boolean) -> Unit

        fun renderRecords(hub: EreaderHubSnapshot?, records: List<SyncedProgressRecord>) {
            latestHub = hub
            if (hub != null) {
                if (kindleInput.text.isNullOrBlank() && hub.kindleEmail.isNotBlank()) kindleInput.setText(hub.kindleEmail)
                if (pbInput.text.isNullOrBlank() && hub.pocketbookEmail.isNotBlank()) pbInput.setText(hub.pocketbookEmail)
                queueSummary.text = "${hub.books.size} books in active sync queue · Code: ${hub.pairCode}"
            }
            listBox.removeAllViews()
            if (hub != null && hub.books.isNotEmpty()) {
                val headRow = LinearLayout(activity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 0, 0, activity.dp(6))
                    addView(activity.homeText("Active eReader Sync Queue (${hub.books.size})", 12.5f, CommunityStyle.accent, "sans-serif-medium"),
                        LinearLayout.LayoutParams(0, -2, 1f))
                    addView(activity.homeText("Clear Queue", 12f, CommunityStyle.ink, "sans-serif-medium").apply {
                        setPadding(activity.dp(10), activity.dp(5), activity.dp(10), activity.dp(5))
                        background = activity.pressable(CommunityStyle.surfaceAlt, 8)
                        setOnClickListener {
                            Thread {
                                val ok = runCatching { clearQueue(site, mode = "queue") }.getOrDefault(false)
                                activity.runOnUiThread {
                                    if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                                    Toast.makeText(
                                        activity,
                                        if (ok) "Queue cleared! Books on Kobo stay safe — only your next new book will sync." else "Couldn’t clear queue.",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                    if (ok) refreshSyncFn(false)
                                }
                            }.start()
                        }
                    })
                }
                listBox.addView(headRow)
                for (b in hub.books) {
                    val bCard = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(activity.dp(10), activity.dp(8), activity.dp(10), activity.dp(8))
                        background = activity.surface(CommunityStyle.surfaceAlt, 10, CommunityStyle.rule)
                        val infoCol = LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(activity.homeText(b.title, 14f, CommunityStyle.ink, "sans-serif-medium"))
                            addView(activity.homeText("${b.author} · ${b.format.uppercase(Locale.ROOT)}", 12f, CommunityStyle.muted))
                        }
                        addView(infoCol, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = activity.dp(8) })
                        addView(activity.homeText("Remove", 12f, CommunityStyle.accent, "sans-serif-medium").apply {
                            setPadding(activity.dp(9), activity.dp(6), activity.dp(9), activity.dp(6))
                            background = activity.pressable(CommunityStyle.surface, 8)
                            setOnClickListener {
                                Thread {
                                    val ok = runCatching { removeBook(site, b.uuid, mode = "queue") }.getOrDefault(false)
                                    activity.runOnUiThread {
                                        if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                                        Toast.makeText(
                                            activity,
                                            if (ok) "Removed “${b.title}” from queue (kept on Kobo)." else "Couldn’t remove book.",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                        if (ok) refreshSyncFn(false)
                                    }
                                }.start()
                            }
                        })
                    }
                    listBox.addView(bCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(6) })
                }
            }

            if (records.isEmpty()) {
                statusText.text = "No synced reading progress yet. Tap Sync All!"
                return
            }
            statusText.text = "${records.size} synced progress records across devices"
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
                            "Apply to Phone (Ch ${parsed.chapterOrPage + 1}/$totalChapters$paraSuffix)"
                        } else {
                            "Apply to Phone (Page ${parsed.chapterOrPage + 1})"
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
            statusText.text = if (pushLocal) "Syncing ALL offline books & progress to eReaders…" else "Fetching eReader hub & progress…"
            Thread {
                val result = runCatching {
                    for (item in library) {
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
                            if (syncMode == "all" && !item.audiobook && isOfflineBookSyncable(file)) {
                                runCatching {
                                    if (uploadLocalBook(site, file, item.displayTitle, deviceName, externalId = "android:${item.id}")) {
                                        markSynced(activity.applicationContext, file)
                                    }
                                }
                            }
                        }
                    }
                    val hub = runCatching { fetchHubStatus(site) }.getOrNull()
                    val prog = fetchAll(site)
                    hub to prog
                }
                activity.runOnUiThread {
                    if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                    result.fold(
                        onSuccess = { (hub, recs) -> renderRecords(hub, recs) },
                        onFailure = { statusText.text = "Couldn’t reach sync server. Check connection." },
                    )
                }
            }.start()
        }

        refreshSyncFn = ::refreshSync

        val dialog = AlertDialog.Builder(activity)
            .setTitle("eReader Sync & Queue Manager")
            .setView(root)
            .setNegativeButton("Close", null)
            .setPositiveButton("Sync Progress", null)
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

    fun fetchHubStatus(site: URI): EreaderHubSnapshot {
        val endpoint = CommunityLinks.ereaderStatus(site).toASCIIString()
        val conn = URL(endpoint).openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        CookieManager.getInstance().getCookie(endpoint)?.let { conn.setRequestProperty("Cookie", it) }
        val text = conn.inputStream.bufferedReader().use { it.readText() }
        val json = JSONObject(text)
        val arr = json.optJSONArray("books")
        val books = if (arr != null) List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            EreaderQueueBook(
                uuid = o.optString("uuid"),
                title = o.optString("title"),
                author = o.optString("author", "Inkframe Library"),
                format = o.optString("format", "epub"),
            )
        } else emptyList()
        return EreaderHubSnapshot(
            koboConfBlock = json.optString("koboConfBlock"),
            opdsUrl = json.optString("opdsUrl"),
            kosyncUrl = json.optString("kosyncUrl"),
            inboxUrl = json.optString("inboxUrl"),
            pairCode = json.optString("pairCode", "K7M4"),
            autoSend = json.optBoolean("autoSendOnDownload", true),
            kindleEmail = json.optString("kindleEmail"),
            pocketbookEmail = json.optString("pocketbookEmail"),
            books = books,
        )
    }

    fun saveConfig(site: URI, autoSend: Boolean? = null, syncMode: String? = null, kindleEmail: String? = null, pocketbookEmail: String? = null) {
        val endpoint = CommunityLinks.ereaderConfig(site).toASCIIString()
        val conn = URL(endpoint).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        val parts = mutableListOf<String>()
        autoSend?.let { parts += "autoSendOnDownload=${if (it) "1" else "0"}" }
        syncMode?.let { parts += "syncMode=${enc(it)}" }
        kindleEmail?.let { parts += "kindleEmail=${enc(it)}" }
        pocketbookEmail?.let { parts += "pocketbookEmail=${enc(it)}" }
        conn.outputStream.use { it.write(parts.joinToString("&").toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        conn.disconnect()
        check(code in 200..299) { "Config save returned HTTP $code" }
    }

    fun removeBook(site: URI, uuid: String, mode: String = "queue"): Boolean {
        val endpoint = CommunityLinks.ereaderRemove(site).toASCIIString()
        val conn = URL(endpoint).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
        val body = "uuid=${URLEncoder.encode(uuid, "UTF-8")}&mode=${URLEncoder.encode(mode, "UTF-8")}"
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        conn.disconnect()
        return code in 200..299
    }

    fun clearQueue(site: URI, mode: String = "queue"): Boolean {
        val endpoint = CommunityLinks.ereaderClear(site).toASCIIString()
        val conn = URL(endpoint).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
        val body = "mode=${URLEncoder.encode(mode, "UTF-8")}"
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        conn.disconnect()
        return code in 200..299
    }

    fun queueRemoteBook(
        site: URI,
        title: String,
        author: String,
        sourceUrl: String,
        coverUrl: String = "",
        format: String = "epub",
        description: String = "",
        genre: String = "Books",
        externalId: String = "",
        sizeBytes: Long = 0L,
    ) {
        val endpoint = CommunityLinks.ereaderQueue(site).toASCIIString()
        val conn = URL(endpoint).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 8000
        conn.readTimeout = 10000
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        val body = "title=${enc(title)}&author=${enc(author)}&sourceUrl=${enc(sourceUrl)}&coverUrl=${enc(coverUrl)}&format=${enc(format)}&description=${enc(description)}&genre=${enc(genre)}&externalId=${enc(externalId)}&sizeBytes=$sizeBytes"
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        conn.responseCode
        conn.disconnect()
    }

    fun uploadLocalBook(site: URI, file: File, title: String, author: String = "My Offline Book", externalId: String = ""): Boolean {
        val base = CommunityLinks.ereaderUpload(site).toASCIIString()
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        val ext = file.extension.lowercase(Locale.ROOT).ifBlank { "epub" }
        val safeName = title.replace(Regex("[^a-zA-Z0-9._-]+"), "_").take(64).ifBlank { "book" } + ".$ext"
        val sep = if ('?' in base) "&" else "?"
        val extParam = if (externalId.isNotBlank()) "&externalId=${enc(externalId)}" else ""
        val endpoint = "${base}${sep}filename=${enc(safeName)}&title=${enc(title)}&author=${enc(author)}$extParam"
        val conn = URL(endpoint).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 10000
        conn.readTimeout = 45000
        conn.setRequestProperty("Content-Type", "application/octet-stream")
        conn.setFixedLengthStreamingMode(file.length())
        conn.outputStream.use { out -> file.inputStream().use { it.copyTo(out) } }
        val code = conn.responseCode
        val respBody = runCatching {
            (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        }.getOrDefault("")
        conn.disconnect()
        if (code in 200..299 && ext == "pdf") {
            val uuid = runCatching { JSONObject(respBody).optString("uuid") }.getOrDefault("")
            if (uuid.isNotBlank()) {
                runCatching {
                    val koboEpub = convertPdfToKoboEpubBytes(file, title, author)
                    if (koboEpub != null && koboEpub.size > 30) {
                        uploadKoboEpubCompanion(site, uuid, koboEpub)
                    }
                }
            }
        }
        return code in 200..299
    }

    private fun uploadKoboEpubCompanion(site: URI, uuid: String, epubBytes: ByteArray): Boolean {
        val base = site.toASCIIString().trimEnd('/')
        val endpoint = "$base/inkframe/ereader/kobo-epub?uuid=${URLEncoder.encode(uuid, "UTF-8")}"
        val conn = URL(endpoint).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 10000
        conn.readTimeout = 45000
        conn.setRequestProperty("Content-Type", "application/epub+zip")
        conn.setFixedLengthStreamingMode(epubBytes.size)
        conn.outputStream.use { it.write(epubBytes) }
        val code = conn.responseCode
        conn.disconnect()
        return code in 200..299
    }

    private fun convertPdfToKoboEpubBytes(pdfFile: File, title: String, author: String): ByteArray? {
        val pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
        val baos = ByteArrayOutputStream(65536)
        pfd.use { fd ->
            PdfRenderer(fd).use { renderer ->
                val count = minOf(renderer.pageCount, 80)
                if (count <= 0) return null
                val targetWidth = if (count <= 12) 1072 else if (count <= 40) 900 else 760
                val quality = if (count <= 12) 86 else if (count <= 40) 78 else 70
                val uid = UUID.randomUUID().toString()
                fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
                ZipOutputStream(baos, Charsets.UTF_8).use { zos ->
                    val mime = "application/epub+zip".toByteArray(Charsets.US_ASCII)
                    val me = ZipEntry("mimetype").apply {
                        method = ZipEntry.STORED
                        size = mime.size.toLong()
                        compressedSize = mime.size.toLong()
                        crc = CRC32().apply { update(mime) }.value
                    }
                    zos.putNextEntry(me); zos.write(mime); zos.closeEntry()
                    fun writeTxt(path: String, text: String) {
                        zos.putNextEntry(ZipEntry(path))
                        zos.write(text.toByteArray(Charsets.UTF_8))
                        zos.closeEntry()
                    }
                    writeTxt("META-INF/container.xml",
                        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>\n")
                    val manifest = StringBuilder()
                    val spine = StringBuilder()
                    val nav = StringBuilder()
                    val ncx = StringBuilder()
                    for (i in 0 until count) {
                        val pageNum = i + 1
                        val jpgBytes = renderer.openPage(i).use { page ->
                            val scale = (targetWidth.toFloat() / maxOf(1, page.width)).coerceIn(1f, 2.5f)
                            val w = maxOf(1, (page.width * scale).toInt())
                            val h = maxOf(1, (page.height * scale).toInt())
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            try {
                                Canvas(bmp).drawColor(Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val out = ByteArrayOutputStream(32768)
                                bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
                                out.toByteArray()
                            } finally {
                                bmp.recycle()
                            }
                        }
                        val imgPath = "images/page$pageNum.jpg"
                        val xhtmlPath = "page$pageNum.xhtml"
                        zos.putNextEntry(ZipEntry("OEBPS/$imgPath")); zos.write(jpgBytes); zos.closeEntry()
                        writeTxt("OEBPS/$xhtmlPath",
                            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE html>\n<html xmlns=\"http://www.w3.org/1999/xhtml\" lang=\"en\"><head><title>${esc(title)} - Page $pageNum</title><style>html,body{margin:0;padding:0;background:#fff;text-align:center}img{max-width:100%;max-height:100vh;width:auto;height:auto;display:block;margin:0 auto}</style></head><body><img src=\"$imgPath\" alt=\"Page $pageNum\"/></body></html>\n")
                        val covProp = if (pageNum == 1) " properties=\"cover-image\"" else ""
                        manifest.append("    <item id=\"img$pageNum\" href=\"$imgPath\" media-type=\"image/jpeg\"$covProp/>\n")
                        manifest.append("    <item id=\"pg$pageNum\" href=\"$xhtmlPath\" media-type=\"application/xhtml+xml\"/>\n")
                        spine.append("    <itemref idref=\"pg$pageNum\"/>\n")
                        nav.append("      <li><a href=\"$xhtmlPath\">Page $pageNum</a></li>\n")
                        ncx.append("    <navPoint id=\"np$pageNum\" playOrder=\"$pageNum\"><navLabel><text>Page $pageNum</text></navLabel><content src=\"$xhtmlPath\"/></navPoint>\n")
                    }
                    writeTxt("OEBPS/nav.xhtml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE html>\n<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\" lang=\"en\"><head><title>Contents</title></head><body><nav epub:type=\"toc\"><h1>${esc(title)}</h1><ol>\n$nav</ol></nav></body></html>\n")
                    writeTxt("OEBPS/toc.ncx", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\"><head><meta name=\"dtb:uid\" content=\"urn:uuid:$uid\"/></head><docTitle><text>${esc(title)}</text></docTitle><navMap>\n$ncx</navMap></ncx>\n")
                    writeTxt("OEBPS/content.opf", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<package xmlns=\"http://www.idpf.org/opf\" version=\"3.0\" unique-identifier=\"bookid\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"bookid\">urn:uuid:$uid</dc:identifier><dc:title>${esc(title)}</dc:title><dc:creator>${esc(author)}</dc:creator><dc:language>en</dc:language><meta name=\"cover\" content=\"img1\"/></metadata><manifest><item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/><item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>\n$manifest</manifest><spine toc=\"ncx\">\n$spine</spine></package>\n")
                }
            }
        }
        return baos.toByteArray()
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
