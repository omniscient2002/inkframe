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
import dev.inkframe.ReaderStyle.rippleForeground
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
    private var activeTab = "posts" // posts | liked | saved | shelves
    private var socialSnapshot: org.json.JSONObject? = null
    private var socialLoadedOnce = false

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
        if (AppEdition.isPlayStore) {
            val localName = prefs.getString("profile-name", "").orEmpty()
            val localBio = prefs.getString("profile-bio", "").orEmpty()
            renderOfflineProfile(localName, localBio)
            return
        }
        val name = prefs.getString("profile-name", "").orEmpty().ifBlank { AuthSessionStore(context).load()?.name.orEmpty() }
        val bio = prefs.getString("profile-bio", "").orEmpty()
        val handle = prefs.getString("profile-handle", "").orEmpty().ifBlank { AuthSessionStore(context).load()?.handle.orEmpty() }
        val activeSession = AuthSessionStore(context).load()
        val authEmail = activeSession?.email.orEmpty()
        val authProvider = if (activeSession != null) "email" else ""
        if (!socialLoadedOnce) {
            socialLoadedOnce = true
            refreshSocialSnapshotAsync()
        }

        val topBar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        topBar.addView(context.homeText("@${handle.ifBlank { "reader" }}", 24f, face = "serif").apply {
            isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val unreadDm = socialSnapshot?.optInt("unreadMessagesCount", 0) ?: 0
        topBar.addView(action(if (unreadDm > 0) "Inbox ($unreadDm)" else "Inbox") {
            openMessagesDialog()
        }, LinearLayout.LayoutParams(-2, context.dp(44)))
        topBar.addView(action(if (authEmail.isNotBlank()) "Account" else "Sign In") {
            openAuthDialog()
        }, LinearLayout.LayoutParams(-2, context.dp(44)))
        content.addView(topBar)
        rule(10)

        val postsCount = socialSnapshot?.optInt("postsCount", 0) ?: 0
        val followersCount = socialSnapshot?.optInt("followersCount", 0) ?: 0
        val followingCount = socialSnapshot?.optInt("followingCount", 0) ?: 0

        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(photo(name, 74).apply {
            isFocusable = true
            contentDescription = "Customize avatar"
            setOnClickListener { openAvatarStudio(name) { render(entries) } }
        }, LinearLayout.LayoutParams(context.dp(74), context.dp(74)))
        val statsBar = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            fun stat(count: Int, label: String, onClick: () -> Unit) = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = context.pressable(Color.TRANSPARENT, 8)
                setPadding(context.dp(4), context.dp(6), context.dp(4), context.dp(6))
                addView(context.homeText(count.toString(), 18f, HomeStyle.ink, "sans-serif-medium").apply { gravity = Gravity.CENTER })
                addView(context.homeText(label, 12f, HomeStyle.muted).apply { gravity = Gravity.CENTER })
                setOnClickListener { onClick() }
            }
            addView(stat(postsCount, "Posts") { activeTab = "posts"; render(entries) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(stat(followersCount, "Followers") { showFollowListDialog("Followers", socialSnapshot?.optJSONArray("followers")) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(stat(followingCount, "Following") { showFollowListDialog("Following", socialSnapshot?.optJSONArray("following")) }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        header.addView(statsBar, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = context.dp(12) })
        content.addView(header, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(12) })

        val bioBlock = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        bioBlock.addView(context.homeText(name.ifBlank { "Reader" }, 17f, HomeStyle.ink, "sans-serif-medium"))
        if (bio.isNotBlank()) bioBlock.addView(context.homeText(bio, 13.5f, HomeStyle.muted))
        if (authEmail.isNotBlank()) {
            bioBlock.addView(context.homeText("Signed in: $authEmail${if (authProvider.isNotBlank()) " ($authProvider)" else ""}", 12f, HomeStyle.accent))
        }
        content.addView(bioBlock, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(8) })

        val btnRow = LinearLayout(context).apply {
            addView(context.homeText("Edit Profile", 13.5f, HomeStyle.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                background = context.pressable(HomeStyle.surface, 8)
                setOnClickListener { draft = listOf(name, handle, bio); renderEditor() }
            }, LinearLayout.LayoutParams(0, context.dp(38), 1f).apply { marginEnd = context.dp(6) })
            addView(context.homeText("Avatar", 13.5f, HomeStyle.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                background = context.pressable(HomeStyle.surface, 8)
                setOnClickListener { openAvatarStudio(name) { render(entries) } }
            }, LinearLayout.LayoutParams(0, context.dp(38), 1f).apply { marginEnd = context.dp(6) })
            addView(context.homeText("Messages", 13.5f, HomeStyle.onAccent, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                background = context.pressable(HomeStyle.accent, 8)
                setOnClickListener { openMessagesDialog() }
            }, LinearLayout.LayoutParams(0, context.dp(38), 1f))
        }
        content.addView(btnRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(10) })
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
            addView(context.homeText("${rank.xp} XP · $shields shields", 12f, HomeStyle.accent, "sans-serif-medium"))
        }
        content.addView(rankStrip, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(10) })
        val tier = InkGrowthEngine.currentTier(context)
        val proActive = tier == MembershipTier.PLUS || tier == MembershipTier.ATELIER
        val refCode = InkGrowthEngine.deriveReferralCode(handle.ifBlank { name })
        val growthStrip = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(12), context.dp(9), context.dp(12), context.dp(9))
            background = context.surface(HomeStyle.surface, 10)
            addView(context.homeText(tier.displayName, 13f, HomeStyle.accent, "sans-serif-medium").apply {
                setOnClickListener {
                    AlertDialog.Builder(context)
                        .setTitle("Recurring Membership Plans")
                        .setMessage(
                            "Current plan: ${tier.displayName}\n\n" +
                                "• Free Reader: ₹0 / \$0 · 3 wireless eReader syncs/mo\n" +
                                "• Inkframe Plus: ₹149/mo (₹1,199/yr) · \$5.99/mo (\$49/yr)\n" +
                                "• Inkframe Atelier: ₹299/mo (₹2,499/yr) · \$11.99/mo (\$99/yr)\n\n" +
                                "Manage billing, student discounts, and invoices in Inkframe Web → Membership. Recurring plans only (no lifetime offer)."
                        )
                        .setPositiveButton("OK", null)
                        .show()
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(context.homeText("Invite Friends", 12.5f, HomeStyle.ink, "sans-serif-medium").apply {
                setOnClickListener {
                    val invited = InkGrowthEngine.referredCount(context)
                    AlertDialog.Builder(context)
                        .setTitle("Invite Friends")
                        .setMessage("Share your invite code for +7 free days of Inkframe Pro & +1 Streak Shield for both of you.\n\nYour Referral Code: $refCode\nInvited Friends: $invited / 5 toward a Free 30-Day Pro Pass.")
                        .setPositiveButton("Share Code") { _, _ ->
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(android.content.Intent.EXTRA_TEXT, "Join me on Inkframe — use my invite code $refCode for +7 free days of Inkframe Pro & +1 Streak Shield.")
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

        val tabsRow = LinearLayout(context).apply {
            for ((key, label) in listOf("posts" to "Posts", "liked" to "Liked", "saved" to "Saved", "shelves" to "Shelves")) {
                val active = activeTab == key
                addView(context.homeText(label, 13.5f, if (active) HomeStyle.onAccent else HomeStyle.muted, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    background = context.pressable(if (active) HomeStyle.accent else HomeStyle.surface, 16)
                    setOnClickListener {
                        activeTab = key
                        render(entries)
                    }
                }, LinearLayout.LayoutParams(0, context.dp(36), 1f).apply { marginEnd = context.dp(4) })
            }
        }
        content.addView(tabsRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(10); bottomMargin = context.dp(10) })

        if (activeTab != "shelves") {
            val arrKey = when (activeTab) {
                "liked" -> "likedPosts"
                "saved" -> "savedPosts"
                else -> "posts"
            }
            val arr = socialSnapshot?.optJSONArray(arrKey)
            if (arr == null || arr.length() == 0) {
                content.addView(context.homeText(
                    when (activeTab) {
                        "liked" -> "Posts you like in Community will appear here."
                        "saved" -> "Posts you save in Community will appear here."
                        else -> "No posts yet. Share your first post in Community!"
                    }, 14f, HomeStyle.muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(8) })
            } else {
                for (i in 0 until arr.length()) {
                    val p = arr.getJSONObject(i)
                    val card = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
                        background = context.surface(HomeStyle.surface, 10, HomeStyle.rule)
                        addView(context.homeText("c/${p.optString("club", "Community")} · u/${p.optString("author", "Reader")}", 12f, HomeStyle.accent, "sans-serif-medium"))
                        addView(context.homeText(p.optString("title"), 15.5f, HomeStyle.ink, "sans-serif-medium"),
                            LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(4) })
                        val bodyTxt = p.optString("text")
                        if (bodyTxt.isNotBlank()) {
                            addView(context.homeText(bodyTxt, 13.5f, HomeStyle.muted).apply { maxLines = 3 },
                                LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(3) })
                        }
                    }
                    content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(8) })
                }
            }
            return
        }

        renderFavoriteShelves()
    }

    private fun renderOfflineProfile(name: String, bio: String) {
        val topBar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        topBar.addView(context.homeText("Profile", 32f, face = "serif").apply {
            isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(0, -2, 1f))
        topBar.addView(action("Edit") {
            draft = listOf(name, "", bio)
            renderEditor()
        }, LinearLayout.LayoutParams(-2, context.dp(44)))
        content.addView(topBar)
        rule(10)

        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(photo(name, 74).apply {
            isFocusable = true
            contentDescription = "Customize avatar"
            setOnClickListener { openAvatarStudio(name) { render(entries) } }
        }, LinearLayout.LayoutParams(context.dp(74), context.dp(74)))
        val bioBlock = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        bioBlock.addView(context.homeText(name.ifBlank { "Reader" }, 20f, HomeStyle.ink, "sans-serif-medium"))
        if (bio.isNotBlank()) {
            bioBlock.addView(context.homeText(bio, 13.5f, HomeStyle.muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(2) })
        }
        bioBlock.addView(
            context.homeText("Private · Stored only on this device", 12f, HomeStyle.accent),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(4) },
        )
        header.addView(bioBlock, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = context.dp(14) })
        content.addView(header, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(12) })

        val btnRow = LinearLayout(context).apply {
            addView(context.homeText("Edit Profile", 13.5f, HomeStyle.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                background = context.pressable(HomeStyle.surface, 10)
                setOnClickListener { draft = listOf(name, "", bio); renderEditor() }
            }, LinearLayout.LayoutParams(0, context.dp(40), 1f).apply { marginEnd = context.dp(8) })
            addView(context.homeText("Avatar", 13.5f, HomeStyle.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                background = context.pressable(HomeStyle.surface, 10)
                setOnClickListener { openAvatarStudio(name) { render(entries) } }
            }, LinearLayout.LayoutParams(0, context.dp(40), 1f))
        }
        content.addView(btnRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(12) })

        val supportCard = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
            background = context.surface(HomeStyle.surface, 14, HomeStyle.rule)
            foreground = context.rippleForeground(14)
            clipToOutline = true
            isFocusable = true
            setOnClickListener {
                (context as? Activity)?.let { act ->
                    MediaCategoryMotion.open(act, android.content.Intent(act, SupportActivity::class.java))
                }
            }
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(context.homeText("Maintenance & Support", 15f, HomeStyle.ink, "sans-serif-medium"))
                addView(context.homeText("100% offline & free. Support ongoing updates and maintenance.", 12.5f, HomeStyle.muted),
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(2) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(context.homeText("Support ›", 13.5f, HomeStyle.accent, "sans-serif-medium"))
        }
        content.addView(supportCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(14) })
        rule(14)
        renderFavoriteShelves()
    }

    private fun renderFavoriteShelves() {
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
        controls.addView(action(if (AppEdition.isPlayStore) "Avatar Studio" else "✨ Avatar Studio") {
            rememberDraft()
            openAvatarStudio(values[0]) { renderEditor() }
        }, LinearLayout.LayoutParams(-2, context.dp(44)))
        controls.addView(action("Upload photo", choosePhoto), LinearLayout.LayoutParams(-2, context.dp(44)))
        if (ProfilePhoto.file(context).isFile) {
            controls.addView(action("Remove photo") {
                rememberDraft()
                if (ProfilePhoto.file(context).delete()) renderEditor()
            }, LinearLayout.LayoutParams(-2, context.dp(44)))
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
        val handle = if (AppEdition.isPlayStore) {
            EditText(context).apply { setText("") }
        } else {
            editorField("Handle", values[1], 32, true).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
        }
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

    private fun refreshSocialSnapshotAsync() {
        val site = context.connectedCommunity() ?: return
        val endpoint = CommunityLinks.profileMe(site).toASCIIString()
        Thread {
            val json = runCatching {
                val conn = (java.net.URI(endpoint).toURL().openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 6_000
                    readTimeout = 6_000
                    val tok = AuthSessionStore(context).load()?.token.orEmpty()
                    if (tok.isNotBlank()) setRequestProperty("Authorization", "Bearer $tok")
                }
                try {
                    if (conn.responseCode == 200) org.json.JSONObject(conn.inputStream.bufferedReader().readText()) else null
                } finally {
                    conn.disconnect()
                }
            }.getOrNull() ?: return@Thread
            post {
                socialSnapshot = json
                if (!isEditing) render(entries)
            }
        }.start()
    }

    private fun showFollowListDialog(title: String, arr: org.json.JSONArray?) {
        val names = if (arr == null || arr.length() == 0) arrayOf("No readers yet.")
        else Array(arr.length()) { i ->
            val p = arr.getJSONObject(i)
            "${p.optString("name")} (@${p.optString("handle", "reader")})"
        }
        AlertDialog.Builder(context)
            .setTitle(title)
            .setItems(names, null)
            .setPositiveButton("Close", null)
            .inkShow(DialogPalette.Home)
    }

    private fun openMessagesDialog() {
        val site = context.connectedCommunity() ?: return
        val ep = CommunityLinks.messages(site).toASCIIString()
        Thread {
            val res = runCatching {
                val conn = (java.net.URI(ep).toURL().openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 6_000; readTimeout = 6_000
                }
                try {
                    if (conn.responseCode == 200) org.json.JSONObject(conn.inputStream.bufferedReader().readText()) else null
                } finally { conn.disconnect() }
            }.getOrNull()
            post {
                val threads = res?.optJSONArray("threads")
                if (threads == null || threads.length() == 0) {
                    AlertDialog.Builder(context).setTitle("💬 Messages")
                        .setMessage("No conversations yet. Open any reader's profile in Community and tap Message.")
                        .setPositiveButton("Close", null).inkShow(DialogPalette.Home)
                    return@post
                }
                val labels = Array(threads.length()) { i ->
                    val t = threads.getJSONObject(i)
                    "${t.optString("peerName")}: ${t.optString("lastMessage")}"
                }
                AlertDialog.Builder(context)
                    .setTitle("💬 Direct Messages")
                    .setItems(labels) { _, idx ->
                        val t = threads.getJSONObject(idx)
                        openQuickDmReplyDialog(site, t.optLong("peerId"), t.optString("peerName"))
                    }
                    .setNegativeButton("Close", null)
                    .inkShow(DialogPalette.Home)
            }
        }.start()
    }

    private fun openQuickDmReplyDialog(site: java.net.URI, peerId: Long, peerName: String) {
        val input = EditText(context).apply {
            hint = "Write a message to $peerName…"
            setTextColor(HomeStyle.ink)
            setHintTextColor(HomeStyle.muted)
        }
        val box = LinearLayout(context).apply {
            setPadding(context.dp(18), context.dp(10), context.dp(18), context.dp(4))
            addView(input, LinearLayout.LayoutParams(-1, -2))
        }
        AlertDialog.Builder(context)
            .setTitle("Message $peerName")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Send") { _, _ ->
                val text = input.text.toString().trim()
                if (text.isBlank()) return@setPositiveButton
                Thread {
                    runCatching {
                        val ep = CommunityLinks.messageSend(site).toASCIIString()
                        val conn = (java.net.URI(ep).toURL().openConnection() as java.net.HttpURLConnection).apply {
                            requestMethod = "POST"; doOutput = true; connectTimeout = 6_000; readTimeout = 6_000
                            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                        }
                        try {
                            val body = "peerId=$peerId&text=${java.net.URLEncoder.encode(text, "UTF-8")}"
                            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                            conn.responseCode
                        } finally { conn.disconnect() }
                    }
                    post { refreshSocialSnapshotAsync() }
                }.start()
            }.inkShow(DialogPalette.Home)
    }

    private fun openAuthDialog() {
        val site = context.connectedCommunity() ?: return
        val session = AuthSessionStore(context).load()
        if (session == null) {
            (context as? ReaderActivity)?.showAuthGate()
            return
        }
        val choices = arrayOf("Sign Out (This Device)", "Sign Out All Devices")
        AlertDialog.Builder(context)
            .setTitle("Account · ${session.email}")
            .setItems(choices) { _, idx ->
                val all = idx == 1
                val tok = session.token
                AuthSessionStore(context).clear()
                prefs.edit().remove("auth-token").remove("auth-email").remove("auth-provider").apply()
                Thread {
                    runCatching {
                        val ep = if (all) CommunityLinks.route(site, "inkframe/auth/logout-all") else CommunityLinks.authLogout(site)
                        val conn = (ep.toURL().openConnection() as java.net.HttpURLConnection).apply {
                            requestMethod = "POST"; doOutput = true
                            if (tok.isNotBlank()) setRequestProperty("Authorization", "Bearer $tok")
                        }
                        conn.responseCode; conn.disconnect()
                    }
                }.start()
                (context as? ReaderActivity)?.showAuthGate()
            }
            .setNegativeButton("Close", null)
            .inkShow(DialogPalette.Home)
    }

    private fun showEmailAuthForm(site: java.net.URI, isSignup: Boolean) {
        val nameIn = EditText(context).apply { hint = "Full name"; setTextColor(HomeStyle.ink); setHintTextColor(HomeStyle.muted) }
        val emailIn = EditText(context).apply { hint = if (isSignup) "Email" else "Email or @handle"; setTextColor(HomeStyle.ink); setHintTextColor(HomeStyle.muted) }
        val passIn = EditText(context).apply {
            hint = "Password (8+ chars)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(HomeStyle.ink); setHintTextColor(HomeStyle.muted)
        }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(18), context.dp(8), context.dp(18), context.dp(4))
            if (isSignup) addView(nameIn)
            addView(emailIn)
            addView(passIn)
        }
        AlertDialog.Builder(context)
            .setTitle(if (isSignup) "Create Account" else "Log In")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton(if (isSignup) "Sign Up" else "Log In") { _, _ ->
                val email = emailIn.text.toString().trim()
                val pass = passIn.text.toString()
                val nm = nameIn.text.toString().trim()
                Thread {
                    val res = runCatching {
                        val url = if (isSignup) CommunityLinks.authSignup(site) else CommunityLinks.authLogin(site)
                        val body = if (isSignup) {
                            "name=${java.net.URLEncoder.encode(nm, "UTF-8")}&email=${java.net.URLEncoder.encode(email, "UTF-8")}&password=${java.net.URLEncoder.encode(pass, "UTF-8")}"
                        } else {
                            "identifier=${java.net.URLEncoder.encode(email, "UTF-8")}&password=${java.net.URLEncoder.encode(pass, "UTF-8")}"
                        }
                        val conn = (url.toURL().openConnection() as java.net.HttpURLConnection).apply {
                            requestMethod = "POST"; doOutput = true; connectTimeout = 8_000; readTimeout = 8_000
                            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                        }
                        try {
                            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                            val stream = if (conn.responseCode >= 400) conn.errorStream else conn.inputStream
                            org.json.JSONObject(stream.bufferedReader().readText())
                        } finally { conn.disconnect() }
                    }.getOrNull()
                    post {
                        if (res?.optBoolean("authenticated") == true) {
                            val u = res.optJSONObject("user")
                            prefs.edit()
                                .putString("auth-token", res.optString("token"))
                                .putString("auth-email", u?.optString("email").orEmpty())
                                .putString("auth-provider", u?.optString("provider", "email").orEmpty())
                                .putString("profile-name", u?.optString("name").orEmpty())
                                .putString("profile-handle", u?.optString("handle").orEmpty())
                                .apply()
                            refreshSocialSnapshotAsync()
                            render(entries)
                        } else {
                            android.widget.Toast.makeText(context, res?.optString("error")?.ifBlank { "Authentication failed." } ?: "Authentication failed.", android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            }.inkShow(DialogPalette.Home)
    }

    private fun showSsoAuthForm(site: java.net.URI, provider: String, label: String) {
        val emailIn = EditText(context).apply { hint = "$label email"; setTextColor(HomeStyle.ink); setHintTextColor(HomeStyle.muted) }
        val nameIn = EditText(context).apply { hint = "Display name (optional)"; setTextColor(HomeStyle.ink); setHintTextColor(HomeStyle.muted) }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(18), context.dp(8), context.dp(18), context.dp(4))
            addView(emailIn); addView(nameIn)
        }
        AlertDialog.Builder(context)
            .setTitle("Continue with $label")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue") { _, _ ->
                val email = emailIn.text.toString().trim()
                val nm = nameIn.text.toString().trim()
                Thread {
                    val res = runCatching {
                        val conn = (CommunityLinks.authSso(site).toURL().openConnection() as java.net.HttpURLConnection).apply {
                            requestMethod = "POST"; doOutput = true; connectTimeout = 8_000; readTimeout = 8_000
                            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                        }
                        try {
                            val body = "provider=$provider&email=${java.net.URLEncoder.encode(email, "UTF-8")}&name=${java.net.URLEncoder.encode(nm, "UTF-8")}"
                            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                            val stream = if (conn.responseCode >= 400) conn.errorStream else conn.inputStream
                            org.json.JSONObject(stream.bufferedReader().readText())
                        } finally { conn.disconnect() }
                    }.getOrNull()
                    post {
                        if (res?.optBoolean("authenticated") == true) {
                            val u = res.optJSONObject("user")
                            prefs.edit()
                                .putString("auth-token", res.optString("token"))
                                .putString("auth-email", u?.optString("email").orEmpty())
                                .putString("auth-provider", provider)
                                .putString("profile-name", u?.optString("name").orEmpty())
                                .putString("profile-handle", u?.optString("handle").orEmpty())
                                .apply()
                            refreshSocialSnapshotAsync()
                            render(entries)
                        } else {
                            android.widget.Toast.makeText(context, res?.optString("error")?.ifBlank { "Sign-in failed." } ?: "Sign-in failed.", android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            }.inkShow(DialogPalette.Home)
    }

    private fun openAvatarStudio(displayName: String, onSaved: () -> Unit) {
        val palettes = listOf(
            Triple("amber", "Amber", intArrayOf(0xFF78350F.toInt(), 0xFFD97706.toInt(), 0xFFFDE68A.toInt())),
            Triple("indigo", "Indigo", intArrayOf(0xFF172554.toInt(), 0xFF3B82F6.toInt(), 0xFF93C5FD.toInt())),
            Triple("emerald", "Emerald", intArrayOf(0xFF064E3B.toInt(), 0xFF10B981.toInt(), 0xFFA7F3D0.toInt())),
            Triple("rose", "Rose", intArrayOf(0xFF881337.toInt(), 0xFFF43F5E.toInt(), 0xFFFECDD3.toInt())),
            Triple("violet", "Violet", intArrayOf(0xFF3B0764.toInt(), 0xFF8B5CF6.toInt(), 0xFFDDD6FE.toInt())),
            Triple("ocean", "Ocean", intArrayOf(0xFF0C4A6E.toInt(), 0xFF06B6D4.toInt(), 0xFFA5F3FC.toInt())),
            Triple("kintsugi", "Kintsugi", intArrayOf(0xFF18181B.toInt(), 0xFFB48228.toInt(), 0xFFFDE68A.toInt())),
            Triple("aurora", "Aurora", intArrayOf(0xFF312E81.toInt(), 0xFF10B981.toInt(), 0xFFC4B5FD.toInt())),
        )
        val styles = listOf(
            "reader" to "Reader",
            "scholar" to "Scholar",
            "artist" to "Artist",
            "audiophile" to "Listener",
            "astronaut" to "Explorer",
            "cat" to "Cat",
            "owl" to "Owl",
            "fox" to "Fox",
            "spark" to "Spark",
            "monogram" to "Initials",
        )
        val rings = listOf("gold" to "Gold", "neon" to "Neon", "prism" to "Prism", "minimal" to "Soft", "none" to "Clean")
        var bg = prefs.getString("avatar-bg", "amber").orEmpty().ifBlank { "amber" }
        var style = prefs.getString("avatar-style", "reader").orEmpty().ifBlank { "reader" }
        var ring = prefs.getString("avatar-ring", "gold").orEmpty().ifBlank { "gold" }
        val initials = displayName.split(' ').filter(String::isNotBlank).take(2)
            .joinToString("") { it.take(1).uppercase() }.ifEmpty { "AR" }

        val preview = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = context.surface(HomeStyle.surface, 48)
            clipToOutline = true
        }
        fun redraw() {
            val pal = palettes.firstOrNull { it.first == bg }?.third ?: palettes[0].third
            preview.setImageBitmap(renderStudioAvatarBitmap(pal, style, ring, initials))
        }
        redraw()

        val rootBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(18), context.dp(10), context.dp(18), context.dp(8))
        }
        val topRow = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        topRow.addView(preview, LinearLayout.LayoutParams(context.dp(86), context.dp(86)))
        val topBtns = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        topBtns.addView(action("🎲 Randomize") {
            bg = palettes.random().first
            style = styles.random().first
            ring = rings.random().first
            redraw()
        }, LinearLayout.LayoutParams(-2, context.dp(40)))
        topBtns.addView(action("📷 Upload Photo") { choosePhoto() }, LinearLayout.LayoutParams(-2, context.dp(40)))
        topRow.addView(topBtns, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = context.dp(14) })
        rootBox.addView(topRow)

        fun addChoiceRow(label: String, items: List<Pair<String, String>>, current: () -> String, onPick: (String) -> Unit) {
            rootBox.addView(context.homeText(label, 12.5f, HomeStyle.muted, "sans-serif-medium"),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(12); bottomMargin = context.dp(6) })
            val hs = android.widget.HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
            val row = LinearLayout(context)
            fun rebuildChips() {
                row.removeAllViews()
                val sel = current()
                items.forEach { (id, title) ->
                    val active = id == sel
                    row.addView(context.homeText(title, 13f, if (active) HomeStyle.onAccent else HomeStyle.ink, "sans-serif-medium").apply {
                        setPadding(context.dp(12), context.dp(7), context.dp(12), context.dp(7))
                        background = context.pressable(if (active) HomeStyle.accent else HomeStyle.surface, 16)
                        setOnClickListener {
                            onPick(id)
                            redraw()
                            rebuildChips()
                        }
                    }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = context.dp(6) })
                }
            }
            rebuildChips()
            hs.addView(row)
            rootBox.addView(hs)
        }

        addChoiceRow("Style & Character", styles, { style }) { style = it }
        addChoiceRow("Backdrop Palette", palettes.map { it.first to it.second }, { bg }) { bg = it }
        addChoiceRow("Frame Ring", rings, { ring }) { ring = it }

        AlertDialog.Builder(context)
            .setTitle("Customize Avatar")
            .setView(ScrollView(context).apply { addView(rootBox) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save Avatar") { _, _ ->
                val pal = palettes.firstOrNull { it.first == bg }?.third ?: palettes[0].third
                val bmp = renderStudioAvatarBitmap(pal, style, ring, initials)
                runCatching {
                    val out = ProfilePhoto.file(context)
                    out.parentFile?.mkdirs()
                    out.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 95, it) }
                    prefs.edit().putString("avatar-bg", bg).putString("avatar-style", style).putString("avatar-ring", ring).apply()
                    syncAvatarToCommunityAsync(bg, style, ring, initials, bmp)
                }
                onSaved()
            }.inkShow(DialogPalette.Home)
    }

    private fun renderStudioAvatarBitmap(pal: IntArray, style: String, ring: String, initials: String): android.graphics.Bitmap {
        val bmp = android.graphics.Bitmap.createBitmap(256, 256, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        paint.shader = android.graphics.LinearGradient(0f, 0f, 256f, 256f, pal[0], pal[1], android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 256f, 256f, paint)
        paint.shader = null
        paint.color = Color.argb(38, 255, 255, 255)
        c.drawCircle(216f, 44f, 84f, paint)
        paint.color = Color.argb(46, Color.red(pal[2]), Color.green(pal[2]), Color.blue(pal[2]))
        c.drawCircle(128f, 128f, 104f, paint)

        when (style) {
            "monogram" -> {
                paint.color = Color.WHITE
                paint.textAlign = android.graphics.Paint.Align.CENTER
                paint.textSize = 96f
                paint.typeface = android.graphics.Typeface.SERIF
                c.drawText(initials, 128f, 160f, paint)
            }
            "spark" -> {
                val p = android.graphics.Path().apply {
                    moveTo(128f, 42f); lineTo(150f, 106f); lineTo(214f, 128f); lineTo(150f, 150f)
                    lineTo(128f, 214f); lineTo(106f, 150f); lineTo(42f, 128f); lineTo(106f, 106f); close()
                }
                paint.color = Color.argb(240, 255, 255, 255)
                c.drawPath(p, paint)
                paint.color = pal[2]
                c.drawCircle(128f, 128f, 18f, paint)
            }
            "cat", "owl", "fox" -> {
                val fur = when (style) {
                    "fox" -> 0xFFF97316.toInt()
                    "owl" -> 0xFFE2C8A8.toInt()
                    else -> 0xFFF5F1EB.toInt()
                }
                paint.color = if (style == "owl") 0xFFA88660.toInt() else fur
                val leftEar = android.graphics.Path().apply { moveTo(64f, 118f); lineTo(82f, 52f); lineTo(116f, 92f); close() }
                val rightEar = android.graphics.Path().apply { moveTo(192f, 118f); lineTo(174f, 52f); lineTo(140f, 92f); close() }
                c.drawPath(leftEar, paint); c.drawPath(rightEar, paint)
                paint.color = fur
                c.drawOval(62f, 78f, 194f, 200f, paint)
                paint.color = 0xFF1C1923.toInt()
                if (style == "owl") {
                    paint.color = Color.WHITE
                    c.drawCircle(102f, 130f, 22f, paint); c.drawCircle(154f, 130f, 22f, paint)
                    paint.color = 0xFF1C1923.toInt()
                    c.drawCircle(102f, 130f, 9f, paint); c.drawCircle(154f, 130f, 9f, paint)
                } else {
                    c.drawCircle(102f, 133f, 8f, paint); c.drawCircle(154f, 133f, 8f, paint)
                }
            }
            else -> {
                val skin = when (style) {
                    "audiophile" -> 0xFFC6865C.toInt()
                    "scholar" -> 0xFFEBBE9C.toInt()
                    else -> 0xFFF4CEAE.toInt()
                }
                val hair = if (style == "astronaut") 0xFFE2E8F0.toInt() else 0xFF292524.toInt()
                paint.color = if (style == "astronaut") 0xFFF1F5F9.toInt() else pal[0]
                c.drawOval(38f, 178f, 218f, 304f, paint)
                paint.color = skin
                c.drawOval(78f, 72f, 178f, 180f, paint)
                paint.color = hair
                c.drawArc(74f, 62f, 182f, 136f, 180f, 180f, true, paint)
                paint.color = 0xFF1C1923.toInt()
                c.drawCircle(108f, 123f, 6f, paint); c.drawCircle(148f, 123f, 6f, paint)
                paint.style = android.graphics.Paint.Style.STROKE
                paint.strokeWidth = 4.5f
                paint.color = 0xFF944E44.toInt()
                c.drawArc(112f, 136f, 144f, 156f, 20f, 140f, false, paint)
                paint.style = android.graphics.Paint.Style.FILL
            }
        }

        if (ring != "none") {
            paint.style = android.graphics.Paint.Style.STROKE
            paint.strokeWidth = if (ring == "minimal") 6f else 10f
            paint.color = when (ring) {
                "gold" -> 0xFFFDE68A.toInt()
                "neon" -> 0xFF38BDF8.toInt()
                "prism" -> 0xFFF472B6.toInt()
                else -> Color.argb(140, 255, 255, 255)
            }
            c.drawCircle(128f, 128f, 118f, paint)
        }
        return bmp
    }

    private fun syncAvatarToCommunityAsync(bg: String, style: String, ring: String, initials: String, bmp: android.graphics.Bitmap) {
        if (!AppEdition.showCommunity) return
        val site = context.connectedCommunity() ?: return
        val endpoint = CommunityLinks.profileAvatar(site).toASCIIString()
        Thread {
            runCatching {
                val baos = java.io.ByteArrayOutputStream()
                bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, baos)
                val b64 = android.util.Base64.encodeToString(baos.toByteArray(), android.util.Base64.NO_WRAP)
                val dataUrl = "data:image/png;base64,$b64"
                val form = "mode=studio&bg=${java.net.URLEncoder.encode(bg, "UTF-8")}" +
                    "&style=${java.net.URLEncoder.encode(style, "UTF-8")}" +
                    "&ring=${java.net.URLEncoder.encode(ring, "UTF-8")}" +
                    "&initials=${java.net.URLEncoder.encode(initials, "UTF-8")}" +
                    "&photoData=${java.net.URLEncoder.encode(dataUrl, "UTF-8")}"
                val conn = (java.net.URI(endpoint).toURL().openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    val cookies = android.webkit.CookieManager.getInstance().getCookie(endpoint)
                    if (!cookies.isNullOrBlank()) setRequestProperty("Cookie", cookies)
                }
                try {
                    conn.outputStream.use { it.write(form.toByteArray(Charsets.UTF_8)) }
                    conn.responseCode
                    CommunityResponseCache.invalidateAll(context)
                } finally {
                    conn.disconnect()
                }
            }
        }.start()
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
