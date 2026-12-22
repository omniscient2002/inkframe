package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

internal object CommunityLinks {
    fun configuredSite(override: String?, bundled: String): URI? =
        runCatching { site(override ?: bundled) }.getOrNull()

    fun site(input: String): URI {
        val raw = input.trim()
        val normalized = if (!raw.contains("://") &&
            (raw.startsWith("127.0.0.1", ignoreCase = true) || raw.startsWith("localhost", ignoreCase = true))
        ) {
            "http://$raw"
        } else {
            raw
        }
        val address = runCatching { URI(normalized) }.getOrNull()
        val allowedScheme = address != null && (
            address.scheme.equals("https", ignoreCase = true) ||
                (address.scheme.equals("http", ignoreCase = true) && CommunityCacheLogic.isLoopbackHost(address.host))
            )
        require(allowedScheme &&
            address!!.host != null && address.rawUserInfo == null && address.rawQuery == null &&
            address.rawFragment == null && (address.port == -1 || address.port in 1..65535)) {
            "Enter a valid community web address."
        }
        return address
    }

    fun directory(server: URI): URI = route(server, "space/spaces")

    fun people(server: URI): URI = route(server, "user/people")

    fun person(server: URI): URI = route(server, "inkframe/people/profile")

    fun peopleEndpoint(server: URI): URI = route(server, "inkframe/people")

    fun blocks(server: URI): URI = route(server, "inkframe/blocks")

    fun clubEndpoint(server: URI): URI = route(server, "inkframe/clubs")

    fun clubInvite(server: URI): URI = route(server, "inkframe/clubs/invite")
    fun clubJoinCode(server: URI): URI = route(server, "inkframe/clubs/join-code")
    fun clubInvites(server: URI): URI = route(server, "inkframe/clubs/invites")
    fun clubInviteRespond(server: URI): URI = route(server, "inkframe/clubs/invites/respond")
    fun challengeCreate(server: URI): URI = route(server, "inkframe/challenges/create")
    fun postDelete(server: URI): URI = route(server, "inkframe/posts/delete")

    fun clubMembers(server: URI): URI = route(server, "inkframe/clubs/members")

    fun clubPosts(server: URI): URI = route(server, "inkframe/clubs/posts")

    fun applications(server: URI): URI = route(server, "inkframe/membership/applications")

    fun membership(server: URI): URI = route(server, "inkframe/membership")

    fun account(server: URI): URI = route(server, "user/account/edit-settings")

    fun notificationSettings(server: URI): URI = route(server, "notification/user")

    fun deleteAccount(server: URI): URI = route(server, "user/account/delete")

    fun inbox(server: URI): URI = route(server, "inkframe/inbox")

    fun discover(server: URI): URI = route(server, "inkframe/discover")

    fun feed(server: URI): URI = route(server, "inkframe/feed")

    fun watch(server: URI): URI = route(server, "inkframe/watch")
    fun forYou(server: URI): URI = route(server, "inkframe/for-you")
    fun postSearch(server: URI): URI = route(server, "inkframe/search")
    fun saved(server: URI): URI = route(server, "inkframe/saved")
    fun reactions(server: URI): URI = route(server, "inkframe/reactions")
    fun emoji(server: URI): URI = route(server, "inkframe/emoji")
    fun poll(server: URI): URI = route(server, "inkframe/poll")
    fun buddyRead(server: URI): URI = route(server, "inkframe/buddy-read")
    fun challenges(server: URI): URI = route(server, "inkframe/challenges")
    fun challengeJoin(server: URI): URI = route(server, "inkframe/challenges/join")
    fun challengeCheckIn(server: URI): URI = route(server, "inkframe/challenges/checkin")
    fun promptAnswer(server: URI): URI = route(server, "inkframe/prompt/answer")
    fun leaderboardSync(server: URI): URI = route(server, "inkframe/leaderboard/sync")
    fun syncProgress(server: URI): URI = route(server, "inkframe/sync/progress")
    fun ereaderStatus(server: URI): URI = route(server, "inkframe/ereader/status")
    fun ereaderConfig(server: URI): URI = route(server, "inkframe/ereader/config")
    fun ereaderQueue(server: URI): URI = route(server, "inkframe/ereader/queue")
    fun ereaderUpload(server: URI): URI = route(server, "inkframe/ereader/upload")
    fun ereaderRemove(server: URI): URI = route(server, "inkframe/ereader/remove")
    fun ereaderClear(server: URI): URI = route(server, "inkframe/ereader/clear")

