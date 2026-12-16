package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.net.Uri
import android.media.MediaMetadataRetriever
import android.media.MediaRouter2
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import android.view.Gravity
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.media3.common.Player
import androidx.media3.common.C
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.session.SessionResult
import androidx.core.content.FileProvider
import com.google.common.util.concurrent.ListenableFuture
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.text

private const val PICK_MUSIC = 1
private const val PICK_MUSIC_SOURCE = 2
private const val PICK_MUSIC_FOLDER = 3
private const val PICK_MUSIC_LYRICS = 4
private const val EXPORT_MUSIC_SESSION = 5
private const val IMPORT_MUSIC_SESSION = 6
private const val EXPORT_MUSIC_PLAYLIST = 7
private const val IMPORT_MUSIC_PLAYLIST = 8
private const val PICK_PLAYLIST_COVER = 9

internal const val RESUME_SEARCH_TRACK = "dev.inkframe.extra.RESUME_SEARCH_TRACK"
internal const val IMPORT_MUSIC = "dev.inkframe.extra.IMPORT_MUSIC"
internal const val IMPORT_MUSIC_FOLDER = "dev.inkframe.extra.IMPORT_MUSIC_FOLDER"
internal const val SEARCH_TRACK = "dev.inkframe.extra.SEARCH_TRACK"

