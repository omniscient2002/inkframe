package dev.inkframe

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.content.res.Resources
import android.text.Html
import android.text.Spanned
import android.util.Xml
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import org.xmlpull.v1.XmlPullParser

internal data class EpubSection(val title: String, val spine: Int, val fragment: String?)
internal data class EpubSearchHit(val spine: Int, val offset: Int, val excerpt: String)

internal class EpubBook(private val file: File) {
    private data class Resource(val path: String, val mime: String)
    private data class PackageData(
        val chapters: List<String>, val cover: String?, val title: String?, val contents: List<EpubSection>,
        val publisherPages: List<EpubSection>,
    )
    private val data = ZipFile(file).use(::readPackage)
    val title get() = data.title
    val chapterCount get() = data.chapters.size
    val contents get() = data.contents.ifEmpty { data.chapters.indices.map { EpubSection("Section ${it + 1}", it, null) } }
    val publisherPages get() = data.publisherPages
    private val pageMarkersBySpine = publisherPages.groupBy(EpubSection::spine)
    fun publisherPagesIn(spine: Int) = pageMarkersBySpine[spine].orEmpty()

    fun chapterName(index: Int) = contents.firstOrNull { it.spine == index }?.title ?: "Section ${index + 1}"

    fun rawChapterHtml(index: Int): String = ZipFile(file).use { zip ->
        chapterHtml(zip, data.chapters[index])
    }

    fun chapter(index: Int, resources: Resources, maxImageWidth: Int): Spanned {
        val path = data.chapters[index]
        return ZipFile(file).use { zip ->
            val safe = chapterHtml(zip, path)
            var remainingImages = 12
            Html.fromHtml(safe, Html.FROM_HTML_MODE_COMPACT, { source ->
                if (remainingImages-- <= 0) return@fromHtml null
                val imagePath = resolve(path, source) ?: return@fromHtml null
                val image = runCatching { bitmap(zip, imagePath, maxImageWidth.coerceAtMost(720)) }.getOrNull()
                    ?: return@fromHtml null
                val scale = minOf(1f, maxImageWidth.toFloat() / image.width)
                BitmapDrawable(resources, image).apply {
                    setBounds(0, 0, (image.width * scale).toInt().coerceAtLeast(1),
                        (image.height * scale).toInt().coerceAtLeast(1))
                }
            }, null)
        }
    }

    private fun chapterHtml(zip: ZipFile, path: String): String {
        val raw = read(zip, path, 2 * 1024 * 1024).decodeToString()
        val body = bodyPattern.find(raw)?.groupValues?.get(1) ?: raw
        val safe = activeContent.replace(body, "")
        val fragments = (data.contents.asSequence() + publisherPages.asSequence())
            .filter { data.chapters[it.spine] == path }.mapNotNull(EpubSection::fragment).toSet()
        if (fragments.isEmpty()) return safe
        return fragmentTag.replace(safe) { match ->
            val id = match.groupValues[2]
            if (id !in fragments) match.value
            else {
                val marker = """<a href="${anchorUrl(id)}">&#8203;</a>"""
                if (match.value.startsWith("<a ", ignoreCase = true)) marker + match.value
                else match.value + marker
            }
        }
    }

    fun anchorUrl(fragment: String) = "inkframe-anchor:" + android.net.Uri.encode(fragment)

