package dev.inkframe

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

internal data class FeedHistoryEntry(
    val articleId: String,
    val feedUrl: String,
    val feedTitle: String,
    val pillar: String,
    val title: String,
    val link: String,
    val thumbnailUrl: String,
    val readAtMs: Long,
    val readMinutes: Int,
)

/**
 * WAL-enabled SQLite persistence (`feeds.db`) for Inkframe's Essential Daily Reading
 * & RSS/Atom Subscriptions:
 * - Subscribed & unsubscribed sources (so unsubscribing from any preloaded source sticks permanently)
 * - Parsed real articles with thumbnails, publication epochs, reading time, and offline cached text
 * - Bookmarks (`feed_bookmarks`)
 * - Chronological Reading History (`feed_reading_history`)
 */
internal class FeedDatabase(context: Context) : SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        runCatching { db.execSQL("PRAGMA synchronous = NORMAL") }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE feed_sources (
                feed_url TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                site_url TEXT NOT NULL DEFAULT '',
                description TEXT NOT NULL DEFAULT '',
                pillar TEXT NOT NULL DEFAULT 'custom',
                content_policy TEXT NOT NULL DEFAULT 'publisher_excerpt',
                license_note TEXT NOT NULL DEFAULT '',
                etag TEXT NOT NULL DEFAULT '',
                last_modified TEXT NOT NULL DEFAULT '',
                last_refreshed_ms INTEGER NOT NULL DEFAULT 0,
                last_error TEXT NOT NULL DEFAULT '',
                subscribed INTEGER NOT NULL DEFAULT 1,
                is_preloaded INTEGER NOT NULL DEFAULT 0
            )""".trimIndent(),
        )
        db.execSQL(
            """CREATE TABLE feed_articles (
                id TEXT PRIMARY KEY,
                feed_url TEXT NOT NULL,
                feed_title TEXT NOT NULL,
                pillar TEXT NOT NULL DEFAULT 'custom',
                title TEXT NOT NULL,
                link TEXT NOT NULL DEFAULT '',
                author TEXT NOT NULL DEFAULT '',
                pub_date TEXT NOT NULL DEFAULT '',
                pub_epoch_ms INTEGER NOT NULL DEFAULT 0,
                thumbnail_url TEXT NOT NULL DEFAULT '',
                excerpt TEXT NOT NULL DEFAULT '',
                content_html TEXT NOT NULL DEFAULT '',
                read_minutes INTEGER NOT NULL DEFAULT 1,
                is_full_text INTEGER NOT NULL DEFAULT 0,
                word_count INTEGER NOT NULL DEFAULT 0,
                cached_offline INTEGER NOT NULL DEFAULT 0,
                sort_order INTEGER NOT NULL DEFAULT 0
            )""".trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_feed_articles_url ON feed_articles(feed_url, sort_order)")
        db.execSQL("CREATE INDEX idx_feed_articles_epoch ON feed_articles(pub_epoch_ms DESC)")
        db.execSQL(
            """CREATE TABLE feed_bookmarks (
                article_id TEXT PRIMARY KEY,
                saved_at_ms INTEGER NOT NULL
            )""".trimIndent(),
        )
        db.execSQL(
            """CREATE TABLE feed_reading_history (
                article_id TEXT PRIMARY KEY,
                feed_url TEXT NOT NULL,
                feed_title TEXT NOT NULL,
                pillar TEXT NOT NULL DEFAULT 'custom',
                title TEXT NOT NULL,
                link TEXT NOT NULL DEFAULT '',
                thumbnail_url TEXT NOT NULL DEFAULT '',
                read_at_ms INTEGER NOT NULL,
                read_minutes INTEGER NOT NULL DEFAULT 1
            )""".trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_feed_history_time ON feed_reading_history(read_at_ms DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun seedPreloadedSourcesIfMissing() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (preset in DailyReadingEngine.preloadedSources) {
                val exists = db.query(
                    "feed_sources",
                    arrayOf("feed_url"),
                    "LOWER(feed_url) = LOWER(?)",
                    arrayOf(preset.feedUrl),
                    null, null, null,
                ).use { it.moveToFirst() }
                if (!exists) {
                    val cv = ContentValues().apply {
                        put("feed_url", preset.feedUrl)
                        put("title", preset.title)
                        put("site_url", preset.siteUrl)
                        put("description", preset.licenseNote)
                        put("pillar", preset.pillar.id)
                        put("content_policy", preset.contentPolicy.id)
                        put("license_note", preset.licenseNote)
                        put("last_refreshed_ms", 0L)
                        put("subscribed", 1)
                        put("is_preloaded", 1)
                    }
                    db.insertWithOnConflict("feed_sources", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun upsertSource(source: FeedSource, subscribed: Boolean = true, isPreloaded: Boolean? = null) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val prevMeta = db.query(
                "feed_sources",
                arrayOf("is_preloaded", "pillar", "content_policy", "license_note"),
                "LOWER(feed_url) = LOWER(?)",
                arrayOf(source.feedUrl),
                null, null, null,
            ).use { c ->
                if (c.moveToFirst()) listOf(c.getInt(0).toString(), c.getString(1), c.getString(2), c.getString(3))
                else null
            }
            val preset = DailyReadingEngine.presetForUrl(source.feedUrl)
            val resolvedPillar = source.pillar.ifBlank {
                prevMeta?.get(1)?.takeIf { it.isNotBlank() && it != FeedPillar.CUSTOM.id }
                    ?: preset?.pillar?.id
                    ?: DailyReadingEngine.inferPillar(source.feedUrl, source.title).id
            }
            val resolvedPolicy = source.contentPolicy.ifBlank {
                prevMeta?.get(2)?.takeIf { it.isNotBlank() }
                    ?: preset?.contentPolicy?.id
                    ?: DailyReadingEngine.policyForUrl(source.feedUrl).id
            }
            val resolvedLicense = source.licenseNote.ifBlank {
                prevMeta?.get(3)?.takeIf { it.isNotBlank() }
                    ?: DailyReadingEngine.licenseNoteFor(source.feedUrl, source.siteUrl)
            }
            val preloadedFlag = when {
                isPreloaded != null -> if (isPreloaded) 1 else 0
                prevMeta != null -> prevMeta[0].toIntOrNull() ?: 0
                preset?.preloadedByDefault == true -> 1
                else -> 0
            }

            val cv = ContentValues().apply {
                put("feed_url", source.feedUrl)
                put("title", source.title)
                put("site_url", source.siteUrl)
                put("description", source.description)
                put("pillar", resolvedPillar)
                put("content_policy", resolvedPolicy)
                put("license_note", resolvedLicense)
                put("etag", source.etag)
                put("last_modified", source.lastModified)
                put("last_refreshed_ms", source.lastRefreshedMs)
                put("last_error", source.lastError)
                put("subscribed", if (subscribed) 1 else 0)
                put("is_preloaded", preloadedFlag)
            }
            db.insertWithOnConflict("feed_sources", null, cv, SQLiteDatabase.CONFLICT_REPLACE)

            // Preserve any previously fetched full-text offline bodies while updating articles
            val existingOffline = HashMap<String, Pair<String, Int>>()
            db.query(
                "feed_articles",
                arrayOf("id", "content_html", "cached_offline"),
                "feed_url = ? AND cached_offline = 1",
                arrayOf(source.feedUrl),
                null, null, null,
            ).use { c ->
                while (c.moveToNext()) {
                    existingOffline[c.getString(0)] = c.getString(1) to c.getInt(2)
                }
            }

            source.articles.forEachIndexed { idx, art ->
                val prevBody = existingOffline[art.id]
                val finalHtml = if (prevBody != null && prevBody.first.length > art.contentHtml.length) prevBody.first else art.contentHtml
                val finalCached = if (prevBody != null || art.cachedOffline || art.isFullText) 1 else 0
                val finalFullText = if (art.isFullText || (prevBody != null && prevBody.first.length > 1200)) 1 else 0
                val acv = ContentValues().apply {
                    put("id", art.id)
                    put("feed_url", source.feedUrl)
                    put("feed_title", art.feedTitle.ifBlank { source.title })
                    put("pillar", art.pillar.ifBlank { resolvedPillar })
                    put("title", art.title)
                    put("link", art.link)
                    put("author", art.author)
                    put("pub_date", art.pubDate)
                    put("pub_epoch_ms", art.pubEpochMs)
                    put("thumbnail_url", art.thumbnailUrl)
                    put("excerpt", art.excerpt)
                    put("content_html", finalHtml)
                    put("read_minutes", art.readMinutes.coerceAtLeast(1))
                    put("is_full_text", finalFullText)
                    put("word_count", art.wordCount)
                    put("cached_offline", finalCached)
                    put("sort_order", idx)
                }
                db.insertWithOnConflict("feed_articles", null, acv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun markSourceRefreshStatus(feedUrl: String, refreshedMs: Long, errorMessage: String = "") {
        val cv = ContentValues().apply {
            put("last_refreshed_ms", refreshedMs)
            put("last_error", errorMessage.take(180))
        }
        writableDatabase.update("feed_sources", cv, "LOWER(feed_url) = LOWER(?)", arrayOf(feedUrl))
    }

    fun setSubscribed(feedUrl: String, subscribed: Boolean) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cv = ContentValues().apply { put("subscribed", if (subscribed) 1 else 0) }
            db.update("feed_sources", cv, "LOWER(feed_url) = LOWER(?)", arrayOf(feedUrl))
            if (!subscribed) {
                // Keep bookmarked articles accessible, prune unbookmarked articles of unsubscribed source
                db.delete(
                    "feed_articles",
                    "LOWER(feed_url) = LOWER(?) AND id NOT IN (SELECT article_id FROM feed_bookmarks)",
                    arrayOf(feedUrl),
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun loadSource(feedUrl: String): FeedSource? =
        readableDatabase.query("feed_sources", null, "LOWER(feed_url) = LOWER(?)", arrayOf(feedUrl), null, null, null).use { c ->
            if (!c.moveToFirst()) null else readSourceRow(c)
        }

    fun loadSources(subscribedOnly: Boolean = true): List<FeedSource> {
        val sel = if (subscribedOnly) "subscribed = 1" else null
        return readableDatabase.query("feed_sources", null, sel, null, null, null, "pillar ASC, title ASC").use { c ->
            buildList { while (c.moveToNext()) add(readSourceRow(c)) }
        }
    }

    fun loadSourcesLightweight(subscribedOnly: Boolean = true, maxArticlesPerFeed: Int = 25): List<FeedSource> {
        val sel = if (subscribedOnly) "subscribed = 1" else null
        return readableDatabase.query("feed_sources", null, sel, null, null, null, "pillar ASC, title ASC").use { c ->
            buildList { while (c.moveToNext()) add(readSourceRowLightweight(c, maxArticlesPerFeed)) }
        }
    }

    fun allSubscribedArticleIds(): List<String> = readableDatabase.rawQuery(
        """SELECT a.id FROM feed_articles a
           INNER JOIN feed_sources s ON a.feed_url = s.feed_url
           WHERE s.subscribed = 1""".trimIndent(),
        null,
    ).use { c ->
        buildList { while (c.moveToNext()) add(c.getString(0)) }
    }

    fun unsubscribedPreloadedSources(): List<EssentialFeedPreset> {
        val subscribedUrls = readableDatabase.query("feed_sources", arrayOf("feed_url"), "subscribed = 1", null, null, null, null).use { c ->
            buildSet { while (c.moveToNext()) add(DailyReadingEngine.canonicalUrl(c.getString(0))) }
        }
        return DailyReadingEngine.preloadedSources.filterNot { DailyReadingEngine.canonicalUrl(it.feedUrl) in subscribedUrls }
    }

    fun saveFullArticleBody(articleId: String, xhtml: String, readMinutes: Int, wordCount: Int) {
        val cv = ContentValues().apply {
            put("content_html", xhtml.take(120_000))
            put("read_minutes", readMinutes.coerceAtLeast(1))
            put("word_count", wordCount.coerceAtLeast(0))
            put("is_full_text", 1)
            put("cached_offline", 1)
        }
        writableDatabase.update("feed_articles", cv, "id = ?", arrayOf(articleId))
    }

    fun findArticleById(articleId: String): FeedArticle? =
        readableDatabase.query("feed_articles", null, "id = ?", arrayOf(articleId), null, null, null).use { c ->
            if (!c.moveToFirst()) null else readArticleRow(c)
        }

    // --- Bookmarks ---

    fun bookmarkedIds(): Set<String> =
        readableDatabase.query("feed_bookmarks", arrayOf("article_id"), null, null, null, null, null).use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(0)) }
        }

    fun setBookmarked(articleId: String, bookmarked: Boolean) {
        if (bookmarked) {
            val cv = ContentValues().apply {
                put("article_id", articleId)
                put("saved_at_ms", System.currentTimeMillis())
            }
            writableDatabase.insertWithOnConflict("feed_bookmarks", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } else {
            writableDatabase.delete("feed_bookmarks", "article_id = ?", arrayOf(articleId))
        }
    }

    fun bookmarkedArticles(): List<FeedArticle> = readableDatabase.rawQuery(
        """SELECT a.* FROM feed_articles a
           INNER JOIN feed_bookmarks b ON a.id = b.article_id
           ORDER BY b.saved_at_ms DESC""".trimIndent(),
        null,
    ).use { c ->
        buildList { while (c.moveToNext()) add(readArticleRow(c)) }
    }

    // --- Reading History ---

    fun recordHistory(article: FeedArticle, readAtMs: Long = System.currentTimeMillis()) {
        val cv = ContentValues().apply {
            put("article_id", article.id)
            put("feed_url", article.feedUrl)
            put("feed_title", article.feedTitle)
            put("pillar", article.pillar)
            put("title", article.title)
            put("link", article.link)
            put("thumbnail_url", article.thumbnailUrl)
            put("read_at_ms", readAtMs)
            put("read_minutes", article.readMinutes.coerceAtLeast(1))
        }
        writableDatabase.insertWithOnConflict("feed_reading_history", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun readingHistory(limit: Int = 80): List<FeedHistoryEntry> =
        readableDatabase.query(
            "feed_reading_history",
            null, null, null, null, null,
            "read_at_ms DESC",
            limit.coerceIn(1, 200).toString(),
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(
                        FeedHistoryEntry(
                            articleId = c.getString(c.getColumnIndexOrThrow("article_id")),
                            feedUrl = c.getString(c.getColumnIndexOrThrow("feed_url")),
                            feedTitle = c.getString(c.getColumnIndexOrThrow("feed_title")),
                            pillar = c.getString(c.getColumnIndexOrThrow("pillar")),
                            title = c.getString(c.getColumnIndexOrThrow("title")),
                            link = c.getString(c.getColumnIndexOrThrow("link")),
                            thumbnailUrl = c.getString(c.getColumnIndexOrThrow("thumbnail_url")),
                            readAtMs = c.getLong(c.getColumnIndexOrThrow("read_at_ms")),
                            readMinutes = c.getInt(c.getColumnIndexOrThrow("read_minutes")),
                        ),
                    )
                }
            }
        }

    fun clearHistory() {
        writableDatabase.delete("feed_reading_history", null, null)
    }

    private fun readSourceRow(c: Cursor): FeedSource {
        val feedUrl = c.getString(c.getColumnIndexOrThrow("feed_url"))
        val articles = readableDatabase.query(
            "feed_articles",
            null,
            "feed_url = ?",
            arrayOf(feedUrl),
            null, null,
            "sort_order ASC, pub_epoch_ms DESC",
        ).use { ac ->
            buildList { while (ac.moveToNext()) add(readArticleRow(ac)) }
        }
        return FeedSource(
            feedUrl = feedUrl,
            title = c.getString(c.getColumnIndexOrThrow("title")),
            siteUrl = c.getString(c.getColumnIndexOrThrow("site_url")),
            description = c.getString(c.getColumnIndexOrThrow("description")),
            lastRefreshedMs = c.getLong(c.getColumnIndexOrThrow("last_refreshed_ms")),
            articles = articles,
            pillar = c.getString(c.getColumnIndexOrThrow("pillar")),
            contentPolicy = c.getString(c.getColumnIndexOrThrow("content_policy")),
            licenseNote = c.getString(c.getColumnIndexOrThrow("license_note")),
            etag = c.getString(c.getColumnIndexOrThrow("etag")),
            lastModified = c.getString(c.getColumnIndexOrThrow("last_modified")),
            lastError = c.getString(c.getColumnIndexOrThrow("last_error")),
            isPreloaded = c.getInt(c.getColumnIndexOrThrow("is_preloaded")) == 1,
        )
    }

    private fun readSourceRowLightweight(c: Cursor, maxArticlesPerFeed: Int): FeedSource {
        val feedUrl = c.getString(c.getColumnIndexOrThrow("feed_url"))
        val articles = readableDatabase.query(
            "feed_articles",
            LIGHTWEIGHT_ARTICLE_COLUMNS,
            "feed_url = ?",
            arrayOf(feedUrl),
            null, null,
            "sort_order ASC, pub_epoch_ms DESC",
            maxArticlesPerFeed.coerceAtLeast(1).toString(),
        ).use { ac ->
            buildList { while (ac.moveToNext()) add(readArticleSummaryRow(ac)) }
        }
        return FeedSource(
            feedUrl = feedUrl,
            title = c.getString(c.getColumnIndexOrThrow("title")),
            siteUrl = c.getString(c.getColumnIndexOrThrow("site_url")),
            description = c.getString(c.getColumnIndexOrThrow("description")),
            lastRefreshedMs = c.getLong(c.getColumnIndexOrThrow("last_refreshed_ms")),
            articles = articles,
            pillar = c.getString(c.getColumnIndexOrThrow("pillar")),
            contentPolicy = c.getString(c.getColumnIndexOrThrow("content_policy")),
            licenseNote = c.getString(c.getColumnIndexOrThrow("license_note")),
            etag = c.getString(c.getColumnIndexOrThrow("etag")),
            lastModified = c.getString(c.getColumnIndexOrThrow("last_modified")),
            lastError = c.getString(c.getColumnIndexOrThrow("last_error")),
            isPreloaded = c.getInt(c.getColumnIndexOrThrow("is_preloaded")) == 1,
        )
    }

    private fun readArticleSummaryRow(c: Cursor): FeedArticle = FeedArticle(
        id = c.getString(0),
        feedUrl = c.getString(1),
        feedTitle = c.getString(2),
        title = c.getString(3),
        link = c.getString(4),
        author = c.getString(5),
        pubDate = c.getString(6),
        excerpt = c.getString(7),
        contentHtml = "",
        readMinutes = c.getInt(8).coerceAtLeast(1),
        pubEpochMs = c.getLong(9),
        thumbnailUrl = c.getString(10),
        pillar = c.getString(11),
        isFullText = c.getInt(12) == 1,
        wordCount = c.getInt(13),
        cachedOffline = c.getInt(14) == 1,
    )

    private fun readArticleRow(c: Cursor): FeedArticle = FeedArticle(
        id = c.getString(c.getColumnIndexOrThrow("id")),
        feedUrl = c.getString(c.getColumnIndexOrThrow("feed_url")),
        feedTitle = c.getString(c.getColumnIndexOrThrow("feed_title")),
        title = c.getString(c.getColumnIndexOrThrow("title")),
        link = c.getString(c.getColumnIndexOrThrow("link")),
        author = c.getString(c.getColumnIndexOrThrow("author")),
        pubDate = c.getString(c.getColumnIndexOrThrow("pub_date")),
        excerpt = c.getString(c.getColumnIndexOrThrow("excerpt")),
        contentHtml = c.getString(c.getColumnIndexOrThrow("content_html")),
        readMinutes = c.getInt(c.getColumnIndexOrThrow("read_minutes")).coerceAtLeast(1),
        pubEpochMs = c.getLong(c.getColumnIndexOrThrow("pub_epoch_ms")),
        thumbnailUrl = c.getString(c.getColumnIndexOrThrow("thumbnail_url")),
        pillar = c.getString(c.getColumnIndexOrThrow("pillar")),
        isFullText = c.getInt(c.getColumnIndexOrThrow("is_full_text")) == 1,
        wordCount = c.getInt(c.getColumnIndexOrThrow("word_count")),
        cachedOffline = c.getInt(c.getColumnIndexOrThrow("cached_offline")) == 1,
    )

    companion object {
        private const val DB_NAME = "feeds.db"
        private const val DB_VERSION = 1
        private val LIGHTWEIGHT_ARTICLE_COLUMNS = arrayOf(
            "id", "feed_url", "feed_title", "title", "link", "author", "pub_date",
            "excerpt", "read_minutes", "pub_epoch_ms", "thumbnail_url", "pillar",
            "is_full_text", "word_count", "cached_offline",
        )

        @Volatile private var instance: FeedDatabase? = null

        fun get(context: Context): FeedDatabase =
            instance ?: synchronized(this) {
                instance ?: FeedDatabase(context.applicationContext).also { instance = it }
            }
    }
}