internal class MusicLibraryActivity : Activity() {
    private val library by lazy { getSharedPreferences("music-library", MODE_PRIVATE) }
    private var connection: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private val indexer = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "InkframeMusicIdx").apply { isDaemon = true }
    }
    private val catalogRequests = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "InkframeMusicCat").apply { isDaemon = true }
    }
    private val downloads = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "InkframeMusicDl").apply { isDaemon = true }
    }
    private val pendingDownloads = mutableSetOf<String>()
    private var grouping = "Home"
    private var searchFilter = MusicSearchFilter.ALL
    private var searchResultLimit = 50
    private var searchReturnQuery: String? = null
    private val homeArt = object : android.util.LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private val withoutHomeArt = android.util.LruCache<String, Boolean>(80)
    private val homeArtPending = mutableMapOf<String, MutableList<ImageView>>()
    private var group: Pair<String, String>? = null
    private val playlists by lazy { MusicPlaylists(library) }
    private var playlistId: String? = null
    private lateinit var libraryPage: LinearLayout
    private lateinit var search: EditText
    private lateinit var sortTracks: ImageButton
    private lateinit var rows: LinearLayout
    private val tabs = mutableMapOf<String, TextView>()
    private lateinit var mini: LinearLayout
    private lateinit var miniArtwork: ImageView
    private lateinit var miniArtworkFallback: TextView
    private lateinit var miniTitle: TextView
    private lateinit var miniArtist: TextView
    private lateinit var miniPlay: ImageButton
    private lateinit var miniNext: ImageButton
    private lateinit var miniProgress: ProgressBar
    private lateinit var nowPlaying: MusicNowPlaying
    private var playerOpen = false
    private var queueDialog: AlertDialog? = null
    private var lyricsDialog: AlertDialog? = null
    private var musicRequestDialog: AlertDialog? = null
    private var lyricsTrack: String? = null
    private var followLyrics: ((Long) -> Unit)? = null
    private var pendingLyricsTrack: String? = null
    private var pendingMusicSession: String? = null
    private var incomingMusicSession: Uri? = null
    private var pendingPlaylistFile: String? = null
    private var pendingPlaylistCover: String? = null
    private var artworkTrack: String? = null
    private var pendingMusicSourceId: String? = null
    private val libraryChanged = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == RECENT_MUSIC_TRACKS && grouping in listOf("Recent", "Home") && !playerOpen) renderLibrary()
        if (key == MUSIC_SLEEP_TIMER) updateSleepTimer()
        if (key?.startsWith(MUSIC_DOWNLOAD_PREFIX) == true && grouping == "Downloads") renderLibrary()
        if (key == MUSIC_AUTOPLAY) nowPlaying.renderAutoplay(library.getBoolean(MUSIC_AUTOPLAY, false))
        if (key == MUSIC_EQUALIZER) updateEqualizerControl()
        if (key == MUSIC_CROSSFADE) nowPlaying.renderCrossfade(library.getInt(MUSIC_CROSSFADE, 0))
    }
    private val ink get() = MusicColors.ink
    private val fill get() = MusicColors.surface
    private val clock = object : Runnable {
        override fun run() {
            val player = controller ?: return
            if (playerOpen) nowPlaying.updatePosition() else updateMiniProgress(player)
            followLyrics?.invoke(player.currentPosition)
            if (player.isPlaying) nowPlaying.view.postDelayed(this, if (followLyrics == null) 1000 else 200)
        }
    }

    private var pendingSearchTrack: String? = null
    private var resumeSearchTrack = false

    private fun acceptSearchTrack(source: Intent) {
        val id = source.getStringExtra(SEARCH_TRACK) ?: return
        source.removeExtra(SEARCH_TRACK)
        if (callingPackage != packageName) return
        resumeSearchTrack = source.getBooleanExtra(RESUME_SEARCH_TRACK, false)
        source.removeExtra(RESUME_SEARCH_TRACK)
        pendingSearchTrack = id.takeIf { it in library.getStringSet("tracks", emptySet()).orEmpty() }
        playRequestedSearchTrack()
    }

    private fun playRequestedSearchTrack() {
        val id = pendingSearchTrack ?: return
        val player = controller ?: return
        pendingSearchTrack = null
        if (id !in library.getStringSet("tracks", emptySet()).orEmpty()) return
        if (resumeSearchTrack && player.currentMediaItem?.mediaId == id) {
            player.play()
            showPlayer(true)
        } else playTracks(listOf(id), 0)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        loadAppAppearance()
        super.onCreate(savedInstanceState)
        MediaCategoryMotion.configureClose(this)
        applyAppSystemBars()
        pendingSearchTrack = savedInstanceState?.getString("pending-search-track")
        resumeSearchTrack = savedInstanceState?.getBoolean("resume-search-track") ?: false
        pendingPlaylistCover = savedInstanceState?.getString("music_playlist_cover")
        pendingPlaylistFile = savedInstanceState?.getString("music_playlist_export")
        pendingMusicSession = savedInstanceState?.getString("music_session_export")
        pendingLyricsTrack = savedInstanceState?.getString("lyrics_track")
        pendingMusicSourceId = savedInstanceState?.getString("music_source_id")
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(MusicColors.background)
            if (android.os.Build.VERSION.SDK_INT >= 30) setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left + dp(16), bars.top + dp(8), bars.right + dp(16), bars.bottom)
                insets
            } else setPadding(dp(16), dp(8), dp(16), 0)
        }
        libraryPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true
        }
        grouping = savedInstanceState?.getString("music_grouping") ?: "Home"
        playlistId = savedInstanceState?.getString("music_playlist")
        searchReturnQuery = savedInstanceState?.getString("music_search_return")
        searchFilter = MusicSearchFilter.entries.firstOrNull {
            it.name == savedInstanceState?.getString("music_search_filter")
        } ?: MusicSearchFilter.ALL
        val groupName = savedInstanceState?.getString("music_group_name")
        if (groupName != null) group = groupName to savedInstanceState.getString("music_group_artist").orEmpty()
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(musicIconButton(InkIcon.BACK, "Back", ::finish), LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(text("Music", 23f, ink, "serif").apply {
                gravity = Gravity.CENTER
                isAccessibilityHeading = true
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(musicIconButton(InkIcon.ADD, "Add tracks", ::pick), LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        libraryPage.addView(header)
        search = EditText(this).apply {
            hint = "Search music"
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setSingleLine(true)
            setTextColor(ink)
            setHintTextColor(MusicColors.muted)
            background = pressable(fill, 14)
            setPadding(dp(14), 0, dp(14), 0)
            setText(savedInstanceState?.getString("music_search").orEmpty())
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(text: Editable?) {
                    searchResultLimit = 50
                    if (grouping == "Home" && !text.isNullOrBlank()) {
                        grouping = "Search"
                        scrollToMusicTab("Search")
                    }
                    renderLibrary()
                }
            })
            setOnEditorActionListener { _, action, _ ->
                if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
                if (grouping == "Search") recordMusicSearch(text.toString().trim())
                hideMusicKeyboard()
                true
            }
        }
        sortTracks = musicIconButton(InkIcon.SORT, "Sort tracks", ::chooseTrackSort)
        libraryPage.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(search, LinearLayout.LayoutParams(0, dp(52), 1f))
            addView(sortTracks, LinearLayout.LayoutParams(dp(52), dp(52)).apply { marginStart = dp(8) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        libraryPage.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            addView(LinearLayout(this@MusicLibraryActivity).apply {
                listOf("Home", "Search", "Tracks", "Albums", "Artists", "Folders", "Top", "Favorites", "Recent", "Playlists", "Downloads").forEach { label ->
                    val tab = action(label) {
                        val preserveSearch = (label == "Search" && grouping == "Search") ||
                            (grouping != "Search" && label !in listOf("Home", "Search"))
                        openMusicSection(label, keepSearch = preserveSearch)
                        if (label == "Search") {
                            search.requestFocus()
                            getSystemService(InputMethodManager::class.java)?.showSoftInput(search, InputMethodManager.SHOW_IMPLICIT)
                        } else hideMusicKeyboard()
                    }.apply { maxLines = 1 }
                    tabs[label] = tab
                    addView(tab, LinearLayout.LayoutParams(-2, -2, 1f).apply { marginEnd = dp(4) })
                }
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        libraryPage.addView(ScrollView(this).apply { addView(rows) }, LinearLayout.LayoutParams(-1, 0, 1f))
        miniTitle = text("", 16f, ink, "sans-serif-medium").apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        miniArtist = text("", 13f, MusicColors.muted).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        miniArtwork = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.GONE
        }
        miniArtworkFallback = text("♪", 22f, MusicColors.muted).apply {
            gravity = Gravity.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        miniPlay = musicTransportButton(android.R.drawable.ic_media_play, "Play") {
            controller?.let(::toggleMusicPlayback)
        }
        miniNext = musicTransportButton(android.R.drawable.ic_media_next, "Next track") {
            controller?.takeIf { it.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM) && it.hasNextMediaItem() }
                ?.seekToNextMediaItem()
        }
        miniProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = ColorStateList.valueOf(MusicColors.accent)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        mini = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pressable(fill, 18)
            setPadding(dp(12), dp(4), dp(4), dp(4))
            visibility = View.GONE
            addView(LinearLayout(this@MusicLibraryActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(LinearLayout(this@MusicLibraryActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    isFocusable = true
                    setOnClickListener { showPlayer(true) }
                    gravity = Gravity.CENTER_VERTICAL
                    addView(FrameLayout(this@MusicLibraryActivity).apply {
                        background = pressable(MusicColors.background, 8)
                        clipToOutline = true
                        addView(miniArtworkFallback, FrameLayout.LayoutParams(-1, -1))
                        addView(miniArtwork, FrameLayout.LayoutParams(-1, -1))
                    }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(10) })
                    addView(LinearLayout(this@MusicLibraryActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(miniTitle)
                        addView(miniArtist)
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }, LinearLayout.LayoutParams(0, dp(52), 1f))
                addView(miniPlay, LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(miniNext, LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(musicIconButton(InkIcon.QUEUE, "Open playback queue") { showQueue() }, LinearLayout.LayoutParams(dp(48), dp(48)))
            })
            addView(miniProgress, LinearLayout.LayoutParams(-1, dp(3)).apply { marginEnd = dp(8) })
        }
        libraryPage.addView(mini, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(6)
            bottomMargin = dp(6)
        })
        nowPlaying = MusicNowPlaying(this, { showPlayer(false) }, { showQueue() },
            toggleFavorite = { controller?.currentMediaItem?.mediaId?.let(::toggleFavorite) },
            locateTrack = { controller?.currentMediaItem?.mediaId?.let(::editPlaybackSource) },
            openSleepTimer = ::chooseSleepTimer, openLyrics = ::showLyrics, openOutput = ::showAudioOutput,
            openArtist = { browsePlayingTrack("Artists") }, openAlbum = { browsePlayingTrack("Albums") },
            toggleAutoplay = {
                library.edit().putBoolean(MUSIC_AUTOPLAY, !library.getBoolean(MUSIC_AUTOPLAY, false)).apply()
            }, openEqualizer = ::chooseEqualizer, openCrossfade = ::chooseCrossfade, openShuffle = ::chooseShuffle)
        nowPlaying.renderFavorite(available = false, saved = false)
        root.addView(libraryPage, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(nowPlaying.view, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        libraryPage.requestFocus()
        showPlayer(savedInstanceState?.getBoolean("music_player_open") == true)
        renderLibrary()
        incomingMusicSession = savedInstanceState?.getString("incoming_music_session")?.let(Uri::parse)
        if (savedInstanceState == null) {
            acceptSearchTrack(intent)
            acceptMusicSessionIntent(intent)
            if (callingPackage == packageName && intent.getBooleanExtra(IMPORT_MUSIC, false)) {
                if (intent.getBooleanExtra(IMPORT_MUSIC_FOLDER, false)) openMusicFolder() else openMusicFiles(PICK_MUSIC)
            }
        }
        else incomingMusicSession?.let(::readMusicSession)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        acceptSearchTrack(intent)
        acceptMusicSessionIntent(intent)
    }

    override fun onSaveInstanceState(state: Bundle) {
        state.putString("pending-search-track", pendingSearchTrack)
        state.putBoolean("resume-search-track", resumeSearchTrack)
        state.putBoolean("music_player_open", playerOpen)
        state.putString("music_grouping", grouping)
        state.putString("music_group_name", group?.first)
        state.putString("music_group_artist", group?.second)
        state.putString("music_search", search.text.toString())
        state.putString("music_search_return", searchReturnQuery)
        state.putString("music_search_filter", searchFilter.name)
        state.putString("music_playlist", playlistId)
        state.putString("music_source_id", pendingMusicSourceId)
        state.putString("lyrics_track", pendingLyricsTrack)
        state.putString("music_session_export", pendingMusicSession)
        state.putString("incoming_music_session", incomingMusicSession?.toString())
        state.putString("music_playlist_export", pendingPlaylistFile)
        state.putString("music_playlist_cover", pendingPlaylistCover)
        super.onSaveInstanceState(state)
    }

    private fun showPlayer(open: Boolean) {
        playerOpen = open
        if (open) hideMusicKeyboard()
        libraryPage.visibility = if (open) View.GONE else View.VISIBLE
        nowPlaying.view.visibility = if (open) View.VISIBLE else View.GONE
        nowPlaying.view.removeCallbacks(clock)
        if (controller != null) clock.run()
        if (!open && grouping == "Home") renderLibrary()
    }

    override fun finish() {
        super.finish()
        MediaCategoryMotion.finishLegacy(this)
    }

    @Deprecated("Handles navigation from the expanded player")
    override fun onBackPressed() {
        when {
            playerOpen -> showPlayer(false)
            searchReturnQuery != null -> {
                val previous = searchReturnQuery.orEmpty()
                openMusicSection("Search")
                search.setText(previous)
                search.setSelection(previous.length)
            }
            grouping == "Playlists" && playlistId != null -> {
                playlistId = null
                renderLibrary()
            }
            group != null -> {
                group = null
                renderLibrary()
            }
            search.text.isNotEmpty() -> search.text.clear()
            grouping != "Home" -> openMusicSection("Home")
            else -> super.onBackPressed()
        }
    }

    private fun trackSort(): MusicTrackSort =
        MusicTrackSort.entries.firstOrNull { it.name == library.getString("track-sort", null) } ?: MusicTrackSort.TITLE

    private fun chooseTrackSort() {
        val options = MusicTrackSort.entries
        AlertDialog.Builder(this).setTitle("Sort tracks")
            .setSingleChoiceItems(options.map(MusicTrackSort::label).toTypedArray(), options.indexOf(trackSort())) { dialog, row ->
                library.edit().putString("track-sort", options[row].name).apply()
                dialog.dismiss()
                renderLibrary()
            }.setNegativeButton("Close", null).musicShow()
    }

    private fun tracks() = library.getStringSet("tracks", emptySet()).orEmpty().map { key ->
        val details = musicDetails(library, key)
        val artist = details.artist.orEmpty().ifBlank { "Unknown artist" }
        MusicTrack(key, details.title, artist,
            details.album.orEmpty().ifBlank { "Unknown album" },
            details.albumArtist.orEmpty().ifBlank { artist },
            library.getInt("disc:$key", 0), library.getInt("track:$key", 0), library.getLong("added:$key", 0))
    }.sortedWith(MusicTrackSort.TITLE.order)

    private fun title(key: String) = musicDetails(library, key).title

    private fun favoriteIds() = library.getStringSet("favorites", emptySet()).orEmpty()

    private fun toggleFavorite(id: String) {
        val favorites = favoriteIds()
        val updated = if (id in favorites) favorites - id else favorites + id
        library.edit().putStringSet("favorites", updated).apply()
        updateFavorite(controller?.currentMediaItem?.mediaId)
        if (grouping == "Favorites" || (grouping == "Home" && !playerOpen)) renderLibrary()
    }

    private fun updateFavorite(id: String?) {
        nowPlaying.renderFavorite(available = id != null, saved = id != null && id in favoriteIds())
    }

    private fun renderLibrary() {
        val canSort = grouping in listOf("Tracks", "Favorites", "Downloads")
        sortTracks.visibility = if (canSort) View.VISIBLE else View.GONE
        sortTracks.contentDescription = "Sort tracks. Current order: ${trackSort().label}"
        tabs.forEach { (name, tab) ->
            tab.isSelected = name == grouping
            tab.setTextColor(if (tab.isSelected) MusicColors.onAccent else MusicColors.ink)
            tab.background = pressable(if (tab.isSelected) MusicColors.accent else fill, 14)
        }
        rows.removeAllViews()
        val query = search.text.toString().trim()
        if (grouping == "Search" || (grouping == "Home" && query.isNotEmpty())) {
            renderMusicSearch(query)
            return
        }
        if (grouping == "Home") {
            renderMusicHome()
            return
        }
        if (grouping == "Playlists") {
            renderPlaylists(query)
            return
        }
        val matches = ShelfSearch.query(query, matchPrefix = true)
        val selected = group
        if (selected != null) {
            addRow("‹  $grouping") { group = null; renderLibrary() }
            rows.addView(text(selected.first, 24f, ink, "sans-serif-medium").apply {
                isAccessibilityHeading = true
                setPadding(dp(8), dp(12), dp(8), dp(4))
            })
        }
        val favorites = if (grouping == "Favorites") favoriteIds() else null
        val recent = if (grouping == "Recent") recentMusicTracks(library) else null
        val topPlayed = grouping == "Top"
        val allTracks = tracks()
        val playCounts = if (topPlayed) allTracks.associate { it.uri to library.getInt("play-count:${it.uri}", 0) } else emptyMap()
        val source = when {
            recent != null -> recent.mapNotNull(allTracks.associateBy(MusicTrack::uri)::get)
            topPlayed -> MusicFolderTools.rankTopTracks(allTracks, playCounts).map { it.first }
            canSort -> allTracks.sortedWith(trackSort().order)
            else -> allTracks
        }
        val tracks = source.filter { track ->
            (favorites == null || track.uri in favorites) &&
                (grouping != "Downloads" || MusicDownloads.file(this, library, track.uri) != null) &&
                matches(track.searchText) &&
                (selected == null || selected == trackGroup(track))
        }
        if (tracks.isEmpty()) {
            val message = when {
                query.isNotEmpty() -> "No tracks match your search."
                favorites != null -> "Save tracks from Now playing or a track’s options."
                recent != null -> "Tracks you play will show up here."
                topPlayed -> "Play tracks to build your private Most Played leaderboard."
                grouping == "Downloads" -> "Download streams from a track’s options to listen offline."
                else -> "Add music files from this device."
            }
            addMusicEmptyState(message)
            if (query.isNotEmpty()) addRow("Search Internet Archive") { searchOnlineMusic(query) }
            return
        }
        if (selected == null && (grouping == "Albums" || grouping == "Artists" || grouping == "Folders")) {
            if (query.isNotEmpty()) addShuffleAction(tracks.map(MusicTrack::uri), filtered = true)
            val groups = tracks.groupBy(::trackGroup)
            groups.entries.sortedWith { a, b -> Comic.pageOrder.compare(a.key.first, b.key.first) }.forEach { (key, items) ->
                val subtitle = listOf(key.second, "${items.size} tracks").filter(String::isNotBlank).joinToString(" · ")
                addRow("${key.first}\n$subtitle") { group = key; renderLibrary() }
            }
            return
        }
        val visible = if (selected == null) tracks else tracks
            .sortedWith(compareBy(MusicTrack::disc, { it.number.takeIf { number -> number > 0 } ?: Int.MAX_VALUE }, MusicTrack::title))
        val visibleIds = visible.map(MusicTrack::uri)
        addShuffleAction(visibleIds, filtered = query.isNotEmpty())
        visible.forEachIndexed { index, track ->
            val plays = playCounts[track.uri] ?: 0
            val sub = buildList {
                if (topPlayed && plays > 0) add(if (plays == 1) "1 play" else "$plays plays")
                if (track.artist != "Unknown artist") add(track.artist)
            }.joinToString(" · ")
            val label = if (sub.isEmpty()) track.title else "${track.title}\n$sub"
            addRow(label, enabled = controller != null, menu = { trackMenu(track) }) {
                if (recent != null) playTracks(listOf(track.uri), 0)
                else playTracks(visibleIds, index)
            }
        }
        if (recent != null && query.isEmpty()) addRow("Clear listening history") {
            android.app.AlertDialog.Builder(this).setTitle("Clear listening history?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear") { _, _ -> library.edit().remove(RECENT_MUSIC_TRACKS).apply() }
                .musicShow()
        }
    }

    private fun openMusicSection(destination: String, keepSearch: Boolean = false) {
        searchReturnQuery = null
        grouping = destination
        group = null
        playlistId = null
        if (!keepSearch && search.text.isNotEmpty()) search.text.clear() else renderLibrary()
        (rows.parent as ScrollView).scrollTo(0, 0)
        scrollToMusicTab(destination)
    }

    private fun scrollToMusicTab(destination: String) {
        val tab = tabs.getValue(destination)
        tab.requestRectangleOnScreen(android.graphics.Rect(0, 0, tab.width, tab.height))
    }

    private fun hideMusicKeyboard() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(search.windowToken, 0)
        search.clearFocus()
    }

    private fun musicSearchHistory(): List<String> {
        val saved = runCatching { org.json.JSONArray(library.getString("music-search-history", "[]")) }
            .getOrDefault(org.json.JSONArray())
        return List(minOf(saved.length(), 8)) { saved.optString(it) }.filter(String::isNotBlank)
    }

    private fun recordMusicSearch(query: String) {
        val term = query.take(120)
        if (term.isBlank()) return
        val updates = (listOf(term) + musicSearchHistory().filterNot { it.equals(term, ignoreCase = true) }).take(8)
        library.edit().putString("music-search-history", org.json.JSONArray(updates).toString()).apply()
    }

    private fun renderMusicSearch(query: String) {
        if (query.isEmpty()) {
            val history = musicSearchHistory()
            if (history.isNotEmpty()) {
                addMusicHeading("Recent searches")
                history.forEach { term ->
                    addRow(term) {
                        search.setText(term)
                        search.setSelection(term.length)
                    }
                }
                addRow("Clear recent searches") {
                    library.edit().remove("music-search-history").apply()
                    renderLibrary()
                }
            }
            addMusicHeading("Search online")
            addRow("Browse Internet Archive") { searchOnlineMusic() }
            return
        }
        val results = searchMusicLibrary(query, tracks(), playlists.all())
        rows.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(LinearLayout(this@MusicLibraryActivity).apply {
                MusicSearchFilter.entries.forEach { filter ->
                    val selected = filter == searchFilter
                    addView(action(filter.label) {
                        searchFilter = filter
                        searchResultLimit = 50
                        renderLibrary()
                        (rows.parent as ScrollView).scrollTo(0, 0)
                    }.apply {
                        isSelected = selected
                        setTextColor(if (selected) MusicColors.onAccent else ink)
                        background = pressable(if (selected) MusicColors.accent else fill, 14)
                        if (selected) post {
                            requestRectangleOnScreen(android.graphics.Rect(0, 0, width, height))
                        }
                    }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
                }
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        addRow("Search Internet Archive") {
            recordMusicSearch(query)
            hideMusicKeyboard()
            searchOnlineMusic(query)
        }
        if (results.count(searchFilter) == 0) {
            addMusicEmptyState("No library results.")
            return
        }
        val limit = if (searchFilter == MusicSearchFilter.ALL) 5 else searchResultLimit
        fun showCategory(filter: MusicSearchFilter, display: () -> Unit) {
            if (searchFilter != MusicSearchFilter.ALL && searchFilter != filter) return
            val count = results.count(filter)
            if (count == 0) return
            addMusicHeading(filter.label)
            display()
            if (searchFilter == MusicSearchFilter.ALL && count > limit) addRow("View all ${filter.label.lowercase()}") {
                searchFilter = filter
                searchResultLimit = 50
                renderLibrary()
                (rows.parent as ScrollView).scrollTo(0, 0)
            }
            if (searchFilter == filter && count > limit) addRow("Show more ${filter.label.lowercase()}") {
                searchResultLimit += 50
                renderLibrary()
            }
        }
        showCategory(MusicSearchFilter.TRACKS) {
            val visible = results.tracks.take(limit)
            val ids = visible.map(MusicTrack::uri)
            visible.forEachIndexed { index, track ->
                addRow("${track.title}\n${track.artist}", enabled = controller != null, menu = { trackMenu(track) }) {
                    recordMusicSearch(query)
                    playTracks(ids, index)
                }
            }
        }
        showCategory(MusicSearchFilter.ALBUMS) {
            results.albums.take(limit).forEach { album ->
                addRow("${album.first}\n${album.second}") { openMusicSearchResult(query, "Albums", album) }
            }
        }
        showCategory(MusicSearchFilter.ARTISTS) {
            results.artists.take(limit).forEach { artist ->
                addRow(artist) { openMusicSearchResult(query, "Artists", artist to "") }
            }
        }
        showCategory(MusicSearchFilter.PLAYLISTS) {
            results.playlists.take(limit).forEach { playlist ->
                addRow("${playlist.name}\n${playlist.tracks.size} tracks") {
                    openMusicSearchResult(query, "Playlists", playlist = playlist.id)
                }
            }
        }
    }

    private fun openMusicSearchResult(query: String, section: String, selection: Pair<String, String>? = null,
        playlist: String? = null) {
        recordMusicSearch(query)
        hideMusicKeyboard()
        searchReturnQuery = query
        grouping = section
        group = selection
        playlistId = playlist
        if (search.text.isNotEmpty()) search.text.clear() else renderLibrary()
        (rows.parent as ScrollView).scrollTo(0, 0)
        scrollToMusicTab(section)
    }

    private fun renderMusicHome() {
        val tracks = tracks()
        rows.addView(LinearLayout(this).apply {
            addView(action("Playlists") { openMusicSection("Playlists") }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(action("Downloads") { openMusicSection("Downloads") }, LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginStart = dp(8)
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        if (tracks.isEmpty()) {
            addMusicHeading("Start listening")
            addRow("Import or link music", open = ::pick)
            addRow("Browse the online catalog") { searchOnlineMusic() }
            return
        }
        val byId = tracks.associateBy(MusicTrack::uri)
        val recent = recentMusicTracks(library).asSequence().mapNotNull(byId::get).take(8).toList()
        val favorites = favoriteIds()
        val saved = tracks.asSequence().filter { it.uri in favorites }
            .sortedWith(MusicTrackSort.TITLE.order).take(8).toList()
        if (recent.isNotEmpty()) addMusicShelf("Recently played", recent, "Recent", playSingle = true)
        if (saved.isNotEmpty()) addMusicShelf("Favorites", saved, "Favorites")
        addMusicShelf("Recently added", tracks.sortedWith(MusicTrackSort.NEWEST.order).take(8), "Tracks")
    }

    private fun addMusicHeading(label: String) {
        rows.addView(text(label, 23f, ink, "serif").apply { isAccessibilityHeading = true },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20); bottomMargin = dp(8) })
    }

    private fun addMusicShelf(label: String, tracks: List<MusicTrack>, destination: String, playSingle: Boolean = false) {
        rows.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text(label, 23f, ink, "serif").apply { isAccessibilityHeading = true },
                LinearLayout.LayoutParams(0, -2, 1f))
            addView(action(if (destination == "Tracks") "All tracks" else "View all") {
                openMusicSection(destination)
            }.apply {
                contentDescription = if (destination == "Tracks") "View all tracks" else "View all $label"
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        val ids = tracks.map(MusicTrack::uri)
        rows.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(LinearLayout(this@MusicLibraryActivity).apply {
                tracks.forEachIndexed { index, track ->
                    addView(musicHomeCard(track) {
                        if (playSingle) playTracks(listOf(track.uri), 0) else playTracks(ids, index)
                    }, LinearLayout.LayoutParams(dp(136), -2).apply { marginEnd = dp(8) })
                }
            })
        })
    }

    private fun musicHomeCard(track: MusicTrack, play: () -> Unit): View {
        val cover = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.INVISIBLE
        }
        loadHomeCover(track.uri, cover)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pressable(fill, 16)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            isEnabled = controller?.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS) == true
            setOnClickListener { play() }
            contentDescription = "Play ${track.title}, ${track.artist}"
            addView(FrameLayout(this@MusicLibraryActivity).apply {
                background = pressable(MusicColors.background, 12)
                clipToOutline = true
                addView(text("♪", 40f, MusicColors.accent).apply {
                    gravity = Gravity.CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, FrameLayout.LayoutParams(-1, -1))
                addView(cover, FrameLayout.LayoutParams(-1, -1))
            }, LinearLayout.LayoutParams(-1, dp(120)))
            addView(text(track.title, 15f, ink, "sans-serif-medium").apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
            addView(text(track.artist, 13f, MusicColors.muted).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
        }
    }

    private fun loadHomeCover(id: String, view: ImageView) {
        val source = musicPlaybackSource(this, library, id)
        if (source.scheme == "https") return
        loadLibraryCover(source.toString(), view) { decodeMusicCover(source, maxDimension = 320) }
    }

    private fun loadLibraryCover(key: String, view: ImageView, decode: () -> Bitmap?) {
        homeArt.get(key)?.let {
            view.setImageBitmap(it)
            view.visibility = View.VISIBLE
            return
        }
        if (withoutHomeArt.get(key) == true) return
        homeArtPending[key]?.let {
            it.add(view)
            return
        }
        homeArtPending[key] = mutableListOf(view)
        indexer.submit {
            val bitmap = decode()
            runOnUiThread {
                val views = homeArtPending.remove(key) ?: return@runOnUiThread
                if (isDestroyed) return@runOnUiThread
                if (bitmap == null) {
                    withoutHomeArt.put(key, true)
                } else {
                    homeArt.put(key, bitmap)
                    for (image in views) {
                        image.setImageBitmap(bitmap)
                        image.visibility = View.VISIBLE
                    }
                }
            }
        }
    }

    private fun trackGroup(track: MusicTrack): Pair<String, String> = when (grouping) {
        "Albums" -> track.album to track.albumArtist
        "Folders" -> MusicFolderTools.extractFolderDisplay(track.uri)
        else -> track.artist to ""
    }

    private fun browsePlayingTrack(destination: String) {
        val id = controller?.currentMediaItem?.mediaId ?: return
        val track = tracks().firstOrNull { it.uri == id } ?: return
        grouping = destination
        group = trackGroup(track)
        playlistId = null
        showPlayer(false)
        if (search.text.isNotEmpty()) search.text.clear() else renderLibrary()
        (rows.parent as ScrollView).scrollTo(0, 0)
        val tab = tabs.getValue(destination)
        tab.requestRectangleOnScreen(android.graphics.Rect(0, 0, tab.width, tab.height))
    }

    private fun showAudioOutput() {
        if (android.os.Build.VERSION.SDK_INT >= 34 &&
            MediaRouter2.getInstance(this).showSystemOutputSwitcher()) return
        try {
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            inkNotice("Audio output settings are unavailable.", DialogPalette.Music)
        }
    }

    private fun updateEqualizerControl() {
        nowPlaying.renderEqualizer(musicEqualizer(library),
            controller?.sessionExtras?.getBoolean(MUSIC_EQUALIZER_UNAVAILABLE) == true)
    }

    private fun chooseCrossfade() {
        val selected = library.getInt(MUSIC_CROSSFADE, 0)
        val labels = musicCrossfadeOptions.map { if (it == 0) "Off" else "$it seconds" }
        AlertDialog.Builder(this).setTitle("Crossfade local and downloaded tracks")
            .setSingleChoiceItems(labels.toTypedArray(), musicCrossfadeOptions.indexOf(selected)) { dialog, row ->
                library.edit().putInt(MUSIC_CROSSFADE, musicCrossfadeOptions[row]).apply()
                dialog.dismiss()
            }.setNegativeButton("Close", null).musicShow()
    }

    private fun activeShuffle(): MusicShuffleMode {
        val player = controller ?: return MusicShuffleMode.OFF
        return when {
            !player.shuffleModeEnabled -> MusicShuffleMode.OFF
            player.sessionExtras.getBoolean(MUSIC_SMART_SHUFFLE) -> MusicShuffleMode.SMART
            else -> MusicShuffleMode.SHUFFLE
        }
    }

    private fun chooseShuffle() {
        val player = controller ?: return
        val options = MusicShuffleMode.entries
        val current = activeShuffle()
        AlertDialog.Builder(this).setTitle("Shuffle playback")
            .setSingleChoiceItems(options.map(MusicShuffleMode::label).toTypedArray(), options.indexOf(current)) { dialog, row ->
                dialog.dismiss()
                if (controller !== player || !player.availableSessionCommands.contains(changeMusicShuffle)) {
                    return@setSingleChoiceItems
                }
                val mode = options[row]
                if (mode == current) return@setSingleChoiceItems
                val pending = player.sendCustomCommand(changeMusicShuffle, Bundle().apply { putString("mode", mode.name) })
                pending.addListener({
                    if (isDestroyed || controller !== player) return@addListener
                    val code = runCatching { pending.get().resultCode }.getOrNull()
                    val message = when (code) {
                        SessionResult.RESULT_SUCCESS -> null
                        SessionResult.RESULT_INFO_SKIPPED -> "Add tracks outside this queue to get recommendations."
                        else -> "Couldn’t change shuffle mode."
                    }
                    if (message != null) inkNotice(message, DialogPalette.Music)
                }, mainExecutor)
            }.setNegativeButton("Close", null).musicShow()
    }

    private fun chooseEqualizer() {
        val options = MusicEqualizer.entries
        val unavailable = controller?.sessionExtras?.getBoolean(MUSIC_EQUALIZER_UNAVAILABLE) == true
        AlertDialog.Builder(this)
            .setTitle(if (unavailable) "Equalizer unavailable on this output" else "Equalizer")
            .setSingleChoiceItems(options.map(MusicEqualizer::label).toTypedArray(),
                options.indexOf(musicEqualizer(library))) { dialog, row ->
                library.edit().putString(MUSIC_EQUALIZER, options[row].name).apply()
                dialog.dismiss()
            }
            .setNegativeButton("Close", null).musicShow()
    }

    private fun addShuffleAction(ids: List<String>, filtered: Boolean) {
        if (ids.size < 2) return
        val enabled = controller?.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE) == true
        addRow(if (filtered) "Shuffle results" else "Shuffle play", enabled = enabled) {
            playTracks(ids, index = null)
        }
    }

    private fun playTracks(ids: List<String>, index: Int?) {
        val player = controller ?: return
        if (!player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) return
        val entries = ids.map { musicItem(this, it) }
        if (index == null) {
            if (!player.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE)) return
            player.shuffleModeEnabled = true
            player.setMediaItems(entries, true)
        } else {
            player.setMediaItems(entries, index, 0)
        }
        player.prepare()
        player.play()
        showPlayer(true)
    }

    private fun renderPlaylists(query: String) {
        val matches = ShelfSearch.query(query, matchPrefix = true)
        val saved = playlists.all()
        val playlist = saved.firstOrNull { it.id == playlistId }
        if (playlist == null) {
            addRow("New playlist") { namePlaylist() }
            addRow("Import playlist") { pickPlaylistFile() }
            val visible = saved.filter { matches(it.searchText) }
            visible.forEach { entry ->
                addRow("${entry.name}\n${entry.tracks.size} tracks", menu = { playlistOptions(entry) }) {
                    playlistId = entry.id
                    if (search.text.isNotEmpty()) search.text.clear() else renderLibrary()
                }
            }
            if (visible.isEmpty() && query.isNotEmpty()) addMusicEmptyState("No playlists match your search.")
            return
        }

        val byId = tracks().associateBy(MusicTrack::uri)
        val ordered = playlist.tracks.mapIndexedNotNull { index, id -> byId[id]?.let { index to it } }
        val ids = ordered.map { (_, track) -> track.uri }
        addRow("‹  Playlists") {
            playlistId = null
            renderLibrary()
        }
        addPlaylistHeader(playlist, ids)
        val matching = ordered.withIndex().filter { matches(it.value.second.searchText) }
        if (query.isNotEmpty()) addShuffleAction(matching.map { it.value.second.uri }, filtered = true)
        addRow("Add tracks to playlist", enabled = ids.toSet().size < byId.size) {
            addPlaylistTracks(playlist)
        }
        if (matching.isEmpty() && ordered.isNotEmpty()) addMusicEmptyState("No tracks match your search.")
        else if (byId.isEmpty()) addMusicEmptyState("Import music files to add tracks here.")
        else if (ordered.isEmpty()) addMusicEmptyState("Add tracks to start this playlist.")
        matching.forEach { (index, entry) ->
            val (storedIndex, track) = entry
            val label = "${track.title}\n${track.artist}"
            addRow(label, enabled = controller != null,
                menuEnabled = true,
                menu = { editPlaylistTrack(playlist, storedIndex) }) { playTracks(ids, index) }
        }
    }

    private fun addPlaylistHeader(playlist: MusicPlaylist, ids: List<String>) {
        val customCover = MusicPlaylistCovers.get(this, playlist.coverFile)
        val cover = FrameLayout(this).apply {
            background = pressable(MusicColors.surface, 18)
            clipToOutline = true
            addView(text("♪", 42f, MusicColors.accent).apply {
                gravity = Gravity.CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(-1, -1))
            fun coverImage() = ImageView(this@MusicLibraryActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                visibility = View.INVISIBLE
            }
            if (customCover != null) {
                val image = coverImage()
                addView(image, FrameLayout.LayoutParams(-1, -1))
                loadLibraryCover("playlist:${customCover.name}", image) {
                    decodeSampledBitmapFile(customCover.path, maxEdgePx = 512)
                }
            } else {
                val tracks = ids.distinct().take(4)
                if (tracks.size == 4) {
                    addView(LinearLayout(this@MusicLibraryActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        tracks.chunked(2).forEach { pair ->
                            addView(LinearLayout(this@MusicLibraryActivity).apply {
                                pair.forEach { id ->
                                    val image = coverImage()
                                    addView(image, LinearLayout.LayoutParams(0, -1, 1f))
                                    loadHomeCover(id, image)
                                }
                            }, LinearLayout.LayoutParams(-1, 0, 1f))
                        }
                    }, FrameLayout.LayoutParams(-1, -1))
                } else tracks.firstOrNull()?.let { id ->
                    val image = coverImage()
                    addView(image, FrameLayout.LayoutParams(-1, -1))
                    loadHomeCover(id, image)
                }
            }
        }
        val canPlay = ids.isNotEmpty() && controller?.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS) == true
        val canShuffle = ids.size > 1 && controller?.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE) == true
        val size = dp(48)
        rows.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pressable(fill, 22)
            setPadding(dp(16), dp(16), dp(16), dp(12))
            addView(LinearLayout(this@MusicLibraryActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(cover, LinearLayout.LayoutParams(dp(112), dp(112)))
                addView(LinearLayout(this@MusicLibraryActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(text(playlist.name, 26f, ink, "serif").apply { isAccessibilityHeading = true })
                    addView(text(if (ids.size == 1) "1 track" else "${ids.size} tracks", 14f, MusicColors.muted))
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) })
            })
            playlist.description?.let { description ->
                addView(text(description, 15f, MusicColors.muted),
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            }
            addView(LinearLayout(this@MusicLibraryActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(musicTransportButton(android.R.drawable.ic_media_play, "Play playlist", primary = true) {
                    playTracks(ids, 0)
                }.apply {
                    isEnabled = canPlay
                    alpha = if (canPlay) 1f else .4f
                }, LinearLayout.LayoutParams(size, size))
                addView(musicIconButton(InkIcon.SHUFFLE, "Shuffle playlist") { playTracks(ids, null) }.apply {
                    isEnabled = canShuffle
                    alpha = if (canShuffle) 1f else .4f
                }, LinearLayout.LayoutParams(size, size).apply { marginStart = dp(8) })
                addView(action("⋯") { playlistOptions(playlist) }.apply { contentDescription = "Playlist options" },
                    LinearLayout.LayoutParams(size, size).apply { marginStart = dp(8) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(8) })
    }

    private fun addPlaylistTracks(playlist: MusicPlaylist) {
        val existing = playlist.tracks.toHashSet()
        val candidates = tracks().filterNot { it.uri in existing }
        val selected = linkedSetOf<String>()
        val query = EditText(this).apply {
            hint = "Search tracks to add"
            setSingleLine(true)
        }
        val empty = text("No tracks match your search.", 15f, ink).apply {
            setPadding(dp(20), dp(12), dp(20), dp(12))
            visibility = View.GONE
        }
        val results = ListView(this).apply { choiceMode = ListView.CHOICE_MODE_MULTIPLE }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(query, LinearLayout.LayoutParams(-1, -2).apply {
                marginStart = dp(20)
                marginEnd = dp(20)
            })
            addView(empty)
            addView(results, LinearLayout.LayoutParams(-1, minOf(dp(320), resources.displayMetrics.heightPixels / 3)))
        }
        val dialog = AlertDialog.Builder(this).setTitle("Add tracks to ${playlist.name}")
            .setView(content)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Add") { _, _ ->
                val latest = playlists.all().firstOrNull { it.id == playlist.id } ?: return@setPositiveButton
                val available = library.getStringSet("tracks", emptySet()).orEmpty()
                val additions = selected.filter { it in available && it !in latest.tracks }
                if (additions.isNotEmpty()) playlists.put(latest.copy(tracks = latest.tracks + additions))
                renderLibrary()
            }.musicShow()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        val add = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        fun updateButton() {
            add.isEnabled = selected.isNotEmpty()
            add.text = if (selected.isEmpty()) "Add" else "Add ${selected.size}"
        }
        fun showMatches() {
            val matches = ShelfSearch.query(query.text.toString(), matchPrefix = true)
            val visible = candidates.filter { matches(it.searchText) }
            empty.visibility = if (visible.isEmpty()) View.VISIBLE else View.GONE
            results.visibility = if (visible.isEmpty()) View.GONE else View.VISIBLE
            results.clearChoices()
            results.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_multiple_choice,
                visible.map { "${it.title} · ${it.artist}" })
            visible.forEachIndexed { index, track ->
                if (track.uri in selected) results.setItemChecked(index, true)
            }
            results.setOnItemClickListener { _, _, index, _ ->
                val id = visible[index].uri
                if (results.isItemChecked(index)) selected.add(id) else selected.remove(id)
                updateButton()
            }
        }
        query.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(text: Editable?) = showMatches()
        })
        updateButton()
        showMatches()
    }

    private fun addMusicEmptyState(message: String) {
        rows.addView(text(message, 16f, ink).apply { setPadding(0, dp(20), 0, 0) })
    }

    private fun namePlaylist(existing: MusicPlaylist? = null, initialTracks: List<String> = emptyList()) {
        val nameField = EditText(this).apply {
            hint = "Playlist name"
            setSingleLine(true)
            setText(existing?.name.orEmpty())
            filters = arrayOf(android.text.InputFilter.LengthFilter(80))
        }
        val description = EditText(this).apply {
            hint = "Description (optional)"
            setText(existing?.description.orEmpty())
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            maxLines = 5
            filters = arrayOf(android.text.InputFilter.LengthFilter(300))
        }
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(20), 0)
            addView(nameField)
            addView(description, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (existing == null) "New playlist" else "Edit playlist details")
            .setView(fields)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .musicShow()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = nameField.text.toString().trim()
            if (name.isEmpty()) {
                nameField.error = "Enter a playlist name"
                return@setOnClickListener
            }
            if (playlists.all().any { it.id != existing?.id && it.name.equals(name, ignoreCase = true) }) {
                nameField.error = "A playlist already has this name"
                return@setOnClickListener
            }
            val stored = existing?.let { old -> playlists.all().firstOrNull { it.id == old.id } }
            if (existing != null && stored == null) {
                dialog.dismiss()
                return@setOnClickListener
            }
            val summary = description.text.toString().trim().ifBlank { null }
            val playlist = stored?.copy(name = name, description = summary) ?: MusicPlaylist(
                java.util.UUID.randomUUID().toString(), name, initialTracks, summary
            )
            playlists.put(playlist)
            grouping = "Playlists"
            playlistId = playlist.id
            tabs.getValue("Playlists").let { tab ->
                tab.requestRectangleOnScreen(android.graphics.Rect(0, 0, tab.width, tab.height))
            }
            if (search.text.isNotEmpty()) search.text.clear() else renderLibrary()
            dialog.dismiss()
        }
    }

    private fun choosePlaylist(trackId: String) {
        val saved = playlists.all()
        val labels = saved.map(MusicPlaylist::name) + "New playlist"
        AlertDialog.Builder(this).setTitle("Add to playlist")
            .setItems(labels.toTypedArray()) { _, row ->
                val playlist = saved.getOrNull(row)
                if (playlist == null) namePlaylist(initialTracks = listOf(trackId))
                else {
                    if (trackId !in playlist.tracks) playlists.put(playlist.copy(tracks = playlist.tracks + trackId))
                    inkNotice("Saved to ${playlist.name}", DialogPalette.Music)
                }
            }.setNegativeButton("Cancel", null).musicShow()
    }

    private fun playlistOptions(playlist: MusicPlaylist) {
        val player = controller
        val canQueue = playlist.tracks.isNotEmpty() && player?.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS) == true
        val actions = buildList {
            if (canQueue) {
                if (player?.shuffleModeEnabled == false && player.mediaItemCount > 0) add("Play playlist next")
                add("Add playlist to queue")
            }
            add("Edit playlist details")
            add(if (playlist.coverFile == null) "Choose cover image" else "Replace cover image")
            if (playlist.coverFile != null) add("Remove cover image")
            add("Export playlist")
            add("Delete playlist")
        }
        AlertDialog.Builder(this).setTitle(playlist.name)
            .setItems(actions.toTypedArray()) { _, row ->
                when (actions[row]) {
                    "Play playlist next" -> enqueuePlaylist(playlist.id, next = true)
                    "Add playlist to queue" -> enqueuePlaylist(playlist.id, next = false)
                    "Edit playlist details" -> namePlaylist(existing = playlist)
                    "Choose cover image", "Replace cover image" -> pickPlaylistCover(playlist.id)
                    "Remove cover image" -> updatePlaylistCover(playlist.id, null)
                    "Export playlist" -> exportPlaylist(playlist)
                    else -> AlertDialog.Builder(this).setTitle("Delete playlist?")
                    .setMessage(playlist.name)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        val current = playlists.all().firstOrNull { it.id == playlist.id }
                        playlists.remove(playlist.id)
                        MusicPlaylistCovers.get(this, current?.coverFile)?.delete()
                        if (playlistId == playlist.id) playlistId = null
                        renderLibrary()
                    }.musicShow()
                }
            }.setNegativeButton("Close", null).musicShow()
    }

    @Suppress("DEPRECATION")
    private fun pickPlaylistCover(id: String) {
        pendingPlaylistCover = id
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }, PICK_PLAYLIST_COVER)
    }

    private fun importPlaylistCover(id: String, source: Uri) {
        indexer.submit {
            val saved = runCatching { MusicPlaylistCovers.save(this, source) }.getOrNull()
            runOnUiThread {
                when {
                    isDestroyed || isFinishing -> saved?.delete()
                    saved == null -> showMusicImportStatus("Couldn’t read the cover image.")
                    else -> updatePlaylistCover(id, saved)
                }
            }
        }
    }

    private fun updatePlaylistCover(id: String, file: java.io.File?) {
        val latest = playlists.all().firstOrNull { it.id == id }
        if (latest == null) {
            file?.delete()
            return
        }
        playlists.put(latest.copy(coverFile = file?.name))
        MusicPlaylistCovers.get(this, latest.coverFile)?.delete()
        renderLibrary()
    }

    @Suppress("DEPRECATION")
    private fun pickPlaylistFile() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }, IMPORT_MUSIC_PLAYLIST)
    }

    private fun exportPlaylist(playlist: MusicPlaylist) {
        indexer.submit {
            val known = library.getStringSet("tracks", emptySet()).orEmpty()
            val entries = playlist.tracks.mapNotNull { id ->
                if (id !in known) return@mapNotNull null
                val source = musicSource(library, id)
                val reference = parseMusicStreamUrl(source.toString()) ?: musicFilename(source)
                    .takeUnless { it in listOf("Track", ".", "..") || it.any { ch -> ch in "\\/\r\n" } }
                    ?.let { "./$it" } ?: return@mapNotNull null
                PlaylistFileEntry(reference, title(id))
            }
            val format = MusicPlaylistFile(playlist.name, entries)
            val data = format.encode()
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                when {
                    entries.isEmpty() -> showMusicImportStatus("This playlist has no exportable tracks.")
                    entries.size > MAX_PLAYLIST_ENTRIES || data.toByteArray().size > MAX_PLAYLIST_BYTES ->
                        showMusicImportStatus("This playlist is too large to export.")
                    else -> savePlaylistFile(playlist.name, data)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun savePlaylistFile(name: String, contents: String) {
        pendingPlaylistFile = contents
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/x-mpegurl"
            putExtra(Intent.EXTRA_TITLE, "$name.m3u8")
        }, EXPORT_MUSIC_PLAYLIST)
    }

    private fun readMusicDocument(uri: Uri, limit: Int): String {
        val stream = contentResolver.openInputStream(uri) ?: error("Couldn’t open the file")
        return stream.use {
            val bytes = ByteArray(limit + 1)
            var size = 0
            while (size < bytes.size) {
                val count = it.read(bytes, size, bytes.size - size)
                if (count <= 0) break
                size += count
            }
            require(size <= limit)
            bytes.decodeToString(endIndex = size, throwOnInvalidSequence = true)
        }
    }

    private fun readPlaylistFile(uri: Uri) {
        indexer.submit {
            val parsed = runCatching { MusicPlaylistFile.decode(readMusicDocument(uri, MAX_PLAYLIST_BYTES)) }
            val name = parsed.getOrNull()?.name ?: musicFilename(uri).substringBeforeLast('.').take(80)
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                val file = parsed.getOrNull()
                if (file == null) {
                    showMusicImportStatus("Choose a UTF-8 M3U or M3U8 playlist with up to 500 tracks.")
                } else {
                    AlertDialog.Builder(this).setTitle("Import $name?")
                        .setMessage("HTTPS streams will be added to the library. Local entries are matched by filename to tracks already imported.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Import") { _, _ -> importPlaylistFile(file, name) }.musicShow()
                }
            }
        }
    }

    private fun importPlaylistFile(file: MusicPlaylistFile, name: String) {
        indexer.submit {
            val ids = synchronized(MusicDownloads) {
                val known = library.getStringSet("tracks", emptySet()).orEmpty()
                val sources = known.associateWith { musicSource(library, it) }
                val byUrl = sources.entries.associate { (id, source) -> source.toString() to id }.toMutableMap()
                val byFilename = if (file.entries.any { it.streamUrl == null }) {
                    sources.keys.filter { sources[it]?.scheme != "https" }
                        .groupBy { id -> musicFilename(sources.getValue(id)).lowercase(java.util.Locale.ROOT) }
                } else emptyMap()
                val added = mutableSetOf<String>()
                val edit = library.edit()
                val entries = file.entries.mapNotNull { entry ->
                    val url = entry.streamUrl
                    if (url == null) {
                        // Resolve only against files the user has already imported.
                        return@mapNotNull entry.fileName?.lowercase(java.util.Locale.ROOT)?.let { byFilename[it]?.singleOrNull() }
                    }
                    byUrl.getOrPut(url) {
                        val id = java.util.UUID.randomUUID().toString()
                        val title = entry.label ?: Uri.parse(url).lastPathSegment.orEmpty().ifBlank { "Stream" }
                        edit.putString(MUSIC_SOURCE_PREFIX + id, url)
                            .putString(MUSIC_DETAILS_PREFIX + id, MusicDetails(title.take(250), null, null, null).encode())
                            .putLong("added:$id", System.currentTimeMillis())
                        added.add(id)
                        id
                    }
                }
                if (added.isNotEmpty()) edit.putStringSet("tracks", known + added).apply()
                entries
            }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                if (ids.isEmpty()) {
                    showMusicImportStatus("No entries match your library or a supported stream.")
                    return@runOnUiThread
                }
                val existing = playlists.all()
                val base = name.ifBlank { "Imported playlist" }.take(70)
                val playlistName = generateSequence(1) { it + 1 }.map { suffix ->
                    if (suffix == 1) base else "$base ($suffix)"
                }.first { candidate -> existing.none { it.name.equals(candidate, ignoreCase = true) } }
                val playlist = MusicPlaylist(java.util.UUID.randomUUID().toString(), playlistName, ids)
                playlists.put(playlist)
                playlistId = playlist.id
                grouping = "Playlists"
                if (search.text.isNotEmpty()) search.text.clear() else renderLibrary()
                val skipped = file.entries.size - ids.size
                val message = if (skipped == 0) "Playlist imported" else "Playlist imported · $skipped unmatched"
                inkNotice(message, DialogPalette.Music, long = true)
            }
        }
    }

    private fun enqueuePlaylist(id: String, next: Boolean) {
        val player = controller ?: return
        if (!player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) return
        val playlist = playlists.all().firstOrNull { it.id == id } ?: return
        val available = library.getStringSet("tracks", emptySet()).orEmpty()
        val entries = playlist.tracks.filter { it in available }.map { musicItem(this, it) }
        if (entries.isEmpty()) return
        val insertNext = next && !player.shuffleModeEnabled && player.mediaItemCount > 0
        val index = if (insertNext) player.currentMediaItemIndex + 1 else player.mediaItemCount
        player.addMediaItems(index, entries)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        val message = if (insertNext) "Playlist added after the current track." else "Playlist added to the queue."
        inkNotice(message, DialogPalette.Music)
    }

    private fun editPlaylistTrack(playlist: MusicPlaylist, index: Int) {
        val trackId = playlist.tracks[index]
        val options = buildList {
            if (index > 0) add("Move up")
            if (index < playlist.tracks.lastIndex) add("Move down")
            if (playlist.tracks.size > 1) add("Move to position")
            add("Remove from playlist")
        }
        AlertDialog.Builder(this).setTitle(title(trackId))
            .setItems(options.toTypedArray()) { _, row ->
                when (options[row]) {
                    "Move up" -> updatePlaylistTrack(playlist, index, index - 1)
                    "Move down" -> updatePlaylistTrack(playlist, index, index + 1)
                    "Move to position" -> chooseTrackPosition(trackId, index, playlist.tracks.size) { destination ->
                        updatePlaylistTrack(playlist, index, destination)
                    }
                    else -> updatePlaylistTrack(playlist, index, null)
                }
            }.setNegativeButton("Close", null).musicShow()
    }

    private fun chooseTrackPosition(
        id: String,
        index: Int,
        count: Int,
        onCancel: (() -> Unit)? = null,
        move: (Int) -> Unit,
    ) {
        val position = EditText(this).apply {
            hint = "Position"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            setText((index + 1).toString())
            selectAll()
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(text("Enter a position from 1 to $count.", 15f, ink))
            addView(position, LinearLayout.LayoutParams(-1, -2))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Move ${title(id)}")
            .setView(form)
            .setNegativeButton("Cancel") { _, _ -> onCancel?.invoke() }
            .setOnCancelListener { onCancel?.invoke() }
            .setPositiveButton("Move", null)
            .musicShow()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val target = position.text.toString().trim().toIntOrNull()
            if (target == null || target !in 1..count) {
                position.error = "Enter a position from 1 to $count"
                return@setOnClickListener
            }
            dialog.dismiss()
            move(target - 1)
        }
    }

    private fun updatePlaylistTrack(playlist: MusicPlaylist, index: Int, destination: Int?) {
        val latest = playlists.all().firstOrNull { it.id == playlist.id }
        if (latest == null || latest.tracks != playlist.tracks) {
            inkNotice("Playlist changed. Open the track options again.", DialogPalette.Music)
            renderLibrary()
            return
        }
        if (destination == index) return
        val updated = latest.tracks.toMutableList()
        val track = updated.removeAt(index)
        if (destination != null) updated.add(destination, track)
        playlists.put(latest.copy(tracks = updated))
        renderLibrary()
    }

    private fun addRow(
        label: String,
        enabled: Boolean = true,
        menuEnabled: Boolean = enabled,
        menu: (() -> Unit)? = null,
        open: () -> Unit,
    ) {
        rows.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = pressable(fill, 12)
            val item = text(label, 15f, ink, "sans-serif-medium").apply {
                minHeight = dp(56)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(7), dp(8), dp(7))
                isEnabled = enabled
                setOnClickListener { open() }
                if (menu != null) setOnLongClickListener { menu(); true }
            }
            addView(item, LinearLayout.LayoutParams(0, -2, 1f))
            if (menu != null) addView(action("⋯", menu).apply {
                contentDescription = "Options for ${label.substringBefore('\n')}"
                isEnabled = menuEnabled
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
    }

    private fun trackMenu(track: MusicTrack) {
        val player = controller ?: return
        val favoriteAction = if (track.uri in favoriteIds()) "Remove from favorites" else "Save to favorites"
        val online = musicSource(library, track.uri).scheme == "https"
        val options = buildList {
            if (!player.shuffleModeEnabled) add("Play next")
            add("Add to queue")
            add("Start track radio")
            add(favoriteAction)
            add("Add to playlist")
            add("Edit track details")
            if (online) {
                add("Edit stream link")
                add(when {
                    MusicDownloads.file(this@MusicLibraryActivity, library, track.uri) != null -> "Remove download"
                    track.uri in pendingDownloads -> "Downloading…"
                    else -> "Download"
                })
            } else add("Locate file")
            add("Remove from library")
        }
        android.app.AlertDialog.Builder(this).setTitle(track.title)
            .setItems(options.toTypedArray()) { _, choice ->
                when (options[choice]) {
                    "Start track radio" -> {
                        val related = libraryRecommendations(library, track.uri, setOf(track.uri)).take(24)
                        if (related.isEmpty()) {
                            inkNotice("Add more tracks to start a radio queue.", DialogPalette.Music)
                        } else {
                            if (player.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE)) {
                                player.shuffleModeEnabled = false
                            }
                            playTracks(listOf(track.uri) + related, 0)
                        }
                        return@setItems
                    }
                    favoriteAction -> {
                        toggleFavorite(track.uri)
                        return@setItems
                    }
                    "Add to playlist" -> {
                        choosePlaylist(track.uri)
                        return@setItems
                    }
                    "Download", "Downloading…" -> {
                        downloadMusic(track.uri)
                        return@setItems
                    }
                    "Remove download" -> {
                        removeMusicDownload(track.uri)
                        return@setItems
                    }
                    "Locate file", "Edit stream link" -> {
                        editPlaybackSource(track.uri)
                        return@setItems
                    }
                    "Edit track details" -> {
                        editTrackDetails(track.uri)
                        return@setItems
                    }
                    "Remove from library" -> {
                        confirmTrackRemoval(track)
                        return@setItems
                    }
                }
                val item = musicItem(this, track.uri)
                if (options[choice] == "Play next") {
                    val afterCurrent = if (player.mediaItemCount == 0) 0 else player.currentMediaItemIndex + 1
                    player.addMediaItem(afterCurrent, item)
                } else player.addMediaItem(item)
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
            }.setNegativeButton("Close", null).musicShow()
    }

    private fun editTrackDetails(id: String) {
        val details = musicDetails(library, id)
        val key = "$MUSIC_DETAILS_PREFIX$id"
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(12))
        }
        fun field(label: String, value: String?) = EditText(this).apply {
            hint = label
            contentDescription = label
            setSingleLine(true)
            filters = arrayOf(android.text.InputFilter.LengthFilter(250))
            setText(value.orEmpty())
            fields.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
        val name = field("Track title", details.title)
        val artist = field("Artist", details.artist)
        val album = field("Album", details.album)
        val albumArtist = field("Album artist", details.albumArtist)
        val form = ScrollView(this).apply { addView(fields) }
        val builder = AlertDialog.Builder(this).setTitle("Edit track details").setView(form)
            .setNegativeButton("Cancel", null).setPositiveButton("Save", null)
        if (library.contains(key)) builder.setNeutralButton("Reset") { _, _ ->
            library.edit().remove(key).apply()
            renderLibrary()
        }
        val dialog = builder.musicShow()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val title = name.text.toString().trim()
            if (title.isEmpty()) {
                name.error = "Enter a track title"
                return@setOnClickListener
            }
            fun value(input: EditText) = input.text.toString().trim().ifBlank { null }
            val updated = MusicDetails(title, value(artist), value(album), value(albumArtist))
            if (id in library.getStringSet("tracks", emptySet()).orEmpty()) {
                library.edit().putString(key, updated.encode()).apply()
                group = null
                renderLibrary()
            }
            dialog.dismiss()
        }
    }

    private fun confirmTrackRemoval(track: MusicTrack) {
        val sourceNote = if (musicSource(library, track.uri).scheme == "https") {
            "Any downloaded copy is deleted."
        } else {
            "The audio file stays on your device."
        }
        AlertDialog.Builder(this).setTitle("Remove ${track.title}?")
            .setMessage("This removes the track from playlists, Favorites, listening history, and the queue. $sourceNote")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Remove") { _, _ ->
                indexer.submit {
                    synchronized(MusicDownloads) {
                        val id = track.uri
                        val tracks = library.getStringSet("tracks", emptySet()).orEmpty()
                        val editor = library.edit()
                            .putStringSet("tracks", tracks - id)
                            .putStringSet("favorites", favoriteIds() - id)
                            .putString(RECENT_MUSIC_TRACKS, org.json.JSONArray(recentMusicTracks(library).filterNot { it == id }).toString())
                        for (key in listOf("title:", "artist:", "album:", "album-artist:", "disc:", "track:", "added:",
                            MUSIC_SOURCE_PREFIX, MUSIC_DETAILS_PREFIX, MUSIC_LYRICS_PREFIX)) {
                            editor.remove("$key$id")
                        }
                        val offline = MusicDownloads.file(this, library, id)
                        editor.remove(MUSIC_DOWNLOAD_PREFIX + id)
                        playlists.removeTrack(editor, id)
                        editor.apply()
                        offline?.delete()
                    }
                    runOnUiThread { if (!isDestroyed) renderLibrary() }
                }
            }.musicShow()
    }

    private fun queueOrder(player: Player): List<Int> {
        if (!player.shuffleModeEnabled) return (0 until player.mediaItemCount).toList()
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return emptyList()
        return generateSequence(timeline.getFirstWindowIndex(true)) { index ->
            timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, true).takeUnless { it == C.INDEX_UNSET }
        }.take(timeline.windowCount).toList()
    }

    private data class QueueRow(val label: String, val index: Int? = null, val id: String? = null)

    private fun showQueue(editing: Boolean = false) {
        val player = controller ?: return
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (editing) "Edit queue" else "Playback queue").setNegativeButton("Close", null)
        if (player.mediaItemCount == 0) {
            dialog.setMessage("Play a track or add it from the library.").musicShow()
            return
        }
        if (editing) {
            showQueueEditor(player, dialog)
            return
        }

        val rows = mutableListOf<QueueRow>()
        val adapter = object : ArrayAdapter<QueueRow>(this, android.R.layout.simple_list_item_1, rows) {
            override fun areAllItemsEnabled() = false
            override fun isEnabled(position: Int) = getItem(position)?.index != null

            override fun getView(position: Int, recycled: View?, parent: android.view.ViewGroup): View {
                val item = getItem(position) ?: return super.getView(position, recycled, parent)
                val view = super.getView(position, recycled, parent) as TextView
                val heading = item.index == null
                view.text = item.label
                view.isAccessibilityHeading = heading
                view.setTypeface(null, if (heading) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                return view
            }
        }
        fun updateQueue() {
            val sections = musicQueueSections(queueOrder(player), player.currentMediaItemIndex,
                player.repeatMode == Player.REPEAT_MODE_ALL, player.repeatMode == Player.REPEAT_MODE_ONE)
            rows.clear()
            sections.forEach { section ->
                if (section.indices.isNotEmpty()) rows.add(QueueRow(section.label))
                for (index in section.indices) {
                    val item = player.getMediaItemAt(index)
                    val id = item.mediaId
                    val details = musicDetails(library, id)
                    val badge = if (item.isMusicRecommendation()) "Recommended" else null
                    val subtitle = listOfNotNull(details.artist, badge).joinToString(" · ").ifBlank { null }
                    val label = listOfNotNull(details.title, subtitle).joinToString("\n")
                    rows.add(QueueRow(label, index, id))
                }
            }
            if (rows.isEmpty()) rows.add(QueueRow("Play a track or add it from the library."))
            adapter.notifyDataSetChanged()
        }
        updateQueue()
        val opened = dialog.setAdapter(adapter) { _, row ->
            val entry = rows.getOrNull(row)
            val index = entry?.index
            if (index != null && index < player.mediaItemCount && player.getMediaItemAt(index).mediaId == entry.id) {
                player.seekToDefaultPosition(index)
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
        }.setNeutralButton("Edit") { _, _ -> showQueue(editing = true) }
            .setPositiveButton("Save…") { _, _ -> saveMusicQueue(player) }.musicShow()
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED,
                        Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED)) updateQueue()
            }
        }
        queueDialog = opened
        player.addListener(listener)
        opened.setOnDismissListener {
            player.removeListener(listener)
            if (queueDialog === opened) queueDialog = null
        }
    }

    private fun showQueueEditor(player: Player, builder: AlertDialog.Builder) {
        var opened: AlertDialog? = null
        val editor = MusicQueueEditor(this, player, { musicDetails(library, it) }, { index, id ->
            opened?.dismiss()
            editQueueEntry(index, id)
        }, {
            inkNotice("The queue changed during the drag. Try again.", DialogPalette.Music)
        })
        fun dragHint() = if (player.shuffleModeEnabled) "Turn off shuffle to reorder the queue."
            else if (player.mediaItemCount > 1) "Drag a handle to move a track." else ""
        val hint = text(dragHint(), 14f, MusicColors.muted).apply { setPadding(dp(16), dp(8), dp(16), dp(8)) }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(hint)
            addView(editor.view, LinearLayout.LayoutParams(-1, -2))
        }
        editor.refresh()
        builder.setView(body)
        builder.setPositiveButton("Back") { _, _ -> showQueue() }
        if (player.mediaItemCount > 1 && player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) {
            builder.setNeutralButton("Clear queue") { _, _ -> confirmClearQueue() }
        }
        val dialog = builder.musicShow()
        opened = dialog
        queueDialog = dialog
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED,
                        Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_AVAILABLE_COMMANDS_CHANGED)) {
                    hint.text = dragHint()
                    editor.refresh()
                }
            }
        }
        player.addListener(listener)
        dialog.setOnDismissListener {
            editor.close()
            player.removeListener(listener)
            if (queueDialog === dialog) queueDialog = null
        }
    }

    private fun saveMusicQueue(player: Player) {
        AlertDialog.Builder(this).setTitle("Save playback queue")
            .setItems(arrayOf("Save as playlist", "Send to another device", "Export playback session")) { _, row ->
                if (controller !== player) return@setItems
                if (row == 0) {
                    val ids = queueOrder(player).map { player.getMediaItemAt(it).mediaId }
                    if (ids.isNotEmpty()) namePlaylist(initialTracks = ids)
                } else exportMusicSession(player, share = row == 1)
            }.setNegativeButton("Cancel", null).musicShow()
    }

    private fun exportMusicSession(player: Player, share: Boolean) {
        val order = queueOrder(player)
        val streamTracks = order.mapNotNull { index ->
            val id = player.getMediaItemAt(index).mediaId
            val url = parseMusicStreamUrl(musicSource(library, id).toString()) ?: return@mapNotNull null
            index to TransferTrack(url, musicDetails(library, id))
        }
        val index = streamTracks.indexOfFirst { it.first == player.currentMediaItemIndex }
        if (index < 0) {
            AlertDialog.Builder(this).setTitle("Start a stream to export playback")
                .setMessage("Session files can resume HTTPS streams on another device. Local audio files stay on this device.")
                .setPositiveButton("Close", null).musicShow()
            return
        }
        val position = player.currentPosition.coerceAtLeast(0)
        val document = if (streamTracks.size <= MAX_TRANSFER_TRACKS) {
            MusicSessionTransfer(streamTracks.map { it.second }, index, position, player.repeatMode).encode()
        } else ""
        if (document.isEmpty() || document.toByteArray().size > MAX_TRANSFER_BYTES ||
            runCatching { MusicSessionTransfer.decode(document) }.isFailure) {
            inkNotice("This queue is too large or contains a link that can’t be exported.", DialogPalette.Music, long = true)
            return
        }
        val omitted = order.size - streamTracks.size
        val message = if (omitted == 0) "The file includes the stream links and resume position."
            else "The file includes the stream links and resume position. Local tracks omitted: $omitted."
        val title = if (share) "Send to another device" else "Export playback session"
        AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setNegativeButton("Cancel", null)
            .setPositiveButton(if (share) "Pause and share" else "Save file") { _, _ ->
                if (share) shareMusicSession(player, document) else saveMusicSessionFile(document)
            }.musicShow()
    }

    private fun shareMusicSession(player: Player, document: String) {
        val current = player.currentMediaItem
        indexer.submit {
            val prepared = runCatching {
                val folder = java.io.File(cacheDir, "music-session-exports")
                check(folder.isDirectory || folder.mkdirs())
                val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
                folder.listFiles()?.forEach { file ->
                    if (file.isFile && file.lastModified() < cutoff) file.delete()
                }
                val file = java.io.File.createTempFile("Inkframe-playback-", ".json", folder)
                try {
                    file.writeText(document)
                    FileProvider.getUriForFile(this, "$packageName.music-sessions", file)
                } catch (failure: Exception) {
                    file.delete()
                    throw failure
                }
            }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                val uri = prepared.getOrNull()
                if (uri == null) {
                    showMusicImportStatus("Couldn’t prepare the session for sharing.")
                    return@runOnUiThread
                }
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = MUSIC_SESSION_MIME
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri("Inkframe playback session", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                try {
                    startActivity(Intent.createChooser(send, "Share playback session"))
                    if (controller === player && player.currentMediaItem == current) player.pause()
                } catch (_: ActivityNotFoundException) {
                    showMusicImportStatus("No sharing app is available.")
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun acceptMusicSessionIntent(incoming: Intent) {
        if (incoming.type != MUSIC_SESSION_MIME) return
        val uri = when (incoming.action) {
            Intent.ACTION_VIEW -> incoming.data
            Intent.ACTION_SEND -> if (android.os.Build.VERSION.SDK_INT >= 33) {
                incoming.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            else -> null
        }
        if (uri?.scheme != "content") return
        incomingMusicSession = uri
        readMusicSession(uri)
    }

    @Suppress("DEPRECATION")
    private fun saveMusicSessionFile(document: String) {
        pendingMusicSession = document
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "Inkframe playback.json")
        }, EXPORT_MUSIC_SESSION)
    }

    @Suppress("DEPRECATION")
    private fun pickMusicSession() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }, IMPORT_MUSIC_SESSION)
    }

    private fun writeMusicDocument(uri: Uri, document: String, label: String) {
        indexer.submit {
            val saved = runCatching {
                val stream = contentResolver.openOutputStream(uri, "wt") ?: error("Couldn’t open the file")
                stream.use { it.write(document.toByteArray()) }
            }.isSuccess
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                inkNotice(if (saved) "$label saved" else "Couldn’t save the file.", DialogPalette.Music)
            }
        }
    }

    private fun readMusicSession(uri: Uri) {
        indexer.submit {
            val result = runCatching {
                MusicSessionTransfer.decode(readMusicDocument(uri, MAX_TRANSFER_BYTES))
            }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                result.onSuccess { confirmMusicResume(it, uri) }.onFailure {
                    if (incomingMusicSession == uri) incomingMusicSession = null
                    AlertDialog.Builder(this).setTitle("Couldn’t open the playback session")
                        .setMessage("Choose a valid Inkframe playback session file.")
                        .setPositiveButton("Close", null).musicShow()
                }
            }
        }
    }

    private fun confirmMusicResume(session: MusicSessionTransfer, uri: Uri) {
        val track = session.tracks[session.index].details.title
        AlertDialog.Builder(this).setTitle("Resume $track?")
            .setMessage("Streams in the file will be saved to your library. The current queue will be replaced.")
            .setNegativeButton("Cancel") { _, _ -> if (incomingMusicSession == uri) incomingMusicSession = null }
            .setOnCancelListener { if (incomingMusicSession == uri) incomingMusicSession = null }
            .setPositiveButton("Resume") { _, _ ->
                if (incomingMusicSession == uri) incomingMusicSession = null
                resumeMusicSession(session)
            }.musicShow()
    }

    private fun resumeMusicSession(session: MusicSessionTransfer) {
        val player = controller ?: return
        if (!player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) return
        indexer.submit {
            val ids = synchronized(MusicDownloads) {
                val known = library.getStringSet("tracks", emptySet()).orEmpty()
                val bySource = known.associateBy { musicSource(library, it).toString() }.toMutableMap()
                val edit = library.edit()
                val created = mutableSetOf<String>()
                val ids = session.tracks.map { track ->
                    bySource.getOrPut(track.source) {
                        val id = java.util.UUID.randomUUID().toString()
                        edit.putString(MUSIC_SOURCE_PREFIX + id, track.source)
                            .putString(MUSIC_DETAILS_PREFIX + id, track.details.encode())
                            .putLong("added:$id", System.currentTimeMillis())
                        created.add(id)
                        id
                    }
                }
                if (created.isNotEmpty()) edit.putStringSet("tracks", known + created).apply()
                ids
            }
            runOnUiThread {
                if (isDestroyed || isFinishing || controller !== player ||
                    !player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) return@runOnUiThread
                if (player.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE)) player.shuffleModeEnabled = false
                if (player.isCommandAvailable(Player.COMMAND_SET_REPEAT_MODE)) player.repeatMode = session.repeatMode
                player.setMediaItems(ids.map { musicItem(this, it) }, session.index, session.positionMs)
                player.prepare()
                player.play()
                showPlayer(true)
            }
        }
    }

    private fun confirmClearQueue() {
        AlertDialog.Builder(this).setTitle("Clear playback queue?")
            .setMessage("Keep the current track and remove all other tracks from the queue.")
            .setNegativeButton("Cancel") { _, _ -> showQueue(editing = true) }
            .setPositiveButton("Clear") { _, _ ->
                val player = controller ?: return@setPositiveButton
                val count = player.mediaItemCount
                val current = player.currentMediaItemIndex
                if (current in 0 until count && player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) {
                    if (current + 1 < count) player.removeMediaItems(current + 1, count)
                    if (current > 0) player.removeMediaItems(0, current)
                }
                showQueue()
            }.musicShow()
    }

    private fun editQueueEntry(index: Int, id: String) {
        val player = controller ?: return
        if (index !in 0 until player.mediaItemCount || player.getMediaItemAt(index).mediaId != id) {
            showQueue(editing = true)
            return
        }
        val choices = buildList {
            if (!player.shuffleModeEnabled && index > 0) add("Move up")
            if (!player.shuffleModeEnabled && index < player.mediaItemCount - 1) add("Move down")
            if (!player.shuffleModeEnabled && player.mediaItemCount > 1) add("Move to position")
            add("Remove from queue")
        }
        android.app.AlertDialog.Builder(this).setTitle(title(id))
            .setItems(choices.toTypedArray()) { _, selected ->
                if (index in 0 until player.mediaItemCount && player.getMediaItemAt(index).mediaId == id) {
                    when (choices[selected]) {
                        "Move to position" -> {
                            moveQueueTrackToPosition(player, index, id)
                            return@setItems
                        }
                        "Move up" -> player.moveMediaItem(index, index - 1)
                        "Move down" -> player.moveMediaItem(index, index + 1)
                        "Remove from queue" -> player.removeMediaItem(index)
                    }
                }
                showQueue(editing = true)
            }.setNegativeButton("Back") { _, _ -> showQueue(editing = true) }.musicShow()
    }

    private fun moveQueueTrackToPosition(player: Player, index: Int, id: String) {
        val snapshot = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }
        chooseTrackPosition(id, index, snapshot.size, onCancel = { showQueue(editing = true) }) { destination ->
            val current = controller
            if (current === player && !player.shuffleModeEnabled &&
                player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS) &&
                List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId } == snapshot) {
                if (destination != index) player.moveMediaItem(index, destination)
            } else {
                inkNotice("Queue changed. Open the track options again.", DialogPalette.Music)
            }
            showQueue(editing = true)
        }
    }

    override fun onStart() {
        super.onStart()
        library.registerOnSharedPreferenceChangeListener(libraryChanged)
        nowPlaying.renderAutoplay(library.getBoolean(MUSIC_AUTOPLAY, false))
        nowPlaying.renderCrossfade(library.getInt(MUSIC_CROSSFADE, 0))
        val pending = MediaController.Builder(this, SessionToken(this, ComponentName(this, MusicPlaybackService::class.java)))
            .setListener(object : MediaController.Listener {
                override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
                    if (this@MusicLibraryActivity.controller === controller) {
                        updateEqualizerControl()
                        nowPlaying.renderShuffle(activeShuffle())
                    }
                }
            }).buildAsync()
        connection = pending
        pending.addListener({
            if (connection !== pending) return@addListener
            val active = runCatching { pending.get() }.getOrNull() ?: return@addListener
            controller = active
            nowPlaying.player = active
            updateEqualizerControl()
            active.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) { updatePlayer(player) }
            })
            updatePlayer(active)
            renderLibrary()
            playRequestedSearchTrack()
        }, mainExecutor)
    }

    private fun updatePlayer(player: Player) {
        val track = player.currentMediaItem
        if (lyricsTrack != null && lyricsTrack != track?.mediaId) lyricsDialog?.dismiss()
        val details = track?.let { musicDetails(library, it.mediaId) }
        val originalSource = track?.let { musicSource(library, it.mediaId) }
        val playbackSource = track?.let { musicPlaybackSource(this, library, it.mediaId) }
        val streaming = playbackSource?.scheme == "https"
        val name = when {
            player.playerError != null -> if (streaming) "Couldn’t play this stream." else "Couldn’t play this track."
            streaming && player.playbackState == Player.STATE_BUFFERING -> "Buffering · ${details?.title.orEmpty()}"
            else -> details?.title ?: "No track selected"
        }
        mini.visibility = if (track == null) View.GONE else View.VISIBLE
        miniTitle.text = name
        miniArtist.text = details?.artist ?: ""
        miniArtist.visibility = if (details?.artist.isNullOrBlank()) View.GONE else View.VISIBLE
        miniPlay.renderPlayAction(player)
        miniNext.isEnabled = player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM) && player.hasNextMediaItem()
        miniNext.alpha = if (miniNext.isEnabled) 1f else .5f
        nowPlaying.renderTrack(name, details?.artist, details?.album, track?.isMusicRecommendation() == true)
        nowPlaying.renderShuffle(activeShuffle())
        nowPlaying.showSourceRepair(track != null && player.playerError != null, originalSource?.scheme == "https")
        nowPlaying.updateControls()
        updateFavorite(track?.mediaId)
        updateSleepTimer()
        nowPlaying.view.removeCallbacks(clock)
        clock.run()
        val source = playbackSource?.takeUnless { streaming }
        val artworkKey = source?.toString()
        if (artworkKey == artworkTrack) return
        artworkTrack = artworkKey
        renderPlaybackArtwork(null)
        if (source == null) return
        indexer.submit {
            val bitmap = decodeMusicCover(source, maxDimension = 1000)
            runOnUiThread {
                if (!isDestroyed && artworkTrack == artworkKey) renderPlaybackArtwork(bitmap)
            }
        }
    }

    private fun decodeMusicCover(source: Uri, maxDimension: Int): Bitmap? =
        decodeMusicArtwork(this, source, maxDimension)

    private fun renderPlaybackArtwork(bitmap: Bitmap?) {
        nowPlaying.renderArt(bitmap)
        miniArtwork.setImageBitmap(bitmap)
        miniArtwork.visibility = if (bitmap == null) View.GONE else View.VISIBLE
        miniArtworkFallback.visibility = if (bitmap == null) View.VISIBLE else View.GONE
    }

    private fun updateMiniProgress(player: Player) {
        val duration = player.duration
        miniProgress.visibility = if (duration > 0) View.VISIBLE else View.INVISIBLE
        miniProgress.progress = musicProgress(player.currentPosition, duration, miniProgress.max)
    }

    override fun onStop() {
        queueDialog?.dismiss()
        lyricsDialog?.dismiss()
        musicRequestDialog?.dismiss()
        library.unregisterOnSharedPreferenceChangeListener(libraryChanged)
        nowPlaying.view.removeCallbacks(clock)
        nowPlaying.player = null
        connection?.let(MediaController::releaseFuture)
        connection = null
        controller = null
        super.onStop()
    }

    private fun action(label: String, run: () -> Unit) = musicButton(label, run)

    private fun showLyrics() {
        val player = controller ?: return
        val id = player.currentMediaItem?.mediaId ?: return
        val key = MUSIC_LYRICS_PREFIX + id
        val lyrics = library.getString(key, null)?.let(::parseMusicLyrics)
        val builder = AlertDialog.Builder(this)
            .setTitle("Lyrics · ${title(id)}")
            .setNegativeButton("Close", null)
            .setPositiveButton(if (lyrics == null) "Choose file" else "Replace") { _, _ -> pickLyrics(id) }

        if (lyrics == null) {
            builder.setMessage("Find lyrics on LRCLIB or choose a UTF-8 .lrc or .txt file.")
                .setNeutralButton("Find lyrics") { _, _ -> findLyrics(id, player.duration) }
        } else {
            val lines = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(8), dp(20), dp(8))
            }
            val scroll = ScrollView(this).apply { addView(lines) }
            builder.setView(scroll)
            builder.setNeutralButton("Remove") { _, _ -> library.edit().remove(key).apply() }
            if (lyrics.lines.isEmpty()) {
                lines.addView(text(lyrics.plainText, 18f, ink).apply { setTextIsSelectable(true) })
            } else {
                val views = lyrics.lines.map { line ->
                    text(line.text.ifEmpty { "♪" }, 20f, MusicColors.muted).apply {
                        setPadding(0, dp(10), 0, dp(10))
                        setOnClickListener {
                            if (controller === player && player.currentMediaItem?.mediaId == id &&
                                player.isCurrentMediaItemSeekable) {
                                player.seekTo(line.startMs.coerceAtLeast(0))
                            }
                        }
                        lines.addView(this)
                    }
                }
                var previous = -1
                followLyrics = follow@{ position ->
                    val active = lyrics.activeLine(position)
                    if (active == previous) return@follow
                    views.getOrNull(previous)?.setTextColor(MusicColors.muted)
                    previous = active
                    val row = views.getOrNull(active)
                    row?.setTextColor(MusicColors.accent)
                    scroll.post {
                        if (previous == active) scroll.smoothScrollTo(0, row?.top?.minus(scroll.height / 4) ?: 0)
                    }
                }
            }
        }
        lyricsTrack = id
        lyricsDialog = builder.musicShow().apply {
            setOnDismissListener {
                followLyrics = null
                lyricsTrack = null
                lyricsDialog = null
            }
        }
        nowPlaying.view.removeCallbacks(clock)
        clock.run()
    }

    private fun findLyrics(id: String, durationMs: Long) {
        val details = musicDetails(library, id)
        if (details.artist.isNullOrBlank()) {
            AlertDialog.Builder(this).setTitle("Artist needed")
                .setMessage("Add the artist name in track details to look up lyrics.")
                .setNegativeButton("Close", null)
                .setPositiveButton("Edit track details") { _, _ -> editTrackDetails(id) }.musicShow()
            return
        }
        loadMusicRequest("Finding lyrics…", "Couldn’t look up lyrics", {
            MusicLyricsLookup.search(details, durationMs)
        }) { matches ->
            val dialog = AlertDialog.Builder(this).setTitle("LRCLIB · ${details.title}")
                .setNegativeButton("Close", null)
            if (matches.isEmpty()) {
                dialog.setMessage("No lyrics match this track.")
                    .setPositiveButton("Choose file") { _, _ -> pickLyrics(id) }
            } else {
                dialog.setItems(matches.map(MusicLyricsLookup.Match::label).toTypedArray()) { _, index ->
                    previewLyrics(id, matches[index])
                }
            }
            dialog.musicShow()
        }
    }

    private fun previewLyrics(id: String, match: MusicLyricsLookup.Match) {
        val parsed = parseMusicLyrics(match.text)
        val excerpt = if (match.synced) parsed.lines.asSequence().map(MusicLyricLine::text)
            .filter(String::isNotBlank).take(4).joinToString("\n")
        else parsed.plainText.lineSequence().filter(String::isNotBlank).take(4).joinToString("\n")
        AlertDialog.Builder(this).setTitle(match.label).setMessage(excerpt)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save lyrics") { _, _ ->
                indexer.submit {
                    val saved = id in library.getStringSet("tracks", emptySet()).orEmpty()
                    if (saved) library.edit().putString(MUSIC_LYRICS_PREFIX + id, match.text).apply()
                    runOnUiThread {
                        if (isDestroyed || isFinishing) return@runOnUiThread
                        if (saved && controller?.currentMediaItem?.mediaId == id) showLyrics()
                        else inkNotice(if (saved) "Lyrics saved" else "This track is no longer in the library.", DialogPalette.Music)
                    }
                }
            }.musicShow()
    }

    @Suppress("DEPRECATION")
    private fun pickLyrics(id: String) {
        pendingLyricsTrack = id
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }, PICK_MUSIC_LYRICS)
    }

    private fun importLyrics(id: String, source: Uri) {
        indexer.submit {
            val result = runCatching {
                val stream = contentResolver.openInputStream(source) ?: error("Couldn’t open the lyrics file.")
                val buffer = ByteArray(MAX_LYRICS_BYTES + 1)
                val size = stream.use {
                    var read = 0
                    while (read < buffer.size) {
                        val count = it.read(buffer, read, buffer.size - read)
                        if (count <= 0) break
                        read += count
                    }
                    read
                }
                require(size <= MAX_LYRICS_BYTES) { "Choose a lyrics file smaller than 32 KB." }
                val contents = buffer.decodeToString(endIndex = size, throwOnInvalidSequence = true)
                val parsed = parseMusicLyrics(contents)
                require(parsed.plainText.isNotBlank() || parsed.lines.any { it.text.isNotBlank() }) {
                    "This file has no lyrics."
                }
                require(id in library.getStringSet("tracks", emptySet()).orEmpty()) {
                    "This track is no longer in the library."
                }
                library.edit().putString(MUSIC_LYRICS_PREFIX + id, contents).apply()
            }
            runOnUiThread {
                if (!isDestroyed && !isFinishing) {
                    val message = if (result.isSuccess) "Lyrics saved"
                        else result.exceptionOrNull()?.message ?: "Couldn’t read the lyrics file."
                    inkNotice(message, DialogPalette.Music)
                }
            }
        }
    }

    private fun updateSleepTimer() {
        val timer = library.getLong(MUSIC_SLEEP_TIMER, 0)
        nowPlaying.renderSleepTimer(timer == MUSIC_SLEEP_AT_TRACK_END || timer > System.currentTimeMillis())
    }

    private fun chooseSleepTimer() {
        val timer = library.getLong(MUSIC_SLEEP_TIMER, 0)
        val remaining = (timer - System.currentTimeMillis()).coerceAtLeast(0)
        val title = when {
            timer == MUSIC_SLEEP_AT_TRACK_END -> "Sleep timer · End of track"
            remaining > 0 -> "Sleep timer · ${(remaining + 59999) / 60000} min left"
            else -> "Sleep timer"
        }
        val minutes = listOf(1, 5, 10, 15, 30, 45, 60)
        val labels = minutes.map { if (it == 1) "1 minute" else "$it minutes" } + "End of track"
        val dialog = AlertDialog.Builder(this).setTitle(title)
            .setItems(labels.toTypedArray()) { _, row ->
                val selected = minutes.getOrNull(row)?.let { System.currentTimeMillis() + it * 60_000L }
                    ?: MUSIC_SLEEP_AT_TRACK_END
                library.edit().putLong(MUSIC_SLEEP_TIMER, selected).apply()
            }.setNegativeButton("Close", null)
        if (timer != 0L) dialog.setNeutralButton("Turn off") { _, _ ->
            library.edit().remove(MUSIC_SLEEP_TIMER).apply()
        }
        dialog.musicShow()
    }

    private fun pick() {
        AlertDialog.Builder(this).setTitle("Add music")
            .setItems(arrayOf("Choose files", "Choose folder", "Add stream link", "Search online catalog", "Resume saved session")) { _, row ->
                when (row) {
                    0 -> openMusicFiles(PICK_MUSIC)
                    1 -> openMusicFolder()
                    2 -> editStreamLink()
                    3 -> searchOnlineMusic()
                    4 -> pickMusicSession()
                }
            }.setNegativeButton("Cancel", null).musicShow()
    }

    private fun searchOnlineMusic(initialQuery: String = "") {
        val query = EditText(this).apply {
            hint = "Artist or release"
            setSingleLine(true)
            filters = arrayOf(android.text.InputFilter.LengthFilter(120))
            setText(initialQuery)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Search Internet Archive")
            .setView(query)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Search", null)
            .musicShow()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val term = query.text.toString().trim()
            if (term.isEmpty()) {
                query.error = "Enter an artist or release"
                return@setOnClickListener
            }
            dialog.dismiss()
            loadMusicRequest("Searching Internet Archive…", "Couldn’t load the catalog", { MusicCatalog.search(term) }) { releases ->
                val results = AlertDialog.Builder(this)
                    .setTitle("Internet Archive results")
                    .setNegativeButton("Close", null)
                    .setNeutralButton("Search again") { _, _ -> searchOnlineMusic(term) }
                if (releases.isEmpty()) results.setMessage("No netlabel releases matched your search.")
                else results.setItems(releases.map(MusicCatalog.Release::label).toTypedArray()) { _, index ->
                    openCatalogRelease(releases[index], term)
                }
                results.musicShow()
            }
        }
    }

    private fun openCatalogRelease(release: MusicCatalog.Release, query: String) {
        loadMusicRequest("Loading release…", "Couldn’t load the release", { MusicCatalog.tracks(release) }) { tracks ->
            showCatalogTracks(release, query, tracks)
        }
    }

    private fun showCatalogTracks(release: MusicCatalog.Release, query: String, tracks: List<MusicCatalog.Track>) {
        val dialog = AlertDialog.Builder(this)
            .setTitle(release.title)
            .setNegativeButton("Close", null)
            .setNeutralButton("Search again") { _, _ -> searchOnlineMusic(query) }
        if (tracks.isEmpty()) dialog.setMessage("No public MP3 tracks are available for this release.")
        else dialog.setItems(tracks.map { it.details.title }.toTypedArray()) { _, index ->
            val track = tracks[index]
            AlertDialog.Builder(this).setTitle(track.details.title)
                .setNegativeButton("Back") { _, _ -> showCatalogTracks(release, query, tracks) }
                .setNeutralButton("Save track") { _, _ -> saveCatalogTrack(track, play = false) }
                .setPositiveButton("Save and play") { _, _ -> saveCatalogTrack(track, play = true) }
                .musicShow()
        }
        dialog.musicShow()
    }

    private fun <T> loadMusicRequest(message: String, errorTitle: String, fetch: () -> T, display: (T) -> Unit) {
        musicRequestDialog?.dismiss()
        val pending = AlertDialog.Builder(this).setMessage(message)
            .setNegativeButton("Cancel", null).musicShow()
        val request = catalogRequests.submit {
            val result = runCatching(fetch)
            runOnUiThread {
                if (isDestroyed || isFinishing || !pending.isShowing) return@runOnUiThread
                pending.dismiss()
                result.onSuccess(display).onFailure {
                    AlertDialog.Builder(this).setTitle(errorTitle)
                        .setMessage("Check your connection and try again.")
                        .setPositiveButton("Close", null).musicShow()
                }
            }
        }
        musicRequestDialog = pending
        pending.setOnDismissListener {
            request.cancel(true)
            if (musicRequestDialog === pending) musicRequestDialog = null
        }
    }

    private fun saveCatalogTrack(track: MusicCatalog.Track, play: Boolean) {
        indexer.submit {
            val known = library.getStringSet("tracks", emptySet()).orEmpty()
            val existing = known.firstOrNull { musicSource(library, it).toString() == track.url }
            val id = existing ?: java.util.UUID.randomUUID().toString()
            if (existing == null) {
                library.edit().putString(MUSIC_SOURCE_PREFIX + id, track.url)
                    .putString(MUSIC_DETAILS_PREFIX + id, track.details.encode())
                    .putLong("added:$id", System.currentTimeMillis())
                    .putStringSet("tracks", known + id)
                    .apply()
            }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                renderLibrary()
                if (play && controller?.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS) == true) {
                    playTracks(listOf(id), 0)
                } else {
                    inkNotice("Track in library", DialogPalette.Music)
                }
            }
        }
    }

    private fun downloadMusic(id: String) {
        val source = parseMusicStreamUrl(musicSource(library, id).toString()) ?: return
        if (!pendingDownloads.add(id)) return
        inkNotice("Downloading track…", DialogPalette.Music)
        downloads.submit {
            val result = runCatching {
                val temp = java.io.File.createTempFile("music-", ".part", cacheDir)
                try {
                    MusicDownloads.fetch(source, temp)
                    withMusicMetadata(Uri.fromFile(temp)) { }
                    synchronized(MusicDownloads) {
                        require(id in library.getStringSet("tracks", emptySet()).orEmpty() &&
                            musicSource(library, id).toString() == source) { "The stream link changed." }
                        if (MusicDownloads.file(this, library, id) == null) {
                            val folder = MusicDownloads.directory(this)
                            check(folder.isDirectory || folder.mkdirs()) { "Couldn’t open offline storage." }
                            val name = java.util.UUID.randomUUID().toString() + ".audio"
                            check(temp.renameTo(java.io.File(folder, name))) { "Couldn’t save the offline copy." }
                            library.edit().putString(MUSIC_DOWNLOAD_PREFIX + id, name).apply()
                        }
                    }
                } finally {
                    temp.delete()
                }
            }
            runOnUiThread {
                pendingDownloads.remove(id)
                if (isDestroyed || isFinishing) return@runOnUiThread
                val message = if (result.isSuccess) "Track available offline"
                    else "Couldn’t download this track."
                inkNotice(message, DialogPalette.Music)
            }
        }
    }

    private fun removeMusicDownload(id: String) {
        indexer.submit {
            synchronized(MusicDownloads) {
                val file = MusicDownloads.file(this, library, id)
                library.edit().remove(MUSIC_DOWNLOAD_PREFIX + id).apply()
                file?.delete()
            }
        }
    }

    private fun editPlaybackSource(id: String) {
        if (musicSource(library, id).scheme == "https") editStreamLink(id) else pickTrackSource(id)
    }

    private fun editStreamLink(existingId: String? = null) {
        val url = EditText(this).apply {
            hint = "HTTPS audio link"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setText(existingId?.let { musicSource(library, it).toString() }.orEmpty())
        }
        val name = EditText(this).apply {
            hint = "Track title"
            setSingleLine(true)
        }
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(20), 0)
            addView(url)
            if (existingId == null) addView(name)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (existingId == null) "Add stream link" else "Edit stream link")
            .setMessage("Use a direct HTTPS link to an audio file, such as an MP3.")
            .setView(fields)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .musicShow()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val source = parseMusicStreamUrl(url.text.toString())
            if (source == null) {
                url.error = "Enter a valid HTTPS audio link"
                return@setOnClickListener
            }
            val title = name.text.toString().trim()
            if (existingId == null && title.isEmpty()) {
                name.error = "Enter a track title"
                return@setOnClickListener
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
            indexer.submit {
                val error = synchronized(MusicDownloads) {
                    val tracks = library.getStringSet("tracks", emptySet()).orEmpty()
                    val error = when {
                        existingId != null && existingId !in tracks -> "This track is no longer in the library."
                        tracks.any { it != existingId && musicSource(library, it).toString() == source } ->
                            "This link already belongs to a track."
                        else -> null
                    }
                    if (error == null) {
                        val id = existingId ?: java.util.UUID.randomUUID().toString()
                        val edit = library.edit().putString(MUSIC_SOURCE_PREFIX + id, source)
                        if (existingId == null) {
                            edit.putString(MUSIC_DETAILS_PREFIX + id, MusicDetails(title, null, null, null).encode())
                                .putLong("added:$id", System.currentTimeMillis())
                                .putStringSet("tracks", tracks + id)
                        }
                        val stale = if (existingId != null && musicSource(library, id).toString() != source) {
                            edit.remove(MUSIC_DOWNLOAD_PREFIX + id)
                            MusicDownloads.file(this, library, id)
                        } else null
                        edit.apply()
                        stale?.delete()
                    }
                    error
                }
                runOnUiThread {
                    if (isDestroyed || isFinishing) return@runOnUiThread
                    if (error == null) {
                        renderLibrary()
                        dialog.dismiss()
                        inkNotice("Stream link saved", DialogPalette.Music)
                    } else if (dialog.isShowing) {
                        url.error = error
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun openMusicFolder() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_MUSIC_FOLDER)
    }

    private fun pickTrackSource(id: String) {
        AlertDialog.Builder(this).setTitle("Locate ${title(id)}")
            .setMessage("Choose another copy of this recording to keep its playlists, favorites, and history.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Choose file") { _, _ ->
                pendingMusicSourceId = id
                openMusicFiles(PICK_MUSIC_SOURCE)
            }.musicShow()
    }

    @Suppress("DEPRECATION")
    private fun openMusicFiles(request: Int) {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/*", "application/ogg"))
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, request == PICK_MUSIC)
        }, request)
    }

    @Deprecated("Uses the platform file picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_PLAYLIST_COVER) {
            val id = pendingPlaylistCover
            val uri = data?.data
            pendingPlaylistCover = null
            if (resultCode == RESULT_OK && id != null && uri != null) importPlaylistCover(id, uri)
            return
        }
        if (requestCode == EXPORT_MUSIC_PLAYLIST) {
            val contents = pendingPlaylistFile
            pendingPlaylistFile = null
            val uri = data?.data
            if (resultCode == RESULT_OK && contents != null && uri != null) {
                writeMusicDocument(uri, contents, "Playlist")
            }
            return
        }
        if (requestCode == IMPORT_MUSIC_PLAYLIST) {
            if (resultCode == RESULT_OK) data?.data?.let(::readPlaylistFile)
            return
        }
        if (requestCode == EXPORT_MUSIC_SESSION) {
            val document = pendingMusicSession
            pendingMusicSession = null
            val uri = data?.data
            if (resultCode == RESULT_OK && document != null && uri != null) writeMusicDocument(uri, document, "Playback session")
            return
        }
        if (requestCode == IMPORT_MUSIC_SESSION) {
            if (resultCode == RESULT_OK) data?.data?.let(::readMusicSession)
            return
        }
        if (requestCode == PICK_MUSIC_LYRICS) {
            val id = pendingLyricsTrack
            pendingLyricsTrack = null
            val source = data?.data
            if (resultCode == RESULT_OK && id != null && source != null) importLyrics(id, source)
            return
        }
        if (requestCode == PICK_MUSIC_SOURCE) {
            val id = pendingMusicSourceId
            pendingMusicSourceId = null
            val source = data?.data
            if (resultCode == RESULT_OK && id != null && source != null) replaceTrackSource(id, source)
            return
        }
        if (resultCode != RESULT_OK || data == null) return
        when (requestCode) {
            PICK_MUSIC -> {
                val uris = data.clipData?.let { clips -> List(clips.itemCount) { clips.getItemAt(it).uri } }
                    ?: listOfNotNull(data.data)
                indexer.submit {
                    indexMusic(uris.distinct().map { MediaDocument(musicFilename(it), it) }, grantFiles = true)
                }
            }
            PICK_MUSIC_FOLDER -> data.data?.let { tree ->
                indexer.submit {
                    val documents = runCatching {
                        contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        discoverDocuments(contentResolver, tree, limit = 10_000) { path ->
                            AudioFormats.accepts(path.substringAfterLast('.', ""))
                        }.second
                    }.getOrElse { failure ->
                        showMusicImportStatus(failure.message ?: "Couldn’t open this folder.")
                        return@submit
                    }
                    indexMusic(documents, grantFiles = false)
                }
            }
        }
    }

    private fun musicFilename(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: "Track"

    private fun musicDocumentKey(uri: Uri): Pair<String?, String> =
        uri.authority to (runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: uri.toString())

    private fun localMusicFileKey(uri: Uri): Pair<Long, Long>? {
        val localProviders = setOf("com.android.externalstorage.documents",
            "com.android.providers.downloads.documents", "com.android.providers.media.documents")
        if (uri.authority !in localProviders) return null
        return runCatching {
            contentResolver.openFileDescriptor(uri, "r")?.use { descriptor ->
                val stat = Os.fstat(descriptor.fileDescriptor)
                if (OsConstants.S_ISREG(stat.st_mode)) stat.st_dev to stat.st_ino else null
            }
        }.getOrNull()
    }

    private fun indexMusic(documents: List<MediaDocument>, grantFiles: Boolean) {
        if (documents.isEmpty()) {
            showMusicImportStatus("No supported audio files found.")
            return
        }
        val tracks = library.getStringSet("tracks", emptySet()).orEmpty().toMutableSet()
        val sources = tracks.map { musicSource(library, it) }
        val existing = sources.mapTo(mutableSetOf(), ::musicDocumentKey)
        val localFiles by lazy { sources.mapNotNull(::localMusicFileKey).toMutableSet() }
        val edit = library.edit()
        var count = 0
        var skipped = 0
        var unreadable = 0
        for ((name, uri) in documents) {
            val key = musicDocumentKey(uri)
            if (key in existing || uri.toString() in tracks) {
                skipped++
                continue
            }
            val localKey = localMusicFileKey(uri)
            if (localKey != null && localKey in localFiles) {
                skipped++
                continue
            }
            val imported = runCatching {
                withMusicMetadata(uri) { retriever ->
                    if (grantFiles) contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    fun tag(key: Int) = retriever.extractMetadata(key)?.trim()?.take(250)?.takeIf(String::isNotEmpty)
                    val title = tag(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: comicDisplayTitle(name.substringAfterLast('/'))
                    val artist = tag(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    val album = tag(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                    val albumArtist = tag(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                    val disc = tag(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)?.substringBefore('/')?.toIntOrNull() ?: 0
                    val number = tag(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)?.substringBefore('/')?.toIntOrNull() ?: 0
                    edit.putString("title:$uri", title)
                        .putString("artist:$uri", artist)
                        .putString("album:$uri", album)
                        .putString("album-artist:$uri", albumArtist)
                        .putInt("disc:$uri", disc)
                        .putInt("track:$uri", number)
                        .putLong("added:$uri", System.currentTimeMillis())
                }
            }.isSuccess
            if (imported) {
                tracks.add(uri.toString())
                existing.add(key)
                if (localKey != null) localFiles.add(localKey)
                count++
            } else unreadable++
        }
        edit.putStringSet("tracks", tracks).apply()
        val result = buildList {
            add("Added $count tracks")
            if (skipped > 0) add("$skipped already in library")
            if (unreadable > 0) add("$unreadable unreadable")
        }.joinToString(" · ")
        showMusicImportStatus(result)
    }

    private fun showMusicImportStatus(message: String) {
        runOnUiThread {
            if (!isDestroyed) {
                renderLibrary()
                inkNotice(message, DialogPalette.Music, long = true)
            }
        }
    }

    private fun <T> withMusicMetadata(uri: Uri, read: (MediaMetadataRetriever) -> T): T {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(this, uri)
            val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
            require(hasAudio && !hasVideo)
            return read(retriever)
        } finally {
            retriever.release()
        }
    }

    private fun replaceTrackSource(id: String, source: Uri) {
        indexer.submit {
            val tracks = library.getStringSet("tracks", emptySet()).orEmpty()
            val message = when {
                id !in tracks -> "This track is no longer in the library."
                tracks.any { it != id && musicDocumentKey(musicSource(library, it)) == musicDocumentKey(source) } -> "This file already belongs to another track."
                else -> {
                    val restored = runCatching {
                        withMusicMetadata(source) { }
                        contentResolver.takePersistableUriPermission(source, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        library.edit().putString("$MUSIC_SOURCE_PREFIX$id", source.toString()).apply()
                    }.isSuccess
                    if (restored) "File linked." else "Couldn’t link this file. Choose a readable audio file."
                }
            }
            runOnUiThread {
                if (!isDestroyed) inkNotice(message, DialogPalette.Music, long = true)
            }
        }
    }

    override fun onDestroy() {
        downloads.shutdown()
        catalogRequests.shutdownNow()
        indexer.shutdown()
        super.onDestroy()
    }
}
