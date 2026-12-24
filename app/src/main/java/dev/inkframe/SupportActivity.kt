package dev.inkframe

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.rippleForeground
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text

internal object SupportPolicyCopy {
    const val title = "Maintenance & Support"
    const val subtitle = "Offline-first, zero-server reading & media"
    val principles = listOf(
        "100% Offline & On-Device" to "Your library, notes, bookmarks, and reading activity stay completely on your phone. No accounts, no cloud hosting, and no servers required.",
        "Every Feature Unlocked" to "All readers, players, themes, focus tools, and free public-domain libraries are permanently free for everyone.",
        "Why Support Maintenance" to "Voluntary contributions help fund ongoing Android compatibility updates, format parser maintenance, and bug fixes.",
    )
    val tiers = listOf(
        "Coffee / Bug Fix" to "Covers small maintenance tasks and quick fixes.",
        "Monthly Upkeep" to "Helps keep dependencies and Android targets current.",
        "Annual Maintainer" to "Backs long-term offline reader and media player development.",
    )
    const val disclosure = "Contributions are completely voluntary and go directly toward independent maintenance and support of Inkframe. Contributing does not unlock any features, badges, themes, or digital items."
}

internal class SupportActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        loadAppAppearance()
        super.onCreate(savedInstanceState)
        MediaCategoryMotion.configureClose(this)
        applyAppSystemBars()

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            setBackgroundColor(HomeStyle.background)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(32))
        }
        scroll.addView(content)

        // Header
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(
            ReaderIcon(this, ReaderIcon.Glyph.LIBRARY, "Back") { finish() }.apply {
                tintOverride = HomeStyle.ink
                background = pressable(HomeStyle.surface, 12)
            },
            LinearLayout.LayoutParams(dp(44), dp(44)),
        )
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        titleCol.addView(
            text(SupportPolicyCopy.title, 26f, HomeStyle.ink, ReaderStyle.activeHeadingFace).apply {
                isAccessibilityHeading = true
            },
        )
        titleCol.addView(text(SupportPolicyCopy.subtitle, 13f, HomeStyle.muted))
        header.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(header)

        // Philosophy Card
        val philosophyCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = surface(HomeStyle.surface, 16, HomeStyle.rule)
        }
        SupportPolicyCopy.principles.forEachIndexed { index, (heading, body) ->
            if (index > 0) {
                philosophyCard.addView(
                    View(this).apply { setBackgroundColor(HomeStyle.rule) },
                    LinearLayout.LayoutParams(-1, dp(1)).apply {
                        topMargin = dp(12)
                        bottomMargin = dp(12)
                    },
                )
            }
            philosophyCard.addView(text(heading, 15.5f, HomeStyle.ink, "sans-serif-medium"))
            philosophyCard.addView(
                text(body, 13.5f, HomeStyle.muted).apply { setLineSpacing(dp(2).toFloat(), 1f) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) },
            )
        }
        content.addView(philosophyCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })

        // Maintenance Support Card
        val supportCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = surface(HomeStyle.surface, 16, HomeStyle.rule)
        }
        supportCard.addView(text("Support Ongoing Maintenance", 18f, HomeStyle.ink, ReaderStyle.activeHeadingFace))
        supportCard.addView(
            text("If Inkframe helps you read, listen, or watch offline every day, you can chip in toward its ongoing upkeep in your browser.", 13.5f, HomeStyle.muted),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) },
        )

        val supportUrl = AppEdition.supportUrl
        val hasSupportUrl = supportUrl.startsWith("https://")
        val tiersContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        SupportPolicyCopy.tiers.forEach { (tierTitle, tierDesc) ->
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(11), dp(14), dp(11))
                background = surface(HomeStyle.background, 12, HomeStyle.rule)
                foreground = rippleForeground(12)
                clipToOutline = true
                isFocusable = true
                setOnClickListener { openExternalSupportPage(supportUrl) }
                addView(
                    LinearLayout(this@SupportActivity).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(text(tierTitle, 14.5f, HomeStyle.ink, "sans-serif-medium"), LinearLayout.LayoutParams(0, -2, 1f))
                        addView(text("Open ›", 13f, HomeStyle.accent, "sans-serif-medium"))
                    },
                )
                addView(
                    text(tierDesc, 12.5f, HomeStyle.muted),
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) },
                )
            }
            tiersContainer.addView(chip, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        supportCard.addView(tiersContainer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        if (hasSupportUrl) {
            supportCard.addView(
                text("Open Maintenance Support Page", 15f, HomeStyle.onAccent, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    background = pressable(HomeStyle.accent, 12)
                    isFocusable = true
                    setPadding(dp(16), dp(14), dp(16), dp(14))
                    setOnClickListener { openExternalSupportPage(supportUrl) }
                },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) },
            )
        }

        // Optional direct UPI block (shown only if configured at build time)
        val upiId = AppEdition.supportUpiId
        if (upiId.isNotBlank()) {
            supportCard.addView(
                View(this).apply { setBackgroundColor(HomeStyle.rule) },
                LinearLayout.LayoutParams(-1, dp(1)).apply {
                    topMargin = dp(16)
                    bottomMargin = dp(12)
                },
            )
            supportCard.addView(text("Direct UPI Support", 15f, HomeStyle.ink, "sans-serif-medium"))
            supportCard.addView(
                text(upiId, 14f, HomeStyle.accent, "monospace").apply {
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    background = surface(HomeStyle.background, 10, HomeStyle.rule)
                },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) },
            )
            val upiButtons = LinearLayout(this).apply {
                addView(
                    text("Copy UPI ID", 13.5f, HomeStyle.ink, "sans-serif-medium").apply {
                        gravity = Gravity.CENTER
                        background = surface(HomeStyle.background, 10, HomeStyle.rule)
                        foreground = rippleForeground(10)
                        clipToOutline = true
                        isFocusable = true
                        setOnClickListener {
                            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("Inkframe Maintenance UPI", upiId))
                            inkNotice("Copied UPI ID", DialogPalette.Home)
                        }
                    },
                    LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) },
                )
                addView(
                    text("Open UPI App", 13.5f, HomeStyle.onAccent, "sans-serif-medium").apply {
                        gravity = Gravity.CENTER
                        background = pressable(HomeStyle.accent, 10)
                        isFocusable = true
                        setOnClickListener { openUpiApp(upiId, AppEdition.supportPayeeName) }
                    },
                    LinearLayout.LayoutParams(0, dp(44), 1f),
                )
            }
            supportCard.addView(upiButtons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }

        supportCard.addView(
            text(SupportPolicyCopy.disclosure, 12f, HomeStyle.muted).apply {
                setLineSpacing(dp(2).toFloat(), 1f)
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) },
        )
        content.addView(supportCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })

        // Free ways to help
        val freeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = surface(HomeStyle.surface, 16, HomeStyle.rule)
        }
        freeCard.addView(text("Free Ways to Help", 17f, HomeStyle.ink, ReaderStyle.activeHeadingFace))
        freeCard.addView(
            text("Spreading the word helps just as much as financial upkeep.", 13f, HomeStyle.muted),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) },
        )
        fun freeRow(label: String, detail: String, onClick: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = surface(HomeStyle.background, 12, HomeStyle.rule)
            foreground = rippleForeground(12)
            clipToOutline = true
            isFocusable = true
            setOnClickListener { onClick() }
            addView(
                LinearLayout(this@SupportActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(text(label, 14.5f, HomeStyle.ink, "sans-serif-medium"), LinearLayout.LayoutParams(0, -2, 1f))
                    addView(text("›", 16f, HomeStyle.accent, "sans-serif-medium"))
                },
            )
            addView(text(detail, 12.5f, HomeStyle.muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        }
        freeCard.addView(
            freeRow("Rate Inkframe on Google Play", "A short review helps other offline readers discover the app.") {
                openPlayStoreListing()
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) },
        )
        freeCard.addView(
            freeRow("Share Inkframe with a Friend", "Recommend a private, ad-free reader & media player.") {
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(
                        Intent.EXTRA_TEXT,
                        "I've been using Inkframe — a private, offline, ad-free reader & media player for books, comics, audiobooks, music, and videos.",
                    )
                }
                runCatching { startActivity(Intent.createChooser(share, "Share Inkframe")) }
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) },
        )
        freeCard.addView(
            freeRow("Privacy Policy", "Read how Inkframe keeps your library private and on-device.") {
                openExternalSupportPage(AppEdition.privacyPolicyUrl)
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) },
        )
        content.addView(freeCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })

        setContentView(scroll)
        if (Build.VERSION.SDK_INT >= 29) scroll.isForceDarkAllowed = false
        if (Build.VERSION.SDK_INT >= 30) {
            scroll.setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
    }

    private fun openExternalSupportPage(url: String) {
        if (!url.startsWith("https://")) {
            inkNotice("No maintenance support link is configured in this build.", DialogPalette.Home, long = true)
            return
        }
        val opened = runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }.isSuccess
        if (!opened) {
            inkNotice("Couldn’t open a browser for the support page.", DialogPalette.Home, long = true)
        }
    }

    private fun openUpiApp(upiId: String, payeeName: String) {
        val uri = Uri.Builder()
            .scheme("upi")
            .authority("pay")
            .appendQueryParameter("pa", upiId)
            .appendQueryParameter("pn", payeeName)
            .appendQueryParameter("tn", "Inkframe Maintenance and Support")
            .appendQueryParameter("cu", "INR")
            .build()
        val opened = runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }.isSuccess
        if (!opened) {
            inkNotice("No UPI app found. Use Copy UPI ID instead.", DialogPalette.Home, long = true)
        }
    }

    private fun openPlayStoreListing() {
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName"))
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$packageName"))
        val opened = runCatching { startActivity(market) }.isSuccess ||
            runCatching { startActivity(web) }.isSuccess
        if (!opened) {
            inkNotice("Google Play Store isn’t available on this device.", DialogPalette.Home, long = true)
        }
    }
}
