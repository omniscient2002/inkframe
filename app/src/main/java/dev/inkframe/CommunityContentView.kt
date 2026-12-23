package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.os.Process
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal class CommunityContentView(
    private val activity: Activity,
    private val site: URI,
    private val openClub: (URI) -> Unit,
    private val saveAttachment: (Long, Long, String) -> Unit,
    private val openWebDirectory: () -> Unit,
    private val openWebFeed: () -> Unit,
    private val openWebPeople: () -> Unit,
    private val reconnect: (() -> Unit)? = null,
    private val onUnreadCountChanged: (Int) -> Unit = {},
    private val onScrollChromeVisible: (Boolean) -> Unit = {},
) : LinearLayout(activity) {
    private val worker = Executors.newFixedThreadPool(4) { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "InkframeCommunity").apply { isDaemon = true }
    }
    private var pending: Future<*>? = null
    private var generation = 0
    private var selectedClub: Club? = null
    private var selectedPerson: Person? = null
    private var profileRepliesFor: Long? = null
    private val authorHistory = ArrayDeque<AuthorOrigin>()
    private var discoverCursor: String? = null
    private var postSearchTerm = ""
    private var searchReplies = false
    private var postSearchTopic: PostTopic? = null
    private var hiddenRecommendation: RecommendationPreference? = null
    private var showingBlocks = false
    private var showingMembers = false
    private var showingApplications = false
    private var membersAction: TextView? = null
    private var discussion: Post? = null
    private var composeAction: TextView? = null
    private var membershipRow: LinearLayout? = null
    private var moderationAction: TextView? = null
    private var composerDialog: AlertDialog? = null
    var section = "Clubs"
        private set
    private var feedSort = FeedSort.NEW
    private var topWindow = TopWindow.WEEK
    private val isFeed get() = section == "Feed"
    private var threadParent: Long? = null
    private var bestReplies = false
    private val visibleReplyIds = mutableSetOf<Long>()
    private val rows = LinearLayout(activity).apply { orientation = VERTICAL }
    private val query = EditText(activity).apply {
        hint = "Search clubs"
        setSingleLine()
        filters = arrayOf(InputFilter.LengthFilter(100))
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        setTextColor(CommunityStyle.ink)
        setHintTextColor(CommunityStyle.muted)
        background = activity.surface(CommunityStyle.surface, 8, CommunityStyle.rule)
        setPadding(activity.dp(12), 0, activity.dp(12), 0)
        setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            refresh()
            true
        }
    }
    private val status = activity.homeText("", 14f, CommunityStyle.muted).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }

    private val searchBar = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(query, LayoutParams(0, activity.dp(48), 1f))
        addView(action("Search", ::refresh))
    }
    private val clubHeader = LinearLayout(activity).apply { orientation = VERTICAL; visibility = View.GONE }
    private var topChromeInset = 0
    private var chromeVisible = true
    private var scrollDeltaAccum = 0
    private val scrollBody = LinearLayout(activity).apply {
        orientation = VERTICAL
        setPadding(activity.dp(16), activity.dp(6), activity.dp(16), activity.dp(76))
    }
    private val scrollView = ScrollView(activity).apply {
        isVerticalScrollBarEnabled = false
        clipToPadding = false
        addView(scrollBody)
    }

    init {
        orientation = VERTICAL
        scrollBody.addView(searchBar)
        scrollBody.addView(clubHeader)
        scrollBody.addView(status, LayoutParams(-1, -2).apply { topMargin = activity.dp(6) })
        scrollBody.addView(rows)
        val collapseThreshold = activity.dp(24)
        val expandThreshold = activity.dp(14)
        scrollView.setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
            val dy = scrollY - oldScrollY
            if (scrollY <= activity.dp(12)) {
                scrollDeltaAccum = 0
                if (!chromeVisible) {
                    chromeVisible = true
                    onScrollChromeVisible(true)
                }
                return@setOnScrollChangeListener
            }
            if ((dy > 0 && scrollDeltaAccum < 0) || (dy < 0 && scrollDeltaAccum > 0)) {
                scrollDeltaAccum = 0
            }
            scrollDeltaAccum += dy
            if (chromeVisible && scrollY > maxOf(activity.dp(48), topChromeInset / 2) && scrollDeltaAccum >= collapseThreshold) {
                chromeVisible = false
                scrollDeltaAccum = 0
                onScrollChromeVisible(false)
            } else if (!chromeVisible && scrollDeltaAccum <= -expandThreshold) {
                chromeVisible = true
                scrollDeltaAccum = 0
                onScrollChromeVisible(true)
            }
        }
        addView(scrollView, LayoutParams(-1, 0, 1f))
    }

    fun setTopChromeInset(px: Int) {
        if (px == topChromeInset) return
        topChromeInset = px.coerceAtLeast(0)
        scrollBody.setPadding(activity.dp(16), topChromeInset + activity.dp(6), activity.dp(16), activity.dp(76))
    }

    fun scrollToTop() {
        scrollView.scrollTo(0, 0)
        scrollDeltaAccum = 0
        if (!chromeVisible) {
            chromeVisible = true
            onScrollChromeVisible(true)
        }
    }

    fun refresh() {
        val club = selectedClub
        val thread = discussion
        if (thread != null) {
            clear()
            requestDiscussion(thread)
        } else if (selectedPerson != null) {
            clear()
            selectedPerson?.let(::requestPerson)
        } else if (section == "People") {
            clear()
            if (showingBlocks) requestBlocks() else requestPeople(query.text.toString().trim())
        } else if (section == "PostSearch") {
            clear()
            postSearchTerm = query.text.toString().trim()
            if (postSearchTerm.length < 2 && (postSearchTopic == null || postSearchTerm.isNotEmpty())) {
                status.text = "Enter at least two characters to search."
            }
            else requestPosts()
        } else if (section == "Saved" || section == "ForYou") {
            clear()
            requestPosts()
        } else if (section == "Inbox") {
            clear()
            requestInbox()
        } else if (section == "Discover" && club == null) {
            clear()
            requestDiscover(cursor = discoverCursor)
        } else if (isFeed) {
            clear()
            requestPosts()
        } else if (club == null) {
            showDirectory()
        } else {
            clear()
            when {
                showingMembers -> requestMembers(club)
                showingApplications -> requestApplications(club)
                else -> requestPosts(club)
            }
        }
    }

    private fun showForYou() {
        section = "ForYou"
        selectedClub = null
        selectedPerson = null
        discussion = null
        authorHistory.clear()
        searchBar.visibility = View.GONE
        clubHeader.visibility = View.VISIBLE
        clubHeader.removeAllViews()
        addFeedToolbar(personalized = true)
        clubHeader.addView(action("Manage interests", ::showDiscover), LayoutParams(-2, -2))
        refresh()
    }

    private fun showPostSearch() {
        section = "PostSearch"
        selectedClub = null
        selectedPerson = null
        discussion = null
        authorHistory.clear()
        query.hint = if (searchReplies) "Search replies" else "Search discussions"
        query.setText(postSearchTerm)
        searchBar.visibility = View.VISIBLE
        clubHeader.visibility = View.VISIBLE
        clubHeader.removeAllViews()
        clubHeader.addView(action("‹  Following", ::showFeed))
        clubHeader.addView(LinearLayout(activity).apply {
            for ((label, replies) in listOf("Posts" to false, "Replies" to true)) {
                addView(action(label) {
                    if (searchReplies != replies) {
                        postSearchTerm = query.text.toString().trim()
                        searchReplies = replies
                        showPostSearch()
                    }
                }.apply {
                    isSelected = searchReplies == replies
                    if (isSelected) {
                        background = activity.pressable(CommunityStyle.accent, 8)
                        setTextColor(CommunityStyle.onAccent)
                    }
                }, LayoutParams(0, -2, 1f))
            }
        })
        postSearchTopic?.let { topic ->
            clubHeader.addView(action("${topic.name}  ×") {
                postSearchTopic = null
                showPostSearch()
            }.apply { contentDescription = "Clear topic filter, ${topic.name}" }, LayoutParams(-2, -2))
        }
        refresh()
    }

    private fun showSaved() {
        section = "Saved"
        selectedClub = null
        selectedPerson = null
        discussion = null
        authorHistory.clear()
        searchBar.visibility = View.GONE
        clubHeader.visibility = View.VISIBLE
        clubHeader.removeAllViews()
        clubHeader.addView(action("‹  Following", ::showFeed))
        clubHeader.addView(activity.homeText("Saved discussions", 28f, face = ReaderStyle.preset.headingFace).apply {
            isAccessibilityHeading = true
        })
        refresh()
    }

    fun showInbox() {
        section = "Inbox"
        selectedClub = null
        selectedPerson = null
        discussion = null
        searchBar.visibility = View.GONE
        clubHeader.visibility = View.VISIBLE
        clubHeader.removeAllViews()
        clubHeader.addView(action("‹  Following", ::showFeed))
        clubHeader.addView(activity.homeText("Inbox", 30f, face = ReaderStyle.preset.headingFace).apply {
            isAccessibilityHeading = true
        })
        refresh()
    }

    private fun requestInbox(before: Long? = null) {
        val generationAtStart = ++generation
        pending?.cancel(true)
        status.text = "Loading inbox…"
        val route = CommunityLinks.inbox(site).toASCIIString()
        val endpoint = if (before == null) route else route + (if ('?' in route) "&" else "?") + "before=$before"
        val cookies = cookiesFor(endpoint)
        if (cookies.isNullOrBlank()) {
            showSignIn()
            return
        }
        pending = worker.submit {
            val result = runCatching {
                val json = loadJson(endpoint, cookies)
                val data = json.getJSONArray("items")
                check(data.length() <= 20)
                val alerts = List(data.length()) { index ->
                    val item = data.getJSONObject(index)
                    InboxAlert(
                        item.getLong("id"),
                        item.getString("title"),
                        item.getString("detail"),
                        item.getBoolean("seen"),
                        item.optString("createdAt"),
                    )
                }
                InboxPage(
                    alerts,
                    json.optLong("next").takeIf { it > 0 && (before == null || it < before) },
                    json.getString("csrf"),
                    json.optInt("unreadCount"),
                )
            }
            activity.runOnUiThread {
                if (generationAtStart != generation || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                result.fold(onSuccess = { page ->
                    if (before == null) onUnreadCountChanged(page.unreadCount)
                    status.text = if (page.alerts.isEmpty() && before == null && page.next == null) "No notifications yet." else ""
                    if (before == null && page.unreadCount > 0) {
                        val markAll = action("Mark all read (${page.unreadCount})") {}
                        markAll.setOnClickListener {
                            markAll.isEnabled = false
                            markAllInboxRead(page.csrf)
                        }
                        rows.addView(markAll, LayoutParams(-2, -2).apply { bottomMargin = activity.dp(8) })
                    }
                    page.alerts.forEach { alert ->
                        val dateLabel = alert.createdAt.take(10).takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                        val row = LinearLayout(activity).apply {
                            orientation = VERTICAL
                            setPadding(activity.dp(14), activity.dp(10), activity.dp(14), activity.dp(10))
                            background = activity.pressable(CommunityStyle.surface, 10)
                            isFocusable = true
                            addView(activity.homeText(alert.title, 17f, face = "sans-serif-medium"))
                            addView(activity.homeText(alert.detail + dateLabel + if (alert.seen) "" else " · Unread", 14f,
                                if (alert.seen) CommunityStyle.muted else CommunityStyle.accent))
                            setOnClickListener { openInboxAlert(alert.id, page.csrf, this) }
                        }
                        rows.addView(row, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
                    }
                    page.next?.let { cursor ->
                        val more = action("Load older notifications") {}
                        more.setOnClickListener {
                            rows.removeView(more)
                            requestInbox(cursor)
                        }
                        rows.addView(more)
                    }
                }, onFailure = {
                    if (it is SignInRequired) showSignIn() else {
                        status.text = "Couldn’t load the inbox."
                        rows.addView(action("Try again", ::refresh))
                    }
                })
            }
        }
    }

    private fun markAllInboxRead(csrf: String) {
        val endpoint = CommunityLinks.inbox(site).toASCIIString()
        val cookies = cookiesFor(endpoint)
        if (cookies.isNullOrBlank()) {
            refresh()
            return
        }
        val token = generation
        worker.submit {
            val result = runCatching { loadJson(endpoint, cookies, "operation=mark-all-read", csrf) }
            activity.runOnUiThread {
                if (token != generation || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                result.fold(
                    onSuccess = {
                        onUnreadCountChanged(0)
                        refresh()
                    },
                    onFailure = { status.text = "Couldn’t mark notifications as read." },
                )
            }
        }
    }

    private fun openInboxAlert(id: Long, csrf: String, row: View) {
        val endpoint = CommunityLinks.inbox(site).toASCIIString()
        val cookies = cookiesFor(endpoint)
        if (cookies.isNullOrBlank()) {
            refresh()
            return
        }
        row.isEnabled = false
        val generationAtStart = generation
        worker.submit {
            val result = runCatching {
                val json = loadJson(endpoint, cookies, "id=$id", csrf)
                val target = site.resolve(json.getString("url"))
                check(CommunityLinks.sameOrigin(target, site))
                val discussion = json.optJSONObject("discussion")?.let { parsePost(it, json.optString("csrf")) }
                InboxTarget(target, discussion, json.optLong("parent").takeIf { it > 0L })
            }
            activity.runOnUiThread {
                if (generationAtStart != generation || activity.isFinishing || activity.isDestroyed ||
                    !row.isAttachedToWindow) return@runOnUiThread
                row.isEnabled = true
                result.fold(onSuccess = { target ->
                    val post = target.discussion
                    if (post == null) {
                        refresh()
                        openClub(target.url)
                    } else if (post.spoiler) {
                        AlertDialog.Builder(activity).setTitle("Contains spoilers")
                            .setNegativeButton("Cancel") { _, _ -> refresh() }
                            .setPositiveButton("Reveal discussion") { _, _ -> showDiscussion(post, target.parent) }
                            .inkShow(DialogPalette.Home)
                    } else showDiscussion(post, target.parent)
                }, onFailure = {
                    if (it is ClubUnavailable || it is SignInRequired) refresh()
                    else status.text = "Couldn’t open this notification."
                })
            }
        }
    }

    fun showDiscover() {
        discoverCursor = null
        returnToDiscover()
    }

    private fun returnToDiscover() {
        showingMembers = false
        showingApplications = false
        authorHistory.clear()
        discussion = null
        selectedPerson = null
        selectedClub = null
        section = "Discover"
        searchBar.visibility = View.GONE
        clubHeader.visibility = View.VISIBLE
        clubHeader.removeAllViews()
        clubHeader.addView(activity.homeText("Discover", 30f, face = ReaderStyle.preset.headingFace).apply {
            isAccessibilityHeading = true
        })
        refresh()
    }

    private fun requestDiscover(form: String? = null, csrf: String? = null, cursor: String? = null) {
        val token = ++generation
        pending?.cancel(true)
        status.text = "Loading suggestions…"
        val route = CommunityLinks.discover(site).toASCIIString()
        val endpoint = if (cursor == null) route else route + (if ('?' in route) "&" else "?") + "cursor=${encode(cursor)}"
        val cookies = cookiesFor(endpoint)
        if (cookies.isNullOrBlank()) {
            showSignIn()
            return
        }
        pending = worker.submit {
            val result = runCatching { loadJson(endpoint, cookies, form, csrf) }
            activity.runOnUiThread {
                if (token != generation || activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                result.fold(onSuccess = { data ->
                    discoverCursor = cursor
                    renderDiscover(data)
                    if (cursor == null) {
                        loadChallengesCardAsync(token, forDiscover = true)
                    }
                    if (form?.startsWith("operation=dismiss&") == true) {
                        val restore = form.replaceFirst("operation=dismiss", "operation=restore")
                        rows.addView(action("Undo dismissal") { requestDiscover(restore, data.getString("csrf")) }, 0)
                    }
                }, onFailure = {
                    rows.removeAllViews()
                    if (it is SignInRequired) {
                        showSignIn()
                    } else if (cursor != null && it is CommunityResponseException && it.code == 400) {
                        status.text = "This page of suggestions is out of date."
                        rows.addView(action("Back to first suggestions") { requestDiscover() })
                    } else {
                        status.text = "Couldn’t load suggestions."
                        rows.addView(action("Try again") { requestDiscover(form, csrf, cursor) })
                        if (cursor != null) rows.addView(action("Back to first suggestions") { requestDiscover() })
                    }
                })
            }
        }
    }

    private fun addDiscoverInterestPicker(topics: JSONObject, token: String) {
        val selected = linkedSetOf<String>()
        rows.addView(activity.homeText("Make Discover yours", 23f, face = ReaderStyle.preset.headingFace).apply {
            isAccessibilityHeading = true
        })
        rows.addView(activity.homeText("Pick up to six interests to personalize your suggestions. Interests are private by default.",
            15f, CommunityStyle.muted))

        val save = action("Save interests") {
            rows.removeAllViews()
            requestDiscover("operation=interests&topics=${encode(selected.joinToString(","))}", token)
        }
        val choices = topics.keys().asSequence().map { key ->
            key to CheckBox(activity).apply {
                text = topics.getString(key)
                setTextColor(CommunityStyle.ink)
                minHeight = activity.dp(48)
            }
        }.toList()
        for (pair in choices.chunked(2)) {
            val row = LinearLayout(activity)
            for ((key, choice) in pair) {
                row.addView(choice, LayoutParams(0, -2, 1f))
                choice.setOnCheckedChangeListener { _, checked ->
                    if (checked) selected.add(key) else selected.remove(key)
                    save.isEnabled = selected.isNotEmpty()
                    save.alpha = if (save.isEnabled) 1f else 0.5f
                    choices.forEach { (topic, button) -> button.isEnabled = selected.size < 6 || topic in selected }
                }
            }
            rows.addView(row)
        }
        save.isEnabled = false
        save.alpha = 0.5f
        rows.addView(save)
        rows.addView(action("Skip for now") {
            rows.removeAllViews()
            requestDiscover("operation=skip-interests", token)
        })
    }

    private fun renderDiscover(data: JSONObject) {
        rows.removeAllViews()
        status.text = ""
        val token = data.getString("csrf")
        val topics = data.getJSONObject("topics")
        val selectedJson = data.getJSONArray("selected")
        val selected = (0 until selectedJson.length()).map { selectedJson.getString(it) }.toSet()
        if (data.has("interestsReviewed") && !data.optBoolean("interestsReviewed")) {
            addDiscoverInterestPicker(topics, token)
        } else {
            rows.addView(action(if (selected.isEmpty()) "Choose interests" else "Edit interests") {
                val keys = topics.keys().asSequence().toList()
                val checked = BooleanArray(keys.size) { keys[it] in selected }
                val dialog = AlertDialog.Builder(activity).setTitle("Your interests")
                    .setMultiChoiceItems(keys.map(topics::getString).toTypedArray(), checked) { picker, index, value ->
                        checked[index] = value
                        val editor = picker as AlertDialog
                        if (checked.count { it } > 6) {
                            checked[index] = false
                            editor.listView.setItemChecked(index, false)
                            android.widget.Toast.makeText(activity, "Choose up to six interests.", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Save", null).inkShow(DialogPalette.Home)
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val value = keys.filterIndexed { index, _ -> checked[index] }.joinToString(",")
                    dialog.dismiss()
                    rows.removeAllViews()
                    requestDiscover("operation=interests&topics=${encode(value)}", token)
                }
            })
        }
        val sharing = data.optBoolean("shareInterests")
        rows.addView(action(if (sharing) "Interest discovery on" else "Interest discovery off") {
            val option = android.widget.CheckBox(activity).apply {
                text = "Suggest my profile to people with shared interests"
                isChecked = sharing
                setTextColor(CommunityStyle.ink)
                minHeight = activity.dp(48)
            }
            val form = LinearLayout(activity).apply {
                orientation = VERTICAL
                setPadding(activity.dp(20), 0, activity.dp(20), activity.dp(12))
                addView(activity.homeText("Your interests shape your own Discover results either way. " +
                    "When enabled, a suggestion can explain which interest you share.", 15f, CommunityStyle.muted))
                addView(option)
            }
            AlertDialog.Builder(activity).setTitle("Interest discovery").setView(form)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save") { _, _ ->
                    val share = if (option.isChecked) 1 else 0
                    val form = if (data.has("interestsReviewed")) "operation=share-interests&share=$share"
                    else "operation=interests&topics=${encode(selected.joinToString(","))}&share=$share"
                    requestDiscover(form, token)
                }.inkShow(DialogPalette.Home)
        })
        data.optJSONArray("mutedTopics")?.let { mutedJson ->
            val muted = (0 until mutedJson.length()).map { mutedJson.getString(it) }.toSet()
            val label = if (muted.isEmpty()) "Mute topics" else "Muted topics · ${muted.size}"
            rows.addView(action(label) {
                val keys = topics.keys().asSequence().toList()
                val checked = BooleanArray(keys.size) { keys[it] in muted }
                AlertDialog.Builder(activity).setTitle("Mute topics in Discover")
                    .setMultiChoiceItems(keys.map(topics::getString).toTypedArray(), checked) { _, index, value ->
                        checked[index] = value
                    }
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Save") { _, _ ->
                        val value = keys.filterIndexed { index, _ -> checked[index] }.joinToString(",")
                        requestDiscover("operation=mute-topics&topics=${encode(value)}", token)
                    }.inkShow(DialogPalette.Home)
            })
        }
        if (data.optInt("hiddenCount") > 0) {
            rows.addView(action("Reset hidden suggestions") {
                AlertDialog.Builder(activity).setTitle("Reset hidden suggestions?")
                    .setMessage("People and clubs you marked Not interested can appear again when eligible. Your blocks and interests stay in effect.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Reset") { _, _ ->
                        requestDiscover("operation=reset-dismissals", token)
                    }.inkShow(DialogPalette.Home)
            })
        }
        val trending = data.optJSONArray("trending")
        if (trending != null && trending.length() > 0) {
            rows.addView(activity.homeText("Trending discussions", 23f, face = ReaderStyle.preset.headingFace).apply {
                isAccessibilityHeading = true
            }, LayoutParams(-1, -2).apply { topMargin = activity.dp(16); bottomMargin = activity.dp(8) })
            for (index in 0 until trending.length().coerceAtMost(5)) {
                addPost(parsePost(trending.getJSONObject(index), token))
            }
        }
        for ((kind, title) in listOf("people" to "People for you", "clubs" to "Clubs for you")) {
            val group = data.getJSONArray(kind)
            rows.addView(activity.homeText(title, 23f, face = ReaderStyle.preset.headingFace).apply {
                isAccessibilityHeading = true
            }, LayoutParams(-1, -2).apply { topMargin = activity.dp(16); bottomMargin = activity.dp(8) })
            if (group.length() == 0) rows.addView(activity.homeText(
                if (kind == "people" && selected.isEmpty()) "Choose interests to find people with similar tastes."
                else "No new suggestions yet.", 15f, CommunityStyle.muted))
            for (index in 0 until group.length().coerceAtMost(8)) {
                val item = group.getJSONObject(index)
                val url = runCatching { CommunityLinks.club(site.resolve(item.getString("url")).toASCIIString(), site) }
                    .getOrNull() ?: continue
                val id = item.getInt("id")
                val name = item.getString("name")
                val description = item.optString("description")
                val reason = item.optString("reason")
                val avatarUrl = item.optString("avatarUrl").takeIf { it.isNotBlank() && !item.isNull("avatarUrl") }
                val card = LinearLayout(activity).apply {
                    orientation = VERTICAL
                    setPadding(activity.dp(14), activity.dp(12), activity.dp(14), 0)
                    background = activity.surface(CommunityStyle.surface, 12, CommunityStyle.rule)
                    val topRow = LinearLayout(activity).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(avatarView(avatarUrl, name, 46, isClub = kind == "clubs"),
                            LayoutParams(activity.dp(46), activity.dp(46)).apply { marginEnd = activity.dp(12) })
                        val textCol = LinearLayout(activity).apply {
                            orientation = VERTICAL
                            addView(activity.homeText(name, 19f, face = ReaderStyle.preset.headingFace))
                            if (description.isNotBlank()) addView(activity.homeText(description, 14f, CommunityStyle.muted).apply { maxLines = 2 })
                        }
                        addView(textCol, LayoutParams(0, -2, 1f))
                    }
                    addView(topRow)
                    if (reason.isNotBlank()) addView(activity.homeText(reason, 13.5f, CommunityStyle.accent),
                        LayoutParams(-1, -2).apply { topMargin = activity.dp(6) })
                    addView(LinearLayout(activity).apply {
                        if (kind == "people") {
                            val person = Person(id.toLong(), name, false, token, "", url, avatarUrl)
                            addView(action("") {}.apply { bindFollow(this, person, false) },
                                LayoutParams(0, -1, 1f).apply { marginEnd = activity.dp(8) })
                            addView(action("View profile") { showPerson(person) }, LayoutParams(0, -1, 1f))
                        } else {
                            val club = Club(id, name, description, false, false, url, avatarUrl)
                            val label = item.getString("action")
                            val primary = action(label) {}
                            primary.setOnClickListener {
                                when (label) {
                                    "Join" -> changeMembership(club, Membership(token, false, true, false, false, false, false), primary, true)
                                    "Request to join" -> showMembershipApplication(club, token)
                                    else -> showClub(club)
                                }
                            }
                            addView(primary, LayoutParams(0, -1, 1f).apply { marginEnd = activity.dp(8) })
                            addView(action("View club") { showClub(club) }, LayoutParams(0, -1, 1f))
                        }
                    }, LayoutParams(-1, -2).apply { topMargin = activity.dp(10) })
                    addView(action("Not interested") {
                        rows.removeAllViews()
                        requestDiscover("operation=dismiss&kind=$kind&id=$id", token)
                    }.apply { contentDescription = "Not interested in $name" },
                        LayoutParams(-2, -2).apply { gravity = Gravity.END; topMargin = activity.dp(4) })
                }
                rows.addView(card, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(12) })
            }
        }
        val next = data.optString("next").takeUnless { data.isNull("next") || it.isBlank() }
        if (next != null || data.optInt("page", 1) > 1) {
            rows.addView(LinearLayout(activity).apply {
                if (data.optInt("page", 1) > 1) addView(action("First suggestions") {
                    requestDiscover()
                }, LayoutParams(0, -2, 1f))
                if (next != null) addView(action("Next suggestions") {
                    requestDiscover(cursor = next)
                }, LayoutParams(0, -2, 1f))
            })
        }
        (rows.parent as? ScrollView)?.scrollTo(0, 0)
    }

    private fun addFeedToolbar(personalized: Boolean) {
        val segmented = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = activity.surface(CommunityStyle.surfaceAlt, 12)
            setPadding(activity.dp(4), activity.dp(4), activity.dp(4), activity.dp(4))
            for ((label, forYou) in listOf("Following" to false, "For You" to true)) {
                addView(action(label) {
                    if (forYou != personalized) {
                        if (forYou) showForYou() else showFeed()
                    }
                }.apply {
                    isSelected = personalized == forYou
                    minHeight = activity.dp(38)
                    setPadding(activity.dp(12), 0, activity.dp(12), 0)
                    if (isSelected) {
                        background = activity.pressable(CommunityStyle.surface, 9)
                        setTextColor(CommunityStyle.ink)
                    } else {
                        background = activity.pressable(android.graphics.Color.TRANSPARENT, 9)
                        setTextColor(CommunityStyle.muted)
                    }
                }, LayoutParams(0, activity.dp(38), 1f))
            }
        }
        clubHeader.addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(segmented, LayoutParams(0, -2, 1f).apply { marginEnd = activity.dp(8) })
            addView(activity.communityIconButton(InkIcon.SEARCH, "Search discussions") {
                postSearchTopic = null
                showPostSearch()
            }, LayoutParams(activity.dp(44), activity.dp(44)).apply { marginEnd = activity.dp(4) })
            addView(activity.communityIconButton(InkIcon.SAVE, "Saved discussions", ::showSaved),
                LayoutParams(activity.dp(44), activity.dp(44)))
        }, LayoutParams(-1, -2).apply { topMargin = activity.dp(6); bottomMargin = activity.dp(6) })
    }

    fun showFeed() {
        showingMembers = false
        showingApplications = false
        authorHistory.clear()
        selectedPerson = null
        discussion = null
        section = "Feed"
        selectedClub = null
        searchBar.visibility = View.GONE
        clubHeader.visibility = View.VISIBLE
        clubHeader.removeAllViews()
        addFeedToolbar(personalized = false)
        clubHeader.addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            for (sort in FeedSort.entries) {
                addView(action(sort.label) {
                    if (feedSort != sort) {
                        feedSort = sort
                        showFeed()
                    }
                }.apply {
                    isSelected = feedSort == sort
                    contentDescription = sort.description
                    minHeight = activity.dp(36)
                    if (isSelected) {
                        background = activity.pressable(CommunityStyle.accent, 18)
                        setTextColor(CommunityStyle.onAccent)
                    } else {
                        background = activity.pressable(CommunityStyle.surfaceAlt, 18)
                        setTextColor(CommunityStyle.muted)
                    }
                }, LayoutParams(0, activity.dp(36), 1f).apply { marginEnd = activity.dp(8) })
            }
            addView(activity.communityIconButton(InkIcon.REFRESH, "Refresh posts", ::refresh),
                LayoutParams(activity.dp(40), activity.dp(40)))
        }, LayoutParams(-1, -2).apply { topMargin = activity.dp(2); bottomMargin = activity.dp(8) })
        if (feedSort == FeedSort.TOP) {
            clubHeader.addView(action("${topWindow.label} ▾") {
                AlertDialog.Builder(activity).setTitle("Show top posts from")
                    .setSingleChoiceItems(TopWindow.entries.map(TopWindow::label).toTypedArray(), topWindow.ordinal) { dialog, index ->
                        dialog.dismiss()
                        topWindow = TopWindow.entries[index]
                        showFeed()
                    }
                    .setNegativeButton("Cancel", null)
                    .inkShow(DialogPalette.Home)
            }.apply { contentDescription = "Top time range, ${topWindow.label}" },
                LayoutParams(-2, -2))
        }
        refresh()
    }

    fun showDirectory() {
        showingMembers = false
        showingApplications = false
        authorHistory.clear()
        selectedPerson = null
        discussion = null
        if (query.hint != "Search clubs") query.setText("")
        query.hint = "Search clubs"
        section = "Clubs"
        selectedClub = null
        searchBar.visibility = View.VISIBLE
        clubHeader.visibility = View.VISIBLE
        clubHeader.removeAllViews()
        clubHeader.addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, activity.dp(6), 0, activity.dp(4))
            addView(action("+ Create Club") { showCreateClubDialog() }.apply {
                minHeight = activity.dp(36)
                background = activity.pressable(CommunityStyle.accent, 18)
                setTextColor(CommunityStyle.onAccent)
            }, LayoutParams(-2, activity.dp(36)).apply { marginEnd = activity.dp(8) })
            addView(action("🎟️ Join by Code") { showJoinByCodeDialog() }.apply {
                minHeight = activity.dp(36)
                background = activity.pressable(CommunityStyle.surface, 18)
                setTextColor(CommunityStyle.ink)
            }, LayoutParams(-2, activity.dp(36)))
        })
        clear()
        request(query.text.toString().trim(), 1)
    }

    fun showPeople() {
        showingMembers = false
        showingApplications = false
        authorHistory.clear()
        selectedPerson = null
        discussion = null
        selectedClub = null
        if (query.hint != "Search people") query.setText("")
        query.hint = "Search people"
        section = "People"
        showingBlocks = false
        searchBar.visibility = View.VISIBLE
        clubHeader.visibility = View.GONE
        clubHeader.removeAllViews()
        refresh()
    }

    private fun requestPeople(keyword: String, page: Int = 1) {
        val token = ++generation
        pending?.cancel(true)
        status.text = "Loading people…"
        val route = CommunityLinks.peopleEndpoint(site).toASCIIString()
        val endpoint = route + (if ('?' in route) "&" else "?") + "page=$page&keyword=${encode(keyword)}"
        val cookies = cookiesFor(endpoint)
        if (cookies.isNullOrBlank()) {
            showPeopleFallback("Sign in to find people.")
            return
        }
        pending = worker.submit {
            val result = runCatching {
                val json = loadJson(endpoint, cookies)
                val csrf = json.optString("csrf")
                val data = json.getJSONArray("people")
                check(data.length() <= 25)
                val people = List(data.length()) { index ->
                    val row = data.getJSONObject(index)
                    Person(row.getLong("id"), row.getString("name"), row.getBoolean("following"),
                        csrf.takeIf { row.getBoolean("canFollow") }.orEmpty(),
                        csrf.takeIf { row.optBoolean("canBlock") }.orEmpty(),
                        CommunityLinks.club(site.resolve(row.getString("url")).toASCIIString(), site),
                        row.optString("avatarUrl").takeIf { it.isNotBlank() && !row.isNull("avatarUrl") })
                }
                PeoplePage(people, json.optInt("next").takeIf { it in (page + 1)..400 }, json.optBoolean("blocksEnabled"))
            }
            activity.runOnUiThread {
                if (token != generation || activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                result.fold(onSuccess = { (people, next, blocksEnabled) ->
                    if (page == 1 && blocksEnabled) {
                        clubHeader.removeAllViews()
                        clubHeader.visibility = View.VISIBLE
                        clubHeader.addView(action("Blocked people", ::showBlockedPeople))
                    }
                    status.text = if (people.isEmpty() && page == 1 && next == null) "No people found." else ""
                    people.forEach(::addPerson)
                    if (next != null) {
                        val more = action("Load more people") {}
                        more.setOnClickListener {
                            rows.removeView(more)
                            requestPeople(keyword, next)
                        }
                        rows.addView(more)
                    }
                }, onFailure = {
                    clear()
                    showPeopleFallback(if (it is SignInRequired) "Sign in to find people." else "Couldn’t load people.")
                })
            }
        }
    }

    private fun showPeopleFallback(message: String) {
        status.text = message
        rows.addView(action("Open member directory", openWebPeople))
        rows.addView(action("Try again", ::refresh))
    }

    private fun parsePost(row: JSONObject, csrf: String): Post {
        val url = CommunityLinks.club(site.resolve(row.getString("url")).toASCIIString(), site)
        val scope = row.optString("club").takeUnless { row.isNull("club") }
        return Post(
            row.getLong("id"), row.getString("author"), scope, row.optString("title"), row.getString("text"),
            row.getBoolean("membersOnly"), url, csrf.takeIf { row.optBoolean("canLike") }.orEmpty(),
            parseReaction(row),
            row.optBoolean("saved").takeIf { row.has("saved") },
            row.optBoolean("spoiler"),
            row.optString("recommendationReason"),
            row.optLong("recommendationClubId").takeIf { it > 0 },
            row.optJSONObject("replyMatch")?.let {
                ReplyMatch(it.getLong("parent"), it.getString("author"), it.getString("text"))
            },
            row.optJSONArray("labels")?.let { labels ->
                List(labels.length().coerceAtMost(3)) { labels.getString(it) }
            }.orEmpty(),
            row.optJSONArray("topicLabels")?.let { labels ->
                List(labels.length().coerceAtMost(3)) { index ->
                    val topic = labels.getJSONObject(index)
                    PostTopic(topic.getInt("id"), topic.getString("name"))
                }
            }.orEmpty(),
            csrf,
            row.optJSONArray("reportReasons")?.let { choices ->
                List(choices.length().coerceAtMost(8)) { option ->
                    val reason = choices.getJSONObject(option)
                    ReportReason(reason.getInt("id"), reason.getString("label"))
                }
            }.orEmpty(),
            row.optBoolean("reported"),
            parseAuthorProfile(row),
            row.optInt("repliesCount"),
            row.optString("imageUrl").takeIf { it.isNotBlank() && !row.isNull("imageUrl") },
            row.optString("videoUrl").takeIf { it.isNotBlank() && !row.isNull("videoUrl") },
            row.optString("videoTitle").takeIf { it.isNotBlank() && !row.isNull("videoTitle") },
            parseEmojiCounts(row.optJSONObject("emojis")),
            parseEmojiSet(row.optJSONArray("myEmojis")),
            parsePoll(row.optJSONObject("poll")),
            parseBuddyRead(row.optJSONObject("buddyRead")),
            row.optString("clubAvatarUrl").takeIf { it.isNotBlank() && !row.isNull("clubAvatarUrl") },
            row.optString("authorAvatarUrl").takeIf { it.isNotBlank() && !row.isNull("authorAvatarUrl") },
        )
    }

    private fun parseBuddyRead(obj: JSONObject?): BuddyRead? {
        if (obj == null) return null
        val notesArr = obj.optJSONArray("chapterNotes")
        val notes = List((notesArr?.length() ?: 0).coerceAtMost(20)) { idx ->
            val n = requireNotNull(notesArr).getJSONObject(idx)
            BuddyChapterNote(
                chapter = n.optInt("chapter", 1),
                author = n.optString("author", "Reader"),
                text = n.optString("text"),
            )
        }
        return BuddyRead(
            bookTitle = obj.getString("bookTitle"),
            totalChapters = obj.optInt("totalChapters", 1).coerceAtLeast(1),
            targetChapter = obj.optInt("targetChapter", 1).coerceAtLeast(1),
            participants = obj.optInt("participants"),
            joined = obj.optBoolean("joined"),
            myChapter = obj.optInt("myChapter"),
            milestoneNote = obj.optString("milestoneNote"),
            chapterNotes = notes,
        )
    }

    private fun parsePoll(obj: JSONObject?): PostPoll? {
        if (obj == null) return null
        val arr = obj.optJSONArray("options") ?: return null
        val opts = List(arr.length().coerceAtMost(6)) { i ->
            val o = arr.getJSONObject(i)
            PollOption(o.getInt("id"), o.getString("label"), o.optInt("votes"))
        }
        return if (opts.isEmpty()) null else PostPoll(obj.getString("question"), opts, obj.optInt("myVote"))
    }

    private fun parseEmojiCounts(obj: JSONObject?): Map<String, Int> {
        if (obj == null) return emptyMap()
        val map = linkedMapOf<String, Int>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            map[k] = obj.optInt(k)
        }
        return map
    }

    private fun parseEmojiSet(arr: org.json.JSONArray?): Set<String> {
        if (arr == null) return emptySet()
        return buildSet { for (i in 0 until arr.length()) add(arr.getString(i)) }
    }

    private fun formatMentions(text: String): CharSequence {
        val span = android.text.SpannableString(text)
        val matcher = java.util.regex.Pattern.compile("@[A-Za-z0-9_]+").matcher(text)
        while (matcher.find()) {
            span.setSpan(
                android.text.style.ForegroundColorSpan(CommunityStyle.accent),
                matcher.start(), matcher.end(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            span.setSpan(
                android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                matcher.start(), matcher.end(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        return span
    }

    private fun parseAuthorProfile(row: JSONObject): Person? {
        val profile = row.optJSONObject("authorProfile") ?: return null
        val id = profile.optLong("id")
        if (id <= 0) return null
        val address = runCatching {
            CommunityLinks.club(site.resolve(profile.getString("url")).toASCIIString(), site)
        }.getOrNull() ?: return null
        val avatar = profile.optString("avatarUrl").takeIf { it.isNotBlank() && !profile.isNull("avatarUrl") }
            ?: row.optString("authorAvatarUrl").takeIf { it.isNotBlank() && !row.isNull("authorAvatarUrl") }
        return Person(id, row.getString("author"), false, "", "", address, avatar)
    }

    private fun authorName(name: String, size: Float, person: Person?) =
        activity.homeText(name, size, face = "sans-serif-medium").apply {
            if (person != null && person.id != selectedPerson?.id) {
                minHeight = activity.dp(48)
                gravity = Gravity.CENTER_VERTICAL
                contentDescription = "View profile of $name"
                isFocusable = true
                setOnClickListener {
                    authorHistory.addLast(AuthorOrigin(selectedPerson, discussion, threadParent))
                    showPerson(person)
                }
            }
        }

    private fun showPerson(person: Person) {
        discussion = null
        selectedPerson = person
        searchBar.visibility = View.GONE
        clubHeader.visibility = View.VISIBLE
        clubHeader.removeAllViews()
        val previous = authorHistory.lastOrNull()
        val back = when {
            previous?.post != null -> "‹  Discussion"
            previous?.person != null -> "‹  Profile"
            previous == null && section == "Discover" -> "‹  Discover"
            previous == null -> "‹  People"
            showingMembers -> "‹  Members"
            selectedClub != null -> "‹  Club posts"
            else -> "‹  Following"
        }
        clubHeader.addView(action(back) { backToDirectory() })
        refresh()
    }

    private fun requestPerson(person: Person) {
        val route = CommunityLinks.person(site).toASCIIString()
        val showReplies = profileRepliesFor == person.id
        val endpoint = route + (if ('?' in route) "&" else "?") + "id=${person.id}" +
            if (showReplies) "&view=replies" else ""
        val cookies = cookiesFor(endpoint)
        if (cookies.isNullOrBlank()) {
            showPeopleFallback("Sign in to view this profile.")
            return
        }
        val token = ++generation
        status.text = "Loading profile…"
        pending = worker.submit {
            val result = runCatching {
                val json = loadJson(endpoint, cookies)
                val csrf = json.getString("csrf")
                val posts = json.getJSONArray("posts")
                check(posts.length() <= 10)
                val replies = json.optJSONArray("replies")
                val contributions = List((replies?.length() ?: 0).coerceAtMost(10)) { index ->
                    val item = requireNotNull(replies).getJSONObject(index)
                    ProfileReply(item.getString("text"), parsePost(item.getJSONObject("post"), csrf), item.getLong("parent"))
                }
                val interestsJson = json.optJSONArray("interests")
                val interests = List((interestsJson?.length() ?: 0).coerceAtMost(6)) {
                    requireNotNull(interestsJson).getString(it)
                }
                PersonPage(
                    person.copy(name = json.getString("name"), following = json.getBoolean("following"),
                        csrf = csrf.takeIf { json.optBoolean("canFollow") }.orEmpty(),
                        blockCsrf = csrf.takeIf { json.optBoolean("canBlock") }.orEmpty(),
                        avatarUrl = json.optString("avatarUrl").takeIf { it.isNotBlank() && !json.isNull("avatarUrl") } ?: person.avatarUrl),
                    json.getString("bio"),
                    List(posts.length()) { parsePost(posts.getJSONObject(it), csrf) },
                    contributions,
                    json.optBoolean("canBrowseReplies"),
                    json.optInt("followersCount"),
                    json.optInt("followingCount"),
                    json.optInt("clubsCount"),
                    json.optInt("mutualClubsCount"),
                    interests,
                )
            }
            activity.runOnUiThread {
                if (token != generation || activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                result.fold(onSuccess = { page ->
                    status.text = ""
                    addPerson(page.person, profile = true)
                    val statsRow = LinearLayout(activity).apply {
                        setPadding(activity.dp(8), activity.dp(8), activity.dp(8), activity.dp(8))
                        background = activity.surface(CommunityStyle.surface, 10, CommunityStyle.rule)
                        fun statCell(count: Int, label: String) = LinearLayout(activity).apply {
                            orientation = VERTICAL
                            gravity = Gravity.CENTER_HORIZONTAL
                            addView(activity.homeText(count.toString(), 17f, CommunityStyle.ink, "sans-serif-medium").apply { gravity = Gravity.CENTER })
                            addView(activity.homeText(label, 12f, CommunityStyle.muted).apply { gravity = Gravity.CENTER })
                        }
                        addView(statCell(page.posts.size, "Posts"), LayoutParams(0, -2, 1f))
                        addView(statCell(page.followersCount, "Followers"), LayoutParams(0, -2, 1f))
                        addView(statCell(page.followingCount, "Following"), LayoutParams(0, -2, 1f))
                    }
                    rows.addView(statsRow, LayoutParams(-1, -2).apply { topMargin = activity.dp(4); bottomMargin = activity.dp(8) })
                    if (page.bio.isNotBlank()) rows.addView(activity.homeText(page.bio, 15.5f))
                    if (page.interests.isNotEmpty()) {
                        rows.addView(activity.homeText("Interests: ${page.interests.joinToString(" · ")}", 13.5f, CommunityStyle.accent),
                            LayoutParams(-1, -2).apply { topMargin = activity.dp(4); bottomMargin = activity.dp(6) })
                    }
                    val actionStrip = LinearLayout(activity).apply {
                        addView(action("💬 Message") { showDirectMessageDialog(page.person) }.apply {
                            background = activity.pressable(CommunityStyle.accent, 8)
                            setTextColor(CommunityStyle.onAccent)
                        }, LayoutParams(0, activity.dp(44), 1f).apply { marginEnd = activity.dp(8) })
                        addView(action("Share profile") { activity.previewCommunityLink(person.url) }.apply {
                            background = activity.pressable(CommunityStyle.surface, 8)
                        }, LayoutParams(0, activity.dp(44), 1f))
                    }
                    rows.addView(actionStrip, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
                    if (page.canBrowseReplies) rows.addView(LinearLayout(activity).apply {
                        for ((label, replies) in listOf("Posts" to false, "Replies" to true)) {
                            addView(action(label) {
                                if (showReplies != replies) {
                                    profileRepliesFor = person.id.takeIf { replies }
                                    refresh()
                                }
                            }.apply {
                                isSelected = showReplies == replies
                                if (isSelected) {
                                    background = activity.pressable(CommunityStyle.accent, 8)
                                    setTextColor(CommunityStyle.onAccent)
                                }
                            }, LayoutParams(0, -2, 1f))
                        }
                    })
                    if (showReplies && page.canBrowseReplies) {
                        if (page.replies.isEmpty()) rows.addView(activity.homeText("No public replies to show.", 15f, CommunityStyle.muted))
                        page.replies.forEach { reply ->
                            rows.addView(LinearLayout(activity).apply {
                                orientation = VERTICAL
                                setPadding(activity.dp(14), activity.dp(10), activity.dp(14), 0)
                                background = activity.surface(CommunityStyle.surface, 10, CommunityStyle.rule)
                                val heading = reply.post.title.ifBlank { reply.post.scope ?: "Discussion" }
                                addView(activity.homeText(heading, 16f, face = "sans-serif-medium"))
                                addView(activity.homeText(reply.text, 15f))
                                addView(activity.communityIconButton(InkIcon.REPLIES, "Open reply thread") {
                                    showDiscussion(reply.post, reply.parent)
                                })
                            }, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
                        }
                    } else {
                        if (page.posts.isEmpty()) rows.addView(activity.homeText("No posts to show.", 15f, CommunityStyle.muted))
                        page.posts.forEach { addPost(it) }
                    }
                }, onFailure = {
                    status.text = when {
                        it is SignInRequired -> "Sign in to view this profile."
                        it is CommunityResponseException && it.code in listOf(403, 404) -> "This profile is unavailable."
                        else -> "Couldn’t load this profile."
                    }
                    if (it is SignInRequired) rows.addView(action("Sign in", openWebPeople))
                    else if (it !is CommunityResponseException || it.code !in listOf(403, 404)) {
                        rows.addView(action("Try again", ::refresh))
                        rows.addView(action("Open full profile") { openClub(person.url) })
                    }
                })
            }
        }
    }

    private fun avatarView(rawUrl: String?, fallbackName: String, sizeDp: Int, isClub: Boolean): android.widget.ImageView {
        val radiusPx = activity.dp(if (isClub) (sizeDp / 4).coerceAtLeast(6) else sizeDp / 2).toFloat()
        val iv = android.widget.ImageView(activity).apply {
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            background = activity.surface(CommunityStyle.surfaceAlt, if (isClub) (sizeDp / 4).coerceAtLeast(6) else sizeDp / 2, CommunityStyle.rule)
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, v.width, v.height, radiusPx)
                }
            }
            contentDescription = if (isClub) "$fallbackName club picture" else "$fallbackName profile picture"
        }
        val resolved = rawUrl?.takeIf { it.isNotBlank() }?.let { path ->
            runCatching { site.resolve(path).toASCIIString() }.getOrNull()
        }
        if (resolved != null) {
            val cached = CommunityImageCache.getMemoryCached(resolved)
            if (cached != null) {
                iv.setImageBitmap(cached)
            } else {
                val token = generation
                CommunityImageCache.load(activity, resolved) { bmp ->
                    if (token == generation && !activity.isDestroyed && !activity.isFinishing) {
                        iv.setImageBitmap(bmp)
                    }
                }
            }
        }
        return iv
    }

    private fun addPerson(person: Person, profile: Boolean = false) {
        val card = LinearLayout(activity).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(activity.dp(12), activity.dp(8), activity.dp(8), activity.dp(8))
            background = activity.surface(CommunityStyle.surface, 12, CommunityStyle.rule)
            val avSize = if (profile) 56 else 44
            addView(avatarView(person.avatarUrl, person.name, avSize, isClub = false),
                LayoutParams(activity.dp(avSize), activity.dp(avSize)).apply { marginEnd = activity.dp(12) })
            addView(activity.homeText(person.name, 18f, face = ReaderStyle.preset.headingFace).apply {
                gravity = Gravity.CENTER_VERTICAL
                minHeight = activity.dp(48)
                maxLines = 2
                if (profile) isAccessibilityHeading = true
                else {
                    isFocusable = true
                    setOnClickListener { showPerson(person) }
                }
            }, LayoutParams(0, -2, 1f))
            if (person.csrf.isNotBlank()) addView(action("") {}.apply {
                bindFollow(this, person, person.following)
            }, LayoutParams(-2, -2))
            if (person.blockCsrf.isNotBlank()) {
                val block = action("Block") {}
                block.contentDescription = "Block ${person.name}"
                block.setOnClickListener { confirmBlock(person, block) }
                addView(block, LayoutParams(-2, -2))
            }
        }
        rows.addView(card, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
    }

    private fun bindFollow(button: TextView, person: Person, following: Boolean) {
        button.text = if (following) "Following" else "Follow"
        button.contentDescription = if (following) "Unfollow ${person.name}" else "Follow ${person.name}"
        button.isSelected = following
        button.isEnabled = true
        button.setOnClickListener {
            button.isEnabled = false
            val endpoint = CommunityLinks.peopleEndpoint(site).toASCIIString()
            val cookies = cookiesFor(endpoint)
            if (cookies.isNullOrBlank()) {
                refresh()
                return@setOnClickListener
            }
            val currentGeneration = generation
            worker.submit {
                val result = runCatching {
                    val form = "id=${person.id}&follow=${if (following) 0 else 1}"
                    loadJson(endpoint, cookies, form, person.csrf).getBoolean("following")
                }
                activity.runOnUiThread {
                    if (activity.isDestroyed || activity.isFinishing || currentGeneration != generation ||
                        !button.isAttachedToWindow) return@runOnUiThread
                    result.fold(onSuccess = {
                        status.text = ""
                        if (section == "Discover" && selectedPerson == null && it) refresh()
                        else bindFollow(button, person, it)
                    }, onFailure = {
                        if (it is SignInRequired || it is ClubUnavailable) refresh()
                        else {
                            status.text = "Couldn’t update this follow. Try again."
                            bindFollow(button, person, following)
                        }
                    })
                }
            }
        }
    }

    private fun showBlockedPeople() {
        showingBlocks = true
        searchBar.visibility = View.GONE
        clubHeader.visibility = View.VISIBLE
        clubHeader.removeAllViews()
        clubHeader.addView(action("‹  People", ::showPeople))
        clubHeader.addView(activity.homeText("Blocked people", 28f, face = ReaderStyle.preset.headingFace).apply {
            isAccessibilityHeading = true
        })
        refresh()
    }

    private fun requestBlocks(after: Long? = null) {
        val token = ++generation
        pending?.cancel(true)
        status.text = "Loading blocked people…"
        val route = CommunityLinks.blocks(site).toASCIIString()
        val endpoint = if (after == null) route else route + (if ('?' in route) "&" else "?") + "after=$after"
        val cookies = cookiesFor(endpoint)
        if (cookies.isNullOrBlank()) {
            showPeopleFallback("Sign in to manage blocks.")
            return
        }
        pending = worker.submit {
            val result = runCatching {
                val json = loadJson(endpoint, cookies)
                val data = json.getJSONArray("people")
                check(data.length() <= 25)
                val csrf = json.getString("csrf")
                val people = List(data.length()) { index ->
                    val row = data.getJSONObject(index)
                    BlockedPerson(row.getLong("id"), row.getString("name"), csrf)
                }
                people to json.optLong("next").takeIf { it > 0L && (after == null || it > after) }
            }
            activity.runOnUiThread {
                if (token != generation || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                result.fold(onSuccess = { (people, next) ->
                    status.text = if (people.isEmpty() && after == null) "You haven’t blocked anyone." else ""
                    people.forEach { person ->
                        rows.addView(LinearLayout(activity).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(activity.dp(14), 0, activity.dp(6), 0)
                            background = activity.surface(CommunityStyle.surface, 12, CommunityStyle.rule)
                            addView(activity.homeText(person.name, 18f),
                                LayoutParams(0, -2, 1f))
                            val unblock = action("Unblock") {}
                            unblock.contentDescription = "Unblock ${person.name}"
                            unblock.setOnClickListener { changeBlock(person.id, person.csrf, false, unblock) }
                            addView(unblock, LayoutParams(-2, -2))
                        }, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
                    }
                    if (next != null) {
                        val more = action("Load more") {}
                        more.setOnClickListener {
                            rows.removeView(more)
                            requestBlocks(next)
                        }
                        rows.addView(more)
                    }
                }, onFailure = {
                    clear()
                    status.text = "Couldn’t load blocked people."
                    rows.addView(action("Try again", ::refresh))
                })
            }
        }
    }

    private fun confirmBlock(person: Person, button: TextView) {
        AlertDialog.Builder(activity).setTitle("Block ${person.name}?")
            .setMessage("Their posts will be hidden in Inkframe. Any follows between you will be removed. " +
                "You can unblock them later under People.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Block") { _, _ -> changeBlock(person.id, person.blockCsrf, true, button) }
            .inkShow(DialogPalette.Home)
    }

    private fun changeBlock(id: Long, csrf: String, blocked: Boolean, button: TextView) {
        button.isEnabled = false
        val endpoint = CommunityLinks.blocks(site).toASCIIString()
        val cookies = cookiesFor(endpoint)
        if (cookies.isNullOrBlank()) {
            refresh()
            return
        }
        val currentGeneration = generation
        worker.submit {
            val result = runCatching {
                val form = "id=$id&blocked=${if (blocked) 1 else 0}"
                check(loadJson(endpoint, cookies, form, csrf).getBoolean("blocked") == blocked)
            }
            activity.runOnUiThread {
                if (activity.isDestroyed || activity.isFinishing || currentGeneration != generation ||
                    !button.isAttachedToWindow) return@runOnUiThread
                result.fold(onSuccess = { refresh() }, onFailure = {
                    if (it is ClubUnavailable || it is SignInRequired) refresh()
                    else {
                        status.text = "Couldn’t update this block. Try again."
                        button.isEnabled = true
                    }
                })
            }
        }
    }

    fun backToDirectory(): Boolean {
        if (section in setOf("Inbox", "Saved", "PostSearch", "ForYou") && discussion == null && selectedPerson == null) {
            showFeed()
            return true
        }
        if (section == "People" && showingBlocks) {
            showPeople()
            return true
        }
        if (discussion != null) {
            val parentPost = discussion
            if (threadParent != null && parentPost != null) {
                showDiscussion(parentPost)
                return true
            }
            val club = selectedClub
            val person = selectedPerson
            when {
                person != null -> showPerson(person)
                club != null -> showClub(club)
                section == "Saved" -> showSaved()
                section == "PostSearch" -> showPostSearch()
                section == "ForYou" -> showForYou()
                section == "Inbox" -> showInbox()
                else -> showFeed()
            }
            return true
        }
        if (selectedPerson != null) {
            val previous = authorHistory.removeLastOrNull()
            selectedPerson = previous?.person
            val post = previous?.post
            val person = previous?.person
            val club = selectedClub
            when {
                post != null -> showDiscussion(post, previous?.parent)
                person != null -> showPerson(person)
                previous != null && club != null && showingMembers -> showMembers(club)
                previous != null && club != null -> showClub(club)
                previous != null && isFeed -> showFeed()
                section == "Discover" -> returnToDiscover()
                section == "Saved" -> showSaved()
                section == "PostSearch" -> showPostSearch()
                section == "ForYou" -> showForYou()
                section == "Inbox" -> showInbox()
                else -> showPeople()
            }
            return true
        }
        val club = selectedClub ?: return false
        if (showingMembers || showingApplications) showClub(club)
        else if (section == "Discover") returnToDiscover() else showDirectory()
        return true
    }

    private fun showClub(club: Club) {
        showingMembers = false
        showingApplications = false
        discussion = null
        selectedPerson = null
        selectedClub = club
        searchBar.visibility = View.GONE
        clubHeader.visibility = View.VISIBLE
        clubHeader.removeAllViews()
        clubHeader.addView(if (section == "Discover") action("‹  Discover", ::returnToDiscover)
            else action("‹  All clubs", ::showDirectory))
        val heroRow = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(avatarView(club.avatarUrl, club.name, 56, isClub = true),
                LayoutParams(activity.dp(56), activity.dp(56)).apply { marginEnd = activity.dp(12) })
            val copy = LinearLayout(activity).apply {
                orientation = VERTICAL
                addView(activity.homeText(club.name, 26f, face = ReaderStyle.preset.headingFace).apply {
                    isAccessibilityHeading = true
                })
                if (club.description.isNotBlank()) {
                    addView(activity.homeText(club.description, 14f, CommunityStyle.muted))
                }
            }
            addView(copy, LayoutParams(0, -2, 1f))
        }
        clubHeader.addView(heroRow, LayoutParams(-1, -2).apply { topMargin = activity.dp(4) })
        val clubTools = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(action("✉️ Invite / Code") { showInviteToClubDialog(club) }.apply {
                minHeight = activity.dp(36)
                background = activity.pressable(CommunityStyle.surface, 16)
                setTextColor(CommunityStyle.accent)
            }, LayoutParams(-2, activity.dp(36)).apply { marginEnd = activity.dp(8) })
            addView(action("Club settings") { openClub(club.url) }.apply {
                minHeight = activity.dp(36)
                background = activity.pressable(CommunityStyle.surface, 16)
                setTextColor(CommunityStyle.ink)
            }, LayoutParams(-2, activity.dp(36)))
        }
        clubHeader.addView(clubTools, LayoutParams(-1, -2).apply { topMargin = activity.dp(6) })
        refresh()
    }

    private fun showMembers(club: Club) {
        showingMembers = true
        discussion = null
        selectedPerson = null
        selectedClub = club
        searchBar.visibility = View.GONE
        clubHeader.visibility = View.VISIBLE
        clubHeader.removeAllViews()
        clubHeader.addView(action("‹  Club posts") { showClub(club) })
        clubHeader.addView(activity.homeText("Members", 28f, face = ReaderStyle.preset.headingFace).apply {
            isAccessibilityHeading = true
        })
        refresh()
    }

    private fun requestMembers(club: Club, after: Long? = null) {
        val route = CommunityLinks.clubMembers(site).toASCIIString()
        val endpoint = route + (if ('?' in route) "&" else "?") + "id=${club.id}" +
            (after?.let { "&after=$it" }.orEmpty())
        val cookies = cookiesFor(endpoint)
        if (cookies.isNullOrBlank()) {
            showSignIn()
            return
        }
        val token = ++generation
        pending?.cancel(true)
        status.text = "Loading members…"
        pending = worker.submit {
            val result = runCatching {
                val json = loadJson(endpoint, cookies)
                val members = json.getJSONArray("members")
                check(members.length() <= 25)
                List(members.length()) {
                    val row = members.getJSONObject(it)
                    row.getString("author") to parseAuthorProfile(row)
                } to json.optLong("next").takeIf { it > (after ?: 0) }
            }
            activity.runOnUiThread {
                if (token != generation || activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                result.fold(onSuccess = { (members, next) ->
                    status.text = if (after == null && members.isEmpty() && next == null) "No visible members." else ""
                    members.forEach { (name, person) ->
                        val row = LinearLayout(activity).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            minimumHeight = activity.dp(52)
                            setPadding(activity.dp(12), activity.dp(6), activity.dp(12), activity.dp(6))
                            background = activity.surface(CommunityStyle.surface, 10, CommunityStyle.rule)
                            addView(avatarView(person?.avatarUrl, name, 36, isClub = false),
                                LayoutParams(activity.dp(36), activity.dp(36)).apply { marginEnd = activity.dp(10) })
                            addView(authorName(name, 17f, person), LayoutParams(0, -2, 1f))
                        }
                        rows.addView(row, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
                    }
                    next?.let { cursor ->
                        val more = action("More members") {}
                        more.setOnClickListener {
                            rows.removeView(more)
                            requestMembers(club, cursor)
                        }
                        rows.addView(more)
                    }
                }, onFailure = {
                    clear()
                    if (it is SignInRequired) showSignIn()
                    else if (it is CommunityResponseException && it.code in listOf(403, 404)) {
                        status.text = "This club’s member list is unavailable."
                    } else {
                        status.text = "Couldn’t load club members."
                        rows.addView(action("Try again", ::refresh))
                    }
                })
            }
        }
    }

    fun clear() {
        membersAction?.let(clubHeader::removeView)
        membersAction = null
        composeAction?.let(clubHeader::removeView)
        composeAction = null
        membershipRow?.let(clubHeader::removeView)
        membershipRow = null
        moderationAction?.let(clubHeader::removeView)
        moderationAction = null
        generation++
        pending?.cancel(true)
        rows.removeAllViews()
        status.text = ""
    }

    fun close() {
        clear()
        composerDialog?.dismiss()
        worker.shutdownNow()
    }

    private fun request(keyword: String, page: Int) {
        val token = ++generation
        pending?.cancel(true)
        status.text = "Loading clubs…"
        val route = CommunityLinks.clubEndpoint(site).toASCIIString()
        val separator = if ('?' in route) '&' else '?'
        val endpoint = "$route${separator}page=$page&keyword=${URLEncoder.encode(keyword, "UTF-8")}"
        val cookies = cookiesFor(endpoint)
        if (cookies.isNullOrBlank()) {
            showUnavailable("Sign in to see your clubs.")
            return
        }
        pending = worker.submit {
            val result = runCatching { load(endpoint, cookies) }
            activity.runOnUiThread {
                if (token != generation || activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                result.fold(onSuccess = { data ->
                    status.text = if (data.clubs.isEmpty() && page == 1) "No clubs found." else ""
                    data.clubs.forEach(::addCard)
                    data.next?.let { next -> rows.addView(action("Load more") { request(keyword, next) }.apply {
                        setOnClickListener {
                            rows.removeView(this)
                            request(keyword, next)
                        }
                    }) }
                }, onFailure = {
                    if (page > 1) clear()
                    showUnavailable(if (it is SignInRequired) "Sign in to see your clubs." else "Couldn’t load clubs.")
                })
            }
        }
    }

    private fun showUnavailable(message: String) {
        status.text = message
        rows.addView(action("Open club directory", openWebDirectory))
        rows.addView(action("Try again", ::refresh))
    }

    private fun addCard(club: Club) {
        val card = LinearLayout(activity).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(activity.dp(14), activity.dp(12), activity.dp(14), activity.dp(12))
            background = activity.pressable(CommunityStyle.surface, 12)
            minimumHeight = activity.dp(74)
            isFocusable = true
            setOnClickListener { showClub(club) }
            addView(avatarView(club.avatarUrl, club.name, 48, isClub = true),
                LayoutParams(activity.dp(48), activity.dp(48)).apply { marginEnd = activity.dp(12) })
            val copy = LinearLayout(activity).apply {
                orientation = VERTICAL
                addView(activity.homeText(club.name, 19f, face = ReaderStyle.preset.headingFace))
                if (club.description.isNotBlank()) {
                    addView(activity.homeText(club.description, 13.5f, CommunityStyle.muted).apply { maxLines = 2 })
                }
                val badges = listOfNotNull(if (club.member) "Member" else null, if (club.inviteOnly) "Invite only" else null)
                if (badges.isNotEmpty()) addView(activity.homeText(badges.joinToString(" · "), 12.5f, CommunityStyle.accent),
                    LayoutParams(-1, -2).apply { topMargin = activity.dp(5) })
            }
            addView(copy, LayoutParams(0, -2, 1f))
        }
        rows.addView(card, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
    }

    private fun action(label: String, run: () -> Unit) =
        activity.homeText(label, 15f, CommunityStyle.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            minHeight = activity.dp(48)
            setPadding(activity.dp(12), 0, activity.dp(12), 0)
            background = activity.pressable(CommunityStyle.background, 8)
            setOnClickListener { run() }
        }

    private fun load(endpoint: String, cookies: String): Page {
        val json = loadJson(endpoint, cookies)
        val data = json.getJSONArray("clubs")
        check(data.length() <= 25)
        val clubs = List(data.length()) { index ->
            val row = data.getJSONObject(index)
            val url = CommunityLinks.club(site.resolve(row.getString("url")).toASCIIString(), site)
            Club(row.getInt("id"), row.getString("name"), row.getString("description"), row.getBoolean("member"),
                row.getBoolean("inviteOnly"), url, row.optString("avatarUrl").takeIf { it.isNotBlank() && !row.isNull("avatarUrl") })
        }
        return Page(clubs, json.optInt("next").takeIf { it in 2..400 })
    }

    private fun requestPosts(club: Club? = null, before: Long? = null) {
        val token = ++generation
        pending?.cancel(true)
        status.text = "Loading posts…"
        val savedList = section == "Saved"
        val searching = section == "PostSearch"
        val personalized = section == "ForYou"
        val route = when {
            personalized -> CommunityLinks.forYou(site)
            searching -> CommunityLinks.postSearch(site)
            savedList -> CommunityLinks.saved(site)
            club != null -> CommunityLinks.clubPosts(site)
            else -> CommunityLinks.feed(site)
        }.toASCIIString()
        val params = if (searching) listOfNotNull("q=${encode(postSearchTerm)}", "page=${before ?: 1}",
            postSearchTopic?.let { "topic=${it.id}" }, "view=replies".takeIf { searchReplies }) else listOfNotNull(
            club?.let { "id=${it.id}" }, before?.let { "before=$it" },
            "sort=${feedSort.query}".takeIf { club == null && !savedList && !personalized && feedSort != FeedSort.NEW },
            "window=${topWindow.query}".takeIf { club == null && !savedList && !personalized && feedSort == FeedSort.TOP && topWindow != TopWindow.WEEK })
        val endpoint = if (params.isEmpty()) route else route +
            (if ('?' in route) '&' else '?') + params.joinToString("&")
        val cookies = cookiesFor(endpoint)
        if (cookies.isNullOrBlank()) {
            showSignIn()
            return
        }
        pending = worker.submit {
            val result = runCatching {
                val json = loadJson(endpoint, cookies)
                val data = json.getJSONArray("posts")
                check(data.length() <= 20)
                val csrf = json.optString("csrf")
                val posts = List(data.length()) { index ->
                    parsePost(data.getJSONObject(index), csrf)
                }
                val composer = if (csrf.isNotBlank()) json.optJSONObject("composer")?.let {
                    val labels = it.optJSONArray("topics")
                    val topics = List((labels?.length() ?: 0).coerceAtMost(100)) { index ->
                        val topic = requireNotNull(labels).getJSONObject(index)
                        PostTopic(topic.getInt("id"), topic.getString("name"))
                    }
                    Composer(csrf, it.getBoolean("public"), it.getString("publicLabel"), it.getBoolean("titleRequired"),
                        it.optBoolean("spoilers"), topics, it.optBoolean("topicRequired"))
                } else null
                val membership = if (csrf.isNotBlank()) json.optJSONObject("membership")?.let {
                    Membership(csrf, it.getBoolean("member"), it.getBoolean("canJoin"), it.getBoolean("canLeave"),
                        it.optBoolean("canApply"), it.optBoolean("applicationPending"), it.optBoolean("canReview"))
                } else null
                val moderation = if (json.isNull("moderationUrl")) null else
                    CommunityLinks.club(site.resolve(json.getString("moderationUrl")).toASCIIString(), site)
                val muted = json.optJSONArray("mutedClubs")
                val mutedClubs = List((muted?.length() ?: 0).coerceAtMost(100)) { index ->
                    val item = requireNotNull(muted).getJSONObject(index)
                    MutedClub(item.getLong("id"), item.getString("name"))
                }
                PostsPage(posts, json.optLong("next").takeIf { it > 0L && it != before }, composer, membership, moderation,
                    json.optBoolean("canViewMembers"), mutedClubs, csrf)
            }
            activity.runOnUiThread {
                if (token != generation || activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                result.fold(onSuccess = { (posts, next, composer, membership, moderation, canViewMembers, mutedClubs, preferenceCsrf) ->
                    if (before == null && club != null && canViewMembers) {
                        membersAction = action("View members") { showMembers(club) }
                        clubHeader.addView(membersAction)
                    }
                    if (before == null && isFeed && moderation != null) {
                        moderationAction = action("Moderation") { openClub(moderation) }
                        clubHeader.addView(moderationAction)
                    }
                    if (before == null && club != null && membership != null) addMembership(club, membership)
                    if (before == null && club != null && composer != null) {
                        composeAction = action("Write post") { showComposer(club, composer) }.apply {
                            background = activity.pressable(CommunityStyle.accent, 10)
                            setTextColor(CommunityStyle.onAccent)
                            clubHeader.addView(this)
                        }
                    }
                    status.text = if (posts.isEmpty() && before == null && next == null) {
                        when {
                            searching -> "No matching discussions."
                            personalized -> "No eligible public discussions yet."
                            savedList -> "Save a discussion to revisit it here."
                            club != null -> "No visible posts yet."
                            feedSort == FeedSort.TOP -> "No posts in this time range."
                            else -> "Join a club or follow someone to see their posts here."
                        }
                    } else ""
                    if (personalized) {
                        hiddenRecommendation?.let { preference ->
                            val label = if (preference.kind == "club") "Club muted · Undo" else "Post hidden · Undo"
                            val undo = action(label) {}
                            undo.setOnClickListener { updateRecommendation(undo, preference, false) }
                            rows.addView(undo)
                        }
                        if (mutedClubs.isNotEmpty()) {
                            val manage = action("Muted clubs") {}
                            manage.setOnClickListener {
                                AlertDialog.Builder(activity).setTitle("Unmute a club")
                                    .setItems(mutedClubs.map(MutedClub::name).toTypedArray()) { _, index ->
                                        val preference = RecommendationPreference(mutedClubs[index].id, preferenceCsrf, "club")
                                        updateRecommendation(manage, preference, false)
                                    }
                                    .setNegativeButton("Cancel", null)
                                    .inkShow(DialogPalette.Home)
                            }
                            rows.addView(manage)
                        }
                    }
                    if (before == null && isFeed && club == null) {
                        loadChallengesCardAsync(token, forDiscover = false)
                    }
                    posts.forEach { post ->
                        val reply = post.replyMatch
                        if (reply == null) addPost(post) else addReplyResult(post, reply)
                    }
                    if (next != null) rows.addView(action(when {
                        searching -> "More results"
                        savedList -> "More saved discussions"
                        else -> "Load older posts"
                    }) { requestPosts(club, next) }.apply {
                        setOnClickListener {
                            rows.removeView(this)
                            requestPosts(club, next)
                        }
                    })
                }, onFailure = {
                    clear()
                    if (it is ClubUnavailable) {
                        selectedClub = null
                        clubHeader.removeAllViews()
                        clubHeader.visibility = View.GONE
                        status.text = "This club is unavailable."
                        rows.addView(action("All clubs", ::showDirectory))
                    } else if (it is SignInRequired) {
                        showSignIn()
                    } else {
                        android.util.Log.w("InkframeCommunity", "Feed request failed for $endpoint", it)
                        status.text = when {
                            it is java.io.IOException -> "Couldn’t connect right now. Check your internet and try again."
                            else -> "Couldn’t load posts."
                        }
                        rows.addView(action("Try again", ::refresh))
                    }
                })
            }
        }
    }

    private fun addMembership(club: Club, membership: Membership) {
        membershipRow = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            if (membership.member) addView(activity.homeText("Member", 15f, CommunityStyle.accent, "sans-serif-medium"),
                LayoutParams(0, -2, 1f))
            if (membership.applicationPending) {
                addView(activity.homeText("Membership request pending", 15f, CommunityStyle.accent, "sans-serif-medium"),
                    LayoutParams(0, activity.dp(48), 1f))
            } else if (membership.canApply) {
                addView(action("Request to join") { showMembershipApplication(club, membership.csrf) })
            }
            if (membership.canJoin || membership.canLeave) {
                val join = membership.canJoin
                val button = action(if (join) "Join club" else "Leave club") {}
                button.setOnClickListener {
                    if (join) changeMembership(club, membership, button, true)
                    else AlertDialog.Builder(activity).setTitle("Leave ${club.name}?")
                        .setMessage(if (club.inviteOnly) "You’ll need another invitation to rejoin."
                            else "Club posts will stop appearing in Following unless you follow the club.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Leave club") { _, _ -> changeMembership(club, membership, button, false) }
                        .inkShow(DialogPalette.Home)
                }
                addView(button, LayoutParams(-2, -2))
            }
            if (membership.canReview) addView(action("Review requests") { showApplications(club) })
            clubHeader.addView(this)
        }
    }

    private fun showApplications(club: Club) {
        showingApplications = true
        showingMembers = false
        clubHeader.removeAllViews()
        clubHeader.addView(action("‹  Club posts") { showClub(club) })
        clubHeader.addView(activity.homeText("Membership requests", 28f, face = ReaderStyle.preset.headingFace).apply {
            isAccessibilityHeading = true
        })
        refresh()
    }

    private fun applicationsEndpoint(club: Club): String {
        val route = CommunityLinks.applications(site).toASCIIString()
        return route + (if ('?' in route) "&" else "?") + "id=${club.id}"
    }

    private fun requestApplications(club: Club, after: Long? = null) {
        val endpoint = applicationsEndpoint(club) + (after?.let { "&after=$it" }.orEmpty())
        val cookies = cookiesFor(endpoint)
        if (cookies.isNullOrBlank()) {
            showSignIn()
            return
        }
        val token = ++generation
        pending?.cancel(true)
        status.text = "Loading requests…"
        pending = worker.submit {
            val result = runCatching { loadJson(endpoint, cookies) }
            activity.runOnUiThread {
                if (token != generation || activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                result.fold(onSuccess = { json ->
                    val requests = json.optJSONArray("applications")
                    status.text = if ((requests?.length() ?: 0) == 0 && after == null) "No pending requests." else ""
                    val csrf = json.optString("csrf")
                    for (i in 0 until (requests?.length()?.coerceAtMost(25) ?: 0)) {
                        val application = requests?.optJSONObject(i) ?: continue
                        val id = application.optLong("id")
                        val name = application.optString("name")
                        if (id <= 0 || name.isBlank() || csrf.isBlank()) continue
                        rows.addView(LinearLayout(activity).apply {
                            orientation = VERTICAL
                            background = activity.surface(CommunityStyle.surface, 10, CommunityStyle.rule)
                            setPadding(activity.dp(14), activity.dp(10), activity.dp(14), activity.dp(8))
                            addView(activity.homeText(name, 17f, face = "sans-serif-medium"))
                            addView(activity.homeText(application.optString("message"), 15f))
                            addView(LinearLayout(activity).apply {
                                addView(action("Approve") { confirmReview(club, id, name, csrf, true) })
                                addView(action("Decline") { confirmReview(club, id, name, csrf, false) })
                            })
                        }, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
                    }
                    val next = json.optLong("next")
                    if (next > (after ?: 0)) {
                        val more = action("More requests") {}
                        more.setOnClickListener {
                            rows.removeView(more)
                            requestApplications(club, next)
                        }
                        rows.addView(more)
                    }
                }, onFailure = {
                    clear()
                    when {
                        it is SignInRequired -> showSignIn()
                        it is CommunityResponseException && it.code in listOf(403, 404) ->
                            status.text = "Membership requests are unavailable."
                        else -> {
                            status.text = "Couldn’t load membership requests."
                            rows.addView(action("Try again", ::refresh))
                        }
                    }
                })
            }
        }
    }

    private fun confirmReview(club: Club, id: Long, name: String, csrf: String, approve: Boolean) {
        val label = if (approve) "Approve" else "Decline"
        AlertDialog.Builder(activity).setTitle("$label request from $name?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton(label) { _, _ ->
                val endpoint = applicationsEndpoint(club)
                val cookies = cookiesFor(endpoint)
                if (cookies.isNullOrBlank()) {
                    refresh()
                    return@setPositiveButton
                }
                clear()
                status.text = "Updating request…"
                val token = generation
                worker.submit {
                    val decision = if (approve) "approve" else "decline"
                    val result = runCatching {
                        check(loadJson(endpoint, cookies, "application=$id&decision=$decision", csrf)
                            .getString("decision") == decision)
                    }
                    activity.runOnUiThread {
                        if (token != generation || activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                        refresh()
                        activity.inkNotice(if (result.isSuccess) {
                            if (approve) "Request approved." else "Request declined."
                        } else "Couldn’t update this request.", DialogPalette.Home)
                    }
                }
            }.inkShow(DialogPalette.Home)
    }

    private fun showMembershipApplication(club: Club, csrf: String) {
        val field = composerField("Message for the club moderators", 1000, true)
        val feedback = activity.homeText("", 14f, CommunityStyle.muted).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val fields = LinearLayout(activity).apply {
            orientation = VERTICAL
            setPadding(activity.dp(20), 0, activity.dp(20), activity.dp(10))
            addView(activity.homeText("The club’s moderators will review your request.", 15f, CommunityStyle.muted))
            addView(field, LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
            addView(feedback)
        }
        val dialog = AlertDialog.Builder(activity).setTitle("Join ${club.name}").setView(fields)
            .setNegativeButton("Cancel", null).setPositiveButton("Send request", null).inkShow(DialogPalette.Home)
        composerDialog = dialog
        dialog.setOnDismissListener { composerDialog = null }
        val send = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        send.setOnClickListener {
            val message = field.text.toString().trim()
            if (message.isBlank()) {
                field.error = "Write a short message before sending."
                return@setOnClickListener
            }
            val endpoint = CommunityLinks.membership(site).toASCIIString()
            val cookies = cookiesFor(endpoint)
            if (cookies.isNullOrBlank()) {
                dialog.dismiss()
                refresh()
                return@setOnClickListener
            }
            val currentGeneration = generation
            setComposerEnabled(dialog, false, field)
            feedback.text = "Sending request…"
            worker.submit {
                val result = runCatching {
                    val response = loadJson(endpoint, cookies, "id=${club.id}&operation=apply&message=${encode(message)}", csrf)
                    check(response.getBoolean("applicationPending") || response.getBoolean("member"))
                }
                activity.runOnUiThread {
                    if (activity.isDestroyed || activity.isFinishing || !dialog.isShowing) return@runOnUiThread
                    if (currentGeneration != generation) {
                        dialog.dismiss()
                        return@runOnUiThread
                    }
                    result.fold(onSuccess = {
                        dialog.dismiss()
                        if (section == "Discover" && selectedClub == null) {
                            android.widget.Toast.makeText(activity, "Membership request sent", android.widget.Toast.LENGTH_SHORT).show()
                        }
                        refresh()
                    }, onFailure = {
                        if (it is SignInRequired || it is ClubUnavailable) {
                            dialog.dismiss()
                            refresh()
                        } else {
                            setComposerEnabled(dialog, true, field)
                            feedback.text = "Couldn’t confirm the request. Try again."
                        }
                    })
                }
            }
        }
    }

    private fun changeMembership(club: Club, membership: Membership, button: TextView, join: Boolean) {
        button.isEnabled = false
        val endpoint = CommunityLinks.membership(site).toASCIIString()
        val cookies = cookiesFor(endpoint)
        if (cookies.isNullOrBlank()) {
            refresh()
            return
        }
        val currentGeneration = generation
        worker.submit {
            val result = runCatching {
                val form = "id=${club.id}&member=${if (join) 1 else 0}"
                loadJson(endpoint, cookies, form, membership.csrf).getBoolean("member")
            }
            activity.runOnUiThread {
                if (activity.isDestroyed || activity.isFinishing || currentGeneration != generation ||
                    !button.isAttachedToWindow) return@runOnUiThread
                result.fold(onSuccess = { member ->
                    if (member) refresh() else showDirectory()
                }, onFailure = {
                    when (it) {
                        is SignInRequired, is ClubUnavailable -> refresh()
                        else -> {
                            button.isEnabled = true
                            status.text = "Couldn’t update membership. Try again."
                        }
                    }
                })
            }
        }
    }

    private fun showSignIn() {
        status.text = "Sign in to see posts."
        rows.addView(action("Sign in", openWebFeed))
    }

    private fun addReplyResult(post: Post, reply: ReplyMatch) {
        rows.addView(LinearLayout(activity).apply {
            orientation = VERTICAL
            setPadding(activity.dp(14), activity.dp(10), activity.dp(14), 0)
            background = activity.surface(CommunityStyle.surface, 10, CommunityStyle.rule)
            addView(activity.homeText(reply.author, 16f, face = "sans-serif-medium"))
            addView(activity.homeText(reply.text, 15f))
            val discussionTitle = post.title.ifBlank { post.scope ?: "Discussion" }
            addView(activity.homeText(discussionTitle, 13f, CommunityStyle.muted))
            addView(activity.communityIconButton(InkIcon.REPLIES, "Open reply thread") {
                showDiscussion(post, reply.parent)
            })
        }, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
    }

    private fun addPost(post: Post, inDiscussion: Boolean = false, body: DiscussionBody? = null) {
        val card = LinearLayout(activity).apply {
            orientation = VERTICAL
            setPadding(activity.dp(16), activity.dp(12), activity.dp(16), activity.dp(8))
            background = activity.surface(CommunityStyle.surface, 14, CommunityStyle.rule)
            var currentPost = post
            val reportStatus = activity.homeText("", 13f, CommunityStyle.muted).apply {
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                if (post.reported && section == "ForYou" && !inDiscussion) text = "Reported"
            }
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(LinearLayout(activity).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    if (!post.scope.isNullOrBlank()) {
                        addView(avatarView(post.clubAvatarUrl, post.scope, 24, isClub = true),
                            LayoutParams(activity.dp(24), activity.dp(24)).apply { marginEnd = activity.dp(6) })
                        addView(activity.homeText("c/${post.scope}", 13f, CommunityStyle.accent, "sans-serif-medium").apply {
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        })
                        addView(activity.homeText(" · ", 13f, CommunityStyle.muted))
                    }
                    addView(avatarView(post.authorAvatarUrl ?: post.authorProfile?.avatarUrl, post.author, 20, isClub = false),
                        LayoutParams(activity.dp(20), activity.dp(20)).apply { marginEnd = activity.dp(5) })
                    addView(authorName("u/${post.author}", 13f, post.authorProfile))
                }, LayoutParams(0, -2, 1f))
                if (section == "ForYou" && !inDiscussion && post.reportCsrf.isNotBlank()) {
                    val more = activity.communityIconButton(InkIcon.MORE, "Recommendation options") {}
                    more.setOnClickListener {
                        android.widget.PopupMenu(activity, more).apply {
                            menu.add("Hide this post").setOnMenuItemClickListener {
                                updateRecommendation(more, RecommendationPreference(post.id, post.reportCsrf, "post"), true)
                                true
                            }
                            post.recommendationClubId?.let { clubId ->
                                menu.add("Mute club").setOnMenuItemClickListener {
                                    updateRecommendation(more, RecommendationPreference(clubId, post.reportCsrf, "club"), true)
                                    true
                                }
                            }
                            if (post.reportReasons.isNotEmpty() && !post.reported) {
                                menu.add("Report").setOnMenuItemClickListener {
                                    showReport(post, reportStatus)
                                    true
                                }
                            }
                        }.show()
                    }
                    addView(more)
                } else if (post.reportReasons.isNotEmpty() && post.reportCsrf.isNotBlank()) {
                    val report = action(if (post.reported) "Reported" else "Report") {}
                    report.isEnabled = !post.reported
                    report.setOnClickListener { showReport(post, report) }
                    addView(report, LayoutParams(-2, -2))
                }
            })
            if (section == "ForYou" && !inDiscussion) addView(reportStatus, LayoutParams(-1, -2))
            val audience = if (body?.membersOnly ?: post.membersOnly) {
                if ((selectedPerson == null && selectedClub != null) || post.scope != null) "Club members" else "Limited audience"
            } else if (inDiscussion) "Public post" else null
            val context = (listOfNotNull(audience) +
                post.labels.takeIf { post.topicLabels.isEmpty() }.orEmpty()).joinToString(" · ")
            if (context.isNotEmpty()) addView(activity.homeText(context, 13f, CommunityStyle.accent))
            if (post.topicLabels.isNotEmpty()) addView(LinearLayout(activity).apply {
                for (topic in post.topicLabels) {
                    addView(action(topic.name) {
                        postSearchTopic = topic
                        postSearchTerm = ""
                        showPostSearch()
                    }.apply {
                        contentDescription = "Browse topic, ${topic.name}"
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }, LayoutParams(0, -2, 1f))
                }
            })
            if (!inDiscussion && post.recommendationReason.isNotBlank()) {
                addView(activity.homeText(post.recommendationReason, 13f, CommunityStyle.muted))
            }
            if (post.spoiler && !inDiscussion) {
                addView(activity.homeText("Contains spoilers", 14f, CommunityStyle.muted))
            }
            val title = body?.title ?: post.title
            if (title.isNotBlank()) addView(activity.homeText(title, 19f, face = ReaderStyle.preset.headingFace).apply {
                if (!inDiscussion && !post.spoiler) {
                    isFocusable = true
                    setOnClickListener { showDiscussion(currentPost) }
                }
            },
                LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
            val text = body?.text ?: post.text
            if (text.isNotBlank()) addView(activity.homeText("", 16f, CommunityStyle.ink).apply {
                this.text = formatMentions(text)
                if (body == null) maxLines = 8
            },
                LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
            post.imageUrl?.let { imgPath ->
                val imageView = android.widget.ImageView(activity).apply {
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    background = activity.surface(CommunityStyle.surfaceAlt, 12)
                    clipToOutline = true
                    outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(v: View, outline: android.graphics.Outline) {
                            outline.setRoundRect(0, 0, v.width, v.height, activity.dp(12).toFloat())
                        }
                    }
                    contentDescription = "Post image attachment"
                }
                addView(imageView, LayoutParams(-1, activity.dp(190)).apply { topMargin = activity.dp(10) })
                val resolved = runCatching { site.resolve(imgPath).toASCIIString() }.getOrNull()
                if (resolved != null) {
                    val cached = CommunityImageCache.getMemoryCached(resolved)
                    if (cached != null) {
                        imageView.setImageBitmap(cached)
                        imageView.setOnClickListener { showImageLightbox(cached, post.title) }
                    } else {
                        val token = generation
                        CommunityImageCache.load(activity, resolved) { bmp ->
                            if (token == generation && !activity.isDestroyed && !activity.isFinishing) {
                                imageView.setImageBitmap(bmp)
                                imageView.setOnClickListener { showImageLightbox(bmp, post.title) }
                            }
                        }
                    }
                }
            }
            post.poll?.let { initialPoll ->
                val pollBox = LinearLayout(activity).apply {
                    orientation = VERTICAL
                    setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
                    background = activity.surface(CommunityStyle.surfaceAlt, 12, CommunityStyle.rule)
                }
                var currentPoll = initialPoll
                fun renderPoll() {
                    pollBox.removeAllViews()
                    val totalVotes = currentPoll.options.sumOf { it.votes }.coerceAtLeast(1)
                    pollBox.addView(activity.homeText("📊 ${currentPoll.question}", 14f, CommunityStyle.ink, "sans-serif-medium"),
                        LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
                    currentPoll.options.forEach { opt ->
                        val picked = currentPoll.myVote == opt.id
                        val pct = (opt.votes * 100) / totalVotes
                        val row = LinearLayout(activity).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(activity.dp(12), activity.dp(8), activity.dp(12), activity.dp(8))
                            background = activity.surface(
                                if (picked) CommunityStyle.surface else CommunityStyle.background,
                                10,
                                if (picked) CommunityStyle.accent else CommunityStyle.rule,
                            )
                            addView(activity.homeText((if (picked) "✓ " else "") + opt.label, 14f,
                                if (picked) CommunityStyle.accent else CommunityStyle.ink, "sans-serif-medium"),
                                LayoutParams(0, -2, 1f))
                            addView(activity.homeText("$pct% (${opt.votes})", 13f,
                                if (picked) CommunityStyle.accent else CommunityStyle.muted, "sans-serif-medium"))
                            setOnClickListener {
                                val prev = currentPoll.myVote
                                val updatedOpts = currentPoll.options.map { o ->
                                    when {
                                        o.id == prev && prev == opt.id -> o.copy(votes = (o.votes - 1).coerceAtLeast(0))
                                        o.id == prev -> o.copy(votes = (o.votes - 1).coerceAtLeast(0))
                                        o.id == opt.id -> o.copy(votes = o.votes + 1)
                                        else -> o
                                    }
                                }
                                currentPoll = currentPoll.copy(options = updatedOpts, myVote = if (prev == opt.id) 0 else opt.id)
                                renderPoll()
                                if (prev != opt.id) runCatching { InkRewardsEngine.recordEvent(activity, "community", 15) }
                                val ep = CommunityLinks.poll(site).toASCIIString()
                                val cookies = cookiesFor(ep).orEmpty()
                                worker.submit {
                                    runCatching { loadJson(ep, cookies, "id=${post.id}&option=${opt.id}", post.reportCsrf) }
                                }
                            }
                        }
                        pollBox.addView(row, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(6) })
                    }
                    pollBox.addView(activity.homeText("$totalVotes total votes · Tap an option to vote", 12f, CommunityStyle.muted))
                }
                renderPoll()
                addView(pollBox, LayoutParams(-1, -2).apply { topMargin = activity.dp(10) })
            }
            post.buddyRead?.let { initialBuddy ->
                val box = LinearLayout(activity).apply {
                    orientation = VERTICAL
                    setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
                    background = activity.surface(CommunityStyle.surfaceAlt, 12, CommunityStyle.rule)
                }
                var br = initialBuddy
                fun syncBuddy(form: String) {
                    val ep = CommunityLinks.buddyRead(site).toASCIIString()
                    val cookies = cookiesFor(ep).orEmpty()
                    worker.submit { runCatching { loadJson(ep, cookies, form, post.reportCsrf) } }
                }
                fun renderBuddy() {
                    box.removeAllViews()
                    box.addView(activity.homeText("📖 Buddy Read · ${br.bookTitle}", 14f, CommunityStyle.accent, "sans-serif-medium"))
                    box.addView(activity.homeText("Goal: Ch ${br.targetChapter}/${br.totalChapters}  ·  👥 ${br.participants} readers",
                        13f, CommunityStyle.muted), LayoutParams(-1, -2).apply { topMargin = activity.dp(2); bottomMargin = activity.dp(8) })
                    val bar = android.widget.ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = br.totalChapters
                        progress = br.myChapter
                        progressTintList = android.content.res.ColorStateList.valueOf(CommunityStyle.accent)
                    }
                    box.addView(bar, LayoutParams(-1, activity.dp(8)).apply { bottomMargin = activity.dp(8) })
                    val controls = LinearLayout(activity).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        val joinBtn = action(if (br.joined) "✓ Joined" else "Join") {
                            val nextJoin = !br.joined
                            br = br.copy(joined = nextJoin, participants = (br.participants + if (nextJoin) 1 else -1).coerceAtLeast(0))
                            renderBuddy()
                            if (nextJoin) runCatching { InkRewardsEngine.recordEvent(activity, "community", 20) }
                            syncBuddy("id=${post.id}&join=${if (nextJoin) 1 else 0}")
                        }.apply {
                            minHeight = activity.dp(34)
                            setPadding(activity.dp(10), 0, activity.dp(10), 0)
                            background = activity.pressable(if (br.joined) CommunityStyle.accent else CommunityStyle.surface, 16)
                            setTextColor(if (br.joined) CommunityStyle.onAccent else CommunityStyle.ink)
                        }
                        addView(joinBtn, LayoutParams(-2, activity.dp(34)).apply { marginEnd = activity.dp(8) })
                        if (br.joined) {
                            addView(activity.homeText("Your progress: Ch ${br.myChapter}", 13f, CommunityStyle.ink, "sans-serif-medium"),
                                LayoutParams(0, -2, 1f))
                            val minus = action("−") {
                                if (br.myChapter > 0) {
                                    br = br.copy(myChapter = br.myChapter - 1)
                                    renderBuddy()
                                    syncBuddy("id=${post.id}&chapter=${br.myChapter}")
                                }
                            }.apply {
                                minHeight = activity.dp(34)
                                background = activity.pressable(CommunityStyle.surface, 16)
                                setTextColor(CommunityStyle.ink)
                            }
                            val plus = action("+1 Ch") {
                                if (br.myChapter < br.totalChapters) {
                                    br = br.copy(myChapter = br.myChapter + 1)
                                    renderBuddy()
                                    runCatching { InkRewardsEngine.recordEvent(activity, "community", 15) }
                                    syncBuddy("id=${post.id}&chapter=${br.myChapter}")
                                }
                            }.apply {
                                minHeight = activity.dp(34)
                                background = activity.pressable(CommunityStyle.accent, 16)
                                setTextColor(CommunityStyle.onAccent)
                            }
                            addView(minus, LayoutParams(activity.dp(38), activity.dp(34)).apply { marginEnd = activity.dp(6) })
                            addView(plus, LayoutParams(-2, activity.dp(34)))
                        }
                    }
                    box.addView(controls, LayoutParams(-1, -2))
                    if (br.milestoneNote.isNotBlank()) {
                        val unlocked = br.joined && br.myChapter >= br.targetChapter
                        val noteText = if (unlocked) "🔓 ${br.milestoneNote}"
                            else "🔒 Reach Ch ${br.targetChapter} to unlock spoiler-safe milestone notes"
                        box.addView(activity.homeText(noteText, 13f, if (unlocked) CommunityStyle.ink else CommunityStyle.muted).apply {
                            setPadding(activity.dp(10), activity.dp(8), activity.dp(10), activity.dp(8))
                            background = activity.surface(CommunityStyle.background, 10, CommunityStyle.rule)
                        }, LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
                    }
                    if (br.chapterNotes.isNotEmpty() || br.joined) {
                        val notesHead = LinearLayout(activity).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            addView(activity.homeText("Spoiler-Locked Chapter Notes (${br.chapterNotes.size})", 12f, CommunityStyle.muted, "sans-serif-medium"),
                                LayoutParams(0, -2, 1f))
                            if (br.joined) {
                                addView(action("+ Add Ch ${br.myChapter.coerceAtLeast(1)} note") {
                                    val input = EditText(activity).apply {
                                        hint = "Share a spoiler-safe note for Chapter ${br.myChapter.coerceAtLeast(1)}…"
                                        setTextColor(CommunityStyle.ink)
                                        setHintTextColor(CommunityStyle.muted)
                                        minLines = 3
                                    }
                                    val wrap = LinearLayout(activity).apply {
                                        setPadding(activity.dp(18), activity.dp(8), activity.dp(18), activity.dp(4))
                                        addView(input, LayoutParams(-1, -2))
                                    }
                                    AlertDialog.Builder(activity)
                                        .setTitle("Ch ${br.myChapter.coerceAtLeast(1)} Note · ${br.bookTitle}")
                                        .setView(wrap)
                                        .setNegativeButton("Cancel", null)
                                        .setPositiveButton("Post (+20 XP)") { _, _ ->
                                            val text = input.text?.toString()?.trim().orEmpty()
                                            if (text.isNotEmpty()) {
                                                val ch = br.myChapter.coerceAtLeast(1)
                                                br = br.copy(chapterNotes = listOf(BuddyChapterNote(ch, "You", text)) + br.chapterNotes)
                                                renderBuddy()
                                                runCatching { InkRewardsEngine.recordEvent(activity, "community", 20) }
                                                syncBuddy("id=${post.id}&chapter=$ch&note=${encode(text)}")
                                            }
                                        }
                                        .inkShow(DialogPalette.Home)
                                }.apply {
                                    minHeight = activity.dp(30)
                                    textSize = 12f
                                    setPadding(activity.dp(8), 0, activity.dp(8), 0)
                                    background = activity.pressable(CommunityStyle.surface, 12)
                                })
                            }
                        }
                        box.addView(notesHead, LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
                        br.chapterNotes.take(4).forEach { cn ->
                            val unlocked = br.joined && br.myChapter >= cn.chapter
                            val line = if (unlocked) "🔓 Ch ${cn.chapter} · ${cn.author}: ${cn.text}"
                            else "🔒 Ch ${cn.chapter} note by ${cn.author} — advance to Ch ${cn.chapter} to reveal"
                            box.addView(activity.homeText(line, 12.5f, if (unlocked) CommunityStyle.ink else CommunityStyle.muted).apply {
                                setPadding(activity.dp(9), activity.dp(6), activity.dp(9), activity.dp(6))
                                background = activity.surface(CommunityStyle.background, 8, CommunityStyle.rule)
                            }, LayoutParams(-1, -2).apply { topMargin = activity.dp(4) })
                        }
                    }
                }
                renderBuddy()
                addView(box, LayoutParams(-1, -2).apply { topMargin = activity.dp(10) })
            }
            post.videoUrl?.let { vidUrl ->
                val videoCard = LinearLayout(activity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
                    background = activity.pressable(CommunityStyle.surfaceAlt, 10)
                    addView(activity.homeText("▶", 16f, CommunityStyle.accent, "sans-serif-medium").apply {
                        setPadding(0, 0, activity.dp(10), 0)
                    })
                    addView(activity.homeText(post.videoTitle ?: "Watch video clip", 14f, CommunityStyle.ink, "sans-serif-medium"),
                        LayoutParams(0, -2, 1f))
                    setOnClickListener {
                        runCatching {
                            activity.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(vidUrl)))
                        }
                    }
                }
                addView(videoCard, LayoutParams(-1, -2).apply { topMargin = activity.dp(10) })
            }
            if (post.emojis.isNotEmpty() || inDiscussion) {
                val emojiRow = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
                val counts = post.emojis.toMutableMap()
                val mine = post.myEmojis.toMutableSet()
                val palette = listOf("🔥", "❤️", "😂", "🤯", "👏")
                fun renderEmojis() {
                    emojiRow.removeAllViews()
                    palette.forEach { emoji ->
                        val count = counts[emoji] ?: 0
                        val active = emoji in mine
                        val pill = activity.homeText(if (count > 0) "$emoji $count" else emoji, 13f,
                            if (active) CommunityStyle.accent else CommunityStyle.muted, "sans-serif-medium").apply {
                            gravity = Gravity.CENTER
                            setPadding(activity.dp(10), activity.dp(5), activity.dp(10), activity.dp(5))
                            background = activity.surface(
                                if (active) CommunityStyle.surfaceAlt else CommunityStyle.background,
                                16,
                                if (active) CommunityStyle.accent else CommunityStyle.rule,
                            )
                            setOnClickListener {
                                val wasActive = emoji in mine
                                if (wasActive) {
                                    mine.remove(emoji)
                                    counts[emoji] = (counts[emoji] ?: 1) - 1
                                } else {
                                    mine.add(emoji)
                                    counts[emoji] = (counts[emoji] ?: 0) + 1
                                }
                                renderEmojis()
                                if (!wasActive) runCatching { InkRewardsEngine.recordEvent(activity, "community", 10) }
                                val ep = CommunityLinks.emoji(site).toASCIIString()
                                val cookies = cookiesFor(ep).orEmpty()
                                worker.submit {
                                    runCatching {
                                        loadJson(ep, cookies, "id=${post.id}&emoji=${encode(emoji)}", post.reportCsrf)
                                    }
                                }
                            }
                        }
                        emojiRow.addView(pill, LayoutParams(-2, -2).apply { marginEnd = activity.dp(6) })
                    }
                }
                renderEmojis()
                addView(emojiRow, LayoutParams(-1, -2).apply { topMargin = activity.dp(10) })
            }
            addView(View(activity).apply { setBackgroundColor(CommunityStyle.rule) },
                LayoutParams(-1, activity.dp(1)).apply { topMargin = activity.dp(12); bottomMargin = activity.dp(4) })
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                if (post.csrf.isNotBlank()) {
                    val up = action("") {}
                    val down = activity.communityIconButton(InkIcon.DOWNVOTE, "Downvote") {}
                    addView(up, LayoutParams(-2, activity.dp(40)).apply { marginEnd = activity.dp(4) })
                    if (post.reaction.supportsDownvote) addView(down, LayoutParams(activity.dp(40), activity.dp(40)).apply { marginEnd = activity.dp(12) })
                    bindReaction(up, down, post, post.reaction) { reaction ->
                        currentPost = currentPost.copy(reaction = reaction)
                        if (inDiscussion) discussion = currentPost
                    }
                }
                post.saved?.let { saved ->
                    val bookmark = activity.communityIconButton(InkIcon.SAVE, "Save discussion") {}
                    bindBookmark(bookmark, post, saved) { value ->
                        currentPost = currentPost.copy(saved = value)
                        if (inDiscussion) discussion = currentPost
                    }
                    addView(bookmark, LayoutParams(activity.dp(40), activity.dp(40)).apply { marginEnd = activity.dp(12) })
                }
                if (inDiscussion) {
                    addView(activity.communityIconButton(InkIcon.SHARE, "Share link") { activity.previewCommunityLink(post.url) },
                        LayoutParams(activity.dp(40), activity.dp(40)))
                } else if (post.spoiler) {
                    addView(action("Reveal discussion") { showDiscussion(currentPost) })
                } else {
                    val replyLabel = if (post.repliesCount > 0) "💬 ${post.repliesCount}" else "💬 Reply"
                    addView(action(replyLabel) { showDiscussion(currentPost) }.apply {
                        minHeight = activity.dp(36)
                        setPadding(activity.dp(10), 0, activity.dp(10), 0)
                        background = activity.pressable(CommunityStyle.surfaceAlt, 18)
                        setTextColor(CommunityStyle.ink)
                    }, LayoutParams(-2, activity.dp(36)))
                }
            })
            body?.attachments?.forEach { attachment ->
                addView(action("Save ${attachment.name}") {
                    saveAttachment(post.id, attachment.id, attachment.name)
                }, LayoutParams(-1, -2))
            }
            if (inDiscussion) addView(action(if (body == null || body.truncated) "Full post and attachments"
                else "Open original post") { openClub(post.url) },
                    LayoutParams(-2, -2))
        }
        rows.addView(card, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
    }

    private fun showImageLightbox(bitmap: android.graphics.Bitmap, caption: String) {
        val preview = android.widget.ImageView(activity).apply {
            setImageBitmap(bitmap)
            adjustViewBounds = true
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        }
        val box = LinearLayout(activity).apply {
            orientation = VERTICAL
            setPadding(activity.dp(12), activity.dp(12), activity.dp(12), activity.dp(8))
            addView(preview, LayoutParams(-1, -2))
            if (caption.isNotBlank()) {
                addView(activity.homeText(caption, 14f, CommunityStyle.muted),
                    LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
            }
        }
        AlertDialog.Builder(activity)
            .setView(box)
            .setPositiveButton("Close", null)
            .inkShow(DialogPalette.Home)
    }

    private fun showDiscussion(post: Post, parent: Long? = null) {
        discussion = post
        threadParent = parent
        searchBar.visibility = View.GONE
        clubHeader.visibility = View.VISIBLE
        clubHeader.removeAllViews()
        clubHeader.addView(action(if (parent != null) "‹  Discussion" else if (selectedPerson != null) "‹  Profile"
            else if (section == "Inbox") "‹  Inbox" else if (section == "ForYou") "‹  For You" else if (section == "Saved") "‹  Saved" else if (section == "PostSearch") "‹  Search results" else if (isFeed) "‹  Following" else "‹  Club posts") { backToDirectory() })
        clubHeader.addView(activity.homeText(if (parent == null) "Discussion" else "Reply thread", 30f, face = ReaderStyle.preset.headingFace).apply {
            isAccessibilityHeading = true
        })
        clubHeader.addView(LinearLayout(activity).apply {
            for ((label, best) in listOf("New" to false, "Best" to true)) {
                addView(action(label) {
                    if (bestReplies != best) {
                        bestReplies = best
                        showDiscussion(post, parent)
                    }
                }.apply {
                    isSelected = bestReplies == best
                    contentDescription = "$label replies"
                    if (isSelected) {
                        background = activity.pressable(CommunityStyle.accent, 8)
                        setTextColor(CommunityStyle.onAccent)
                    }
                }, LayoutParams(0, -2, 1f))
            }
        })
        refresh()
    }

    private fun discussionAddress(post: Post): String {
        val route = CommunityLinks.discussion(site).toASCIIString()
        return route + (if ('?' in route) "&" else "?") + "id=${post.id}" +
            threadParent?.let { "&parent=$it" }.orEmpty()
    }

    private fun requestDiscussion(post: Post, before: Long? = null, beforeLikes: Int? = null) {
        val token = ++generation
        pending?.cancel(true)
        status.text = "Loading replies…"
        val best = bestReplies
        val endpoint = discussionAddress(post) + (if (best) "&sort=best" else "") +
            before?.let { "&before=$it" }.orEmpty() + beforeLikes?.let { "&beforeLikes=$it" }.orEmpty()
        val cookies = cookiesFor(endpoint)
        if (cookies.isNullOrBlank()) {
            showSignIn()
            return
        }
        pending = worker.submit {
            val result = runCatching {
                val json = loadJson(endpoint, cookies)
                val items = json.getJSONArray("comments")
                check(items.length() <= 20)
                fun parseReply(row: org.json.JSONObject) =
                    Reply(row.optLong("id"), row.getString("author"), row.getString("text"),
                        row.optJSONArray("reportReasons")?.let { choices ->
                            List(choices.length()) {
                                val reason = choices.getJSONObject(it)
                                ReportReason(reason.getInt("id"), reason.getString("label"))
                            }
                        }.orEmpty(), row.optBoolean("reported"), parseAuthorProfile(row),
                        parseReaction(row).takeIf { row.optBoolean("canLike") })
                val replies = List(items.length()) { parseReply(items.getJSONObject(it)) }
                val body = json.optJSONObject("post")?.let {
                    val attachments = it.optJSONArray("attachments")
                    val files = List(attachments?.length()?.coerceAtMost(20) ?: 0) { index ->
                        val file = requireNotNull(attachments).getJSONObject(index)
                        PostAttachment(file.getLong("id"), file.getString("name"))
                    }.filter { file -> file.id > 0 && file.name.isNotBlank() }
                    DiscussionBody(it.getString("title"), it.getString("text"), it.getBoolean("truncated"),
                        it.getBoolean("membersOnly"), files)
                }
                val nextLikes = json.optInt("nextLikes", -1).takeIf { it >= 0 }
                val next = json.optLong("next").takeIf { it > 0L &&
                    if (best) nextLikes != null && (nextLikes != beforeLikes || it != before)
                    else before == null || it < before }
                DiscussionPage(body, json.optJSONObject("parent")?.let(::parseReply), replies, next, nextLikes,
                    json.optString("csrf").takeUnless { json.isNull("csrf") }.orEmpty(),
                    json.optString("reportCsrf").takeUnless { json.isNull("reportCsrf") }.orEmpty(),
                    json.optBoolean("watching"), json.optString("watchCsrf").takeUnless { json.isNull("watchCsrf") }.orEmpty(),
                    json.optString("replyVoteCsrf").takeUnless { json.isNull("replyVoteCsrf") }.orEmpty())
            }
            activity.runOnUiThread {
                if (token != generation || activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                result.fold(onSuccess = { page ->
                    status.text = ""
                    if (before == null) {
                        visibleReplyIds.clear()
                        if (page.parent == null) {
                            addPost(post, inDiscussion = true, body = page.body)
                            if (page.watchCsrf.isNotBlank()) {
                                val watch = action("") {}
                                bindWatch(watch, post.id, page.watchCsrf, page.watching)
                                rows.addView(watch, LayoutParams(-2, -2))
                            }
                        } else addReplyCard(post, page.parent, page.reportCsrf, page.replyVoteCsrf)
                        rows.addView(activity.homeText("Replies", 21f, face = ReaderStyle.preset.headingFace).apply {
                            isAccessibilityHeading = true
                        })
                        if (page.csrf.isNotBlank()) rows.addView(action("Write reply") { showReply(post, page.csrf) })
                        if (page.replies.isEmpty() && page.next == null) rows.addView(
                            activity.homeText("No replies yet.", 15f, CommunityStyle.muted))
                    }
                    page.replies.filter { visibleReplyIds.add(it.id) }.forEach { reply ->
                        val openThread: (() -> Unit)? = if (threadParent == null && reply.id > 0L) {
                            { showDiscussion(post, reply.id) }
                        } else null
                        addReplyCard(post, reply, page.reportCsrf, page.replyVoteCsrf, openThread)
                    }
                    page.next?.let { next ->
                        val older = action(if (best) "More replies" else "Load older replies") { }
                        older.setOnClickListener {
                            rows.removeView(older)
                            requestDiscussion(post, next, page.nextLikes)
                        }
                        rows.addView(older)
                    }
                }, onFailure = {
                    clear()
                    if (it is SignInRequired) showSignIn()
                    else if (it is ClubUnavailable) status.text = "This discussion is unavailable."
                    else {
                        status.text = "Couldn’t load replies."
                        rows.addView(action("Try again", ::refresh))
                        rows.addView(action("Open full discussion") { openClub(post.url) })
                    }
                })
            }
        }
    }

    private fun bindWatch(button: TextView, postId: Long, csrf: String, watching: Boolean) {
        button.text = if (watching) "Watching · Stop" else "Watch discussion"
        button.contentDescription = if (watching) "Stop watching this discussion" else "Watch this discussion for replies"
        button.isSelected = watching
        button.isEnabled = true
        button.setOnClickListener {
            button.isEnabled = false
            val endpoint = CommunityLinks.watch(site).toASCIIString()
            val cookies = cookiesFor(endpoint)
            if (cookies.isNullOrBlank()) {
                refresh()
                return@setOnClickListener
            }
            val token = generation
            worker.submit {
                val result = runCatching {
                    loadJson(endpoint, cookies, "id=$postId&watch=${if (watching) 0 else 1}", csrf).getBoolean("watching")
                }
                activity.runOnUiThread {
                    if (token != generation || activity.isDestroyed || activity.isFinishing || !button.isAttachedToWindow) {
                        return@runOnUiThread
                    }
                    result.fold(onSuccess = { updated ->
                        bindWatch(button, postId, csrf, updated)
                        button.announceForAccessibility(if (updated) "Watching discussion" else "Stopped watching")
                    }, onFailure = {
                        if (it is SignInRequired || it is ClubUnavailable) refresh()
                        else {
                            bindWatch(button, postId, csrf, watching)
                            status.text = "Couldn’t update discussion notifications."
                        }
                    })
                }
            }
        }
    }

    private fun addReplyCard(post: Post, reply: Reply, csrf: String, voteCsrf: String, openThread: (() -> Unit)? = null) {
        rows.addView(LinearLayout(activity).apply {
            orientation = VERTICAL
            setPadding(activity.dp(14), activity.dp(12), activity.dp(14), activity.dp(12))
            background = activity.surface(CommunityStyle.surface, 12, CommunityStyle.rule)
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(avatarView(reply.authorProfile?.avatarUrl, reply.author, 28, isClub = false),
                    LayoutParams(activity.dp(28), activity.dp(28)).apply { marginEnd = activity.dp(8) })
                addView(authorName("u/${reply.author}", 14f, reply.authorProfile))
            })
            addView(activity.homeText("", 15f, CommunityStyle.ink).apply {
                text = formatMentions(reply.text)
            }, LayoutParams(-1, -2).apply { topMargin = activity.dp(4); bottomMargin = activity.dp(6) })
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                reply.reaction?.takeIf { voteCsrf.isNotBlank() }?.let { reaction ->
                    val up = action("") {}
                    bindReaction(up, null, post.copy(csrf = voteCsrf), reaction, reply.id) {}
                    addView(up, LayoutParams(-2, -2).apply { marginEnd = activity.dp(8) })
                }
                val handle = reply.author.lowercase().replace(" ", "_")
                if (csrf.isNotBlank()) {
                    addView(action("@ Reply") {
                        showReply(post, csrf, "@$handle ")
                    }.apply {
                        minHeight = activity.dp(34)
                        setPadding(activity.dp(10), 0, activity.dp(10), 0)
                        background = activity.pressable(CommunityStyle.surfaceAlt, 16)
                        setTextColor(CommunityStyle.accent)
                    }, LayoutParams(-2, activity.dp(34)).apply { marginEnd = activity.dp(8) })
                }
                if (openThread != null) addView(activity.communityIconButton(InkIcon.REPLIES,
                    "Open reply thread by ${reply.author}", openThread))
                if (reply.id > 0 && csrf.isNotBlank() && reply.reportReasons.isNotEmpty()) {
                    val button = action(if (reply.reported) "Reported" else "Report reply") {}
                    button.isEnabled = !reply.reported
                    button.setOnClickListener { showReport(post, button, reply, csrf) }
                    addView(button, LayoutParams(-2, -2))
                }
            })
        }, LayoutParams(-1, -2).apply { topMargin = activity.dp(10) })
    }

    private fun showReply(post: Post, csrf: String, prefill: String = "") {
        val field = composerField("Write your reply (use @name to mention)", 2000, true).apply {
            if (prefill.isNotEmpty()) {
                setText(prefill)
                setSelection(prefill.length)
            }
        }
        val feedback = activity.homeText("", 14f, CommunityStyle.muted).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val mentionRow = android.widget.HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(LinearLayout(activity).apply {
                for (handle in listOf("@maya_lin", "@devon_b", "@sora_t", "@elena_v", "@marcus_c")) {
                    addView(activity.homeText(handle, 13f, CommunityStyle.accent, "sans-serif-medium").apply {
                        setPadding(activity.dp(10), activity.dp(6), activity.dp(10), activity.dp(6))
                        background = activity.pressable(CommunityStyle.surfaceAlt, 14)
                        setOnClickListener {
                            field.append("$handle ")
                            field.setSelection(field.text.length)
                        }
                    }, LayoutParams(-2, -2).apply { marginEnd = activity.dp(6) })
                }
            })
        }
        val emojiRow = android.widget.HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(LinearLayout(activity).apply {
                for (emoji in listOf("🔥", "❤️", "😂", "🤯", "👏", "🚀", "📚", "🎧")) {
                    addView(activity.homeText(emoji, 18f).apply {
                        setPadding(activity.dp(10), activity.dp(4), activity.dp(10), activity.dp(4))
                        background = activity.pressable(CommunityStyle.surfaceAlt, 14)
                        setOnClickListener {
                            field.append(emoji)
                            field.setSelection(field.text.length)
                        }
                    }, LayoutParams(-2, -2).apply { marginEnd = activity.dp(6) })
                }
            })
        }
        val fields = LinearLayout(activity).apply {
            orientation = VERTICAL
            setPadding(activity.dp(20), 0, activity.dp(20), activity.dp(10))
            addView(activity.homeText("Tag a member or add an emoji:", 13f, CommunityStyle.muted))
            addView(mentionRow, LayoutParams(-1, -2).apply { topMargin = activity.dp(6) })
            addView(emojiRow, LayoutParams(-1, -2).apply { topMargin = activity.dp(6) })
            addView(field, LayoutParams(-1, -2).apply { topMargin = activity.dp(10) })
            addView(feedback)
        }
        val dialog = AlertDialog.Builder(activity).setTitle("Write reply").setView(fields)
            .setNegativeButton("Cancel", null).setPositiveButton("Send", null).inkShow(DialogPalette.Home)
        composerDialog = dialog
        dialog.setOnDismissListener { composerDialog = null }
        var attempted: String? = null
        var requestId = UUID.randomUUID().toString()
        val send = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        send.setOnClickListener {
            val message = field.text.toString().trim()
            if (message.isBlank()) {
                field.error = "Write a reply before sending."
                return@setOnClickListener
            }
            if (attempted != null && attempted != message) requestId = UUID.randomUUID().toString()
            attempted = message
            val endpoint = discussionAddress(post)
            val cookies = cookiesFor(endpoint)
            if (cookies.isNullOrBlank()) {
                feedback.text = "Sign in again before sending a reply."
                return@setOnClickListener
            }
            val form = "requestId=$requestId&text=${encode(message)}"
            setComposerEnabled(dialog, false, field)
            feedback.text = "Sending…"
            worker.submit {
                val result = runCatching { loadJson(endpoint, cookies, form, csrf).getLong("id") }
                activity.runOnUiThread {
                    if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    result.fold(onSuccess = {
                        runCatching { InkRewardsEngine.recordEvent(activity, "community", 25) }
                        dialog.dismiss()
                        refresh()
                    }, onFailure = {
                        setComposerEnabled(dialog, true, field)
                        if (it is SignInRequired || it is ClubUnavailable) {
                            send.isEnabled = false
                            feedback.text = "You can no longer reply to this post."
                            refresh()
                        } else if (it !is CommunityResponseException || it.code >= 500) {
                            field.isEnabled = false
                            send.text = "Retry send"
                            feedback.text = "Couldn’t confirm the reply. Retry to send the same request."
                        } else {
                            feedback.text = "Couldn’t send the reply. Check the text and try again."
                        }
                    })
                }
            }
        }
    }

    private fun showReport(post: Post, button: TextView, reply: Reply? = null, csrf: String = post.reportCsrf) {
        val reasons = reply?.reportReasons ?: post.reportReasons
        var selected = -1
        val dialog = AlertDialog.Builder(activity).setTitle(if (reply == null) "Report post" else "Report reply")
            .setSingleChoiceItems(reasons.map(ReportReason::label).toTypedArray(), -1) { picker, index ->
                selected = index
                (picker as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
            }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Send report", null)
            .inkShow(DialogPalette.Home)
        val send = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        send.isEnabled = false
        send.setOnClickListener {
            val reason = reasons.getOrNull(selected) ?: return@setOnClickListener
            val endpoint = CommunityLinks.reports(site).toASCIIString()
            val cookies = cookiesFor(endpoint)
            if (cookies.isNullOrBlank()) {
                dialog.dismiss()
                refresh()
                return@setOnClickListener
            }
            setComposerEnabled(dialog, false, dialog.listView)
            val currentGeneration = generation
            worker.submit {
                val result = runCatching {
                    val target = reply?.let { "&comment=${it.id}" }.orEmpty()
                    check(loadJson(endpoint, cookies, "id=${post.id}&reason=${reason.id}$target", csrf)
                        .getBoolean("received"))
                }
                activity.runOnUiThread {
                    if (!dialog.isShowing || activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                    dialog.dismiss()
                    if (currentGeneration != generation || !button.isAttachedToWindow) return@runOnUiThread
                    result.fold(onSuccess = {
                        button.text = "Reported"
                        button.isEnabled = false
                    }, onFailure = {
                        if (it is SignInRequired || it is ClubUnavailable) refresh()
                        activity.inkNotice("Couldn’t send the report.", DialogPalette.Home)
                    })
                }
            }
        }
    }

    private fun updateRecommendation(button: View, preference: RecommendationPreference, hide: Boolean) {
        button.isEnabled = false
        val endpoint = CommunityLinks.forYou(site).toASCIIString()
        val cookies = cookiesFor(endpoint)
        if (cookies.isNullOrBlank()) {
            refresh()
            return
        }
        val token = generation
        worker.submit {
            val result = runCatching {
                loadJson(endpoint, cookies, "id=${preference.id}&kind=${preference.kind}&hidden=${if (hide) 1 else 0}",
                    preference.csrf).getBoolean("hidden")
            }
            activity.runOnUiThread {
                if (token != generation || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                result.fold(onSuccess = { hidden ->
                    hiddenRecommendation = if (hidden) preference else null
                    refresh()
                }, onFailure = {
                    button.isEnabled = true
                    status.text = "Couldn’t update this recommendation. Try again."
                })
            }
        }
    }

    private fun bindBookmark(button: android.widget.ImageButton, post: Post, saved: Boolean, onChanged: (Boolean) -> Unit) {
        val label = if (saved) "Remove from saved" else "Save discussion"
        button.contentDescription = label
        button.tooltipText = label
        button.isSelected = saved
        button.isEnabled = post.reportCsrf.isNotBlank()
        button.setImageDrawable(InkIconDrawable(if (saved) InkIcon.SAVED else InkIcon.SAVE, CommunityStyle.ink, activity.dp(22)))
        button.setOnClickListener {
            button.isEnabled = false
            val endpoint = CommunityLinks.saved(site).toASCIIString()
            val cookies = cookiesFor(endpoint)
            if (cookies.isNullOrBlank()) {
                refresh()
                return@setOnClickListener
            }
            val token = generation
            worker.submit {
                val result = runCatching {
                    loadJson(endpoint, cookies, "id=${post.id}&saved=${if (saved) 0 else 1}", post.reportCsrf)
                        .getBoolean("saved")
                }
                activity.runOnUiThread {
                    if (token != generation || activity.isDestroyed || activity.isFinishing || !button.isAttachedToWindow) {
                        return@runOnUiThread
                    }
                    result.fold(onSuccess = { value ->
                        onChanged(value)
                        if (!value && section == "Saved" && discussion == null) refresh()
                        else bindBookmark(button, post, value, onChanged)
                    }, onFailure = {
                        bindBookmark(button, post, saved, onChanged)
                        status.text = "Couldn’t update this bookmark. Try again."
                    })
                }
            }
        }
    }

    private fun parseReaction(row: JSONObject) = Reaction(
        row.optInt("vote", if (row.optBoolean("liked")) 1 else 0),
        row.optInt("score", row.optInt("likes")),
        row.has("vote"),
    )

    private fun bindReaction(
        up: TextView,
        down: android.widget.ImageButton?,
        post: Post,
        reaction: Reaction,
        replyId: Long? = null,
        onChanged: (Reaction) -> Unit,
    ) {
        val upLabel = if (reaction.vote == 1) "Remove upvote" else "Upvote"
        val upColor = if (reaction.vote == 1) CommunityStyle.onAccent else CommunityStyle.ink
        up.text = reaction.score.toString()
        up.contentDescription = "$upLabel${if (replyId == null) "" else " reply"}, score ${reaction.score}"
        up.tooltipText = upLabel
        up.setTextColor(upColor)
        up.background = activity.pressable(if (reaction.vote == 1) CommunityStyle.accent else CommunityStyle.background, 8)
        up.compoundDrawablePadding = activity.dp(5)
        up.setCompoundDrawablesRelativeWithIntrinsicBounds(
            InkIconDrawable(InkIcon.UPVOTE, upColor, activity.dp(20)), null, null, null)
        up.isSelected = reaction.vote == 1
        up.isEnabled = true

        down?.apply {
            val downLabel = if (reaction.vote == -1) "Remove downvote" else "Downvote"
            contentDescription = downLabel
            tooltipText = downLabel
            isSelected = reaction.vote == -1
            isEnabled = true
            background = activity.pressable(if (isSelected) CommunityStyle.accent else CommunityStyle.background, 8)
            setImageDrawable(InkIconDrawable(InkIcon.DOWNVOTE,
                if (isSelected) CommunityStyle.onAccent else CommunityStyle.ink, activity.dp(20)))
        }

        fun submit(direction: Int) {
            up.isEnabled = false
            down?.isEnabled = false
            val endpoint = CommunityLinks.reactions(site).toASCIIString()
            val cookies = cookiesFor(endpoint)
            if (cookies.isNullOrBlank()) {
                refresh()
                return
            }
            val currentGeneration = generation
            val value = if (direction == reaction.vote) 0 else direction
            val form = when {
                replyId != null -> "id=${post.id}&reply=$replyId&liked=$value"
                reaction.supportsDownvote -> "id=${post.id}&vote=$value"
                else -> "id=${post.id}&liked=$value"
            }
            worker.submit {
                val result = runCatching { parseReaction(loadJson(endpoint, cookies, form, post.csrf)) }
                activity.runOnUiThread {
                    if (activity.isDestroyed || activity.isFinishing || currentGeneration != generation ||
                        !up.isAttachedToWindow) return@runOnUiThread
                    result.fold(onSuccess = {
                        onChanged(it)
                        if (value != 0) runCatching { InkRewardsEngine.recordEvent(activity, "community", 10) }
                        bindReaction(up, down, post, it, replyId, onChanged)
                    }, onFailure = {
                        if (it is SignInRequired || it is ClubUnavailable) refresh()
                        else {
                            bindReaction(up, down, post, reaction, replyId, onChanged)
                            status.text = "Couldn’t update this vote. Try again."
                        }
                    })
                }
            }
        }
        up.setOnClickListener { submit(1) }
        down?.setOnClickListener { submit(-1) }
    }

    private fun showComposer(club: Club, composer: Composer) {
        val title = composerField(if (composer.titleRequired) "Title" else "Title (optional)", 120, false)
        val body = composerField("Write your post", 4000, true)
        val members = RadioButton(activity).apply {
            id = View.generateViewId()
            text = "Club members only"
            setTextColor(CommunityStyle.ink)
        }
        val public = RadioButton(activity).apply {
            id = View.generateViewId()
            text = composer.publicLabel
            setTextColor(CommunityStyle.ink)
        }
        val audience = RadioGroup(activity).apply {
            addView(members)
            if (composer.allowPublic) addView(public)
            check(members.id)
        }
        val spoiler = CheckBox(activity).apply {
            text = "Contains spoilers"
            setTextColor(CommunityStyle.ink)
            minHeight = activity.dp(48)
        }
        var selectedTopic: PostTopic? = null
        val topicButton = action(if (composer.topicRequired) "Choose required topic" else "Add topic") {}
        topicButton.setOnClickListener {
            val choices = if (composer.topicRequired) composer.topics else listOf(null) + composer.topics
            AlertDialog.Builder(activity).setTitle("Post topic")
                .setItems(choices.map { it?.name ?: "No topic" }.toTypedArray()) { _, index ->
                    selectedTopic = choices[index]
                    topicButton.text = selectedTopic?.name ?: "Add topic"
                }
                .setNegativeButton("Cancel", null)
                .inkShow(DialogPalette.Home)
        }
        val statusText = activity.homeText("", 14f, CommunityStyle.muted).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val pollQuestion = composerField("Poll question (optional)", 120, false)
        val pollOptions = composerField("Poll options (one per line, 2–6 choices)", 500, true)
        val buddyBook = composerField("Start Buddy Read: Book title (optional)", 100, false)
        val buddyChapters = composerField("Total chapters (e.g. 12)", 4, false).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val buddyMilestone = composerField("Milestone chapter (e.g. 6)", 4, false).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val extraBox = LinearLayout(activity).apply {
            orientation = VERTICAL
            visibility = View.GONE
            addView(activity.homeText("📊 Optional Poll", 14f, CommunityStyle.accent, "sans-serif-medium"),
                LayoutParams(-1, -2).apply { topMargin = activity.dp(10) })
            addView(pollQuestion, LayoutParams(-1, -2).apply { topMargin = activity.dp(4) })
            addView(pollOptions, LayoutParams(-1, -2).apply { topMargin = activity.dp(4) })
            addView(activity.homeText("📚 Optional Buddy Read", 14f, CommunityStyle.accent, "sans-serif-medium"),
                LayoutParams(-1, -2).apply { topMargin = activity.dp(10) })
            addView(buddyBook, LayoutParams(-1, -2).apply { topMargin = activity.dp(4) })
            addView(buddyChapters, LayoutParams(-1, -2).apply { topMargin = activity.dp(4) })
            addView(buddyMilestone, LayoutParams(-1, -2).apply { topMargin = activity.dp(4) })
        }
        val toggleExtras = action("+ Attach Poll or Buddy Read") {}
        toggleExtras.setOnClickListener {
            val showing = extraBox.visibility == View.VISIBLE
            extraBox.visibility = if (showing) View.GONE else View.VISIBLE
            toggleExtras.text = if (showing) "+ Attach Poll or Buddy Read" else "− Hide Poll / Buddy Read"
        }
        val content = LinearLayout(activity).apply {
            orientation = VERTICAL
            setPadding(activity.dp(20), 0, activity.dp(20), activity.dp(12))
            addView(title)
            addView(body, LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
            addView(toggleExtras, LayoutParams(-2, -2).apply { topMargin = activity.dp(8) })
            addView(extraBox)
            addView(activity.homeText("Who can see this post?", 15f, CommunityStyle.ink, "sans-serif-medium"),
                LayoutParams(-1, -2).apply { topMargin = activity.dp(12) })
            addView(audience)
            if (composer.topics.isNotEmpty()) addView(topicButton)
            if (composer.spoilers) addView(spoiler)
            addView(statusText)
        }
        val dialog = AlertDialog.Builder(activity).setTitle("Post to ${club.name}")
            .setView(ScrollView(activity).apply { addView(content) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Publish", null)
            .inkShow(DialogPalette.Home)
        composerDialog = dialog
        dialog.setOnDismissListener { composerDialog = null }
        var lastPayload: String? = null
        var requestId = UUID.randomUUID().toString()
        val publish = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        publish.setOnClickListener {
            val message = body.text.toString().trim()
            val headline = title.text.toString().trim()
            if (message.isBlank()) {
                body.error = "Write a post before publishing."
                return@setOnClickListener
            }
            if (composer.titleRequired && headline.isBlank()) {
                title.error = "Enter a title."
                return@setOnClickListener
            }
            if (composer.topicRequired && selectedTopic == null) {
                statusText.text = "Choose a topic before publishing."
                return@setOnClickListener
            }
            val scope = if (audience.checkedRadioButtonId == public.id) "public" else "members"
            val pQ = pollQuestion.text.toString().trim()
            val pOpts = pollOptions.text.toString().lines().map(String::trim).filter(String::isNotBlank).joinToString("||")
            val bBook = buddyBook.text.toString().trim()
            val payload = "club=${club.id}&audience=$scope&title=${encode(headline)}&text=${encode(message)}" +
                (if (spoiler.isChecked) "&spoiler=1" else "") +
                selectedTopic?.let { "&topic=${it.id}" }.orEmpty() +
                (if (pQ.isNotBlank() && pOpts.contains("||")) "&pollQuestion=${encode(pQ)}&pollOptions=${encode(pOpts)}" else "") +
                (if (bBook.isNotBlank()) "&buddyBook=${encode(bBook)}&buddyTotalChapters=${buddyChapters.text.toString().trim().ifBlank { "12" }}&buddyTargetChapter=${buddyMilestone.text.toString().trim().ifBlank { "6" }}" else "")
            if (lastPayload != null && payload != lastPayload) requestId = UUID.randomUUID().toString()
            lastPayload = payload
            val endpoint = CommunityLinks.publishing(site).toASCIIString()
            val cookies = cookiesFor(endpoint)
            if (cookies.isNullOrBlank()) {
                statusText.text = "Sign in again before publishing."
                return@setOnClickListener
            }
            val form = "$payload&requestId=$requestId"
            setComposerEnabled(dialog, false, title, body, members, public, spoiler, topicButton)
            statusText.text = "Publishing…"
            worker.submit {
                val result = runCatching { loadJson(endpoint, cookies, form, composer.csrf).getLong("id") }
                activity.runOnUiThread {
                    if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    result.fold(onSuccess = {
                        runCatching { InkRewardsEngine.recordEvent(activity, "community", 25) }
                        dialog.dismiss()
                        refresh()
                    }, onFailure = {
                        val permissionChanged = it is ClubUnavailable || it is SignInRequired
                        val mayHavePublished = !permissionChanged && (it !is CommunityResponseException || it.code >= 500)
                        setComposerEnabled(dialog, true, title, body, members, public, spoiler, topicButton)
                        if (mayHavePublished) {
                            listOf(title, body, members, public, spoiler, topicButton).forEach { input -> input.isEnabled = false }
                            publish.text = "Retry publish"
                        }
                        if (permissionChanged) publish.isEnabled = false
                        statusText.text = when {
                            permissionChanged -> "You can no longer publish to this audience."
                            mayHavePublished -> "Couldn’t confirm publication. Retry to check the same post."
                            else -> "Couldn’t publish this post. Check the text and try again."
                        }
                    })
                }
            }
        }
    }

    private fun setComposerEnabled(dialog: AlertDialog, enabled: Boolean, vararg inputs: View) {
        inputs.forEach { it.isEnabled = enabled }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = enabled
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = enabled
        dialog.setCancelable(enabled)
    }

    private fun composerField(label: String, limit: Int, multiline: Boolean) = EditText(activity).apply {
        hint = label
        isSingleLine = !multiline
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
            (if (multiline) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
        filters = arrayOf(InputFilter.LengthFilter(limit))
        minLines = if (multiline) 4 else 1
        gravity = if (multiline) Gravity.TOP else Gravity.CENTER_VERTICAL
        setTextColor(CommunityStyle.ink)
        setHintTextColor(CommunityStyle.muted)
        setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
        background = activity.surface(CommunityStyle.surface, 8, CommunityStyle.rule)
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun cookiesFor(endpoint: String): String? {
        return CookieManager.getInstance().getCookie(endpoint)
    }

    private fun loadJson(endpoint: String, cookies: String, form: String? = null, csrf: String? = null): JSONObject {
        val isGet = form == null
        val cacheKey = "$endpoint|${cookies.hashCode()}"
        val cached = if (isGet) CommunityResponseCache.get(activity, cacheKey) else null
        if (isGet && cached != null && CommunityCacheLogic.isFresh(cached.cachedAtMs)) {
            val cachedJson = runCatching { JSONObject(cached.body) }.getOrNull()
            if (cachedJson != null && cachedJson.optInt("version") == 1) return cachedJson
        }
        try {
            val connection = URI(endpoint).toURL().openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 8_000
                connection.readTimeout = 8_000
                connection.useCaches = false
                connection.setRequestProperty("Accept", "application/json")
                connection.setRequestProperty("Accept-Encoding", "gzip")
                connection.setRequestProperty("Cookie", cookies)
                AuthSessionStore(activity).load()?.let { sess ->
                    if (sess.token.isNotBlank()) connection.setRequestProperty("Authorization", "Bearer ${sess.token}")
                }
                if (isGet && cached != null && cached.etag.isNotBlank()) {
                    connection.setRequestProperty("If-None-Match", cached.etag)
                }
                if (form != null) {
                    val bytes = form.toByteArray(Charsets.UTF_8)
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    connection.setRequestProperty("X-CSRF-Token", requireNotNull(csrf))
                    connection.setFixedLengthStreamingMode(bytes.size)
                    connection.outputStream.use { it.write(bytes) }
                }
                val code = connection.responseCode
                if (code == HttpURLConnection.HTTP_NOT_MODIFIED && isGet && cached != null) {
                    CommunityResponseCache.touch(activity, cacheKey)
                    val cachedJson = JSONObject(cached.body)
                    check(cachedJson.getInt("version") == 1)
                    return cachedJson
                }
                if (code == 401) {
                    CommunityResponseCache.invalidateAll(activity)
                    throw SignInRequired()
                }
                if ((URI(endpoint).path.endsWith("/posts") || endpoint.startsWith(CommunityLinks.discussion(site).toASCIIString()) || form != null) && code in listOf(403, 404)) {
                    throw ClubUnavailable()
                }
                if (code !in setOf(200, 201)) throw CommunityResponseException(code)
                check(connection.contentType.orEmpty().startsWith("application/json"))
                val rawBody = CommunityCacheLogic.decodeResponseStream(
                    connection.inputStream,
                    connection.contentEncoding,
                    maxBytes = 640 * 1024,
                )
                val json = JSONObject(rawBody)
                check(json.getInt("version") == 1)
                if (isGet) {
                    val etag = connection.getHeaderField("ETag").orEmpty()
                    CommunityResponseCache.put(activity, cacheKey, rawBody, etag)
                } else {
                    CommunityResponseCache.invalidateAll(activity)
                }
                return json
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            if (e is SignInRequired || e is ClubUnavailable) throw e
            if (isGet && cached != null && CommunityCacheLogic.isUsableStale(cached.cachedAtMs)) {
                val staleJson = runCatching { JSONObject(cached.body) }.getOrNull()
                if (staleJson != null && staleJson.optInt("version") == 1) return staleJson
            }
            throw e
        }
    }

    private class CommunityResponseException(val code: Int) : Exception("Community request failed with HTTP $code")
    private class SignInRequired : Exception()
    private data class PostTopic(val id: Int, val name: String)
    private data class Composer(
        val csrf: String, val allowPublic: Boolean, val publicLabel: String, val titleRequired: Boolean,
        val spoilers: Boolean, val topics: List<PostTopic>, val topicRequired: Boolean,
    )
    private enum class FeedSort(val label: String, val query: String, val description: String) {
        NEW("New", "new", "New posts"),
        HOT("Hot", "hot", "Hot posts"),
        TOP("Top", "top", "Top posts"),
    }

    private enum class TopWindow(val label: String, val query: String) {
        DAY("Past 24 hours", "day"),
        WEEK("Past 7 days", "week"),
        MONTH("Past 30 days", "month"),
    }

    private data class MutedClub(val id: Long, val name: String)
    private data class RecommendationPreference(val id: Long, val csrf: String, val kind: String)
    private data class PostsPage(
        val posts: List<Post>,
        val next: Long?,
        val composer: Composer?,
        val membership: Membership?,
        val moderation: URI?,
        val canViewMembers: Boolean,
        val mutedClubs: List<MutedClub>,
        val csrf: String,
    )
    private data class Membership(
        val csrf: String, val member: Boolean, val canJoin: Boolean, val canLeave: Boolean,
        val canApply: Boolean, val applicationPending: Boolean, val canReview: Boolean,
    )
    private class ClubUnavailable : Exception()
    private data class Reaction(val vote: Int, val score: Int, val supportsDownvote: Boolean)
    private data class Reply(val id: Long, val author: String, val text: String,
        val reportReasons: List<ReportReason>, val reported: Boolean, val authorProfile: Person?, val reaction: Reaction?)
    private data class PostAttachment(val id: Long, val name: String)
    private data class DiscussionBody(
        val title: String, val text: String, val truncated: Boolean, val membersOnly: Boolean,
        val attachments: List<PostAttachment>,
    )
    private data class DiscussionPage(
        val body: DiscussionBody?, val parent: Reply?, val replies: List<Reply>,
        val next: Long?, val nextLikes: Int?, val csrf: String, val reportCsrf: String,
        val watching: Boolean, val watchCsrf: String, val replyVoteCsrf: String,
    )
    private data class ReportReason(val id: Int, val label: String)
    private data class Post(
        val id: Long,
        val author: String,
        val scope: String?,
        val title: String,
        val text: String,
        val membersOnly: Boolean,
        val url: URI,
        val csrf: String,
        val reaction: Reaction,
        val saved: Boolean? = null,
        val spoiler: Boolean,
        val recommendationReason: String,
        val recommendationClubId: Long?,
        val replyMatch: ReplyMatch?,
        val labels: List<String>,
        val topicLabels: List<PostTopic>,
        val reportCsrf: String,
        val reportReasons: List<ReportReason>,
        val reported: Boolean,
        val authorProfile: Person?,
        val repliesCount: Int = 0,
        val imageUrl: String? = null,
        val videoUrl: String? = null,
        val videoTitle: String? = null,
        val emojis: Map<String, Int> = emptyMap(),
        val myEmojis: Set<String> = emptySet(),
        val poll: PostPoll? = null,
        val buddyRead: BuddyRead? = null,
        val clubAvatarUrl: String? = null,
        val authorAvatarUrl: String? = null,
    )
    private data class PollOption(val id: Int, val label: String, val votes: Int)
    private data class PostPoll(val question: String, val options: List<PollOption>, val myVote: Int)
    private fun loadChallengesCardAsync(expectedGeneration: Int, forDiscover: Boolean) {
        val ep = CommunityLinks.challenges(site).toASCIIString()
        val cookies = cookiesFor(ep).orEmpty()
        worker.submit {
            // Sync local Android rank & XP quietly to the Weekly Reader Circle
            runCatching {
                val (rank, _) = InkRewardsEngine.quickSummaryForProfile(activity)
                val syncEp = CommunityLinks.leaderboardSync(site).toASCIIString()
                val form = "name=Alex+Reader&rankTitle=${encode(rank.current.title)}&level=${rank.current.level}&xp=${rank.xp}"
                loadJson(syncEp, cookies, form, "")
            }
            val data = runCatching { loadJson(ep, cookies) }.getOrNull() ?: return@submit
            activity.runOnUiThread {
                if (expectedGeneration != generation || activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                val csrf = data.optString("csrf")
                if (!forDiscover) {
                    val prompt = data.optJSONObject("dailyPrompt") ?: return@runOnUiThread
                    val question = prompt.optString("question").takeIf { it.isNotBlank() } ?: return@runOnUiThread
                    val clubName = prompt.optString("clubName", "Book Club")
                    val clubId = prompt.optInt("clubId", 2)
                    val answers = prompt.optInt("answersCount", 0)
                    val card = LinearLayout(activity).apply {
                        orientation = VERTICAL
                        setPadding(activity.dp(14), activity.dp(12), activity.dp(14), activity.dp(12))
                        background = activity.surface(CommunityStyle.surfaceAlt, 14, CommunityStyle.rule)
                        addView(activity.homeText("✨ TODAY’S QUESTION · c/$clubName", 11.5f, CommunityStyle.accent, "sans-serif-medium"))
                        addView(activity.homeText(question, 16.5f, CommunityStyle.ink, ReaderStyle.preset.headingFace),
                            LayoutParams(-1, -2).apply { topMargin = activity.dp(4) })
                        addView(activity.homeText("$answers readers answered today · Spoiler-free", 12.5f, CommunityStyle.muted),
                            LayoutParams(-1, -2).apply { topMargin = activity.dp(3); bottomMargin = activity.dp(8) })
                        val btnRow = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
                        btnRow.addView(action("Answer (+40 XP)") {
                            val input = EditText(activity).apply {
                                hint = "Share your pick or thought…"
                                setTextColor(CommunityStyle.ink)
                                setHintTextColor(CommunityStyle.muted)
                                minLines = 3
                            }
                            val wrap = LinearLayout(activity).apply {
                                setPadding(activity.dp(18), activity.dp(8), activity.dp(18), activity.dp(4))
                                addView(input, LayoutParams(-1, -2))
                            }
                            AlertDialog.Builder(activity)
                                .setTitle("Today’s Question")
                                .setView(wrap)
                                .setNegativeButton("Cancel", null)
                                .setPositiveButton("Post (+40 XP)") { _, _ ->
                                    val text = input.text?.toString()?.trim().orEmpty()
                                    if (text.isNotEmpty()) {
                                        val ansEp = CommunityLinks.promptAnswer(site).toASCIIString()
                                        worker.submit {
                                            runCatching { loadJson(ansEp, cookies, "text=${encode(text)}&club=$clubId", csrf) }
                                            activity.runOnUiThread {
                                                runCatching { InkRewardsEngine.recordEvent(activity, "community", 40) }
                                                refresh()
                                            }
                                        }
                                    }
                                }
                                .inkShow(DialogPalette.Home)
                        }.apply {
                            minHeight = activity.dp(36)
                            background = activity.pressable(CommunityStyle.accent, 18)
                            setTextColor(CommunityStyle.onAccent)
                        }, LayoutParams(-2, activity.dp(36)).apply { marginEnd = activity.dp(8) })
                        btnRow.addView(action("🏆 Challenges ›") { showDiscover() }.apply {
                            minHeight = activity.dp(36)
                            background = activity.pressable(CommunityStyle.surface, 18)
                            setTextColor(CommunityStyle.ink)
                        }, LayoutParams(-2, activity.dp(36)))
                        addView(btnRow)
                    }
                    rows.addView(card, 0, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(12) })
                } else {
                    val wrap = LinearLayout(activity).apply { orientation = VERTICAL }
                    val challenges = data.optJSONArray("challenges")
                    if (challenges != null && challenges.length() > 0) {
                        val chHeader = LinearLayout(activity).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            addView(activity.homeText("🏆 Weekly Reading Challenges", 18f, CommunityStyle.ink, ReaderStyle.preset.headingFace),
                                LayoutParams(0, -2, 1f))
                            addView(action("+ New") { showCreateChallengeDialog() }.apply {
                                minHeight = activity.dp(32)
                                background = activity.pressable(CommunityStyle.accent, 16)
                                setTextColor(CommunityStyle.onAccent)
                            }, LayoutParams(-2, activity.dp(32)))
                        }
                        wrap.addView(chHeader, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(6) })
                        for (i in 0 until challenges.length().coerceAtMost(5)) {
                            val ch = challenges.getJSONObject(i)
                            val chId = ch.optString("id")
                            val joined = ch.optBoolean("joined")
                            val cur = ch.optInt("progress")
                            val target = ch.optInt("target", 1).coerceAtLeast(1)
                            val card = LinearLayout(activity).apply {
                                orientation = VERTICAL
                                setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
                                background = activity.surface(CommunityStyle.surface, 12, CommunityStyle.rule)
                                addView(activity.homeText("${ch.optString("title")} · +${ch.optInt("xpReward", 150)} XP", 14.5f, CommunityStyle.ink, "sans-serif-medium"))
                                addView(activity.homeText("${ch.optString("subtitle")} · $cur/$target", 12.5f, CommunityStyle.muted),
                                    LayoutParams(-1, -2).apply { topMargin = activity.dp(2); bottomMargin = activity.dp(6) })
                                val actRow = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
                                actRow.addView(action(if (joined) "✓ Joined" else "Join (+15 XP)") {
                                    val jEp = CommunityLinks.challengeJoin(site).toASCIIString()
                                    worker.submit {
                                        runCatching { loadJson(jEp, cookies, "id=${encode(chId)}&join=${if (joined) 0 else 1}", csrf) }
                                        activity.runOnUiThread {
                                            if (!joined) runCatching { InkRewardsEngine.recordEvent(activity, "community", 15) }
                                            requestDiscover()
                                        }
                                    }
                                }.apply {
                                    minHeight = activity.dp(34)
                                    background = activity.pressable(if (joined) CommunityStyle.surfaceAlt else CommunityStyle.accent, 16)
                                    setTextColor(if (joined) CommunityStyle.ink else CommunityStyle.onAccent)
                                }, LayoutParams(-2, activity.dp(34)).apply { marginEnd = activity.dp(8) })
                                if (joined && cur < target) {
                                    actRow.addView(action("Check in +1 (+35 XP)") {
                                        val cEp = CommunityLinks.challengeCheckIn(site).toASCIIString()
                                        worker.submit {
                                            runCatching { loadJson(cEp, cookies, "id=${encode(chId)}", csrf) }
                                            activity.runOnUiThread {
                                                runCatching { InkRewardsEngine.recordEvent(activity, "community", 35) }
                                                requestDiscover()
                                            }
                                        }
                                    }.apply {
                                        minHeight = activity.dp(34)
                                        background = activity.pressable(CommunityStyle.accent, 16)
                                        setTextColor(CommunityStyle.onAccent)
                                    }, LayoutParams(-2, activity.dp(34)))
                                }
                                addView(actRow)
                            }
                            wrap.addView(card, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
                        }
                    }
                    val board = data.optJSONArray("leaderboard")
                    if (board != null && board.length() > 0) {
                        wrap.addView(activity.homeText("👥 Weekly Reader Circle", 18f, CommunityStyle.ink, ReaderStyle.preset.headingFace),
                            LayoutParams(-1, -2).apply { topMargin = activity.dp(4); bottomMargin = activity.dp(6) })
                        val card = LinearLayout(activity).apply {
                            orientation = VERTICAL
                            setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
                            background = activity.surface(CommunityStyle.surface, 12, CommunityStyle.rule)
                        }
                        for (i in 0 until board.length().coerceAtMost(6)) {
                            val rowObj = board.getJSONObject(i)
                            val line = LinearLayout(activity).apply {
                                gravity = Gravity.CENTER_VERTICAL
                                setPadding(0, activity.dp(5), 0, activity.dp(5))
                                val isYou = rowObj.optBoolean("isCurrentUser") || rowObj.optBoolean("isMe")
                                val rowName = rowObj.optString("name")
                                val rowXp = rowObj.optInt("weeklyXp", rowObj.optInt("xp"))
                                val rowAv = rowObj.optString("avatarUrl").takeIf { it.isNotBlank() && !rowObj.isNull("avatarUrl") }
                                addView(activity.homeText("#${i + 1}", 13f, CommunityStyle.muted, "sans-serif-medium"),
                                    LayoutParams(activity.dp(26), -2))
                                addView(avatarView(rowAv, rowName, 32, isClub = false),
                                    LayoutParams(activity.dp(32), activity.dp(32)).apply { marginEnd = activity.dp(10) })
                                addView(activity.homeText("$rowName${if (isYou) " (You)" else ""} · ${rowObj.optString("rankTitle")}",
                                    13.5f, if (isYou) CommunityStyle.accent else CommunityStyle.ink, "sans-serif-medium"),
                                    LayoutParams(0, -2, 1f))
                                addView(activity.homeText("$rowXp XP", 13f, CommunityStyle.muted, "sans-serif-medium"))
                            }
                            card.addView(line)
                        }
                        wrap.addView(card, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(12) })
                    }
                    if (wrap.childCount > 0) rows.addView(wrap, 0)
                }
            }
        }
    }

    private fun showDirectMessageDialog(peer: Person) {
        val listBox = LinearLayout(activity).apply { orientation = VERTICAL }
        val input = composerField("Message ${peer.name}…", 1000, false)
        val statusMsg = activity.homeText("Loading messages…", 13f, CommunityStyle.muted)
        val container = LinearLayout(activity).apply {
            orientation = VERTICAL
            setPadding(activity.dp(16), activity.dp(8), activity.dp(16), activity.dp(8))
            addView(statusMsg)
            addView(ScrollView(activity).apply { addView(listBox) }, LayoutParams(-1, activity.dp(220)).apply { topMargin = activity.dp(6); bottomMargin = activity.dp(8) })
            addView(input)
        }
        fun loadMessages() {
            val ep = CommunityLinks.messageThread(site).toASCIIString() + "?peerId=${peer.id}"
            val cookies = cookiesFor(ep).orEmpty()
            worker.submit {
                val res = runCatching { loadJson(ep, cookies) }.getOrNull()
                activity.runOnUiThread {
                    if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                    listBox.removeAllViews()
                    val arr = res?.optJSONArray("messages")
                    if (arr == null || arr.length() == 0) {
                        statusMsg.text = "Say hi to ${peer.name}!"
                    } else {
                        statusMsg.text = "${arr.length()} message${if (arr.length() == 1) "" else "s"}"
                        for (i in 0 until arr.length()) {
                            val m = arr.getJSONObject(i)
                            val mine = m.optBoolean("isMe")
                            val bubble = activity.homeText(m.optString("text"), 14f,
                                if (mine) CommunityStyle.onAccent else CommunityStyle.ink).apply {
                                setPadding(activity.dp(12), activity.dp(8), activity.dp(12), activity.dp(8))
                                background = activity.surface(if (mine) CommunityStyle.accent else CommunityStyle.surfaceAlt, 14)
                            }
                            listBox.addView(bubble, LayoutParams(-2, -2).apply {
                                gravity = if (mine) Gravity.END else Gravity.START
                                bottomMargin = activity.dp(6)
                            })
                        }
                    }
                }
            }
        }
        loadMessages()
        val dlg = AlertDialog.Builder(activity)
            .setTitle("💬 ${peer.name}")
            .setView(container)
            .setNegativeButton("Close", null)
            .setPositiveButton("Send", null)
            .inkShow(DialogPalette.Home)
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val text = input.text.toString().trim()
            if (text.isEmpty()) return@setOnClickListener
            input.setText("")
            val ep = CommunityLinks.messageSend(site).toASCIIString()
            val cookies = cookiesFor(ep).orEmpty()
            worker.submit {
                runCatching { loadJson(ep, cookies, "peerId=${peer.id}&text=${encode(text)}", "") }
                activity.runOnUiThread { loadMessages() }
            }
        }
    }

    private fun showCreateClubDialog() {
        val nameInput = composerField("Club name (e.g. Midnight Essays)", 60, false)
        val descInput = composerField("Description", 280, true)
        val tagInput = composerField("Category (Books, Manga, Sci-Fi, Music…)", 24, false)
        val inviteOnly = CheckBox(activity).apply {
            text = "🔒 Invite-Only club (invite code or approval)"
            setTextColor(CommunityStyle.ink)
            minHeight = activity.dp(48)
        }
        val box = LinearLayout(activity).apply {
            orientation = VERTICAL
            setPadding(activity.dp(20), activity.dp(8), activity.dp(20), activity.dp(4))
            addView(nameInput)
            addView(descInput, LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
            addView(tagInput, LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
            addView(inviteOnly, LayoutParams(-1, -2).apply { topMargin = activity.dp(6) })
        }
        AlertDialog.Builder(activity)
            .setTitle("Create a Reading Club")
            .setView(ScrollView(activity).apply { addView(box) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Create (+40 XP)") { _, _ ->
                val name = nameInput.text?.toString()?.trim().orEmpty()
                if (name.length < 3) {
                    status.text = "Club name must be at least 3 characters."
                    return@setPositiveButton
                }
                val desc = descInput.text?.toString()?.trim().orEmpty()
                val tag = tagInput.text?.toString()?.trim().orEmpty().ifBlank { "Books" }
                val ep = CommunityLinks.clubEndpoint(site).toASCIIString()
                val cookies = cookiesFor(ep).orEmpty()
                val form = "name=${encode(name)}&description=${encode(desc)}&tag=${encode(tag)}&inviteOnly=${if (inviteOnly.isChecked) 1 else 0}"
                worker.submit {
                    val res = runCatching { loadJson(ep, cookies, form, "") }.getOrNull()
                    activity.runOnUiThread {
                        if (res != null) {
                            val code = res.optJSONObject("club")?.optString("inviteCode").orEmpty()
                            runCatching { InkRewardsEngine.recordEvent(activity, "community", 40) }
                            status.text = if (code.isNotBlank()) "Created c/$name · Invite code: $code" else "Created c/$name!"
                            showDirectory()
                        } else {
                            status.text = "Couldn’t create club on this server."
                        }
                    }
                }
            }
            .inkShow(DialogPalette.Home)
    }

    private fun showJoinByCodeDialog() {
        val codeInput = composerField("Invite code (e.g. INK-MI11)", 24, false)
        val box = LinearLayout(activity).apply {
            orientation = VERTICAL
            setPadding(activity.dp(20), activity.dp(8), activity.dp(20), activity.dp(4))
            addView(codeInput)
        }
        AlertDialog.Builder(activity)
            .setTitle("Join Club with Invite Code")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Join (+20 XP)") { _, _ ->
                val code = codeInput.text?.toString()?.trim()?.uppercase().orEmpty()
                if (code.isBlank()) return@setPositiveButton
                val ep = CommunityLinks.clubJoinCode(site).toASCIIString()
                val cookies = cookiesFor(ep).orEmpty()
                worker.submit {
                    val res = runCatching { loadJson(ep, cookies, "code=${encode(code)}", "") }.getOrNull()
                    activity.runOnUiThread {
                        if (res != null && res.optBoolean("joined")) {
                            val cName = res.optJSONObject("club")?.optString("name").orEmpty()
                            runCatching { InkRewardsEngine.recordEvent(activity, "community", 20) }
                            status.text = "Joined c/$cName!"
                            showDirectory()
                        } else {
                            status.text = "Invite code not found."
                        }
                    }
                }
            }
            .inkShow(DialogPalette.Home)
    }

    private fun showInviteToClubDialog(club: Club) {
        val recipientInput = composerField("Friend’s name, @handle, or email", 80, false)
        val codeLabel = activity.homeText("Loading club invite code…", 14f, CommunityStyle.accent, "sans-serif-medium")
        val box = LinearLayout(activity).apply {
            orientation = VERTICAL
            setPadding(activity.dp(20), activity.dp(8), activity.dp(20), activity.dp(4))
            addView(codeLabel, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(10) })
            addView(recipientInput)
        }
        val membersEp = CommunityLinks.clubMembers(site).toASCIIString() + "?id=${club.id}"
        worker.submit {
            val code = runCatching { loadJson(membersEp, cookiesFor(membersEp).orEmpty()).optString("inviteCode") }.getOrDefault("")
            activity.runOnUiThread {
                codeLabel.text = if (code.isNotBlank()) "Shareable Invite Code: $code" else "Invite a friend to c/${club.name}"
            }
        }
        AlertDialog.Builder(activity)
            .setTitle("Invite to c/${club.name}")
            .setView(box)
            .setNegativeButton("Close", null)
            .setPositiveButton("Send Invite (+15 XP)") { _, _ ->
                val rec = recipientInput.text?.toString()?.trim().orEmpty()
                if (rec.isBlank()) return@setPositiveButton
                val ep = CommunityLinks.clubInvite(site).toASCIIString()
                val cookies = cookiesFor(ep).orEmpty()
                worker.submit {
                    val res = runCatching { loadJson(ep, cookies, "clubId=${club.id}&recipient=${encode(rec)}", "") }.getOrNull()
                    activity.runOnUiThread {
                        if (res != null && res.optBoolean("invited")) {
                            runCatching { InkRewardsEngine.recordEvent(activity, "community", 15) }
                            status.text = "Invited $rec to c/${club.name}!"
                        } else {
                            status.text = "Couldn’t send invitation."
                        }
                    }
                }
            }
            .inkShow(DialogPalette.Home)
    }

    private fun showCreateChallengeDialog() {
        val titleInput = composerField("Challenge title", 80, false)
        val descInput = composerField("Description", 180, true)
        val goalInput = composerField("Weekly target (e.g. 5)", 4, false).apply { inputType = InputType.TYPE_CLASS_NUMBER }
        val unitInput = composerField("Unit (chapters, essays, sessions)", 20, false)
        val box = LinearLayout(activity).apply {
            orientation = VERTICAL
            setPadding(activity.dp(20), activity.dp(8), activity.dp(20), activity.dp(4))
            addView(titleInput)
            addView(descInput, LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
            addView(goalInput, LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
            addView(unitInput, LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
        }
        AlertDialog.Builder(activity)
            .setTitle("Create Weekly Challenge")
            .setView(ScrollView(activity).apply { addView(box) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Launch (+30 XP)") { _, _ ->
                val title = titleInput.text?.toString()?.trim().orEmpty()
                if (title.length < 3) return@setPositiveButton
                val desc = descInput.text?.toString()?.trim().orEmpty()
                val goal = goalInput.text?.toString()?.trim().orEmpty().ifBlank { "5" }
                val unit = unitInput.text?.toString()?.trim().orEmpty().ifBlank { "sessions" }
                val ep = CommunityLinks.challengeCreate(site).toASCIIString()
                val cookies = cookiesFor(ep).orEmpty()
                worker.submit {
                    runCatching {
                        loadJson(ep, cookies, "title=${encode(title)}&subtitle=${encode(desc)}&myGoal=$goal&unit=${encode(unit)}&xpReward=150", "")
                    }
                    activity.runOnUiThread {
                        runCatching { InkRewardsEngine.recordEvent(activity, "community", 30) }
                        requestDiscover()
                    }
                }
            }
            .inkShow(DialogPalette.Home)
    }

    private data class BuddyChapterNote(val chapter: Int, val author: String, val text: String)

    private data class BuddyRead(
        val bookTitle: String,
        val totalChapters: Int,
        val targetChapter: Int,
        val participants: Int,
        val joined: Boolean,
        val myChapter: Int,
        val milestoneNote: String,
        val chapterNotes: List<BuddyChapterNote> = emptyList(),
    )
    private data class Club(val id: Int, val name: String, val description: String, val member: Boolean, val inviteOnly: Boolean, val url: URI, val avatarUrl: String? = null)
    private data class Page(val clubs: List<Club>, val next: Int?)
    private data class AuthorOrigin(val person: Person?, val post: Post?, val parent: Long?)
    private data class ReplyMatch(val parent: Long, val author: String, val text: String)
    private data class ProfileReply(val text: String, val post: Post, val parent: Long)
    private data class PersonPage(
        val person: Person,
        val bio: String,
        val posts: List<Post>,
        val replies: List<ProfileReply>,
        val canBrowseReplies: Boolean,
        val followersCount: Int = 0,
        val followingCount: Int = 0,
        val clubsCount: Int = 0,
        val mutualClubsCount: Int = 0,
        val interests: List<String> = emptyList(),
    )
    private data class InboxTarget(val url: URI, val discussion: Post?, val parent: Long?)
    private data class InboxAlert(val id: Long, val title: String, val detail: String, val seen: Boolean, val createdAt: String = "")
    private data class InboxPage(val alerts: List<InboxAlert>, val next: Long?, val csrf: String, val unreadCount: Int = 0)
    private data class PeoplePage(val people: List<Person>, val next: Int?, val blocksEnabled: Boolean)
    private data class BlockedPerson(val id: Long, val name: String, val csrf: String)
    private data class Person(
        val id: Long, val name: String, val following: Boolean, val csrf: String, val blockCsrf: String, val url: URI,
        val avatarUrl: String? = null,
    )
}
