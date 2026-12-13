package dev.inkframe

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.util.zip.ZipFile

internal data class ComicSection(val page: Int, val title: String)

internal fun comicContents(archive: ZipFile, pages: List<String>): List<ComicSection> {
    val metadata = archive.entries().asSequence().firstOrNull {
        !it.isDirectory && it.name.equals("ComicInfo.xml", ignoreCase = true)
    }
    val embedded = if (metadata != null && metadata.size in 1..256 * 1024L) {
        try {
            val bytes = archive.getInputStream(metadata).use { input ->
                val data = ByteArray(metadata.size.toInt())
                java.io.DataInputStream(input).readFully(data)
                if (input.read() == -1) data else null
            }
            if (bytes == null) emptyList() else {
                val parser = Xml.newPullParser().apply {
                    setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
                    setInput(bytes.inputStream(), null)
                }
                val sections = sortedMapOf<Int, ComicSection>()
                var inPages = false
                while (parser.next() != XmlPullParser.END_DOCUMENT) {
                    if (parser.depth == 2 && parser.name == "Pages") {
                        inPages = parser.eventType == XmlPullParser.START_TAG
                    }
                    if (!inPages || parser.eventType != XmlPullParser.START_TAG ||
                        parser.depth != 3 || parser.name != "Page") continue
                    val page = parser.getAttributeValue(null, "Image")?.toIntOrNull() ?: continue
                    val title = parser.getAttributeValue(null, "Bookmark")?.trim()?.take(120).orEmpty()
                    if (page in pages.indices && title.isNotEmpty()) sections.putIfAbsent(page, ComicSection(page, title))
                }
                sections.values.toList()
            }
        } catch (_: java.io.IOException) {
            emptyList()
        } catch (_: org.xmlpull.v1.XmlPullParserException) {
            emptyList()
        }
    } else emptyList()
    return embedded.ifEmpty { folderSections(pages) }
}

internal fun folderSections(pages: List<String>): List<ComicSection> {
    val starts = pages.mapIndexedNotNull { index, name ->
        val folder = name.substringBeforeLast('/', "")
        if (index > 0 && pages[index - 1].substringBeforeLast('/', "") == folder) null
        else ComicSection(index, folder.ifEmpty { "Main pages" }.take(120))
    }
    return starts.takeIf { it.size > 1 }.orEmpty()
}
