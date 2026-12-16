package dev.inkframe

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID

internal data class PodcastPlaylist(
    val id: String,
    val name: String,
    val episodeIds: List<String>,
    val createdAtMs: Long,
)

internal data class PodcastHistoryEntry(
    val episodeId: String,
    val feedUrl: String,
    val showTitle: String,
    val episodeTitle: String,
    val imageUrl: String,
    val playedAtMs: Long,
    val positionMs: Long,
    val durationMs: Long,
)

/**
 * Pure-Kotlin helpers for cache TTL validation, RSS staleness checks, playlist reordering,
 * and discovery list serialization (100% JVM unit-testable without SQLite stubs).
 */
internal object PodcastLibraryLogic {
    const val DEFAULT_REFRESH_STALE_MS = 30L * 60_000L
    const val DISCOVERY_CACHE_TTL_MS = 20L * 60_000L

    fun isCacheValid(cachedAtMs: Long, ttlMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean =
        cachedAtMs > 0L && ttlMs > 0L && (nowMs - cachedAtMs) in 0L..ttlMs

    fun isFeedStale(lastRefreshedMs: Long, staleIntervalMs: Long = DEFAULT_REFRESH_STALE_MS, nowMs: Long = System.currentTimeMillis()): Boolean =
        lastRefreshedMs <= 0L || (nowMs - lastRefreshedMs) >= staleIntervalMs

    fun reorderPlaylist(ids: List<String>, fromIndex: Int, toIndex: Int): List<String> {
        if (fromIndex !in ids.indices || toIndex !in ids.indices || fromIndex == toIndex) return ids
        val mutable = ids.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        return mutable
    }

    fun encodeDiscoveryList(items: List<DiscoveredPodcast>): String = buildString {
        append('[')
        items.forEachIndexed { idx, p ->
            if (idx > 0) append(',')
            append('{')
            append("\"feedUrl\":\"").append(MiniJson.escape(p.feedUrl)).append("\",")
            append("\"title\":\"").append(MiniJson.escape(p.title)).append("\",")
            append("\"author\":\"").append(MiniJson.escape(p.author)).append("\",")
            append("\"description\":\"").append(MiniJson.escape(p.description)).append("\",")
            append("\"imageUrl\":\"").append(MiniJson.escape(p.imageUrl)).append("\",")
            append("\"category\":\"").append(MiniJson.escape(p.category)).append("\",")
            append("\"language\":\"").append(MiniJson.escape(p.language)).append("\",")
            append("\"podcastIndexId\":").append(p.podcastIndexId).append(',')
            append("\"websiteUrl\":\"").append(MiniJson.escape(p.websiteUrl)).append("\",")
            append("\"source\":\"").append(MiniJson.escape(p.source)).append("\"")
            append('}')
        }
        append(']')
    }

    fun decodeDiscoveryList(raw: String?): List<DiscoveredPodcast> {
        if (raw.isNullOrBlank()) return emptyList()
        return MiniJson.parseObjectsArray(raw).mapNotNull { m ->
            val url = m["feedUrl"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = m["title"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            DiscoveredPodcast(
                feedUrl = url,
                title = title,
                author = m["author"].orEmpty(),
                description = m["description"].orEmpty(),
                imageUrl = m["imageUrl"].orEmpty(),
                category = m["category"].orEmpty(),
                language = m["language"].orEmpty().ifBlank { "en" },
                podcastIndexId = m["podcastIndexId"]?.toLongOrNull() ?: 0L,
                websiteUrl = m["websiteUrl"].orEmpty(),
                source = m["source"].orEmpty().ifBlank { "cache" },
            )
        }
    }
}

/**
 * Local SQLite database (`podcasts.db`) reusing Inkframe's native `SQLiteOpenHelper` pattern:
 * persists followed & cached preview shows, episodes, saved episodes, custom playlists,
 * chronological listening history, and TTL-bounded Podcast Index / directory discovery caches.
 */
internal class PodcastDatabase(context: Context) : SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        runCatching { db.execSQL("PRAGMA synchronous = NORMAL") }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE shows (
                feed_url TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                author TEXT NOT NULL DEFAULT '',
                description TEXT NOT NULL DEFAULT '',
                image_url TEXT NOT NULL DEFAULT '',
                website_url TEXT NOT NULL DEFAULT '',
                copyright TEXT NOT NULL DEFAULT '',
                language TEXT NOT NULL DEFAULT '',
                category TEXT NOT NULL DEFAULT '',
                etag TEXT NOT NULL DEFAULT '',
                last_modified TEXT NOT NULL DEFAULT '',
                last_refreshed_ms INTEGER NOT NULL DEFAULT 0,
                followed INTEGER NOT NULL DEFAULT 1,
                downloads_permitted INTEGER NOT NULL DEFAULT 1
            )""".trimIndent(),
        )
        db.execSQL(
            """CREATE TABLE episodes (
                id TEXT PRIMARY KEY,
                feed_url TEXT NOT NULL,
                show_title TEXT NOT NULL,
                title TEXT NOT NULL,
                audio_url TEXT NOT NULL,
                audio_mime TEXT NOT NULL DEFAULT '',
                audio_bytes INTEGER NOT NULL DEFAULT 0,
                image_url TEXT NOT NULL DEFAULT '',
                pub_date TEXT NOT NULL DEFAULT '',
                pub_epoch_ms INTEGER NOT NULL DEFAULT 0,
                duration_sec INTEGER NOT NULL DEFAULT 0,
                summary TEXT NOT NULL DEFAULT '',
                transcript_url TEXT NOT NULL DEFAULT '',
                download_permitted INTEGER NOT NULL DEFAULT 1,
                sort_order INTEGER NOT NULL DEFAULT 0
            )""".trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_episodes_feed ON episodes(feed_url, sort_order)")
        db.execSQL(
            """CREATE TABLE saved_episodes (
                episode_id TEXT PRIMARY KEY,
                saved_at_ms INTEGER NOT NULL
            )""".trimIndent(),
        )
        db.execSQL(
            """CREATE TABLE playlists (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                created_at_ms INTEGER NOT NULL
            )""".trimIndent(),
        )
        db.execSQL(
            """CREATE TABLE playlist_items (
                playlist_id TEXT NOT NULL,
                episode_id TEXT NOT NULL,
                sort_order INTEGER NOT NULL,
                PRIMARY KEY(playlist_id, episode_id)
            )""".trimIndent(),
        )
        db.execSQL(
            """CREATE TABLE listening_history (
                episode_id TEXT PRIMARY KEY,
                feed_url TEXT NOT NULL,
                show_title TEXT NOT NULL,
                episode_title TEXT NOT NULL,
                image_url TEXT NOT NULL DEFAULT '',
                played_at_ms INTEGER NOT NULL,
                position_ms INTEGER NOT NULL DEFAULT 0,
                duration_ms INTEGER NOT NULL DEFAULT 0
            )""".trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_history_played ON listening_history(played_at_ms DESC)")
        db.execSQL(
            """CREATE TABLE discovery_cache (
                cache_key TEXT PRIMARY KEY,
                payload_json TEXT NOT NULL,
                cached_at_ms INTEGER NOT NULL,
                ttl_ms INTEGER NOT NULL
            )""".trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Initial schema v1
    }

    fun upsertShow(show: PodcastShow, followed: Boolean) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existingFollowed = db.query("shows", arrayOf("followed"), "feed_url = ?", arrayOf(show.feedUrl), null, null, null).use { c ->
                if (c.moveToFirst()) c.getInt(0) == 1 else false
            }
            val finalFollowed = followed || existingFollowed
            val cv = ContentValues().apply {
                put("feed_url", show.feedUrl)
                put("title", show.title)
                put("author", show.author)
                put("description", show.description)
                put("image_url", show.imageUrl)
                put("website_url", show.websiteUrl)
                put("copyright", show.copyright)
                put("language", show.language)
                put("category", show.category)
                put("etag", show.etag)
                put("last_modified", show.lastModified)
                put("last_refreshed_ms", show.lastRefreshedMs)
                put("followed", if (finalFollowed) 1 else 0)
                put("downloads_permitted", if (show.downloadsPermitted) 1 else 0)
            }
            db.insertWithOnConflict("shows", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            show.episodes.forEachIndexed { idx, ep ->
                val ecv = ContentValues().apply {
                    put("id", ep.id)
                    put("feed_url", show.feedUrl)
                    put("show_title", ep.showTitle.ifBlank { show.title })
                    put("title", ep.title)
                    put("audio_url", ep.audioUrl)
                    put("audio_mime", ep.audioMimeType)
                    put("audio_bytes", ep.audioSizeBytes)
                    put("image_url", ep.imageUrl.ifBlank { show.imageUrl })
                    put("pub_date", ep.pubDate)
                    put("pub_epoch_ms", ep.pubEpochMs)
                    put("duration_sec", ep.durationSeconds)
                    put("summary", ep.summary)
                    put("transcript_url", ep.transcriptUrl)
                    put("download_permitted", if (ep.downloadPermitted) 1 else 0)
                    put("sort_order", idx)
                }
                db.insertWithOnConflict("episodes", null, ecv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun setFollowed(feedUrl: String, followed: Boolean) {
        val cv = ContentValues().apply { put("followed", if (followed) 1 else 0) }
        writableDatabase.update("shows", cv, "feed_url = ?", arrayOf(feedUrl))
    }

    fun touchShowRefreshed(feedUrl: String, timestampMs: Long = System.currentTimeMillis()) {
        val cv = ContentValues().apply { put("last_refreshed_ms", timestampMs) }
        writableDatabase.update("shows", cv, "feed_url = ?", arrayOf(feedUrl))
    }

    fun isFollowing(feedUrl: String): Boolean =
        readableDatabase.query("shows", arrayOf("followed"), "LOWER(feed_url) = LOWER(?)", arrayOf(feedUrl), null, null, null).use { c ->
            c.moveToFirst() && c.getInt(0) == 1
        }

    fun loadShow(feedUrl: String): PodcastShow? =
        readableDatabase.query("shows", null, "LOWER(feed_url) = LOWER(?)", arrayOf(feedUrl), null, null, null).use { c ->
            if (!c.moveToFirst()) null else readShowRow(c)
        }

    fun loadShows(followedOnly: Boolean = true): List<PodcastShow> {
        val sel = if (followedOnly) "followed = 1" else null
        return readableDatabase.query("shows", null, sel, null, null, null, "last_refreshed_ms DESC").use { c ->
            buildList {
                while (c.moveToNext()) add(readShowRow(c))
            }
        }
    }

    fun findEpisodeById(episodeId: String): PodcastEpisode? =
        readableDatabase.query("episodes", null, "id = ?", arrayOf(episodeId), null, null, null).use { c ->
            if (!c.moveToFirst()) null else readEpisodeRow(c)
        }

    fun searchEpisodes(query: String, limit: Int = 50): List<PodcastEpisode> {
        val pattern = "%${query.trim()}%"
        return readableDatabase.query(
            "episodes",
            null,
            "title LIKE ? OR show_title LIKE ? OR summary LIKE ?",
            arrayOf(pattern, pattern, pattern),
            null,
            null,
            "pub_epoch_ms DESC, sort_order ASC",
            limit.coerceIn(1, 100).toString(),
        ).use { c ->
            buildList { while (c.moveToNext()) add(readEpisodeRow(c)) }
        }
    }

    // --- Saved Episodes ---

    fun isSaved(episodeId: String): Boolean =
        readableDatabase.query("saved_episodes", arrayOf("episode_id"), "episode_id = ?", arrayOf(episodeId), null, null, null).use {
            it.moveToFirst()
        }

    fun savedEpisodeIds(): Set<String> =
        readableDatabase.query("saved_episodes", arrayOf("episode_id"), null, null, null, null, null).use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(0)) }
        }

    fun setSaved(episodeId: String, saved: Boolean) {
        if (saved) {
            val cv = ContentValues().apply {
                put("episode_id", episodeId)
                put("saved_at_ms", System.currentTimeMillis())
            }
            writableDatabase.insertWithOnConflict("saved_episodes", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } else {
            writableDatabase.delete("saved_episodes", "episode_id = ?", arrayOf(episodeId))
        }
    }

    fun savedEpisodes(): List<PodcastEpisode> = readableDatabase.rawQuery(
        """SELECT e.* FROM episodes e
           INNER JOIN saved_episodes s ON e.id = s.episode_id
           ORDER BY s.saved_at_ms DESC""".trimIndent(),
        null,
    ).use { c ->
        buildList { while (c.moveToNext()) add(readEpisodeRow(c)) }
    }

    // --- Custom Playlists ---

    fun playlists(): List<PodcastPlaylist> {
        val db = readableDatabase
        val heads = db.query("playlists", null, null, null, null, null, "created_at_ms DESC").use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(Triple(c.getString(0), c.getString(1), c.getLong(2)))
                }
            }
        }
        return heads.map { (id, name, createdAt) ->
            val epIds = db.query("playlist_items", arrayOf("episode_id"), "playlist_id = ?", arrayOf(id), null, null, "sort_order ASC").use { ic ->
                buildList { while (ic.moveToNext()) add(ic.getString(0)) }
            }
            PodcastPlaylist(id, name, epIds, createdAt)
        }
    }

    fun createPlaylist(name: String): PodcastPlaylist {
        val clean = name.trim().take(80).ifBlank { "My Playlist" }
        val id = "pl-" + UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("id", id)
            put("name", clean)
            put("created_at_ms", now)
        }
        writableDatabase.insertWithOnConflict("playlists", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        return PodcastPlaylist(id, clean, emptyList(), now)
    }

    fun renamePlaylist(playlistId: String, newName: String) {
        val clean = newName.trim().take(80)
        if (clean.isEmpty()) return
        val cv = ContentValues().apply { put("name", clean) }
        writableDatabase.update("playlists", cv, "id = ?", arrayOf(playlistId))
    }

    fun deletePlaylist(playlistId: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("playlist_items", "playlist_id = ?", arrayOf(playlistId))
            db.delete("playlists", "id = ?", arrayOf(playlistId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun addEpisodeToPlaylist(playlistId: String, episodeId: String) {
        val nextOrder = readableDatabase.rawQuery(
            "SELECT COALESCE(MAX(sort_order), -1) + 1 FROM playlist_items WHERE playlist_id = ?",
            arrayOf(playlistId),
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        val cv = ContentValues().apply {
            put("playlist_id", playlistId)
            put("episode_id", episodeId)
            put("sort_order", nextOrder)
        }
        writableDatabase.insertWithOnConflict("playlist_items", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun removeEpisodeFromPlaylist(playlistId: String, episodeId: String) {
        writableDatabase.delete("playlist_items", "playlist_id = ? AND episode_id = ?", arrayOf(playlistId, episodeId))
    }

    fun playlistEpisodes(playlistId: String): List<PodcastEpisode> = readableDatabase.rawQuery(
        """SELECT e.* FROM episodes e
           INNER JOIN playlist_items pi ON e.id = pi.episode_id
           WHERE pi.playlist_id = ?
           ORDER BY pi.sort_order ASC""".trimIndent(),
        arrayOf(playlistId),
    ).use { c ->
        buildList { while (c.moveToNext()) add(readEpisodeRow(c)) }
    }

    // --- Listening History ---

    fun recordHistory(episode: PodcastEpisode, positionMs: Long, durationMs: Long, playedAtMs: Long = System.currentTimeMillis()) {
        val cv = ContentValues().apply {
            put("episode_id", episode.id)
            put("feed_url", episode.feedUrl)
            put("show_title", episode.showTitle)
            put("episode_title", episode.title)
            put("image_url", episode.imageUrl)
            put("played_at_ms", playedAtMs)
            put("position_ms", positionMs.coerceAtLeast(0L))
            put("duration_ms", durationMs.coerceAtLeast(0L))
        }
        writableDatabase.insertWithOnConflict("listening_history", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun listeningHistory(limit: Int = 60): List<PodcastHistoryEntry> =
        readableDatabase.query(
            "listening_history",
            null,
            null,
            null,
            null,
            null,
            "played_at_ms DESC",
            limit.coerceIn(1, 200).toString(),
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(
                        PodcastHistoryEntry(
                            episodeId = c.getString(c.getColumnIndexOrThrow("episode_id")),
                            feedUrl = c.getString(c.getColumnIndexOrThrow("feed_url")),
                            showTitle = c.getString(c.getColumnIndexOrThrow("show_title")),
                            episodeTitle = c.getString(c.getColumnIndexOrThrow("episode_title")),
                            imageUrl = c.getString(c.getColumnIndexOrThrow("image_url")),
                            playedAtMs = c.getLong(c.getColumnIndexOrThrow("played_at_ms")),
                            positionMs = c.getLong(c.getColumnIndexOrThrow("position_ms")),
                            durationMs = c.getLong(c.getColumnIndexOrThrow("duration_ms")),
                        ),
                    )
                }
            }
        }

    fun clearHistory() {
        writableDatabase.delete("listening_history", null, null)
    }

    // --- Discovery API TTL Cache ---

    fun getCachedDiscovery(cacheKey: String, nowMs: Long = System.currentTimeMillis()): List<DiscoveredPodcast>? {
        return readableDatabase.query("discovery_cache", arrayOf("payload_json", "cached_at_ms", "ttl_ms"),
            "cache_key = ?", arrayOf(cacheKey), null, null, null).use { c ->
            if (!c.moveToFirst()) return null
            val json = c.getString(0)
            val cachedAt = c.getLong(1)
            val ttl = c.getLong(2)
            if (PodcastLibraryLogic.isCacheValid(cachedAt, ttl, nowMs)) PodcastLibraryLogic.decodeDiscoveryList(json)
            else null
        }
    }

    fun putCachedDiscovery(cacheKey: String, items: List<DiscoveredPodcast>, ttlMs: Long = PodcastLibraryLogic.DISCOVERY_CACHE_TTL_MS) {
        val cv = ContentValues().apply {
            put("cache_key", cacheKey)
            put("payload_json", PodcastLibraryLogic.encodeDiscoveryList(items))
            put("cached_at_ms", System.currentTimeMillis())
            put("ttl_ms", ttlMs)
        }
        writableDatabase.insertWithOnConflict("discovery_cache", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun readShowRow(c: Cursor): PodcastShow {
        val feedUrl = c.getString(c.getColumnIndexOrThrow("feed_url"))
        val episodes = readableDatabase.query("episodes", null, "feed_url = ?", arrayOf(feedUrl), null, null, "sort_order ASC").use { ec ->
            buildList { while (ec.moveToNext()) add(readEpisodeRow(ec)) }
        }
        return PodcastShow(
            feedUrl = feedUrl,
            title = c.getString(c.getColumnIndexOrThrow("title")),
            author = c.getString(c.getColumnIndexOrThrow("author")),
            description = c.getString(c.getColumnIndexOrThrow("description")),
            imageUrl = c.getString(c.getColumnIndexOrThrow("image_url")),
            lastRefreshedMs = c.getLong(c.getColumnIndexOrThrow("last_refreshed_ms")),
            episodes = episodes,
            websiteUrl = c.getString(c.getColumnIndexOrThrow("website_url")),
            copyright = c.getString(c.getColumnIndexOrThrow("copyright")),
            language = c.getString(c.getColumnIndexOrThrow("language")),
            category = c.getString(c.getColumnIndexOrThrow("category")),
            etag = c.getString(c.getColumnIndexOrThrow("etag")),
            lastModified = c.getString(c.getColumnIndexOrThrow("last_modified")),
            downloadsPermitted = c.getInt(c.getColumnIndexOrThrow("downloads_permitted")) == 1,
        )
    }

    private fun readEpisodeRow(c: Cursor): PodcastEpisode {
        val summary = c.getString(c.getColumnIndexOrThrow("summary"))
        return PodcastEpisode(
            id = c.getString(c.getColumnIndexOrThrow("id")),
            feedUrl = c.getString(c.getColumnIndexOrThrow("feed_url")),
            showTitle = c.getString(c.getColumnIndexOrThrow("show_title")),
            title = c.getString(c.getColumnIndexOrThrow("title")),
            audioUrl = c.getString(c.getColumnIndexOrThrow("audio_url")),
            pubDate = c.getString(c.getColumnIndexOrThrow("pub_date")),
            durationSeconds = c.getInt(c.getColumnIndexOrThrow("duration_sec")),
            summary = summary,
            transcriptUrl = c.getString(c.getColumnIndexOrThrow("transcript_url")),
            chapters = PodcastEngine.parseShowNoteTimestamps(summary),
            imageUrl = c.getString(c.getColumnIndexOrThrow("image_url")),
            audioMimeType = c.getString(c.getColumnIndexOrThrow("audio_mime")),
            audioSizeBytes = c.getLong(c.getColumnIndexOrThrow("audio_bytes")),
            pubEpochMs = c.getLong(c.getColumnIndexOrThrow("pub_epoch_ms")),
            downloadPermitted = c.getInt(c.getColumnIndexOrThrow("download_permitted")) == 1,
        )
    }

    companion object {
        private const val DB_NAME = "podcasts.db"
        private const val DB_VERSION = 1
        @Volatile private var shared: PodcastDatabase? = null

        fun get(context: Context): PodcastDatabase =
            shared ?: synchronized(this) {
                shared ?: PodcastDatabase(context.applicationContext).also { shared = it }
            }
    }
}
