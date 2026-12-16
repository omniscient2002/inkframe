package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface

internal data class CrossMediaRef(
    val id: String,
    val kind: LibrarySearchKind,
    val title: String,
    val note: String = "",
)

internal data class CrossMediaCollection(
    val name: String,
    val items: List<CrossMediaRef>,
)

/**
 * Ordered cross-media collections that group Books, Comics, Audiobooks, Podcasts,
 * Music tracks, and Videos together (e.g. a universe franchise, study pack, or trip queue).
 */
internal object CrossMediaCollections {
    private const val PREFS = "inkframe-mixed-collections"

    fun encodeRefs(items: List<CrossMediaRef>): String = buildString {
        append('[')
        items.forEachIndexed { idx, item ->
            if (idx > 0) append(',')
            append('{')
            append("\"id\":\"").append(MiniJson.escape(item.id)).append("\",")
            append("\"kind\":\"").append(item.kind.name).append("\",")
            append("\"title\":\"").append(MiniJson.escape(item.title)).append("\",")
            append("\"note\":\"").append(MiniJson.escape(item.note)).append("\"")
            append('}')
        }
        append(']')
    }

    fun decodeRefs(raw: String?): List<CrossMediaRef> {
        if (raw.isNullOrBlank()) return emptyList()
        return MiniJson.parseObjectsArray(raw).mapNotNull { m ->
            val id = m["id"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val kind = LibrarySearchKind.entries.firstOrNull { it.name == m["kind"] && it != LibrarySearchKind.ALL }
                ?: return@mapNotNull null
            val title = m["title"]?.takeIf { it.isNotBlank() } ?: id
            CrossMediaRef(id, kind, title, m["note"].orEmpty())
        }
    }

    fun reorder(items: List<CrossMediaRef>, fromIndex: Int, delta: Int): List<CrossMediaRef> {
        val toIndex = fromIndex + delta
        if (fromIndex !in items.indices || toIndex !in items.indices || fromIndex == toIndex) return items
        val mutable = items.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        return mutable
    }

    fun loadAll(context: Context): List<CrossMediaCollection> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val names = prefs.getStringSet("names", emptySet()).orEmpty().sortedWith(Comic.pageOrder)
        return names.map { name ->
            CrossMediaCollection(name, decodeRefs(prefs.getString("items:$name", null)))
        }
    }

