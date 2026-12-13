package dev.inkframe

import android.app.Activity
import android.content.ActivityNotFoundException
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.view.Gravity
import android.view.WindowInsets
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

internal class SharedLibraryActivity : Activity() {
    private val offline by lazy { SharedDownloads(filesDir) }
    private val store by lazy { ShareConnectionStore(this) }
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var content: LinearLayout
    private lateinit var status: TextView
    private lateinit var heading: TextView
    private var connection: ShareConnection? = null
    private var listing: SharedLibraryClient.Listing? = null
    private var savedDownloads = emptyList<SharedDownloads.Download>()
    private var showingDownloads = false
    private val audiobookDownloads get() = intent.getBooleanExtra(OPEN_AUDIOBOOK_DOWNLOADS, false)
    private var savingKey: String? = null
    private var pendingDestination: Uri? = null
    private var transfer: SharedLibraryClient.Item? = null
    private var transferProgress = 0L
    private var cancelDownload: java.util.concurrent.atomic.AtomicBoolean? = null
    private var partialDownloads = emptyList<SharedDownloads.Partial>()
    private var transferLine: TextView? = null
    private var progressBar: android.widget.ProgressBar? = null
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        loadAppAppearance()
        super.onCreate(savedInstanceState)
        applyAppSystemBars()
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ReaderStyle.PAPER)
            setOnApplyWindowInsetsListener { view, insets ->
                @Suppress("DEPRECATION")
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                } else view.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
                insets
            }
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
        }
        header.addView(action("‹", ::goBack).apply { contentDescription = "Back" },
            LinearLayout.LayoutParams(dp(48), dp(48)))
        heading = text("Shared", 34f, face = "serif").apply { isAccessibilityHeading = true }
        header.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        shell.addView(header)
        status = text("", 14f, ReaderStyle.MUTED).apply {
            setPadding(dp(20), dp(3), dp(20), dp(4))
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        shell.addView(status)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(24))
        }
        shell.addView(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(content)
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(shell)
        showingDownloads = savedInstanceState?.getBoolean("downloads-open") ?: audiobookDownloads
        savingKey = savedInstanceState?.getString("saving-key")
        pendingDestination = savedInstanceState?.getString("pending-destination")?.let(Uri::parse)
        render()
        runWork("Loading shared library…", {
            offline.clearAbandoned()
            Triple(runCatching { store.load() }, offline.list(), offline.partials())
        }) { (saved, downloads, partials) ->
            connection = saved.getOrNull()
            savedDownloads = downloads
            partialDownloads = partials
            render()
            if (saved.isFailure) status.text = "Reconnect to your shared library to browse online files."
            if (connection != null && !showingDownloads && pendingDestination == null && savingKey == null) refresh()
        }
    }

    private fun render() {
        content.removeAllViews()
        transferLine = null
        progressBar = null
        heading.text = when {
            showingDownloads && audiobookDownloads -> "Audiobook downloads"
            showingDownloads -> "Downloads"
            else -> "Shared"
        }
        if (showingDownloads) {
            renderDownloads()
            return
        }
        row("Downloads", if (savedDownloads.isEmpty()) null else "${savedDownloads.size} ready offline") {
            showingDownloads = true
            render()
        }
        val access = connection
        val folder = listing
        if (access == null) {
            content.addView(text("Private libraries", 27f, face = "serif"))
            content.addView(text("Join a shared folder to browse its files and save a copy offline.", 15f, ReaderStyle.MUTED))
            row("Join with invite") { connect(redeem = true) }
            row("Connect existing library") { connect(redeem = false) }
            return
        }
        content.addView(text(folder?.name ?: "Shared library", 27f, face = "serif"))
        content.addView(text("Private · ${folder?.role?.replaceFirstChar(Char::uppercase) ?: "Connected"}", 14f, ReaderStyle.ACCENT))
        if (folder?.role == "owner") {
            row("Invite member", run = ::invite)
            row("Manage members", run = ::members)
        }
        if (folder?.role in setOf("owner", "contributor")) row("Add file", run = ::pickFile)
        row("Refresh files") { refresh() }
        if (folder != null) {
            if (folder.items.isEmpty()) content.addView(text("This folder has no files yet.", 15f, ReaderStyle.MUTED))
            folder.items.forEach { item ->
                val copy = android.text.format.Formatter.formatShortFileSize(this, item.size)
                val saved = savedDownloads.firstOrNull { it.key == SharedDownloads.key(access.origin, item) }
                row(item.name, "$copy · ${if (saved == null) "Save offline" else "Ready offline"}") {
                    if (saved == null) download(item) else downloadOptions(saved)
                }
            }
            folder.next?.let { cursor -> row("Load more") { refresh(cursor) } }
        }
        row("Disconnect") {
            AlertDialog.Builder(this).setTitle("Disconnect shared library?")
                .setMessage("You can reconnect with an active code. Files you saved to your device stay available.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Disconnect") { _, _ ->
                    runWork("Disconnecting…", { store.clear() }) {
                        connection = null
                        listing = null
                        render()
                    }
                }.inkShow()
        }
    }

    private fun connect(redeem: Boolean) {
        val form = fields()
        val server = field(form, "HTTPS server address", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val code = field(form, if (redeem) "Invitation code" else "Access code", InputType.TYPE_CLASS_TEXT)
        code.transformationMethod = PasswordTransformationMethod.getInstance()
        AlertDialog.Builder(this).setTitle(if (redeem) "Join shared library" else "Connect shared library")
            .setView(form).setNegativeButton("Cancel", null)
            .setPositiveButton(if (redeem) "Accept invite" else "Connect") { _, _ ->
                val address = server.text.toString()
                val entered = code.text.toString().trim()
                runWork("Connecting…", {
                    val remote = SharedLibraryClient(address)
                    val access = ShareConnection(remote.origin, if (redeem) remote.redeem(entered) else entered)
                    // Redemption is single-use. Persist a redeemed token before a subsequent listing can fail.
                    if (redeem) store.save(access)
                    val folder = runCatching { client(access).list() }
                    if (!redeem) {
                        folder.getOrThrow()
                        store.save(access)
                    }
                    access to folder
                }) { (access, folder) ->
                    connection = access
                    listing = folder.getOrNull()
                    render()
                    if (listing == null) status.text = "Connected. Choose Refresh files to retry."
                }
            }.inkShow()
    }

    private fun refresh(after: String? = null) {
        val access = connection ?: return
        runWork("Loading files…", { client(access).list(after) }) { page ->
            listing = if (after == null) page else page.copy(items = (listing?.items.orEmpty() + page.items).distinctBy { it.id })
            render()
        }
    }

    private fun invite() {
        val access = connection ?: return
        val form = fields()
        val name = field(form, "Member name", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        val roles = android.widget.RadioGroup(this)
        val viewer = android.widget.RadioButton(this).apply { id = android.view.View.generateViewId(); text = "Viewer" }
        val contributor = android.widget.RadioButton(this).apply { id = android.view.View.generateViewId(); text = "Contributor" }
        roles.addView(viewer)
        roles.addView(contributor)
        roles.check(viewer.id)
        form.addView(roles)
        AlertDialog.Builder(this).setTitle("Invite member").setView(form)
            .setNegativeButton("Cancel", null).setPositiveButton("Create invite") { _, _ ->
                val alias = name.text.toString().trim()
                val role = if (roles.checkedRadioButtonId == contributor.id) "contributor" else "viewer"
                runWork("Creating invite…", { client(access).invite(alias, role) }) { code ->
                    AlertDialog.Builder(this).setTitle("Invite ready")
                        .setMessage("This code can be used once and expires in one hour.")
                        .setNegativeButton("Done", null).setPositiveButton("Share invite") { _, _ ->
                            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, "Inkframe shared library\nServer: ${access.origin}\nInvitation code: $code")
                            }, "Share private invite"))
                        }.inkShow()
                }
            }.inkShow()
    }

    private fun members() {
        val access = connection ?: return
        runWork("Loading members…", { client(access).members() }) { members ->
            val dialog = AlertDialog.Builder(this).setTitle("Manage members").setNegativeButton("Done", null)
            if (members.isEmpty()) dialog.setMessage("No members have redeemed an invitation yet.")
            else dialog.setItems(members.map { "${it.alias} · ${it.role}" }.toTypedArray()) { _, index ->
                val member = members[index]
                AlertDialog.Builder(this).setTitle("Remove access?")
                    .setMessage("${member.alias} will lose access to this shared library.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Remove") { _, _ ->
                        runWork("Removing access…", { client(access).revoke(member.id) }) { members() }
                    }.inkShow()
            }
            dialog.inkShow()
        }
    }

    private fun renderDownloads() {
        transfer?.let { item ->
            content.addView(text("Downloading", 22f, face = "serif"))
            content.addView(text(item.name, 17f, face = "serif"))
            transferLine = text("", 14f, ReaderStyle.MUTED)
            content.addView(transferLine)
            progressBar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progressTintList = android.content.res.ColorStateList.valueOf(ReaderStyle.ACCENT)
            }
            content.addView(progressBar, LinearLayout.LayoutParams(-1, dp(8)))
            content.addView(action("Pause download") {
                cancelDownload?.set(true)
                status.text = "Pausing…"
            }.apply { textSize = 15f }, LinearLayout.LayoutParams(-1, dp(48)))
            renderProgress(item)
        }
        val downloaded = savedDownloads.filter { !audiobookDownloads || AudioFormats.isBookFile(it.name) }
        val paused = partialDownloads.filter { !audiobookDownloads || AudioFormats.isBookFile(it.item.name) }.filterNot { pending ->
            transfer?.let { it.id == pending.item.id && it.digest == pending.item.digest &&
                connection?.origin == pending.origin } == true
        }
        if (paused.isNotEmpty()) {
            content.addView(text("Paused", 22f, face = "serif"))
            paused.forEach { pending ->
                val read = android.text.format.Formatter.formatShortFileSize(this, pending.received)
                val total = android.text.format.Formatter.formatShortFileSize(this, pending.item.size)
                row(pending.item.name, "$read / $total") { partialOptions(pending) }
            }
        }
        content.addView(text("Ready offline", 24f, face = "serif"),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        if (downloaded.isEmpty()) {
            content.addView(text(if (audiobookDownloads) "Shared audiobooks you download appear here."
                else "Files you download from a shared library appear here.", 15f, ReaderStyle.MUTED))
        }
        downloaded.forEach { saved ->
            row(saved.name, android.text.format.Formatter.formatShortFileSize(this, saved.size)) {
                downloadOptions(saved)
            }
        }
        val bytes = downloaded.sumOf(SharedDownloads.Download::size) + paused.sumOf(SharedDownloads.Partial::received)
        val usage = android.text.format.Formatter.formatShortFileSize(this, bytes + if (transfer != null) transferProgress else 0L)
        content.addView(text("$usage stored in Inkframe", 14f, ReaderStyle.MUTED),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
    }

    private fun partialOptions(pending: SharedDownloads.Partial) {
        val dialog = AlertDialog.Builder(this).setTitle(pending.item.name)
            .setMessage(if (connection?.origin == pending.origin) "Resume this shared download."
                else "Reconnect to ${Uri.parse(pending.origin).host} to resume.")
            .setNegativeButton("Close", null).setNeutralButton("Discard") { _, _ ->
                runWork("Discarding download…", {
                    offline.discardPartial(pending.key)
                    offline.partials()
                }) { partialDownloads = it; render() }
            }
        if (connection?.origin == pending.origin) dialog.setPositiveButton("Resume") { _, _ -> download(pending.item) }
        dialog.inkShow()
    }

    private fun renderProgress(item: SharedLibraryClient.Item) {
        val read = android.text.format.Formatter.formatShortFileSize(this, transferProgress)
        val total = android.text.format.Formatter.formatShortFileSize(this, item.size)
        transferLine?.text = "$read / $total"
        progressBar?.progress = if (item.size > 0) ((transferProgress * 100) / item.size).toInt().coerceIn(0, 100) else 0
    }

    private fun download(item: SharedLibraryClient.Item) {
        val access = connection ?: return
        if (busy) return
        val cancelled = java.util.concurrent.atomic.AtomicBoolean()
        cancelDownload = cancelled
        transfer = item
        val key = SharedDownloads.key(access.origin, item)
        transferProgress = partialDownloads.firstOrNull { it.key == key }?.received ?: 0L
        showingDownloads = true
        render()
        runWork("Downloading…", {
            runCatching {
                var notified = -256L * 1024
                offline.download(access.origin, item) { output ->
                    client(access).download(item, output) { bytes ->
                        if (cancelled.get() || Thread.currentThread().isInterrupted) throw IOException("Download paused.")
                        if (bytes == item.size || bytes < notified || bytes - notified >= 256 * 1024) {
                            notified = bytes
                            runOnUiThread {
                                if (transfer === item && !cancelled.get()) {
                                    transferProgress = bytes
                                    renderProgress(item)
                                }
                            }
                        }
                    }
                    if (cancelled.get()) throw IOException("Download paused.")
                }
            }.let { Triple(it, offline.list(), offline.partials()) }
        }) { (result, stored, partials) ->
            savedDownloads = stored
            partialDownloads = partials
            transfer = null
            cancelDownload = null
            val failure = result.exceptionOrNull()
            status.text = if (failure == null) "Ready offline."
                else if (cancelled.get()) "Download paused."
                else failure.message?.take(120) ?: "Couldn’t download this file."
            render()
        }
    }

    private fun downloadOptions(saved: SharedDownloads.Download) {
        val actions = linkedMapOf<String, () -> Unit>()
        val extension = saved.name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
        if (callingPackage == packageName && (extension == "epub" || isComicExtension(extension) || AudioFormats.accepts(extension))) {
            actions["Add to reading library"] = {
                if (saved.file.isFile) {
                    setResult(RESULT_OK, Intent().setData(downloadUri(saved))
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    finish()
                } else status.text = "This download is unavailable."
            }
        }
        actions["Open file"] = { openOffline(saved) }
        actions["Save a copy"] = { pickDownloadDestination(saved) }
        actions["Remove download"] = {
            AlertDialog.Builder(this).setTitle("Remove download?")
                .setMessage("This removes the copy stored by Inkframe.")
                .setNegativeButton("Cancel", null).setPositiveButton("Remove") { _, _ ->
                    runWork("Removing download…", {
                        offline.remove(saved.key)
                        offline.list()
                    }) { savedDownloads = it; render() }
                }.inkShow()
        }
        AlertDialog.Builder(this).setTitle(saved.name)
            .setItems(actions.keys.toTypedArray()) { _, index -> actions.values.elementAt(index)() }
            .setNegativeButton("Close", null).inkShow()
    }

    private fun downloadUri(saved: SharedDownloads.Download) = androidx.core.content.FileProvider.getUriForFile(
        this, "$packageName.shared-downloads", saved.file, saved.name,
    )

    private fun mimeType(name: String): String {
        val extension = name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
        return when (extension) {
            "cbz" -> "application/vnd.comicbook+zip"
            "cbr" -> "application/vnd.comicbook-rar"
            else -> android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
                ?: "application/octet-stream"
        }
    }

    private fun openOffline(saved: SharedDownloads.Download) {
        if (!saved.file.isFile) {
            status.text = "This download is unavailable."
            return
        }
        val uri = downloadUri(saved)
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeType(saved.name))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (_: ActivityNotFoundException) {
            status.text = "No installed app opens this file. Use Save a copy to import it into a shelf."
        }
    }

    private fun pickDownloadDestination(saved: SharedDownloads.Download) {
        savingKey = saved.key
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mimeType(saved.name)
            putExtra(Intent.EXTRA_TITLE, saved.name.replace('/', '_').replace('\\', '_'))
        }, SAVE_DOWNLOAD)
    }

    private fun pickFile() {
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }, PICK_UPLOAD)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data?.takeIf { resultCode == RESULT_OK }
        when (requestCode) {
            SAVE_DOWNLOAD -> {
                if (uri == null) savingKey = null else {
                    pendingDestination = uri
                    drainPendingSave()
                }
            }
            PICK_UPLOAD -> if (uri != null) upload(uri)
        }
    }

    private fun drainPendingSave() {
        if (busy) return
        val destination = pendingDestination ?: return
        val key = savingKey ?: return
        pendingDestination = null
        savingKey = null
        runWork("Saving a copy…", {
            try {
                val saved = offline.find(key) ?: error("The download is no longer available.")
                val output = contentResolver.openOutputStream(destination, "wt")
                    ?: throw IOException("Choose another save location.")
                output.use { stream -> saved.file.inputStream().use { it.copyTo(stream) } }
            } catch (error: Exception) {
                runCatching { DocumentsContract.deleteDocument(contentResolver, destination) }
                throw error
            }
        }) { status.text = "Copy saved." }
    }

    private fun upload(uri: Uri) {
        val access = connection ?: return
        runWork("Uploading file…", {
            val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Shared file"
            val temp = File.createTempFile("inkshare-", ".upload", cacheDir)
            try {
                val source = contentResolver.openInputStream(uri) ?: throw IOException("Couldn’t open the file.")
                source.use { input ->
                    temp.outputStream().use { output ->
                        var size = 0L
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            size += read
                            if (size > SharedLibraryClient.MAX_BYTES) throw IOException("Choose a file up to 512 MiB.")
                            output.write(buffer, 0, read)
                        }
                    }
                }
                client(access).upload(name, temp)
            } finally {
                temp.delete()
            }
        }) { refresh() }
    }

    private fun client(access: ShareConnection) = SharedLibraryClient(access.origin, access.token)

    private fun <T> runWork(message: String, work: () -> T, then: (T) -> Unit) {
        if (busy) return
        busy = true
        status.text = message
        worker.execute {
            val result = runCatching(work)
            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    (result.getOrNull() as? File)?.delete()
                    return@runOnUiThread
                }
                busy = false
                status.text = ""
                result.fold(then, { error ->
                    status.text = when (error) {
                        is IllegalArgumentException -> error.message ?: "Check the entered details."
                        is java.net.SocketTimeoutException -> "The shared library timed out. Try again."
                        is javax.net.ssl.SSLException -> "Couldn’t verify the server’s secure connection."
                        is IOException -> error.message?.takeIf { it.length < 100 } ?: "Couldn’t reach the shared library."
                        else -> "Couldn’t complete this action."
                    }
                })
                drainPendingSave()
            }
        }
    }

    private fun row(title: String, detail: String? = null, run: () -> Unit) {
        val button = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = dp(54)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = pressable(ReaderStyle.SURFACE, 7)
            isFocusable = true
            setOnClickListener { if (!busy) run() }
            addView(text(title, 18f, face = "serif"))
            if (detail != null) addView(text(detail, 13f, ReaderStyle.MUTED))
        }
        content.addView(button, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun action(label: String, run: () -> Unit) =
        text(label, 24f, ReaderStyle.ACCENT).apply {
            gravity = Gravity.CENTER
            isFocusable = true
            background = pressable(ReaderStyle.PAPER, 7)
            setOnClickListener { run() }
        }

    private fun fields() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), 0, dp(20), 0)
    }

    private fun field(parent: LinearLayout, label: String, type: Int) = EditText(this).apply {
        hint = label
        contentDescription = label
        inputType = type
        setSingleLine()
        parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("downloads-open", showingDownloads)
        outState.putString("saving-key", savingKey)
        outState.putString("pending-destination", pendingDestination?.toString())
        super.onSaveInstanceState(outState)
    }

    private fun goBack() {
        if (showingDownloads && transfer == null) {
            if (audiobookDownloads) {
                finish()
                return
            }
            showingDownloads = false
            render()
            if (!busy && connection != null && listing == null) refresh()
        } else if (transfer != null) {
            AlertDialog.Builder(this).setTitle("Pause download?")
                .setNegativeButton("Keep downloading", null).setPositiveButton("Pause") { _, _ ->
                    cancelDownload?.set(true)
                }.inkShow()
        } else finish()
    }

    @Deprecated("Handles the legacy Android back callback")
    override fun onBackPressed() = goBack()

    override fun onDestroy() {
        cancelDownload?.set(true)
        worker.shutdownNow()
        super.onDestroy()
    }

    companion object {
        internal const val OPEN_AUDIOBOOK_DOWNLOADS = "open-audiobook-downloads"
        const val PICK_UPLOAD = 1
        const val SAVE_DOWNLOAD = 2
    }
}
