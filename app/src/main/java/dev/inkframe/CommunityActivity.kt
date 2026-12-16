package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.webkit.CookieManager
import android.view.View
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import org.json.JSONObject
import java.net.URI
import java.util.Locale

internal class CommunityActivity : Activity() {
    private var web: WebView? = null
    private var directory: CommunityContentView? = null
    private val attachmentSaver = CommunityAttachmentSaver(this)
    private var returnToNative: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        loadAppAppearance()
        super.onCreate(savedInstanceState)
        val site = connectedCommunity() ?: return finish()
        attachmentSaver.restore(savedInstanceState)
        val start = runCatching { URI(intent.getStringExtra(ADDRESS).orEmpty()) }.getOrNull()
            ?.takeIf { CommunityLinks.sameOrigin(it, site) } ?: site
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(CommunityStyle.background)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(homeText("‹", 30f).apply {
                gravity = Gravity.CENTER
                contentDescription = "Back to Inkframe"
                background = pressable(CommunityStyle.surface, 10)
                setOnClickListener { finish() }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(homeText("Community", 24f, face = ReaderStyle.preset.headingFace).apply {
                isAccessibilityHeading = true
                setPadding(dp(12), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(header, LinearLayout.LayoutParams(-1, dp(56)).apply {
            marginStart = dp(12)
            marginEnd = dp(12)
        })
        lateinit var showNative: (String) -> Unit
        lateinit var showWeb: (URI) -> Unit
        val tabs = LinearLayout(this)
        val tabAddresses = linkedMapOf(
            "Feed" to site,
            "Clubs" to CommunityLinks.directory(site),
            "People" to CommunityLinks.people(site),
            "Discover" to CommunityLinks.discover(site),
        )
        val tabViews = tabAddresses.mapValues { (label, _) ->
            homeText(label, 15f, face = "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                isFocusable = true
                setOnClickListener {
                    selectTab(this)
                    returnToNative = null
                    showNative(label)
                }
                tabs.addView(this, LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                    marginStart = dp(4)
                    marginEnd = dp(4)
                })
            }
        }
        root.addView(tabs, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(8), dp(4), dp(8), dp(8))
        })
        selectTab(tabViews.getValue(tabAddresses.entries.firstOrNull { it.value == start }?.key ?: "Feed"))
        val error = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(16), dp(24), dp(24))
            visibility = View.GONE
            addView(homeText("Community is unavailable", 21f, face = ReaderStyle.preset.headingFace))
            addView(homeText("Check your connection and try again.", 15f, CommunityStyle.muted),
                LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
        }
        var retryAddress = start.toASCIIString()
        error.addView(homeText("Try again", 15f, CommunityStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(dp(16), 0, dp(16), 0)
            background = pressable(CommunityStyle.accent, 10)
            setOnClickListener { web?.loadUrl(retryAddress) }
        }, LinearLayout.LayoutParams(-2, dp(48)).apply { topMargin = dp(16) })
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(CommunityStyle.accent)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        root.addView(progress, LinearLayout.LayoutParams(-1, dp(3)))
        val browser = WebView(this).apply {
            setBackgroundColor(CommunityStyle.background)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (!request.isForMainFrame) return false
                    if (isCommunityPage(request.url.toString(), site)) return false
                    if (request.hasGesture() && request.url.scheme == "https") openExternal(request.url)
                    else AlertDialog.Builder(this@CommunityActivity)
                        .setTitle("Continue in browser")
                        .setMessage("This sign-in or page continues outside your community.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Open community in browser") { _, _ -> openExternal(Uri.parse(start.toASCIIString())) }
                        .inkShow(DialogPalette.Home)
                    return true
                }

                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                    if (directory?.visibility == View.VISIBLE) return
                    if (!isCommunityPage(url, site)) {
                        view.stopLoading()
                        return
                    }
                    retryAddress = url
                    error.visibility = View.GONE
                    view.visibility = View.VISIBLE
                    progress.visibility = View.VISIBLE
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, failure: WebResourceError) {
                    if (!request.isForMainFrame || directory?.visibility == View.VISIBLE) return
                    progress.visibility = View.INVISIBLE
                    view.visibility = View.GONE
                    error.visibility = View.VISIBLE
                }

