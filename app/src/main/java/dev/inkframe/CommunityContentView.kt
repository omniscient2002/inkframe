package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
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
) : LinearLayout(activity) {
    private val worker = Executors.newSingleThreadExecutor()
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
        setTextColor(HomeStyle.ink)
        setHintTextColor(HomeStyle.muted)
        background = activity.surface(HomeStyle.surface, 8, HomeStyle.rule)
        setPadding(activity.dp(12), 0, activity.dp(12), 0)
        setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            refresh()
            true
        }
    }
    private val status = activity.homeText("", 14f, HomeStyle.muted).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }

    private val searchBar = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(query, LayoutParams(0, activity.dp(48), 1f))
        addView(action("Search", ::refresh))
    }
    private val clubHeader = LinearLayout(activity).apply { orientation = VERTICAL; visibility = View.GONE }

    init {
        orientation = VERTICAL
        setPadding(activity.dp(16), activity.dp(6), activity.dp(16), 0)
        addView(searchBar)
        addView(clubHeader)
        addView(status, LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
        addView(ScrollView(activity).apply { addView(rows) }, LayoutParams(-1, 0, 1f))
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
                        background = activity.pressable(HomeStyle.accent, 8)
                        setTextColor(HomeStyle.onAccent)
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
        val cookies = CookieManager.getInstance().getCookie(endpoint)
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
                    InboxAlert(item.getLong("id"), item.getString("title"), item.getString("detail"), item.getBoolean("seen"))
                }
                InboxPage(alerts, json.optLong("next").takeIf { it > 0 && (before == null || it < before) },
                    json.getString("csrf"))
            }
            activity.runOnUiThread {
                if (generationAtStart != generation || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                result.fold(onSuccess = { page ->
                    status.text = if (page.alerts.isEmpty() && before == null && page.next == null) "No notifications yet." else ""
                    page.alerts.forEach { alert ->
                        val row = LinearLayout(activity).apply {
                            orientation = VERTICAL
                            setPadding(activity.dp(14), activity.dp(10), activity.dp(14), activity.dp(10))
                            background = activity.pressable(HomeStyle.surface, 10)
                            isFocusable = true
                            addView(activity.homeText(alert.title, 17f, face = "sans-serif-medium"))
                            addView(activity.homeText(alert.detail + if (alert.seen) "" else " · Unread", 14f,
                                if (alert.seen) HomeStyle.muted else HomeStyle.accent))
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

    private fun openInboxAlert(id: Long, csrf: String, row: View) {
        val endpoint = CommunityLinks.inbox(site).toASCIIString()
        val cookies = CookieManager.getInstance().getCookie(endpoint)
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
        val cookies = CookieManager.getInstance().getCookie(endpoint)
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
            15f, HomeStyle.muted))

        val save = action("Save interests") {
            rows.removeAllViews()
            requestDiscover("operation=interests&topics=${encode(selected.joinToString(","))}", token)
        }
        val choices = topics.keys().asSequence().map { key ->
            key to CheckBox(activity).apply {
                text = topics.getString(key)
                setTextColor(HomeStyle.ink)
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
                setTextColor(HomeStyle.ink)
                minHeight = activity.dp(48)
            }
            val form = LinearLayout(activity).apply {
                orientation = VERTICAL
                setPadding(activity.dp(20), 0, activity.dp(20), activity.dp(12))
                addView(activity.homeText("Your interests shape your own Discover results either way. " +
                    "When enabled, a suggestion can explain which interest you share.", 15f, HomeStyle.muted))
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
        for ((kind, title) in listOf("people" to "People for you", "clubs" to "Clubs for you")) {
            val group = data.getJSONArray(kind)
            rows.addView(activity.homeText(title, 23f, face = ReaderStyle.preset.headingFace).apply {
                isAccessibilityHeading = true
            }, LayoutParams(-1, -2).apply { topMargin = activity.dp(16); bottomMargin = activity.dp(8) })
            if (group.length() == 0) rows.addView(activity.homeText(
                if (kind == "people" && selected.isEmpty()) "Choose interests to find people with similar tastes."
                else "No new suggestions yet.", 15f, HomeStyle.muted))
            for (index in 0 until group.length().coerceAtMost(8)) {
                val item = group.getJSONObject(index)
                val url = runCatching { CommunityLinks.club(site.resolve(item.getString("url")).toASCIIString(), site) }
                    .getOrNull() ?: continue
                val id = item.getInt("id")
                val name = item.getString("name")
                val description = item.optString("description")
                val reason = item.optString("reason")
                val card = LinearLayout(activity).apply {
                    orientation = VERTICAL
                    setPadding(activity.dp(14), activity.dp(12), activity.dp(14), 0)
                    background = activity.surface(HomeStyle.surface, 12, HomeStyle.rule)
                    addView(activity.homeText(name, 19f, face = ReaderStyle.preset.headingFace))
                    if (description.isNotBlank()) addView(activity.homeText(description, 14f, HomeStyle.muted))
                    if (reason.isNotBlank()) addView(activity.homeText(reason, 14f, HomeStyle.accent))
                    addView(LinearLayout(activity).apply {
                        if (kind == "people") {
                            val person = Person(id.toLong(), name, false, token, "", url)
                            addView(action("") {}.apply { bindFollow(this, person, false) }, LayoutParams(0, -1, 1f))
                            addView(action("View profile") { showPerson(person) }, LayoutParams(0, -1, 1f))
                        } else {
                            val club = Club(id, name, description, false, false, url)
                            val label = item.getString("action")
                            val primary = action(label) {}
                            primary.setOnClickListener {
                                when (label) {
                                    "Join" -> changeMembership(club, Membership(token, false, true, false, false, false, false), primary, true)
                                    "Request to join" -> showMembershipApplication(club, token)
                                    else -> showClub(club)
                                }
                            }
                            addView(primary, LayoutParams(0, -1, 1f))
                            addView(action("View club") { showClub(club) }, LayoutParams(0, -1, 1f))
                        }
                    }, LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
                    addView(action("Not interested") {
                        rows.removeAllViews()
                        requestDiscover("operation=dismiss&kind=$kind&id=$id", token)
                    }.apply { contentDescription = "Not interested in $name" },
                        LayoutParams(-2, -2).apply { gravity = Gravity.END })
                }
                rows.addView(card, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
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
        clubHeader.addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            for ((label, forYou) in listOf("Following" to false, "For You" to true)) {
                addView(action(label) {
                    if (forYou != personalized) {
                        if (forYou) showForYou() else showFeed()
                    }
                }.apply {
                    isSelected = personalized == forYou
                    setPadding(activity.dp(4), 0, activity.dp(4), 0)
                    if (isSelected) {
                        background = activity.pressable(HomeStyle.surface, 12)
                        setTextColor(HomeStyle.ink)
                    } else setTextColor(HomeStyle.muted)
                }, LayoutParams(0, -2, 1f))
            }
            addView(activity.communityIconButton(InkIcon.SEARCH, "Search discussions") {
                postSearchTopic = null
                showPostSearch()
            })
            addView(activity.communityIconButton(InkIcon.INBOX, "Inbox", ::showInbox))
            addView(activity.communityIconButton(InkIcon.SAVE, "Saved discussions", ::showSaved))
        })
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
            for (sort in FeedSort.entries) {
                addView(action(sort.label) {
                    if (feedSort != sort) {
                        feedSort = sort
                        showFeed()
                    }
                }.apply {
                    isSelected = feedSort == sort
                    contentDescription = sort.description
                    if (isSelected) {
                        background = activity.pressable(HomeStyle.accent, 8)
                        setTextColor(HomeStyle.onAccent)
                    }
                }, LayoutParams(0, -2, 1f))
            }
            addView(activity.communityIconButton(InkIcon.REFRESH, "Refresh posts", ::refresh))
        })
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
        clubHeader.visibility = View.GONE
        clubHeader.removeAllViews()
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
        val cookies = CookieManager.getInstance().getCookie(endpoint)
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
                        CommunityLinks.club(site.resolve(row.getString("url")).toASCIIString(), site))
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
        )
    }

    private fun parseAuthorProfile(row: JSONObject): Person? {
        val profile = row.optJSONObject("authorProfile") ?: return null
        val id = profile.optLong("id")
        if (id <= 0) return null
        val address = runCatching {
            CommunityLinks.club(site.resolve(profile.getString("url")).toASCIIString(), site)
        }.getOrNull() ?: return null
        return Person(id, row.getString("author"), false, "", "", address)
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
        val cookies = CookieManager.getInstance().getCookie(endpoint)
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
                PersonPage(person.copy(name = json.getString("name"), following = json.getBoolean("following"),
                    csrf = csrf.takeIf { json.optBoolean("canFollow") }.orEmpty(),
                    blockCsrf = csrf.takeIf { json.optBoolean("canBlock") }.orEmpty()), json.getString("bio"),
                    List(posts.length()) { parsePost(posts.getJSONObject(it), csrf) }, contributions,
                    json.optBoolean("canBrowseReplies"))
            }
            activity.runOnUiThread {
                if (token != generation || activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                result.fold(onSuccess = { page ->
                    status.text = ""
                    addPerson(page.person, profile = true)
                    if (page.bio.isNotBlank()) rows.addView(activity.homeText(page.bio, 16f))
                    rows.addView(action("Share profile link") { activity.previewCommunityLink(person.url) })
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
                                    background = activity.pressable(HomeStyle.accent, 8)
                                    setTextColor(HomeStyle.onAccent)
                                }
                            }, LayoutParams(0, -2, 1f))
                        }
                    })
                    if (showReplies && page.canBrowseReplies) {
                        if (page.replies.isEmpty()) rows.addView(activity.homeText("No public replies to show.", 15f, HomeStyle.muted))
                        page.replies.forEach { reply ->
                            rows.addView(LinearLayout(activity).apply {
                                orientation = VERTICAL
                                setPadding(activity.dp(14), activity.dp(10), activity.dp(14), 0)
                                background = activity.surface(HomeStyle.surface, 10, HomeStyle.rule)
                                val heading = reply.post.title.ifBlank { reply.post.scope ?: "Discussion" }
                                addView(activity.homeText(heading, 16f, face = "sans-serif-medium"))
                                addView(activity.homeText(reply.text, 15f))
                                addView(activity.communityIconButton(InkIcon.REPLIES, "Open reply thread") {
                                    showDiscussion(reply.post, reply.parent)
                                })
                            }, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
                        }
                    } else {
                        if (page.posts.isEmpty()) rows.addView(activity.homeText("No posts to show.", 15f, HomeStyle.muted))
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

    private fun addPerson(person: Person, profile: Boolean = false) {
        val card = LinearLayout(activity).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(activity.dp(14), activity.dp(6), activity.dp(6), activity.dp(6))
            background = activity.surface(HomeStyle.surface, 12, HomeStyle.rule)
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
            val cookies = CookieManager.getInstance().getCookie(endpoint)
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
        val cookies = CookieManager.getInstance().getCookie(endpoint)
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
                            background = activity.surface(HomeStyle.surface, 12, HomeStyle.rule)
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
        val cookies = CookieManager.getInstance().getCookie(endpoint)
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
        clubHeader.addView(activity.homeText(club.name, 30f, face = ReaderStyle.preset.headingFace).apply {
            isAccessibilityHeading = true
        })
        if (club.description.isNotBlank()) {
            clubHeader.addView(activity.homeText(club.description, 15f, HomeStyle.muted))
        }
        clubHeader.addView(action("Club membership and settings") { openClub(club.url) })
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
        val cookies = CookieManager.getInstance().getCookie(endpoint)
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
                        rows.addView(authorName(name, 17f, person).apply {
                            minimumHeight = activity.dp(48)
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(activity.dp(14), 0, activity.dp(14), 0)
                            background = activity.surface(HomeStyle.surface, 10, HomeStyle.rule)
                        }, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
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
        val cookies = CookieManager.getInstance().getCookie(endpoint)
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
            orientation = VERTICAL
            setPadding(activity.dp(16), activity.dp(14), activity.dp(16), activity.dp(14))
            background = activity.pressable(HomeStyle.surface, 12)
            minimumHeight = activity.dp(74)
            isFocusable = true
            setOnClickListener { showClub(club) }
            addView(activity.homeText(club.name, 21f, face = ReaderStyle.preset.headingFace))
            if (club.description.isNotBlank()) {
                addView(activity.homeText(club.description, 14f, HomeStyle.muted).apply { maxLines = 3 })
            }
            val badges = listOfNotNull(if (club.member) "Member" else null, if (club.inviteOnly) "Invite only" else null)
            if (badges.isNotEmpty()) addView(activity.homeText(badges.joinToString(" · "), 13f, HomeStyle.accent),
                LayoutParams(-1, -2).apply { topMargin = activity.dp(7) })
        }
        rows.addView(card, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
    }

    private fun action(label: String, run: () -> Unit) =
        activity.homeText(label, 15f, HomeStyle.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            minHeight = activity.dp(48)
            setPadding(activity.dp(12), 0, activity.dp(12), 0)
            background = activity.pressable(HomeStyle.background, 8)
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
                row.getBoolean("inviteOnly"), url)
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
        val cookies = CookieManager.getInstance().getCookie(endpoint)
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
                            background = activity.pressable(HomeStyle.accent, 10)
                            setTextColor(HomeStyle.onAccent)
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
                        status.text = if (it is java.io.IOException) "Can’t reach the community server." else "Couldn’t load posts."
                        rows.addView(action("Try again", ::refresh))
                        if (reconnect != null && (it is java.io.IOException || it is CommunityResponseException && it.code >= 500)) {
                            rows.addView(action("Change server", reconnect))
                        }
                    }
                })
            }
        }
    }

    private fun addMembership(club: Club, membership: Membership) {
        membershipRow = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            if (membership.member) addView(activity.homeText("Member", 15f, HomeStyle.accent, "sans-serif-medium"),
                LayoutParams(0, -2, 1f))
            if (membership.applicationPending) {
                addView(activity.homeText("Membership request pending", 15f, HomeStyle.accent, "sans-serif-medium"),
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
        val cookies = CookieManager.getInstance().getCookie(endpoint)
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
                            background = activity.surface(HomeStyle.surface, 10, HomeStyle.rule)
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
                val cookies = CookieManager.getInstance().getCookie(endpoint)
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
        val feedback = activity.homeText("", 14f, HomeStyle.muted).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val fields = LinearLayout(activity).apply {
            orientation = VERTICAL
            setPadding(activity.dp(20), 0, activity.dp(20), activity.dp(10))
            addView(activity.homeText("The club’s moderators will review your request.", 15f, HomeStyle.muted))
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
            val cookies = CookieManager.getInstance().getCookie(endpoint)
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
        val cookies = CookieManager.getInstance().getCookie(endpoint)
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
            background = activity.surface(HomeStyle.surface, 10, HomeStyle.rule)
            addView(activity.homeText(reply.author, 16f, face = "sans-serif-medium"))
            addView(activity.homeText(reply.text, 15f))
            val discussionTitle = post.title.ifBlank { post.scope ?: "Discussion" }
            addView(activity.homeText(discussionTitle, 13f, HomeStyle.muted))
            addView(activity.communityIconButton(InkIcon.REPLIES, "Open reply thread") {
                showDiscussion(post, reply.parent)
            })
        }, LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
    }

    private fun addPost(post: Post, inDiscussion: Boolean = false, body: DiscussionBody? = null) {
        val card = LinearLayout(activity).apply {
            orientation = VERTICAL
            setPadding(activity.dp(14), activity.dp(8), activity.dp(14), activity.dp(4))
            background = activity.surface(HomeStyle.surface, 12, HomeStyle.rule)
            var currentPost = post
            val reportStatus = activity.homeText("", 13f, HomeStyle.muted).apply {
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                if (post.reported && section == "ForYou" && !inDiscussion) text = "Reported"
            }
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(LinearLayout(activity).apply {
                    orientation = VERTICAL
                    if (!post.scope.isNullOrBlank()) {
                        addView(activity.homeText(post.scope, 14f, HomeStyle.ink, "sans-serif-medium").apply {
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        })
                    }
                    addView(authorName(post.author, 14f, post.authorProfile))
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
            if (context.isNotEmpty()) addView(activity.homeText(context, 13f, HomeStyle.accent))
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
                addView(activity.homeText(post.recommendationReason, 13f, HomeStyle.muted))
            }
            if (post.spoiler && !inDiscussion) {
                addView(activity.homeText("Contains spoilers", 14f, HomeStyle.muted))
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
            if (text.isNotBlank()) addView(activity.homeText(text, 16f).apply {
                if (body == null) maxLines = 8
            },
                LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
            addView(LinearLayout(activity).apply {
                if (post.csrf.isNotBlank()) {
                    val up = action("") {}
                    val down = activity.communityIconButton(InkIcon.DOWNVOTE, "Downvote") {}
                    addView(up, LayoutParams(-2, -2))
                    if (post.reaction.supportsDownvote) addView(down)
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
                    addView(bookmark)
                }
                if (inDiscussion) {
                    addView(activity.communityIconButton(InkIcon.SHARE, "Share link") { activity.previewCommunityLink(post.url) })
                } else if (post.spoiler) {
                    addView(action("Reveal discussion") { showDiscussion(currentPost) })
                } else {
                    addView(activity.communityIconButton(InkIcon.REPLIES, "Open discussion") { showDiscussion(currentPost) })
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
                        background = activity.pressable(HomeStyle.accent, 8)
                        setTextColor(HomeStyle.onAccent)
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
        val cookies = CookieManager.getInstance().getCookie(endpoint)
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
                            activity.homeText("No replies yet.", 15f, HomeStyle.muted))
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
            val cookies = CookieManager.getInstance().getCookie(endpoint)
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
            background = activity.surface(HomeStyle.surface, 10, HomeStyle.rule)
            addView(authorName(reply.author, 15f, reply.authorProfile))
            addView(activity.homeText(reply.text, 16f))
            addView(LinearLayout(activity).apply {
                reply.reaction?.takeIf { voteCsrf.isNotBlank() }?.let { reaction ->
                    val up = action("") {}
                    bindReaction(up, null, post.copy(csrf = voteCsrf), reaction, reply.id) {}
                    addView(up, LayoutParams(-2, -2))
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
        }, LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
    }

    private fun showReply(post: Post, csrf: String) {
        val field = composerField("Write your reply", 2000, true)
        val feedback = activity.homeText("", 14f, HomeStyle.muted).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val fields = LinearLayout(activity).apply {
            orientation = VERTICAL
            setPadding(activity.dp(20), 0, activity.dp(20), activity.dp(10))
            addView(activity.homeText("Your reply will have the same audience as the post.", 15f, HomeStyle.muted))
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
            val cookies = CookieManager.getInstance().getCookie(endpoint)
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
            val cookies = CookieManager.getInstance().getCookie(endpoint)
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
        val cookies = CookieManager.getInstance().getCookie(endpoint)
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
        button.setImageDrawable(InkIconDrawable(if (saved) InkIcon.SAVED else InkIcon.SAVE, HomeStyle.ink, activity.dp(22)))
        button.setOnClickListener {
            button.isEnabled = false
            val endpoint = CommunityLinks.saved(site).toASCIIString()
            val cookies = CookieManager.getInstance().getCookie(endpoint)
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
        val upColor = if (reaction.vote == 1) HomeStyle.onAccent else HomeStyle.ink
        up.text = reaction.score.toString()
        up.contentDescription = "$upLabel${if (replyId == null) "" else " reply"}, score ${reaction.score}"
        up.tooltipText = upLabel
        up.setTextColor(upColor)
        up.background = activity.pressable(if (reaction.vote == 1) HomeStyle.accent else HomeStyle.background, 8)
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
            background = activity.pressable(if (isSelected) HomeStyle.accent else HomeStyle.background, 8)
            setImageDrawable(InkIconDrawable(InkIcon.DOWNVOTE,
                if (isSelected) HomeStyle.onAccent else HomeStyle.ink, activity.dp(20)))
        }

        fun submit(direction: Int) {
            up.isEnabled = false
            down?.isEnabled = false
            val endpoint = CommunityLinks.reactions(site).toASCIIString()
            val cookies = CookieManager.getInstance().getCookie(endpoint)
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
            setTextColor(HomeStyle.ink)
        }
        val public = RadioButton(activity).apply {
            id = View.generateViewId()
            text = composer.publicLabel
            setTextColor(HomeStyle.ink)
        }
        val audience = RadioGroup(activity).apply {
            addView(members)
            if (composer.allowPublic) addView(public)
            check(members.id)
        }
        val spoiler = CheckBox(activity).apply {
            text = "Contains spoilers"
            setTextColor(HomeStyle.ink)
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
        val statusText = activity.homeText("", 14f, HomeStyle.muted).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val content = LinearLayout(activity).apply {
            orientation = VERTICAL
            setPadding(activity.dp(20), 0, activity.dp(20), activity.dp(12))
            addView(title)
            addView(body, LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
            addView(activity.homeText("Who can see this post?", 15f, HomeStyle.ink, "sans-serif-medium"),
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
            val payload = "club=${club.id}&audience=$scope&title=${encode(headline)}&text=${encode(message)}" +
                (if (spoiler.isChecked) "&spoiler=1" else "") + selectedTopic?.let { "&topic=${it.id}" }.orEmpty()
            if (lastPayload != null && payload != lastPayload) requestId = UUID.randomUUID().toString()
            lastPayload = payload
            val endpoint = CommunityLinks.publishing(site).toASCIIString()
            val cookies = CookieManager.getInstance().getCookie(endpoint)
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
        setTextColor(HomeStyle.ink)
        setHintTextColor(HomeStyle.muted)
        setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
        background = activity.surface(HomeStyle.surface, 8, HomeStyle.rule)
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun loadJson(endpoint: String, cookies: String, form: String? = null, csrf: String? = null): JSONObject {
        val connection = URI(endpoint).toURL().openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Cookie", cookies)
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
            if (code == 401) throw SignInRequired()
            if ((URI(endpoint).path.endsWith("/posts") || endpoint.startsWith(CommunityLinks.discussion(site).toASCIIString()) || form != null) && code in listOf(403, 404)) {
                throw ClubUnavailable()
            }
            if (code !in setOf(200, 201)) throw CommunityResponseException(code)
            check(connection.contentType.orEmpty().startsWith("application/json"))
            val json = connection.inputStream.use { input ->
                val bytes = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val size = input.read(buffer)
                    if (size < 0) break
                    check(bytes.size() + size <= 640 * 1024)
                    bytes.write(buffer, 0, size)
                }
                JSONObject(bytes.toString("UTF-8"))
            }
            check(json.getInt("version") == 1)
            return json
        } finally {
            connection.disconnect()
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
    )
    private data class Club(val id: Int, val name: String, val description: String, val member: Boolean, val inviteOnly: Boolean, val url: URI)
    private data class Page(val clubs: List<Club>, val next: Int?)
    private data class AuthorOrigin(val person: Person?, val post: Post?, val parent: Long?)
    private data class ReplyMatch(val parent: Long, val author: String, val text: String)
    private data class ProfileReply(val text: String, val post: Post, val parent: Long)
    private data class PersonPage(
        val person: Person, val bio: String, val posts: List<Post>, val replies: List<ProfileReply>, val canBrowseReplies: Boolean,
    )
    private data class InboxTarget(val url: URI, val discussion: Post?, val parent: Long?)
    private data class InboxAlert(val id: Long, val title: String, val detail: String, val seen: Boolean)
    private data class InboxPage(val alerts: List<InboxAlert>, val next: Long?, val csrf: String)
    private data class PeoplePage(val people: List<Person>, val next: Int?, val blocksEnabled: Boolean)
    private data class BlockedPerson(val id: Long, val name: String, val csrf: String)
    private data class Person(
        val id: Long, val name: String, val following: Boolean, val csrf: String, val blockCsrf: String, val url: URI,
    )
}
