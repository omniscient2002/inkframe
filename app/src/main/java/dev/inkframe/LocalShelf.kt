package dev.inkframe

import android.content.SharedPreferences

internal data class ShelfEntry(
    val id: String, val title: String, val page: Int, val panel: Int,
    val audioPosition: Int = 0,
    val bookOffset: Int = 0,
    val added: Long = 0,
    val customTitle: String? = null,
) {
    val displayTitle get() = customTitle ?: comicDisplayTitle(title)
    val ebook get() = id.endsWith(".epub", ignoreCase = true)
    val audiobook get() = AudioFormats.isBookFile(id)
}

internal data class AudioBookmark(val position: Int, val note: String)

internal class LocalShelf(private val prefs: SharedPreferences) {
    fun migrate() {
        val id = prefs.getString("file", null) ?: return
        if (contains(id)) return
        val title = prefs.getString("title", null) ?: "Comic"
        prefs.edit()
            .putStringSet("books", ids() + id)
            .putString("title:$id", title)
            .putInt("page:$id", prefs.getInt("page", 0))
            .putInt("panel:$id", prefs.getInt("panel", 0))
            .putLong("opened:$id", System.currentTimeMillis())
            .apply()
    }

    fun active(): ShelfEntry? = prefs.getString("file", null)?.let(::entry)

    fun entries(): List<ShelfEntry> = ids().sortedByDescending {
        prefs.getLong("opened:$it", 0)
    }.map(::entry)

    fun add(id: String, title: String): Boolean {
        val now = System.currentTimeMillis()
        return prefs.edit()
            .putStringSet("books", ids() + id)
            .putString("title:$id", title)
            .putString("file", id)
            .putLong("opened:$id", now)
            .putLong("added:$id", now)
            .commit()
    }

    fun addBatch(items: List<Pair<String, String>>): Boolean {
        val now = System.currentTimeMillis()
        return prefs.edit().apply {
            putStringSet("books", ids() + items.map { it.first })
            items.forEachIndexed { index, (id, title) ->
                putString("title:$id", title)
                putLong("opened:$id", now - index)
                putLong("added:$id", now - index)
            }
        }.commit()
    }

    fun remember(id: String, page: Int, panel: Int) {
        prefs.edit()
            .putString("file", id)
            .putInt("page:$id", page)
            .putInt("panel:$id", panel)
            .putLong("opened:$id", System.currentTimeMillis())
            .apply()
    }

    fun rememberScroll(id: String, page: Int, offset: Float) {
        prefs.edit().putString("file", id)
            .putInt("page:$id", page)
            .putInt("panel:$id", -1)
            .putInt("scroll-page:$id", page)
            .putFloat("scroll-offset:$id", offset)
            .putLong("opened:$id", System.currentTimeMillis())
            .apply()
    }

    fun scrollOffset(id: String, page: Int): Float =
        if (prefs.getInt("scroll-page:$id", -1) == page) {
            prefs.getFloat("scroll-offset:$id", 0f).takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        } else 0f

    fun rememberBook(id: String, chapter: Int, offset: Int) {
        prefs.edit().putString("file", id).putInt("page:$id", chapter)
            .putInt("book-offset:$id", offset).putLong("opened:$id", System.currentTimeMillis()).apply()
    }

    fun saveAudioPosition(id: String, milliseconds: Int) {
        prefs.edit().putInt("audio:$id", milliseconds).apply()
    }

    fun rememberAudio(id: String, milliseconds: Int) {
        prefs.edit().putString("file", id).putInt("audio:$id", milliseconds)
            .putLong("opened:$id", System.currentTimeMillis()).apply()
    }

    fun collections(section: String): List<String> =
        prefs.getStringSet("collections:$section", emptySet()).orEmpty().sortedWith(Comic.pageOrder)

    fun collectionMembers(section: String, name: String): Set<String> =
        prefs.getStringSet(collectionKey(section, name), emptySet()).orEmpty()

    fun addCollection(section: String, name: String, firstMember: String?) {
        prefs.edit().putStringSet("collections:$section", collections(section).toSet() + name)
            .putStringSet(collectionKey(section, name), setOfNotNull(firstMember)).apply()
    }

