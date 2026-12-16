package dev.inkframe

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.time.LocalDate

/**
 * Native Android Home Screen Widget displaying the user's active title, private streak,
 * due SM-2 flashcards count, and 1-tap shortcuts to Continue, Focus Studio, and Active Recall Cards.
 */
class InkframeWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val views = buildViews(context)
        for (id in appWidgetIds) {
            appWidgetManager.updateAppWidget(id, views)
        }
    }

    companion object {
        fun requestRefresh(context: Context) {
            runCatching {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(ComponentName(context, InkframeWidgetProvider::class.java))
                if (ids.isEmpty()) return
                val views = buildViews(context)
                for (id in ids) manager.updateAppWidget(id, views)
            }
        }

        private fun buildViews(context: Context): RemoteViews {
            val prefs = context.getSharedPreferences("reader", Context.MODE_PRIVATE)
            val shelf = LocalShelf(prefs)
            val active = shelf.active() ?: shelf.entries().firstOrNull()

            val streakDays = runCatching {
                val journal = ActivityJournal(context)
                try {
                    ActivityJournal.computeStreak(journal.activeDates(), LocalDate.now()).currentDays
                } finally {
                    journal.close()
                }
            }.getOrDefault(0)

            val dueCards = runCatching {
                val items = KnowledgeVault.loadAll(context)
                val schedules = FlashcardStore(context).loadAll()
                FlashcardEngine.dueCards(items, schedules).size
            }.getOrDefault(0)

            val title = active?.displayTitle ?: "Open your Inkframe library"
            val progressText = when {
                active == null -> "Books · Comics · Podcasts · Feeds · Notes"
                active.ebook -> "Chapter ${active.page + 1}"
                active.audiobook -> "Audiobook · ${AudioFormats.clock(active.audioPosition)}"
                else -> "Page ${active.page + 1}"
            }
            val subtitle = buildList {
                add(progressText)
                if (dueCards > 0) add("$dueCards cards due")
            }.joinToString("  ·  ")

            val streakText = if (streakDays > 0) "🔥 ${streakDays}d streak" else "Private sanctuary"

            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val openHome = PendingIntent.getActivity(
                context, 4101,
                Intent(context, ReaderActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                flags,
            )
            val openFocus = PendingIntent.getActivity(
                context, 4102,
                Intent(context, FocusStudioActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                flags,
            )
            val openCards = PendingIntent.getActivity(
                context, 4103,
                Intent(context, NotesHubActivity::class.java)
                    .putExtra(NotesHubActivity.EXTRA_TAB, "CARDS")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                flags,
            )

            return RemoteViews(context.packageName, R.layout.widget_inkframe).apply {
                setTextViewText(R.id.widget_streak, streakText)
                setTextViewText(R.id.widget_title, title)
                setTextViewText(R.id.widget_subtitle, subtitle)
                setTextViewText(R.id.widget_btn_cards, if (dueCards > 0) "Cards ($dueCards)" else "Cards")
                setOnClickPendingIntent(R.id.widget_root, openHome)
                setOnClickPendingIntent(R.id.widget_btn_continue, openHome)
                setOnClickPendingIntent(R.id.widget_btn_focus, openFocus)
                setOnClickPendingIntent(R.id.widget_btn_cards, openCards)
            }
        }
    }
}
