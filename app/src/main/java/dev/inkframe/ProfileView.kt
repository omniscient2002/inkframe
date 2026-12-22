package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.text.InputFilter
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface

internal class ProfileView(
    context: Context,
    private val prefs: SharedPreferences,
    private val covers: ShelfCovers,
    private val choosePhoto: () -> Unit,
    private val playTrack: (String) -> Unit,
    private val loadTrackCover: (android.net.Uri, ImageView) -> Unit,
    private val open: (ShelfEntry) -> Unit,
) : ScrollView(context) {
    private var fields: List<EditText> = emptyList()
    private var draft: List<String>? = null
    val isEditing get() = draft != null
    private var entries = emptyList<ShelfEntry>()

    private val boundCovers = mutableListOf<ImageView>()
    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(20), context.dp(14), context.dp(20), context.dp(24))
    }

    init {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        setBackgroundColor(HomeStyle.background)
        addView(content)
        setOnScrollChangeListener { _, _, _, _, _ -> covers.loadVisible() }
    }

    fun render(entries: List<ShelfEntry>) {
        this.entries = entries
        rememberDraft()
        if (isEditing) {
            renderEditor()
            return
        }
        clearContent()
        val name = prefs.getString("profile-name", "").orEmpty()
        val bio = prefs.getString("profile-bio", "").orEmpty()
        val handle = prefs.getString("profile-handle", "").orEmpty()

        content.addView(context.homeText("Profile", 37f, face = "serif").apply {
            isAccessibilityHeading = true
        })
        rule(14)
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(photo(name, 58), LinearLayout.LayoutParams(context.dp(58), context.dp(58)))
        val identity = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        identity.addView(context.homeText(name.ifBlank { "Your profile" }, 24f, face = "serif"))
        if (handle.isNotBlank()) identity.addView(context.homeText("@$handle", 13f, HomeStyle.accent))
        if (bio.isNotBlank()) identity.addView(context.homeText(bio, 14f, HomeStyle.muted))
        header.addView(identity, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = context.dp(12)
        })
        header.addView(action("Edit") {
            draft = listOf(name, handle, bio)
            renderEditor()
        }, LinearLayout.LayoutParams(-2, context.dp(48)))
        content.addView(header, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(14) })
        val (rank, shields) = InkRewardsEngine.quickSummaryForProfile(context)
        val rankStrip = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(12), context.dp(9), context.dp(12), context.dp(9))
            background = context.surface(HomeStyle.surface, 10)
            addView(context.homeText("Lv ${rank.current.level}", 12f, HomeStyle.onAccent, "sans-serif-medium").apply {
                setPadding(context.dp(8), context.dp(2), context.dp(8), context.dp(2))
                background = context.surface(HomeStyle.accent, 8)
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = context.dp(8) })
            addView(context.homeText(rank.current.title, 14f, HomeStyle.ink, "sans-serif-medium"),
                LinearLayout.LayoutParams(0, -2, 1f))
            addView(context.homeText("${rank.xp} XP · 🛡️ $shields", 12f, HomeStyle.accent, "sans-serif-medium"))
        }
        content.addView(rankStrip, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(10) })
        val coins = InkGrowthEngine.coins(context)
        val proActive = InkGrowthEngine.isProActive(context)
        val refCode = InkGrowthEngine.deriveReferralCode(handle.ifBlank { name })
        val growthStrip = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(12), context.dp(9), context.dp(12), context.dp(9))
            background = context.surface(HomeStyle.surface, 10)
            addView(context.homeText(if (proActive) "👑 Inkframe Pro" else "✨ Try Pro (14d)", 13f, HomeStyle.accent, "sans-serif-medium").apply {
                setOnClickListener {
                    if (InkGrowthEngine.isProActive(context)) {
                        AlertDialog.Builder(context)
                            .setTitle("👑 Inkframe Pro Active")
                            .setMessage("Your 14-day Pro trial is active with unlimited Cloud Sync, all 18 studio themes, 3 Streak Shields, and Creator Coins!")
                            .setPositiveButton("OK", null)
                            .show()
                    } else {
                        AlertDialog.Builder(context)
                            .setTitle("✨ Inkframe Pro (14-Day Free Trial)")
                            .setMessage("Unlock Cloud Sync, +50 Monthly Creator Coins, 3 Streak Shields & all 18 studio themes.\n\nWeb-direct pricing: ₹99/mo (₹799/yr) · \$4.99/mo (\$39.99/yr).")
                            .setPositiveButton("Start 14-Day Trial") { _, _ ->
                                InkGrowthEngine.activateProTrial(context)
                                render(entries)
                            }
                            .setNegativeButton("Later", null)
                            .show()
                    }
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(context.homeText("🪙 $coins · 🤝 Invite", 12.5f, HomeStyle.ink, "sans-serif-medium").apply {
                setOnClickListener {
                    val invited = InkGrowthEngine.referredCount(context)
                    AlertDialog.Builder(context)
                        .setTitle("🪙 Wallet & Friend Referrals")
                        .setMessage("Wallet Balance: $coins Inkframe Coins (80% of chapter unlocks & 90% of tips go directly to Indie Creators).\n\nYour Referral Code: $refCode\nInvited Friends: $invited / 5 toward a Free 30-Day Pro Pass!")
                        .setPositiveButton("Share Code") { _, _ ->
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(android.content.Intent.EXTRA_TEXT, "Join me on Inkframe — use my referral code $refCode for +200 XP, +25 Coins & +1 Streak Shield!")
                            }
                            runCatching { context.startActivity(android.content.Intent.createChooser(send, "Invite Friend")) }
                        }
                        .setNegativeButton("Close", null)
                        .show()
                }
            })
        }
        content.addView(growthStrip, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(8) })
        rule(14)

        fun readingShelf(title: String, key: String, choices: List<ShelfEntry>, square: Boolean = false) {
            shelf(title, key, choices.map { entry ->
                ProfilePin(entry.id, entry.displayTitle, { open(entry) }) { image ->
                    covers.bind(entry, image, keepOnRefresh = true)
                    boundCovers += image
                }
            }, square)
        }
        readingShelf("Favorite comics", "comics", entries.filter { !it.ebook && !it.audiobook })
        val music = context.getSharedPreferences("music-library", Context.MODE_PRIVATE)
        val tracks = music.getStringSet("tracks", emptySet()).orEmpty().mapNotNull { id ->
            val source = musicPlaybackSource(context, music, id)
            if (source.scheme != "content" && source.scheme != "file") null
            else ProfilePin(id, musicDetails(music, id).title, { playTrack(id) }) { view ->
                view.setImageDrawable(InkIconDrawable(InkIcon.NOTE, HomeStyle.accent, context.dp(24)))
                loadTrackCover(source, view)
            }
        }.sortedWith(compareBy(Comic.pageOrder, ProfilePin::title))
        shelf("On repeat", "music", tracks, square = true)
        readingShelf("Favorite books", "books", entries.filter { it.ebook })
        readingShelf("Favorite audiobooks", "audio", entries.filter { it.audiobook }, square = true)
        post { covers.loadVisible() }
    }

    private fun clearContent() {
        fields = emptyList()
        boundCovers.forEach(covers::unbind)
        boundCovers.clear()
        content.removeAllViews()
    }

    fun writeDraft(state: Bundle) {
        rememberDraft()
        draft?.let { state.putStringArrayList("profile-draft", ArrayList(it)) }
    }

    fun restoreDraft(state: Bundle?) {
        draft = state?.getStringArrayList("profile-draft")?.takeIf { it.size == 3 }
    }

    fun clearLocalProfile() {
        if (ProfilePhoto.file(context).exists() && !ProfilePhoto.file(context).delete()) {
            error("Couldn’t remove the profile photo.")
        }
        prefs.edit().remove("profile-name").remove("profile-handle").remove("profile-bio")
            .remove("profile-pins:comics").remove("profile-pins:books").remove("profile-pins:audio")
            .remove("profile-pins:music").apply()
        draft = null
        fields = emptyList()
    }

    fun closeEditor() {
        draft = null
        fields = emptyList()
        hideKeyboard()
        render(entries)
        scrollTo(0, 0)
    }

    private fun rememberDraft() {
        if (isEditing && fields.size == 3) draft = fields.map { it.text.toString() }
    }

    private fun hideKeyboard() {
        val token = findFocus()?.windowToken ?: windowToken
        context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(token, 0)
        fields.forEach(EditText::clearFocus)
    }

    private fun photo(name: String, size: Int): View {
        val file = ProfilePhoto.file(context)
        val image = if (file.isFile) decodeSampledBitmapFile(file.path, maxEdgePx = 256) else null
        val avatar = if (image != null) ImageView(context).apply {
            setImageBitmap(image)
            scaleType = ImageView.ScaleType.CENTER_CROP
        } else {
            val initials = name.split(' ').filter(String::isNotBlank).take(2)
                .joinToString("") { it.take(1).uppercase() }.ifEmpty { "I" }
            context.homeText(initials, if (size > 60) 32f else 24f, HomeStyle.accent, "serif").apply {
                gravity = Gravity.CENTER
            }
        }
        return avatar.apply {
            background = context.surface(HomeStyle.surface, size / 2)
            clipToOutline = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    private fun renderEditor() {
        val values = draft ?: return
        clearContent()
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(ReaderIcon(context, ReaderIcon.Glyph.LIBRARY, "Back to My Library", ::closeEditor),
            LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
        header.addView(context.homeText("Edit profile", 32f, face = "serif").apply { isAccessibilityHeading = true },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = context.dp(10) })
        content.addView(header)
        rule(12)
        val portrait = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        portrait.addView(photo(values[0], 72), LinearLayout.LayoutParams(context.dp(72), context.dp(72)))
        val controls = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        controls.addView(action("Change photo", choosePhoto), LinearLayout.LayoutParams(-2, context.dp(48)))
        if (ProfilePhoto.file(context).isFile) {
            controls.addView(action("Remove photo") {
                rememberDraft()
                if (ProfilePhoto.file(context).delete()) renderEditor()
            }, LinearLayout.LayoutParams(-2, context.dp(48)))
        }
        portrait.addView(controls, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = context.dp(12) })
        content.addView(portrait, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(16) })
        fun editorField(label: String, value: String, limit: Int, singleLine: Boolean): EditText {
            content.addView(context.homeText(label, 14f, face = "sans-serif-medium"),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(12) })
            return EditText(context).apply {
                contentDescription = label
                setSingleLine(singleLine)
                inputType = InputType.TYPE_CLASS_TEXT or
                    if (singleLine) InputType.TYPE_TEXT_FLAG_CAP_SENTENCES else InputType.TYPE_TEXT_FLAG_MULTI_LINE
                filters = arrayOf(InputFilter.LengthFilter(limit))
                minHeight = context.dp(if (singleLine) 49 else 84)
                setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
                setTextColor(HomeStyle.ink)
                background = context.surface(HomeStyle.surface, 7, HomeStyle.rule)
                setText(value)
                content.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(4) })
            }
        }
        val name = editorField("Name", values[0], 60, true)
        val handle = editorField("Handle", values[1], 32, true)
        handle.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        val bio = editorField("Bio", values[2], 160, false)
        fields = listOf(name, handle, bio)
        content.addView(context.homeText("Private profile · On this device", 14f, HomeStyle.muted),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(14) })
        content.addView(context.homeText("Save profile", 19f, HomeStyle.onAccent, "serif").apply {
            gravity = Gravity.CENTER
            background = context.pressable(HomeStyle.accent, 8)
            isFocusable = true
            setOnClickListener {
                val username = handle.text.toString().trim().removePrefix("@")
                if (username.isNotEmpty() && !username.matches(Regex("[A-Za-z0-9._-]{1,32}"))) {
                    handle.error = "Use letters, numbers, periods, hyphens or underscores."
                    handle.requestFocus()
                    return@setOnClickListener
                }
                prefs.edit().putString("profile-name", name.text.toString().trim())
                    .putString("profile-handle", username)
                    .putString("profile-bio", bio.text.toString().trim()).apply()
                closeEditor()
            }
        }, LinearLayout.LayoutParams(-1, context.dp(54)).apply { topMargin = context.dp(14) })
    }

    private data class ProfilePin(val id: String, val title: String, val open: () -> Unit, val art: (ImageView) -> Unit)

    private fun shelf(title: String, key: String, choices: List<ProfilePin>, square: Boolean) {
        val stored = prefs.getString("profile-pins:$key", "").orEmpty()
        val selection = runCatching {
            val json = org.json.JSONArray(stored)
            List(json.length()) { json.getString(it) }
        }.getOrElse { stored.split(',') }
        val byId = choices.associateBy(ProfilePin::id)
        val favorites = selection.distinct().mapNotNull(byId::get).take(3)
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(context.homeText(title, 22f, face = "serif").apply { isAccessibilityHeading = true },
            LinearLayout.LayoutParams(0, -2, 1f))
        if (choices.isNotEmpty()) header.addView(action(if (favorites.isEmpty()) "Add" else "Edit") {
            chooseTitles(title, key, choices, favorites)
        }, LinearLayout.LayoutParams(-2, context.dp(48)))
        val activity = context as Activity
        if (favorites.isNotEmpty()) header.addView(action("Share") {
            activity.previewShelfShare(title, favorites.map(ProfilePin::title))
        }.apply { contentDescription = "Share $title" }, LinearLayout.LayoutParams(-2, context.dp(48)))
        content.addView(header, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(10) })
        if (favorites.isEmpty()) {
            content.addView(context.homeText(
                if (choices.isEmpty()) "Your imported titles will be available here." else "Pin up to three titles.",
                14f, HomeStyle.muted,
            ))
        } else {
            val row = LinearLayout(context)
            favorites.forEach { entry ->
                val cell = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = context.pressable(Color.TRANSPARENT, 4)
                    isFocusable = true
                    setOnClickListener { entry.open() }
                }
                val cover = ImageView(context).apply {
                    background = context.surface(HomeStyle.surface, 4)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    clipToOutline = true
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                cell.addView(cover, LinearLayout.LayoutParams(-1, context.dp(if (square) 92 else 128)))
                entry.art(cover)
                cell.addView(context.homeText(entry.title, 13f).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(5) })
                row.addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (row.childCount > 0) marginStart = context.dp(10)
                })
            }
            repeat(3 - favorites.size) { row.addView(View(context), LinearLayout.LayoutParams(0, 0, 1f)) }
            content.addView(row)
        }
        rule(14)
    }

    private fun chooseTitles(title: String, key: String, choices: List<ProfilePin>, favorites: List<ProfilePin>) {
        val selected = favorites.mapTo(linkedSetOf(), ProfilePin::id)
        AlertDialog.Builder(context).setTitle(title)
            .setMultiChoiceItems(
                choices.map(ProfilePin::title).toTypedArray(),
                choices.map { it.id in selected }.toBooleanArray(),
            ) { dialog, index, checked ->
                val id = choices[index].id
                if (!checked) selected.remove(id)
                else if (selected.size < 3) selected.add(id)
                else (dialog as AlertDialog).listView.setItemChecked(index, false)
            }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                prefs.edit().putString("profile-pins:$key", org.json.JSONArray(selected.toList()).toString()).apply()
                render(entries)
            }.inkShow(DialogPalette.Home)
    }

    private fun action(label: String, run: () -> Unit) = context.homeText(label, 14f, HomeStyle.accent, "sans-serif-medium").apply {
        gravity = Gravity.CENTER
        minWidth = context.dp(48)
        background = context.pressable(Color.TRANSPARENT, 4)
        isFocusable = true
        setOnClickListener { run() }
    }

    private fun rule(top: Int) {
        content.addView(View(context).apply { setBackgroundColor(HomeStyle.rule) },
            LinearLayout.LayoutParams(-1, context.dp(1)).apply { topMargin = context.dp(top) })
    }
}