                override fun onPageFinished(view: WebView, url: String) {
                    progress.visibility = View.INVISIBLE
                    if (directory?.visibility == View.VISIBLE || !isCommunityPage(url, site)) return
                    val address = Uri.parse(url)
                    val route = (address.getQueryParameter("r") ?: address.path.orEmpty()).trimEnd('/')
                    val label = when {
                        route.contains("/s/") || route.endsWith("/spaces") -> "Clubs"
                        route.endsWith("/people") || route.contains("/u/") -> "People"
                        route.contains("/user/auth/") || route.startsWith("user/auth/") -> null
                        else -> "Feed"
                    }
                    if (label != null) tabViews[label]?.let(::selectTab)
                    applyCommunityColors(view)
                }
            }
        }
        web = browser
        root.addView(error, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(browser, LinearLayout.LayoutParams(-1, 0, 1f))
        val clubDirectory = CommunityContentView(
            this,
            site,
            openClub = {
                returnToNative = {
                    browser.stopLoading()
                    browser.visibility = View.GONE
                    error.visibility = View.GONE
                    progress.visibility = View.INVISIBLE
                    directory?.apply {
                        selectTab(tabViews.getValue(if (section == "Inbox") "Feed" else section))
                        visibility = View.VISIBLE
                        refresh()
                    }
                }
                showWeb(it)
            },
            saveAttachment = attachmentSaver::chooseDestination,
            openWebDirectory = { showWeb(tabAddresses.getValue("Clubs")) },
            openWebFeed = {
                returnToNative = { showNative("Feed") }
                showWeb(site)
            },
            openWebPeople = {
                returnToNative = { showNative("People") }
                showWeb(tabAddresses.getValue("People"))
            },
        ).apply { visibility = View.GONE }
        directory = clubDirectory
        root.addView(clubDirectory, LinearLayout.LayoutParams(-1, 0, 1f))
        showNative = { section ->
            returnToNative = null
            selectTab(tabViews.getValue(if (section == "Inbox") "Feed" else section))
            browser.stopLoading()
            browser.visibility = View.GONE
            error.visibility = View.GONE
            progress.visibility = View.INVISIBLE
            clubDirectory.visibility = View.VISIBLE
            when (section) {
                "Feed" -> clubDirectory.showFeed()
                "People" -> clubDirectory.showPeople()
                "Discover" -> clubDirectory.showDiscover()
                "Inbox" -> clubDirectory.showInbox()
                else -> clubDirectory.showDirectory()
            }
        }
        showWeb = { address ->
            clubDirectory.clear()
            clubDirectory.visibility = View.GONE
            val wasHidden = browser.visibility != View.VISIBLE
            browser.visibility = View.VISIBLE
            error.visibility = View.GONE
            if (wasHidden || browser.url != address.toASCIIString()) browser.loadUrl(address.toASCIIString())
        }
        setContentView(root)
        applyAppSystemBars()
        val restored = savedInstanceState?.let(browser::restoreState)
        val nativeSection = savedInstanceState?.getString("native-section") ?: if (restored == null && !intent.getBooleanExtra(WEB_ONLY, false)) {
            when (start) {
                site -> "Feed"
                tabAddresses["Clubs"] -> "Clubs"
                tabAddresses["People"] -> "People"
                tabAddresses["Discover"] -> "Discover"
                else -> null
            }
        } else null
        if (nativeSection != null) showNative(nativeSection)
        else if (restored == null) browser.loadUrl(start.toASCIIString())
    }

    private fun selectTab(selected: TextView) {
        val tabs = selected.parent as LinearLayout
        for (index in 0 until tabs.childCount) {
            val tab = tabs.getChildAt(index) as TextView
            val active = tab === selected
            tab.isSelected = active
            tab.setTextColor(if (active) CommunityStyle.onAccent else CommunityStyle.ink)
            tab.background = pressable(if (active) CommunityStyle.accent else CommunityStyle.surface, 10)
        }
    }

    private fun openExternal(url: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            inkNotice("Install a browser to open this external link.", DialogPalette.Home)
        }
    }

    private fun isCommunityPage(url: String, site: URI): Boolean =
        runCatching { CommunityLinks.sameOrigin(URI(url), site) }.getOrDefault(false)

    private fun applyCommunityColors(browser: WebView) {
        val background = cssColor(CommunityStyle.background)
        val surface = cssColor(CommunityStyle.surface)
        val ink = cssColor(CommunityStyle.ink)
        val accent = cssColor(CommunityStyle.accent)
        val onAccent = cssColor(CommunityStyle.onAccent)
        val css = """
            body { background: $background !important; color: $ink; }
            html { background: $background; }
            #topbar-first, #topbar-second { background-color: $surface !important; }
            #top-menu-nav > li:has(> a:is([href$="/dashboard"], [href$="/dashboard/dashboard"],
                [href$="/spaces"], [href$="/people"])) { display: none !important; }
            .form-control, .form-select { background-color: $background; color: $ink; }
            #topbar-first .btn, #topbar-second .btn { background-color: $surface; color: $ink; }
            .btn-info, .btn-success { background-color: $accent; border-color: $accent; color: $onAccent; }
            .card, .panel, .modal-content, .dropdown-menu { background: $surface; color: $ink; }
            .card-header, .card-body, .panel-heading, .panel-body { color: $ink; }
            .btn-primary { background-color: $accent !important; border-color: $accent !important; color: $onAccent !important; }
            a:not(.btn):not(.nav-link) { color: $accent; }
        """.trimIndent()
        browser.evaluateJavascript(
            "(function(){var s=document.getElementById('inkframe-appearance');" +
                "if(!s){s=document.createElement('style');s.id='inkframe-appearance';document.head.appendChild(s);}" +
                "s.textContent=${JSONObject.quote(css)};})()",
            null,
        )
    }

    private fun cssColor(color: Int): String = String.format(
        Locale.ROOT, "#%02x%02x%02x", Color.red(color), Color.green(color), Color.blue(color),
    )

    override fun onSaveInstanceState(outState: Bundle) {
        attachmentSaver.save(outState)
        web?.saveState(outState)
        directory?.takeIf { it.visibility == View.VISIBLE }?.let {
            outState.putString("native-section", it.section)
        }
        super.onSaveInstanceState(outState)
    }

    @Deprecated("Handles history within the community screen")
    override fun onBackPressed() {
        val browser = web
        val returnAction = returnToNative
        returnToNative = null
        if (returnAction != null) {
            returnAction()
            return
        }
        if (directory?.visibility == View.VISIBLE && directory?.backToDirectory() == true) return
        if (directory?.visibility != View.VISIBLE && browser?.canGoBack() == true) browser.goBack() else finish()
    }

    override fun onStart() {
        super.onStart()
        directory?.takeIf { it.visibility == View.VISIBLE }?.refresh()
    }

    override fun onStop() {
        directory?.clear()
        super.onStop()
    }

    @Deprecated("Uses the platform document picker result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == CommunityAttachmentSaver.REQUEST_CODE) attachmentSaver.onResult(resultCode, data)
    }

    override fun onDestroy() {
        attachmentSaver.close()
        directory?.close()
        directory = null
        web?.let {
            (it.parent as? LinearLayout)?.removeView(it)
            it.destroy()
        }
        web = null
        super.onDestroy()
    }

    companion object {
        const val WEB_ONLY = "community-web"
        const val ADDRESS = "community-address"
    }
}
