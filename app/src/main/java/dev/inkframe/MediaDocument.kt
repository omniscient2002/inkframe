package dev.inkframe

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract

internal data class MediaDocument(val name: String, val uri: Uri)

/** The SAF tree grant limits discovery to the folder the user picked. */
internal fun discoverDocuments(
    resolver: ContentResolver, tree: Uri, limit: Int, accepts: (String) -> Boolean,
): Pair<String?, List<MediaDocument>> {
    val root = DocumentsContract.getTreeDocumentId(tree)
    val rootUri = DocumentsContract.buildDocumentUriUsingTree(tree, root)
    val nameColumn = DocumentsContract.Document.COLUMN_DISPLAY_NAME
    val name = resolver.query(rootUri, arrayOf(nameColumn), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
    val files = mutableListOf<MediaDocument>()
    var scanned = 0
    val visited = mutableSetOf<String>()
    val fields = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, nameColumn,
        DocumentsContract.Document.COLUMN_MIME_TYPE)
    fun scan(folder: String, prefix: String, depth: Int) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        if (!visited.add(folder)) return
        require(depth <= 12 && visited.size <= limit) { "This folder has too many nested directories." }
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder)
        resolver.query(uri, fields, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                require(++scanned <= 30_000) { "This folder contains too many items." }
                val id = cursor.getString(0) ?: continue
                val display = cursor.getString(1) ?: continue
                if (cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                    scan(id, "$prefix$display/", depth + 1)
                } else if (accepts("$prefix$display")) {
                    files += MediaDocument("$prefix$display", DocumentsContract.buildDocumentUriUsingTree(tree, id))
                    require(files.size <= limit) { "Choose a folder with up to $limit supported files." }
                }
            }
        } ?: error("The selected folder could not be opened.")
    }
    scan(root, "", 0)
    return name to files
}