    fun reports(server: URI): URI = route(server, "inkframe/reports")

    fun publishing(server: URI): URI = route(server, "inkframe/publishing")

    fun discussion(server: URI): URI = route(server, "inkframe/discussion")

    fun attachment(server: URI, postId: Long, fileId: Long): URI {
        require(postId > 0 && fileId > 0)
        val endpoint = route(server, "inkframe/discussion/attachment").toASCIIString()
        return URI(endpoint + (if ('?' in endpoint) "&" else "?") + "id=$postId&file=$fileId")
    }

    private fun route(server: URI, route: String): URI {
        val base = server.toASCIIString().trimEnd('/')
        return URI(if (server.path.trimEnd('/').endsWith("/index.php")) {
            "$base?r=${route.replace("/", "%2F")}"
        } else {
            "$base/$route"
        })
    }

    fun club(input: String, server: URI): URI {
        val address = runCatching { URI(input.trim()) }.getOrNull()
        require(address != null && sameOrigin(address, server) && address.rawFragment == null) {
            "Use a club link from your connected community."
        }
        val query = address.rawQuery
        require(query == null || humHubQuery.matches(query)) {
            "Copy the post, profile, or club link from HumHub."
        }
        return address
    }

    fun sameOrigin(address: URI, server: URI): Boolean {
        val allowedScheme = address.scheme.equals("https", ignoreCase = true) ||
            (address.scheme.equals("http", ignoreCase = true) && CommunityCacheLogic.isLoopbackHost(address.host))
        return allowedScheme && address.scheme.equals(server.scheme, ignoreCase = true) &&
            address.host != null && address.rawUserInfo == null &&
            address.host.equals(server.host, ignoreCase = true) &&
            effectivePort(address) == effectivePort(server)
    }

    private val humHubQuery = Regex("(?:r|id|cguid|contentId)=[A-Za-z0-9_/%.-]+(?:&(?:r|id|cguid|contentId)=[A-Za-z0-9_/%.-]+)*")

    private fun effectivePort(address: URI) = when {
        address.port != -1 -> address.port
        address.scheme.equals("http", ignoreCase = true) -> 80
        else -> 443
    }
}

