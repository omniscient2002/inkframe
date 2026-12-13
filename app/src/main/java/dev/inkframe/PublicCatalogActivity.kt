package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.WindowInsets
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import java.util.concurrent.Executors

internal class PublicCatalogActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val prefs by lazy { getSharedPreferences("public-catalog", MODE_PRIVATE) }
    private lateinit var query: EditText
    private lateinit var status: TextView
    private lateinit var list: LinearLayout
    private var generation = 0
    private var titles = emptyList<SharedLibraryClient.PublicTitle>()
    private var origin: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(if (ReaderStyle.light) R.style.InkframeLight else R.style.InkframeDark)
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(HomeStyle.background)
            if (Build.VERSION.SDK_INT >= 30) setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left + dp(16), bars.top + dp(10), bars.right + dp(16), bars.bottom)
                insets
            } else setPadding(dp(16), dp(10), dp(16), 0)
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(action("‹", ::finish).apply { contentDescription = "Back to Community" },
            LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(homeText("Discover", 32f, face = "serif").apply { isAccessibilityHeading = true },
            LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(action("Server", ::chooseServer))
        root.addView(header)
        val searchBar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        query = field("Search title or creator", 100)
        query.setText(savedInstanceState?.getString("query").orEmpty())
        query.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        query.setOnEditorActionListener { _, _, _ -> search(); true }
        searchBar.addView(query, LinearLayout.LayoutParams(0, dp(48), 1f))
        searchBar.addView(action("Search") { search() })
        root.addView(searchBar)
        status = homeText("", 14f, HomeStyle.muted).apply {
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(5) })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        origin = prefs.getString("origin", null)
        if (origin == null) status.text = "Connect a public catalog under Server."
        else search()
    }

    private fun search(before: String? = null, requestedQuery: String = query.text.toString().trim()) {
        val address = origin ?: run { chooseServer(); return }
        val token = ++generation
        if (before == null) {
            titles = emptyList()
            list.removeAllViews()
        }
        status.text = "Loading…"
        worker.submit {
            val result = runCatching { SharedLibraryClient(address).discover(requestedQuery, before) }
            runOnUiThread {
                if (isDestroyed || isFinishing || token != generation) return@runOnUiThread
                result.fold(onSuccess = { page ->
                    titles = (titles + page.titles).distinctBy { it.id }
                    status.text = if (titles.isEmpty()) "No approved files match." else "Public catalog · ${java.net.URI(address).host}"
                    render(address, page.next, requestedQuery)
                }, onFailure = {
                    status.text = "Couldn’t load the public catalog. Check the server address or try again."
                })
            }
        }
    }

    private fun render(address: String, next: String?, requestedQuery: String) {
        list.removeAllViews()
        titles.forEach { item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(9), dp(12), dp(9))
                background = pressable(HomeStyle.surface, 7)
                isFocusable = true
                setOnClickListener { openListing(address, item) }
                addView(homeText(item.title, 21f, face = "serif"))
                addView(homeText("${item.creator} · ${item.format.uppercase(java.util.Locale.ROOT)}",
                    14f, HomeStyle.muted))
            }
            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
        }
        if (next != null) list.addView(action("Load more") { search(next, requestedQuery) })
    }

    private fun openListing(address: String, item: SharedLibraryClient.PublicTitle) {
        val bytes = android.text.format.Formatter.formatShortFileSize(this, item.size)
        AlertDialog.Builder(this).setTitle(item.title)
            .setMessage(listOf(item.creator, "${item.license} · $bytes", item.description)
                .filter(String::isNotBlank).joinToString("\n\n"))
            .setNegativeButton("Close", null)
            .setPositiveButton("Download in browser") { _, _ ->
                runCatching { SharedLibraryClient(address).publicDownloadAddress(item.id) }
                    .onSuccess { address ->
                        try {
                            startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(address.toASCIIString())))
                        } catch (_: android.content.ActivityNotFoundException) {
                            status.text = "Install a browser to download this file."
                        }
                    }
                    .onFailure { status.text = "This download link is invalid." }
            }.inkShow(DialogPalette.Home)
    }

    private fun chooseServer() {
        val address = field("HTTPS catalog server", 2048).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(origin.orEmpty())
        }
        val dialog = AlertDialog.Builder(this).setTitle("Public catalog server").setView(address)
            .setNegativeButton("Cancel", null).setPositiveButton("Connect", null).inkShow(DialogPalette.Home)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val checked = runCatching { SharedLibraryClient.validateOrigin(address.text.toString()) }.getOrElse {
                address.error = it.message
                return@setOnClickListener
            }
            prefs.edit().putString("origin", checked).apply()
            origin = checked
            dialog.dismiss()
            search()
        }
    }

    private fun field(label: String, max: Int) = EditText(this).apply {
        hint = label
        setSingleLine()
        filters = arrayOf(InputFilter.LengthFilter(max))
        setTextColor(HomeStyle.ink)
        setHintTextColor(HomeStyle.muted)
        setPadding(dp(12), 0, dp(12), 0)
        background = surface(HomeStyle.surface, 6, HomeStyle.rule)
    }

    private fun action(label: String, run: () -> Unit) = homeText(label, 15f, HomeStyle.accent, "sans-serif-medium").apply {
        gravity = Gravity.CENTER
        minHeight = dp(48)
        setPadding(dp(10), 0, dp(10), 0)
        isFocusable = true
        background = pressable(HomeStyle.background, 5)
        setOnClickListener { run() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("query", query.text.toString())
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }
}