    fun setCollectionMembership(section: String, id: String, membership: Set<String>) {
        prefs.edit().apply {
            for (name in collections(section)) {
                val members = collectionMembers(section, name)
                putStringSet(collectionKey(section, name), if (name in membership) members + id else members - id)
            }
        }.apply()
    }

    fun renameCollection(section: String, previous: String, name: String) {
        if (previous == name) return
        val members = collectionMembers(section, previous)
        prefs.edit().putStringSet("collections:$section", (collections(section).toSet() - previous) + name)
            .remove(collectionKey(section, previous))
            .putStringSet(collectionKey(section, name), members)
            .putString("collection-filter:$section", name)
            .apply()
    }

    fun saveCollectionMembers(section: String, name: String, members: Set<String>) {
        prefs.edit().putStringSet(collectionKey(section, name), members.toSet()).apply()
    }

    fun deleteCollection(section: String, name: String) {
        prefs.edit().putStringSet("collections:$section", collections(section).toSet() - name)
            .remove(collectionKey(section, name)).remove("collection-filter:$section").apply()
    }

    private fun collectionKey(section: String, name: String) = "collection-members:$section:$name"

    fun audioSkipSeconds(forward: Boolean): Int =
        prefs.getInt(audioSkipKey(forward), if (forward) 30 else 15).coerceIn(5, 120)

    fun saveAudioSkipSeconds(forward: Boolean, seconds: Int) {
        prefs.edit().putInt(audioSkipKey(forward), seconds).apply()
    }

    private fun audioSkipKey(forward: Boolean) = if (forward) "audio-skip-forward" else "audio-skip-back"

    fun audioBookmarks(id: String): List<AudioBookmark> =
        prefs.getStringSet("audio-bookmarks:$id", emptySet()).orEmpty()
            .mapNotNull { value ->
                val position = value.substringBefore(':').toIntOrNull()?.takeIf { it >= 0 }
                position?.let { AudioBookmark(it, value.substringAfter(':', "").take(160)) }
            }.sortedBy(AudioBookmark::position)

    fun saveAudioBookmarks(id: String, bookmarks: List<AudioBookmark>) {
        prefs.edit().putStringSet("audio-bookmarks:$id",
            bookmarks.mapTo(mutableSetOf()) { "${it.position}:${it.note}" }).apply()
    }

    fun setCustomTitle(id: String, title: String?) {
        prefs.edit().putString("custom-title:$id", title).apply()
    }

    fun remove(id: String): Boolean {
        val remaining = ids() - id
        val ed = prefs.edit()
            .putStringSet("books", remaining)
            .remove("title:$id")
            .remove("custom-title:$id")
            .remove("page:$id")
            .remove("panel:$id")
            .remove("audio:$id")
            .remove("book-offset:$id")
            .remove("opened:$id")
            .remove("added:$id")
            .remove("extent:$id")
            .remove("rtl:$id")
            .remove("scroll-page:$id")
            .remove("scroll-offset:$id")
            .remove("scroll-reader:$id")
            .remove("spread-reader:$id")
            .remove("bookmarks:$id")
            .remove("audio-bookmarks:$id")
            .remove("epub-bookmarks:$id")
            .remove("epub-annotations:$id")
            .remove("epub-font:$id")
            .remove("epub-scroll:$id")
            .remove("epub-sans:$id")
            .remove("epub-spacing:$id")
            .remove("epub-margin:$id")
        if (prefs.getString("file", null) == id) {
            ed.remove("file")
        }
        for (section in listOf("comics", "books", "audio")) {
            for (name in collections(section)) {
                val members = collectionMembers(section, name)
                if (id in members) {
                    ed.putStringSet(collectionKey(section, name), members - id)
                }
            }
        }
        return ed.commit()
    }

    fun displayTitle(id: String, original: String): String = customTitle(id) ?: comicDisplayTitle(original)

    private fun customTitle(id: String): String? = prefs.getString("custom-title:$id", null)

    private fun entry(id: String) = ShelfEntry(
        id, prefs.getString("title:$id", null) ?: "Comic",
        prefs.getInt("page:$id", 0), prefs.getInt("panel:$id", 0), prefs.getInt("audio:$id", 0), prefs.getInt("book-offset:$id", 0),
        prefs.getLong("added:$id", 0L), customTitle(id),
    )

    private fun contains(id: String) = id in ids()

    private fun ids(): Set<String> = prefs.getStringSet("books", emptySet()).orEmpty()
}