    fun search(query: String, limit: Int = 75): List<EpubSearchHit> = ZipFile(file).use { zip ->
        val results = mutableListOf<EpubSearchHit>()
        for ((index, path) in data.chapters.withIndex()) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val plain = try {
                Html.fromHtml(chapterHtml(zip, path), Html.FROM_HTML_MODE_COMPACT).toString()
            } catch (_: IOException) {
                continue
            } catch (_: IllegalArgumentException) {
                continue
            }
            var offset = plain.indexOf(query, ignoreCase = true)
            while (offset >= 0) {
                val excerpt = plain.substring((offset - 26).coerceAtLeast(0),
                    (offset + query.length + 42).coerceAtMost(plain.length))
                    .replace(Regex("""\s+"""), " ").trim()
                results += EpubSearchHit(index, offset, excerpt)
                if (results.size >= limit) return@use results
                offset = plain.indexOf(query, offset + query.length, ignoreCase = true)
            }
        }
        results
    }

    fun cover(): Bitmap? = data.cover?.let { path ->
        ZipFile(file).use { bitmap(it, path, 400) }
    }

    private fun readPackage(zip: ZipFile): PackageData {
        require(zip.size() <= 30_000) { "This EPUB contains too many entries." }
        require(zip.getEntry("META-INF/encryption.xml") == null) { "Encrypted EPUBs are not supported." }
        val container = parser(read(zip, "META-INF/container.xml", 128 * 1024))
        var packageName: String? = null
        while (container.eventType != XmlPullParser.END_DOCUMENT) {
            if (container.eventType == XmlPullParser.START_TAG && container.name == "rootfile") {
                packageName = resolve("", container.getAttributeValue(null, "full-path").orEmpty())
                if (packageName != null) break
            }
            container.next()
        }
        val opf = requireNotNull(packageName) { "This EPUB is missing its package document." }
        val manifest = linkedMapOf<String, Resource>()
        val order = mutableListOf<String>()
        var coverId: String? = null
        var navPath: String? = null
        var ncxId: String? = null
        var title: String? = null
        val doc = parser(read(zip, opf, 1024 * 1024))
        while (doc.eventType != XmlPullParser.END_DOCUMENT) {
            if (doc.eventType == XmlPullParser.START_TAG) when (doc.name) {
                "title" -> if (title == null) title = doc.nextText().trim().take(250).ifEmpty { null }
                "item" -> {
                    val id = doc.getAttributeValue(null, "id").orEmpty()
                    val path = resolve(opf, doc.getAttributeValue(null, "href").orEmpty())
                    val mime = doc.getAttributeValue(null, "media-type").orEmpty()
                    if (id.isNotEmpty() && path != null) {
                        manifest[id] = Resource(path, mime)
                        val properties = doc.getAttributeValue(null, "properties").orEmpty().split(' ')
                        if ("cover-image" in properties) coverId = id
                        if ("nav" in properties) navPath = path
                    }
                }
                "spine" -> ncxId = doc.getAttributeValue(null, "toc")
                "itemref" -> {
                    doc.getAttributeValue(null, "idref")?.let(order::add)
                }
                "meta" -> if (doc.getAttributeValue(null, "name") == "cover" && coverId == null) {
                    coverId = doc.getAttributeValue(null, "content")
                }
            }
            doc.next()
        }
        val chapters = order.mapNotNull(manifest::get)
            .filter { it.mime == "application/xhtml+xml" || it.mime == "text/html" }
            .map { it.path }.filter { zip.getEntry(it) != null }
        require(chapters.isNotEmpty()) { "This EPUB has no readable text chapters." }
        val indices = chapters.withIndex().associate { it.value to it.index }
        fun section(path: String, href: String, name: String): EpubSection? {
            val target = resolve(path, href) ?: return null
            val spine = indices[target] ?: return null
            if (name.isBlank()) return null
            val fragment = href.substringAfter('#', "").takeIf(String::isNotEmpty)?.let(android.net.Uri::decode)
            return EpubSection(name.trim().take(150), spine, fragment)
        }
        val htmlNavigation = navPath?.let { path ->
            runCatching {
                val markup = read(zip, path, 512 * 1024).decodeToString()
                fun links(pattern: Regex): List<EpubSection> {
                    val nav = pattern.find(markup)?.groupValues?.get(1) ?: return emptyList()
                    return linkPattern.findAll(nav).take(6000).mapNotNull { link ->
                        val name = Html.fromHtml(link.groupValues[3], Html.FROM_HTML_MODE_COMPACT).toString()
                        section(path, link.groupValues[2], name)
                    }.toList()
                }
                links(navPattern) to links(pageListPattern)
            }.getOrNull()
        }
        val ncxPath = manifest[ncxId]?.path ?: manifest.values.firstOrNull {
            it.mime == "application/x-dtbncx+xml"
        }?.path
        val ncxNavigation = if (!htmlNavigation?.first.isNullOrEmpty() && !htmlNavigation?.second.isNullOrEmpty()) null
        else ncxPath?.let { path ->
            runCatching {
                val nav = parser(read(zip, path, 512 * 1024))
                val chaptersFound = mutableListOf<EpubSection>()
                val pagesFound = mutableListOf<EpubSection>()
                var label = ""
                var pageNumber: String? = null
                while (nav.eventType != XmlPullParser.END_DOCUMENT) {
                    if (nav.eventType == XmlPullParser.START_TAG) when (nav.name) {
                        "navPoint" -> label = ""
                        "pageTarget" -> {
                            label = ""
                            pageNumber = nav.getAttributeValue(null, "value").orEmpty()
                        }
                        "text" -> label = nav.nextText()
                        "content" -> {
                            val destination = if (pageNumber == null) chaptersFound else pagesFound
                            if (destination.size < 6000) {
                                val name = label.ifBlank { pageNumber.orEmpty() }
                                section(path, nav.getAttributeValue(null, "src").orEmpty(), name)?.let(destination::add)
                            }
                        }
                    }
                    if (nav.eventType == XmlPullParser.END_TAG && nav.name == "pageTarget") pageNumber = null
                    nav.next()
                }
                chaptersFound to pagesFound
            }.getOrNull()
        }
        val contents = htmlNavigation?.first.orEmpty().ifEmpty { ncxNavigation?.first.orEmpty() }
        val publisherPages = htmlNavigation?.second.orEmpty().ifEmpty { ncxNavigation?.second.orEmpty() }
        return PackageData(chapters, manifest[coverId]?.path, title, contents.distinct(), publisherPages.distinct())
    }

    private fun bitmap(zip: ZipFile, path: String, maxEdge: Int): Bitmap? {
        val bytes = read(zip, path, 4 * 1024 * 1024)
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        val edge = maxOf(options.outWidth, options.outHeight)
        if (edge !in 1..16_384) return null
        options.inSampleSize = Integer.highestOneBit((edge / maxEdge).coerceAtLeast(1))
        options.inJustDecodeBounds = false
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun read(zip: ZipFile, path: String, limit: Int): ByteArray {
        val entry = zip.getEntry(path) ?: throw IOException("Missing EPUB resource.")
        require(entry.size <= limit.toLong()) { "An EPUB resource is too large." }
        return zip.getInputStream(entry).use { stream ->
            val out = java.io.ByteArrayOutputStream(if (entry.size > 0) entry.size.toInt() else 8192)
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                require(total <= limit) { "An EPUB resource is too large." }
                out.write(buffer, 0, count)
            }
            if (entry.size >= 0 && total.toLong() != entry.size) throw IOException("Invalid EPUB resource size.")
            out.toByteArray()
        }
    }

    companion object {
        private val bodyPattern = Regex("<body(?:\\s[^>]*|)>(.*?)</body\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val activeContent = Regex("<(script|style|iframe|object|audio|video)\\b[^>]*>.*?</\\1\\s*>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

        private val navPattern = Regex("""<nav\b[^>]*epub:type\s*=\s*["']toc["'][^>]*>(.*?)</nav\s*>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val pageListPattern = Regex("""<nav\b[^>]*epub:type\s*=\s*["']page-list["'][^>]*>(.*?)</nav\s*>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val linkPattern = Regex("""<a\b[^>]*href\s*=\s*(["'])(.*?)\1[^>]*>(.*?)</a\s*>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val fragmentTag = Regex("""<[a-z][^>]*?\s(?:id|name)\s*=\s*(["'])(.*?)\1[^>]*>""",
            RegexOption.IGNORE_CASE)

        private fun parser(bytes: ByteArray) = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
            setInput(bytes.inputStream(), null)
        }

        internal fun resolve(base: String, href: String): String? {
            if (href.isBlank() || href.startsWith('/') || '\\' in href) return null
            val uri = runCatching { java.net.URI(href.replace(" ", "%20")) }.getOrNull() ?: return null
            if (uri.isAbsolute || uri.rawAuthority != null || uri.rawQuery != null) return null
            val path = uri.path.orEmpty()
            if (path.isEmpty() || path.startsWith('/') || '\\' in path || '\u0000' in path) return null
            val stack = base.substringBeforeLast('/', "").split('/').filter(String::isNotEmpty).toMutableList()
            for (part in path.split('/')) when (part) {
                "", "." -> Unit
                ".." -> if (stack.isEmpty()) return null else stack.removeAt(stack.lastIndex)
                else -> stack.add(part)
            }
            return stack.joinToString("/").ifEmpty { null }
        }
    }
}
