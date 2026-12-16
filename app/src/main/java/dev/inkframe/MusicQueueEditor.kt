package dev.inkframe

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.text

internal class MusicQueueEditor(
    private val context: Context,
    private val player: Player,
    private val details: (String) -> MusicDetails,
    private val openOptions: (Int, String) -> Unit,
    private val onChangedDuringDrag: () -> Unit,
) {
    private data class Track(val uid: Any, val id: String, val details: MusicDetails, val playing: Boolean)
    private data class Drag(val originalOrder: List<Any>, val from: Int)

    private val tracks = mutableListOf<Track>()
    private var drag: Drag? = null
    private var canceled = false
    private var closed = false
    private val touchHelper: ItemTouchHelper = ItemTouchHelper(object :
        ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
        override fun isLongPressDragEnabled() = false

        override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
            super.onSelectedChanged(viewHolder, actionState)
            val position = viewHolder?.bindingAdapterPosition ?: RecyclerView.NO_POSITION
            if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && position in tracks.indices) {
                drag = Drag(tracks.map(Track::uid), position)
                canceled = false
            }
        }

        override fun onMove(view: RecyclerView, holder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
            val from = holder.bindingAdapterPosition
            val to = target.bindingAdapterPosition
            if (drag == null || from !in tracks.indices || to !in tracks.indices || from == to) return false
            tracks.add(to, tracks.removeAt(from))
            adapter.notifyItemMoved(from, to)
            return true
        }

        override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

        override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
            super.clearView(recyclerView, viewHolder)
            val completed = drag ?: return
            val to = tracks.indexOfFirst { it.uid == completed.originalOrder[completed.from] }
            recyclerView.post {
                if (closed || drag !== completed) return@post
                drag = null
                if (!canceled && to in tracks.indices && completed.from != to) {
                    if (canReorder() && completed.originalOrder == timelineIds()) {
                        player.moveMediaItem(completed.from, to)
                    } else {
                        onChangedDuringDrag()
                    }
                }
                refresh()
            }
        }
    })

    private class Holder(row: LinearLayout, val title: TextView, val grip: TextView) : RecyclerView.ViewHolder(row)

    private val adapter = object : RecyclerView.Adapter<Holder>() {
        override fun getItemCount(): Int = tracks.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val title = context.text("", 16f, MusicColors.ink).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
                minHeight = context.dp(56)
                setPadding(context.dp(12), context.dp(8), context.dp(8), context.dp(8))
            }
            val grip = context.musicButton("≡") { }.apply {
                textSize = 24f
            }
            val row = LinearLayout(context).apply {
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                gravity = Gravity.CENTER_VERTICAL
                background = context.pressable(MusicColors.surface, 12)
                addView(title, LinearLayout.LayoutParams(0, -2, 1f))
                addView(grip, LinearLayout.LayoutParams(context.dp(54), context.dp(54)))
            }
            val holder = Holder(row, title, grip)
            fun options() {
                val position = holder.bindingAdapterPosition
                if (drag == null && position in tracks.indices && timelineIds() == tracks.map(Track::uid)) {
                    openOptions(position, tracks[position].id)
                }
            }
            title.setOnClickListener { options() }
            grip.setOnClickListener { options() }
            grip.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN && drag == null && canReorder()) {
                    touchHelper.startDrag(holder)
                }
                false
            }
            return holder
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val track = tracks[position]
            holder.title.text = listOfNotNull(track.details.title, track.details.artist).joinToString("\n")
            holder.title.setTextColor(if (track.playing) MusicColors.accent else MusicColors.ink)
            holder.title.contentDescription = if (track.playing) "Now playing, ${holder.title.text}" else null
            holder.grip.visibility = if (canReorder()) View.VISIBLE else View.GONE
            holder.grip.contentDescription = "Reorder ${track.details.title}, or open track options"
        }
    }

    val view: RecyclerView = object : RecyclerView(context) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_CANCEL && drag != null) canceled = true
            return super.dispatchTouchEvent(event)
        }
    }.apply {
        layoutManager = LinearLayoutManager(context)
        adapter = this@MusicQueueEditor.adapter
        setPadding(context.dp(12), 0, context.dp(12), 0)
        clipToPadding = false
        touchHelper.attachToRecyclerView(this)
    }

    fun refresh() {
        if (closed || drag != null) return
        tracks.clear()
        timelineIds().forEachIndexed { index, uid ->
            val id = player.getMediaItemAt(index).mediaId
            tracks.add(Track(uid, id, details(id), player.currentMediaItemIndex == index))
        }
        adapter.notifyDataSetChanged()
    }

    fun close() {
        closed = true
        drag = null
        touchHelper.attachToRecyclerView(null)
    }

    private fun timelineIds(): List<Any> {
        val timeline = player.currentTimeline
        val window = Timeline.Window()
        return List(timeline.windowCount) { timeline.getWindow(it, window).uid }
    }

    private fun canReorder(): Boolean =
        !player.shuffleModeEnabled && player.mediaItemCount > 1 &&
            player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)
}
