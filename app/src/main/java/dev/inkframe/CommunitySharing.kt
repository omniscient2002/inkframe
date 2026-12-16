package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import java.net.URI

internal fun Context.connectedCommunity(): URI? =
    CommunityLinks.configuredSite(
        getSharedPreferences("community", Context.MODE_PRIVATE).getString("site", null),
        getString(R.string.inkframe_community_origin),
    )

internal fun Activity.openCommunity(address: URI, web: Boolean = false) {
    startActivity(Intent(this, CommunityActivity::class.java)
        .putExtra(CommunityActivity.ADDRESS, address.toASCIIString())
        .putExtra(CommunityActivity.WEB_ONLY, web))
}

private fun Activity.shareCommunityText(subject: String, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    startActivity(Intent.createChooser(send, subject))
}

internal fun Activity.previewShelfShare(title: String, titles: List<String>) {
    val text = titles.joinToString(separator = "\n", prefix = "$title on Inkframe\n") { "• $it" }
    val community = connectedCommunity()
    val dialog = AlertDialog.Builder(this).setTitle("Share shelf")
        .setMessage("Only these titles will be shared. Choose who can see the post in the app you share to.\n\n$text")
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Share to apps") { _, _ -> shareCommunityText(title, text) }
    if (community != null) dialog.setNeutralButton("Copy & open community") { _, _ ->
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(title, text))
        openCommunity(community)
    }
    dialog.inkShow(DialogPalette.Home)
}

internal fun Activity.previewCommunityLink(address: URI) {
    AlertDialog.Builder(this).setTitle("Share community link")
        .setMessage("Anyone with the link can try to open it. HumHub applies the post or club’s visibility settings.\n\n${address.toASCIIString()}")
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Share link") { _, _ -> shareCommunityText("Community link", address.toASCIIString()) }
        .inkShow(DialogPalette.Home)
}