internal class CommunityView(
    private val activity: Activity,
    private val saveAttachment: (Long, Long, String) -> Unit,
) : LinearLayout(activity) {
    private val store = activity.getSharedPreferences("community", Activity.MODE_PRIVATE)
    private val content = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(20), activity.dp(14), activity.dp(20), activity.dp(24))
    }
    private var selected = "Following"
    private var nativeSite: URI? = null
    private var native: CommunityContentView? = null
    private var showingOptions = false
    private var nativeSection = "Feed"
    private val setup = ScrollView(activity).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        addView(content)
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(CommunityStyle.background)
        addView(setup, LayoutParams(-1, 0, 1f))
    }

    private data class Club(val name: String, val url: String)

    fun render() {
        val site = activity.connectedCommunity()
        if (site != null && !showingOptions) {
            if (native == null || nativeSite != site) showNative(site)
            else native?.refresh()
            return
        }
        closeNative()
        setup.visibility = View.VISIBLE
        renderSetup(site)
    }

    private fun showNative(site: URI) {
        closeNative()
        nativeSite = site
        setup.visibility = View.GONE
        val shell = android.widget.FrameLayout(activity).apply {
            setBackgroundColor(CommunityStyle.background)
        }
        val unreadBadge = activity.homeText("", 10f, CommunityStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = activity.surface(CommunityStyle.accent, 99)
            setPadding(activity.dp(5), activity.dp(1), activity.dp(5), activity.dp(1))
            visibility = View.GONE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val inboxButton = activity.communityIconButton(InkIcon.INBOX, "Inbox") {
            native?.showInbox()
        }
        val inboxSlot = android.widget.FrameLayout(activity).apply {
            addView(inboxButton, android.widget.FrameLayout.LayoutParams(activity.dp(44), activity.dp(44)))
            addView(unreadBadge, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                topMargin = activity.dp(2)
                marginEnd = activity.dp(2)
            })
        }
        val header = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(CommunityStyle.surface)
            setPadding(activity.dp(16), activity.dp(6), activity.dp(12), activity.dp(2))
            addView(activity.homeText("Community", 24f, CommunityStyle.ink, ReaderStyle.preset.headingFace).apply {
                isAccessibilityHeading = true
            }, LayoutParams(0, -2, 1f))
            addView(inboxSlot, LayoutParams(activity.dp(44), activity.dp(44)).apply { marginEnd = activity.dp(10) })
            addView(activity.communityIconButton(InkIcon.FOLDER, "Shared files", ::openPublicFiles),
                LayoutParams(activity.dp(44), activity.dp(44)).apply { marginEnd = activity.dp(10) })
            addView(activity.communityIconButton(InkIcon.MORE, "Community options") {
                showingOptions = true
                render()
            }, LayoutParams(activity.dp(44), activity.dp(44)))
        }
        val topChrome = LinearLayout(activity).apply {
            orientation = VERTICAL
            setBackgroundColor(CommunityStyle.surface)
            elevation = activity.dp(2).toFloat()
        }
        topChrome.addView(header)
        var lastChromeVisible = true
        fun setTopChromeVisible(visible: Boolean) {
            if (visible == lastChromeVisible) return
            lastChromeVisible = visible
            val targetY = if (visible) 0f else -topChrome.height.toFloat()
            topChrome.animate().cancel()
            topChrome.animate()
                .translationY(targetY)
                .setDuration(if (visible) 160L else 190L)
                .setInterpolator(android.view.animation.DecelerateInterpolator())
                .start()
        }
        val directory = CommunityContentView(
            activity, site,
            openClub = { activity.openCommunity(it, web = true) },
            saveAttachment = saveAttachment,
            openWebDirectory = { activity.openCommunity(CommunityLinks.directory(site), web = true) },
            openWebFeed = { activity.openCommunity(site, web = true) },
            openWebPeople = { activity.openCommunity(CommunityLinks.people(site), web = true) },
            reconnect = { configure(site) },
            onUnreadCountChanged = { count ->
                unreadBadge.visibility = if (count > 0) View.VISIBLE else View.GONE
                unreadBadge.text = if (count > 99) "99+" else count.toString()
                inboxButton.contentDescription = if (count > 0) "Inbox, $count unread" else "Inbox"
            },
            onScrollChromeVisible = ::setTopChromeVisible,
        )
        native = directory
        val tabs = LinearLayout(activity).apply {
            setBackgroundColor(CommunityStyle.surface)
            setPadding(activity.dp(12), 0, activity.dp(12), 0)
        }
        val buttons = listOf("Feed", "Clubs", "People", "Discover").associateWith { name ->
            LinearLayout(activity).apply {
                orientation = VERTICAL
                val label = activity.homeText(name, 14f, CommunityStyle.muted, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                val indicator = View(activity).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
                addView(label, LayoutParams(-1, 0, 1f))
                addView(indicator, LayoutParams(activity.dp(28), activity.dp(3)).apply { gravity = Gravity.CENTER_HORIZONTAL })
                contentDescription = name
                background = activity.pressable(CommunityStyle.surface, 8)
            }
        }
        fun select(section: String) {
            nativeSection = section
            setTopChromeVisible(true)
            directory.scrollToTop()
            buttons.forEach { (name, button) ->
                button.isSelected = name == section
                (button.getChildAt(0) as android.widget.TextView)
                    .setTextColor(if (button.isSelected) CommunityStyle.accent else CommunityStyle.muted)
                button.getChildAt(1).setBackgroundColor(if (button.isSelected) CommunityStyle.accent else android.graphics.Color.TRANSPARENT)
            }
            when (section) {
                "Clubs" -> directory.showDirectory()
                "People" -> directory.showPeople()
                "Discover" -> directory.showDiscover()
                else -> directory.showFeed()
            }
        }
        buttons.forEach { (key, button) ->
            button.setOnClickListener { select(key) }
            tabs.addView(button, LayoutParams(0, activity.dp(44), 1f))
        }
        topChrome.addView(tabs)
        topChrome.addView(View(activity).apply { setBackgroundColor(CommunityStyle.rule) }, LayoutParams(-1, activity.dp(1)))
        topChrome.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (v.height > 0) directory.setTopChromeInset(v.height)
        }
        shell.addView(directory, android.widget.FrameLayout.LayoutParams(-1, -1))
        shell.addView(topChrome, android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        addView(shell, LayoutParams(-1, 0, 1f))
        select(nativeSection)
    }

    fun suspendContent() = native?.clear()

    fun backWithinCommunity(): Boolean {
        if (showingOptions) {
            showingOptions = false
            render()
            return true
        }
        return native?.backToDirectory() == true
    }

    fun closeNative() {
        native?.close()
        native = null
        nativeSite = null
        if (childCount > 1) removeViewAt(1)
    }

    private fun renderSetup(site: URI?) {
        content.removeAllViews()
        val header = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(activity.homeText("Community", 37f, face = "serif").apply {
            isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (site != null) {
            header.addView(action("Settings", outlined = true) { configure(site) },
                LinearLayout.LayoutParams(-2, activity.dp(48)))
            header.addView(action("Done", outlined = true) { backWithinCommunity() },
                LinearLayout.LayoutParams(-2, activity.dp(48)))
        }
        content.addView(header)
        rule()
        val tabs = LinearLayout(activity)
        for (name in listOf("Following", "Clubs")) {
            tabs.addView(activity.homeText(name, 15f, if (name == selected) HomeStyle.accent else HomeStyle.ink,
                "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                isSelected = name == selected
                isFocusable = true
                val active = name == selected
                if (ReaderStyle.preset.solidHomeTiles) {
                    if (active) setTextColor(HomeStyle.onAccent)
                    background = activity.pressable(if (active) HomeStyle.accent else HomeStyle.surface, 28)
                } else {
                    background = android.graphics.drawable.LayerDrawable(arrayOf(
                        activity.pressable(HomeStyle.background, 5),
                        activity.surface(if (active) HomeStyle.accent else HomeStyle.rule, 0),
                    )).apply {
                        setLayerHeight(1, activity.dp(if (active) 3 else 1))
                        setLayerGravity(1, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL)
                    }
                }
                setOnClickListener { selected = name; render() }
            }, LinearLayout.LayoutParams(0, activity.dp(48), 1f))
        }
        content.addView(tabs, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(12) })
        content.addView(action("Shared files", outlined = true, run = ::openPublicFiles), LinearLayout.LayoutParams(-1, activity.dp(48)).apply { topMargin = activity.dp(8) })
        if (site == null) {
            communityCard(
                if (selected == "Clubs") "Find your club" else "Follow your community",
                "Join reading clubs, follow readers, and share posts.",
                "Connect community",
            ) { configure(null) }
            val localBtn = action("Connect local community", outlined = true) {
                connectSite(CommunityLinks.site("http://127.0.0.1:18766"))
            }
            content.addView(localBtn, LinearLayout.LayoutParams(-1, activity.dp(48)).apply { topMargin = activity.dp(10) })
            Thread({
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                val online = runCatching {
                    val conn = (java.net.URL("http://127.0.0.1:18766/health").openConnection() as java.net.HttpURLConnection).apply {
                        connectTimeout = 600
                        readTimeout = 600
                    }
                    try { conn.responseCode == 200 } finally { conn.disconnect() }
                }.getOrDefault(false)
                if (online) {
                    activity.runOnUiThread {
                        if (!activity.isDestroyed && localBtn.isAttachedToWindow) {
                            localBtn.text = "● Local community (online)"
                        }
                    }
                }
            }, "InkframeCommProbe").apply { isDaemon = true }.start()
            if (store.contains("site") &&
                CommunityLinks.configuredSite(null, activity.getString(R.string.inkframe_community_origin)) != null) {
                content.addView(action("Use default community", outlined = true, run = ::restoreDefaultCommunity),
                    LayoutParams(-1, activity.dp(48)))
            }
            return
        }
        if (selected == "Following") {
            content.addView(action("Community account", outlined = true) {
                activity.openCommunity(CommunityLinks.account(site), web = true)
            }, LayoutParams(-1, activity.dp(48)).apply { topMargin = activity.dp(8) })
            content.addView(action("Open in browser", outlined = true) {
                activity.openCommunity(site, web = true)
            }, LayoutParams(-1, activity.dp(48)))
            content.addView(action("Notification preferences", outlined = true) {
                activity.openCommunity(CommunityLinks.notificationSettings(site), web = true)
            }, LayoutParams(-1, activity.dp(48)))
            content.addView(action("Delete community account", outlined = true) {
                AlertDialog.Builder(activity).setTitle("Delete community account")
                    .setMessage("Continue to your community’s account deletion page. This applies to your online account. Your local library and reading progress stay on this device.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Continue") { _, _ ->
                        activity.openCommunity(CommunityLinks.deleteAccount(site), web = true)
                    }.inkShow(DialogPalette.Home)
            }, LayoutParams(-1, activity.dp(48)))
            content.addView(action("Share a post or profile link", outlined = true) { shareLink(site) },
                LinearLayout.LayoutParams(-1, activity.dp(50)).apply { topMargin = activity.dp(8) })
            return
        }

        val clubs = clubs()
        if (clubs.isEmpty()) copy("Save a club link from ${site.host} for quick access here.")
        clubs.forEach { club ->
            val uri = runCatching { CommunityLinks.club(club.url, site) }.getOrNull() ?: return@forEach
            val row = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(action(club.name, outlined = true) { activity.openCommunity(uri) },
                LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(action("Share", outlined = true) {
                activity.previewCommunityLink(uri)
            }.apply { contentDescription = "Share ${club.name} link" }, LinearLayout.LayoutParams(-2, -2))
            row.addView(action("Remove", outlined = true) {
                saveClubs(clubs.filterNot { it.url == club.url })
                render()
            }.apply { contentDescription = "Remove ${club.name} shortcut" }, LinearLayout.LayoutParams(-2, -2))
            content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(6) })
        }
        content.addView(action("Browse clubs") {
            nativeSection = "Clubs"
            backWithinCommunity()
        },
            LinearLayout.LayoutParams(-1, activity.dp(52)).apply { topMargin = activity.dp(14) })
        if (clubs.size < 24) content.addView(action("Save a club link", outlined = true) { addClub(site) },
            LinearLayout.LayoutParams(-1, activity.dp(50)).apply { topMargin = activity.dp(8) })
    }

    private fun openPublicFiles() {
        activity.startActivity(android.content.Intent(activity, PublicCatalogActivity::class.java))
    }

    private fun communityCard(title: String, detail: String, button: String, open: () -> Unit) {
        val fill = HomeStyle.surface
        val ink = readableOn(fill)
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = activity.surface(fill, 14, HomeStyle.rule)
            setPadding(activity.dp(16), activity.dp(18), activity.dp(16), activity.dp(16))
            addView(activity.homeText(title, 26f, ink, "serif"))
            addView(activity.homeText(detail, 15f, ink), LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = activity.dp(7)
            })
            addView(action(button, run = open), LinearLayout.LayoutParams(-1, activity.dp(48)).apply {
                topMargin = activity.dp(14)
            })
        }
        content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(18) })
    }

    private fun restoreDefaultCommunity() {
        CommunityResponseCache.invalidateAll(activity)
        store.edit().remove("site").apply()
        showingOptions = false
        render()
    }

    private fun connectSite(site: URI) {
        val retained = clubs().filter { runCatching { CommunityLinks.club(it.url, site) }.isSuccess }
        CommunityResponseCache.invalidateAll(activity)
        store.edit().putString("site", site.toString()).putString("clubs", encode(retained)).apply()
        showingOptions = false
        render()
    }

    private fun configure(current: URI?) {
        val form = form()
        val address = field(form, "Community web address", current?.toString().orEmpty(), url = true)
        var dialogRef: AlertDialog? = null
        form.addView(action("Use local community", outlined = true) {
            dialogRef?.dismiss()
            connectSite(CommunityLinks.site("http://127.0.0.1:18766"))
        }, LinearLayout.LayoutParams(-1, activity.dp(44)).apply { topMargin = activity.dp(10) })
        val builder = AlertDialog.Builder(activity).setTitle("Connect community").setView(form)
            .setMessage("Enter your community web address, or tap below for local community.")
            .setNegativeButton("Cancel", null).setPositiveButton("Connect", null)
        if (current != null) builder.setNeutralButton("Disconnect") { _, _ ->
            CommunityResponseCache.invalidateAll(activity)
            store.edit().putString("site", "").remove("clubs").apply()
            showingOptions = false
            render()
        }
        val dialog = builder.inkShow(DialogPalette.Home)
        dialogRef = dialog
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val site = runCatching { CommunityLinks.site(address.text.toString()) }.getOrElse {
                address.error = it.message
                return@setOnClickListener
            }
            dialog.dismiss()
            connectSite(site)
        }
    }

    private fun addClub(site: URI) {
        val form = form()
        val name = field(form, "Club name", "", url = false)
        val address = field(form, "Club link", "", url = true)
        val dialog = AlertDialog.Builder(activity).setTitle("Save a club link").setView(form)
            .setNegativeButton("Cancel", null).setPositiveButton("Save", null).inkShow(DialogPalette.Home)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val title = name.text.toString().trim()
            if (title.isEmpty()) {
                name.error = "Enter a club name."
                return@setOnClickListener
            }
            val url = runCatching { CommunityLinks.club(address.text.toString(), site).toString() }.getOrElse {
                address.error = it.message
                return@setOnClickListener
            }
            saveClubs((clubs().filterNot { it.url == url } + Club(title, url)).take(24))
            dialog.dismiss()
            render()
        }
    }

    private fun shareLink(site: URI) {
        val form = form()
        val link = field(form, "Post or profile link", "", url = true)
        val dialog = AlertDialog.Builder(activity).setTitle("Share link")
            .setMessage("Paste a post or profile link from your community.")
            .setView(form).setNegativeButton("Cancel", null)
            .setPositiveButton("Preview", null).inkShow(DialogPalette.Home)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val address = runCatching { CommunityLinks.club(link.text.toString(), site) }.getOrElse {
                link.error = it.message
                return@setOnClickListener
            }
            dialog.dismiss()
            activity.previewCommunityLink(address)
        }
    }

    private fun clubs(): List<Club> = runCatching {
        val data = JSONArray(store.getString("clubs", "[]"))
        List(data.length().coerceAtMost(24)) { index ->
            val club = data.getJSONObject(index)
            Club(club.getString("name"), club.getString("url"))
        }
    }.getOrDefault(emptyList())

    private fun encode(clubs: List<Club>) = JSONArray().apply {
        clubs.forEach { put(JSONObject().put("name", it.name).put("url", it.url)) }
    }.toString()

    private fun saveClubs(clubs: List<Club>) {
        store.edit().putString("clubs", encode(clubs)).apply()
    }

    private fun copy(value: String) {
        content.addView(activity.homeText(value, 15f, HomeStyle.muted),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(10) })
    }

    private fun rule() {
        content.addView(View(activity).apply { setBackgroundColor(HomeStyle.rule) },
            LinearLayout.LayoutParams(-1, activity.dp(1)).apply { topMargin = activity.dp(12) })
    }

    private fun form() = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(20), 0, activity.dp(20), 0)
    }

    private fun field(form: LinearLayout, label: String, value: String, url: Boolean) = EditText(activity).apply {
        hint = label
        contentDescription = label
        inputType = InputType.TYPE_CLASS_TEXT or if (url) InputType.TYPE_TEXT_VARIATION_URI else InputType.TYPE_TEXT_FLAG_CAP_WORDS
        setSingleLine()
        filters = arrayOf(InputFilter.LengthFilter(if (url) 2048 else 70))
        setText(value)
        form.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
    }

    private fun action(label: String, outlined: Boolean = false, run: () -> Unit) =
        activity.homeText(label, 15f, if (outlined) HomeStyle.accent else HomeStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            minHeight = activity.dp(48)
            setPadding(activity.dp(10), 0, activity.dp(10), 0)
            isFocusable = true
            background = if (outlined) activity.surface(HomeStyle.background, 7, HomeStyle.rule)
                else activity.pressable(HomeStyle.accent, 7)
            setOnClickListener { run() }
        }
}

internal fun android.content.Context.communityIconButton(icon: InkIcon, label: String, run: () -> Unit) =
    android.widget.ImageButton(this).apply {
        val touchSize = dp(48)
        layoutParams = LinearLayout.LayoutParams(touchSize, touchSize)
        scaleType = android.widget.ImageView.ScaleType.CENTER
        background = pressable(HomeStyle.background, 10)
        setImageDrawable(InkIconDrawable(icon, HomeStyle.ink, dp(22)))
        contentDescription = label
        tooltipText = label
        setOnClickListener { run() }
    }