    fun saveCollection(context: Context, name: String, items: List<CrossMediaRef>) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val names = prefs.getStringSet("names", emptySet()).orEmpty() + name
        prefs.edit()
            .putStringSet("names", names)
            .putString("items:$name", encodeRefs(items))
            .apply()
    }

    fun deleteCollection(context: Context, name: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val names = prefs.getStringSet("names", emptySet()).orEmpty() - name
        prefs.edit()
            .putStringSet("names", names)
            .remove("items:$name")
            .apply()
    }

    fun removeItemFromAll(context: Context, itemId: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val names = prefs.getStringSet("names", emptySet()).orEmpty()
        val ed = prefs.edit()
        for (name in names) {
            val items = decodeRefs(prefs.getString("items:$name", null))
            val pruned = items.filterNot { it.id == itemId }
            if (pruned.size != items.size) {
                ed.putString("items:$name", encodeRefs(pruned))
            }
        }
        ed.apply()
    }

    fun showDialog(
        activity: Activity,
        loadLibrary: () -> List<LibrarySearchHit>,
        openHit: (LibrarySearchHit) -> Unit,
    ) {
        val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        var activeName: String? = null
        val catalog by lazy { loadLibrary() }

        lateinit var render: () -> Unit

        fun openAddItemPicker(col: CrossMediaCollection) {
            val all = catalog
            if (all.isEmpty()) {
                activity.inkNotice("Import media into your library first.", DialogPalette.Home)
                return
            }
            var filtered = all
            val rowsBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            lateinit var pickerDialog: AlertDialog
            fun renderCandidates() {
                rowsBox.removeAllViews()
                filtered.take(40).forEach { hit ->
                    val alreadyIn = col.items.any { it.id == hit.id && it.kind == hit.kind }
                    val row = LinearLayout(activity).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(activity.dp(12), activity.dp(8), activity.dp(12), activity.dp(8))
                        background = activity.pressable(HomeStyle.surface, 10)
                        addView(LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(activity.homeText(hit.title, 14f, HomeStyle.ink, "sans-serif-medium").apply {
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                            })
                            addView(activity.homeText(listOf(hit.kind.label, hit.subtitle).filter(String::isNotBlank).joinToString(" · "),
                                12f, HomeStyle.muted))
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(activity.homeText(if (alreadyIn) "✓ Added" else "+ Add", 12f,
                            if (alreadyIn) HomeStyle.muted else HomeStyle.accent, "sans-serif-medium"))
                        setOnClickListener {
                            if (!alreadyIn) {
                                saveCollection(activity, col.name, col.items + CrossMediaRef(hit.id, hit.kind, hit.title))
                                pickerDialog.dismiss()
                                render()
                            }
                        }
                    }
                    rowsBox.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(6) })
                }
            }
            val queryInput = EditText(activity).apply {
                hint = "Filter across books, comics, audio, video…"
                isSingleLine = true
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun afterTextChanged(s: Editable?) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                        val q = s?.toString().orEmpty()
                        filtered = matchLibrary(all, q, LibrarySearchKind.ALL, 40)
                        renderCandidates()
                    }
                })
            }
            renderCandidates()
            val body = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(activity.dp(16), activity.dp(8), activity.dp(16), activity.dp(8))
                addView(queryInput, LinearLayout.LayoutParams(-1, activity.dp(46)).apply { bottomMargin = activity.dp(8) })
                addView(ScrollView(activity).apply { addView(rowsBox) }, LinearLayout.LayoutParams(-1, activity.dp(300)))
            }
            pickerDialog = AlertDialog.Builder(activity)
                .setTitle("Add to ${col.name}")
                .setView(body)
                .setNegativeButton("Close", null)
                .inkShow(DialogPalette.Home)
        }

        fun promptNewCollection() {
            val input = EditText(activity).apply {
                hint = "e.g. Dune Universe, Study Pack, Road Trip"
                isSingleLine = true
            }
            val box = LinearLayout(activity).apply {
                setPadding(activity.dp(18), activity.dp(8), activity.dp(18), activity.dp(4))
                addView(input, LinearLayout.LayoutParams(-1, activity.dp(50)))
            }
            AlertDialog.Builder(activity)
                .setTitle("New mixed collection")
                .setView(box)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Create") { _, _ ->
                    val name = input.text.toString().trim().take(60)
                    if (name.isNotEmpty()) {
                        saveCollection(activity, name, emptyList())
                        activeName = name
                        render()
                    }
                }.inkShow(DialogPalette.Home)
        }

        lateinit var hostDialog: AlertDialog

        render = {
            listBox.removeAllViews()
            val collections = loadAll(activity)
            val openCol = activeName?.let { n -> collections.firstOrNull { it.name == n } }
            if (openCol == null) {
                activeName = null
                if (collections.isEmpty()) {
                    listBox.addView(activity.homeText(
                        "Group a book, comic, podcast episode, music track, and movie into one ordered collection.",
                        14f, HomeStyle.muted,
                    ))
                } else {
                    collections.forEach { col ->
                        val kindsSummary = col.items.map { it.kind.label }.distinct().joinToString(" · ")
                        val card = LinearLayout(activity).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
                            background = activity.pressable(HomeStyle.surface, 12)
                            setOnClickListener {
                                activeName = col.name
                                render()
                            }
                            addView(LinearLayout(activity).apply {
                                orientation = LinearLayout.VERTICAL
                                addView(activity.homeText(col.name, 16f, HomeStyle.ink, "serif"))
                                val sub = if (col.items.isEmpty()) "Empty collection"
                                else "${col.items.size} items" + if (kindsSummary.isNotBlank()) " · $kindsSummary" else ""
                                addView(activity.homeText(sub, 12f, HomeStyle.accent))
                            }, LinearLayout.LayoutParams(0, -2, 1f))
                            addView(activity.homeText("Open ›", 13f, HomeStyle.muted, "sans-serif-medium"))
                        }
                        listBox.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
                    }
                }
            } else {
                val navBar = LinearLayout(activity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 0, 0, activity.dp(10))
                    addView(activity.homeText("‹ All collections", 13f, HomeStyle.accent, "sans-serif-medium").apply {
                        setPadding(activity.dp(8), activity.dp(6), activity.dp(8), activity.dp(6))
                        background = activity.pressable(HomeStyle.surface, 8)
                        setOnClickListener { activeName = null; render() }
                    })
                    addView(activity.homeText("+ Add item", 13f, HomeStyle.onAccent, "sans-serif-medium").apply {
                        gravity = Gravity.CENTER
                        setPadding(activity.dp(12), activity.dp(6), activity.dp(12), activity.dp(6))
                        background = activity.pressable(HomeStyle.accent, 8)
                        setOnClickListener { openAddItemPicker(openCol) }
                    }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = activity.dp(8) })
                    addView(activity.homeText("Delete", 12f, HomeStyle.muted, "sans-serif-medium").apply {
                        setPadding(activity.dp(10), activity.dp(6), activity.dp(10), activity.dp(6))
                        setOnClickListener {
                            deleteCollection(activity, openCol.name)
                            activeName = null
                            render()
                        }
                    }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = activity.dp(6) })
                }
                listBox.addView(navBar)
                listBox.addView(activity.homeText(openCol.name, 19f, HomeStyle.ink, "serif"),
                    LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })

                if (openCol.items.isEmpty()) {
                    listBox.addView(activity.homeText("Tap + Add item to combine books, comics, audio, podcasts, or videos here.",
                        13f, HomeStyle.muted))
                } else {
                    val byKey = catalog.associateBy { it.kind to it.id }
                    openCol.items.forEachIndexed { index, ref ->
                        val hit = byKey[ref.kind to ref.id]
                        val row = LinearLayout(activity).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(activity.dp(10), activity.dp(8), activity.dp(10), activity.dp(8))
                            background = activity.pressable(HomeStyle.surface, 10)
                            setOnClickListener {
                                if (hit != null) {
                                    hostDialog.dismiss()
                                    openHit(hit)
                                } else {
                                    activity.inkNotice("This item is no longer in your library.", DialogPalette.Home)
                                }
                            }
                            setOnLongClickListener {
                                AlertDialog.Builder(activity).setTitle(ref.title)
                                    .setItems(arrayOf("Move up", "Move down", "Remove from collection")) { _, which ->
                                        val updated = when (which) {
                                            0 -> reorder(openCol.items, index, -1)
                                            1 -> reorder(openCol.items, index, 1)
                                            else -> openCol.items.filterIndexed { i, _ -> i != index }
                                        }
                                        saveCollection(activity, openCol.name, updated)
                                        render()
                                    }.setNegativeButton("Close", null).inkShow(DialogPalette.Home)
                                true
                            }
                            addView(LinearLayout(activity).apply {
                                orientation = LinearLayout.VERTICAL
                                addView(activity.homeText(ref.title, 14f, HomeStyle.ink, "sans-serif-medium").apply {
                                    maxLines = 1
                                    ellipsize = TextUtils.TruncateAt.END
                                })
                                val status = if (hit != null) ref.kind.label else "${ref.kind.label} · Missing"
                                addView(activity.homeText(status, 12f, HomeStyle.accent))
                            }, LinearLayout.LayoutParams(0, -2, 1f))
                            addView(activity.homeText("Open ›", 12f, HomeStyle.muted))
                        }
                        listBox.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(6) })
                    }
                }
            }
        }

        val root = ScrollView(activity).apply {
            setPadding(activity.dp(16), activity.dp(8), activity.dp(16), activity.dp(8))
            addView(listBox)
        }
        hostDialog = AlertDialog.Builder(activity)
            .setTitle("Mixed Collections")
            .setView(root)
            .setNeutralButton("+ New Collection", null)
            .setPositiveButton("Done", null)
            .inkShow(DialogPalette.Home)

        hostDialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
            promptNewCollection()
        }
        render()
    }
}
