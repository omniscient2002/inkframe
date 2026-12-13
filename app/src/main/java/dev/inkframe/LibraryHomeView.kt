package dev.inkframe

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils.blendARGB
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text

internal fun continueShelf(items: List<LibrarySearchHit>, excludedReading: Set<String>): List<LibrarySearchHit> =
    items.asSequence().filter { it.inProgress && (it.readingEntry == null || it.id !in excludedReading) }
        .sortedByDescending(LibrarySearchHit::lastOpened).take(5).toList()

internal class LibraryHomeView(
    context: Context,
    private val covers: ShelfCovers,
    private val open: (LibrarySearchHit, Boolean) -> Unit,
    private val openSection: (LibrarySearchKind) -> Unit,
    private val loadCover: (LibrarySearchHit, ImageView) -> Unit,
    private val import: () -> Unit,
    private val shared: () -> Unit,
    private val settings: () -> Unit,
) : LinearLayout(context) {
    private val targets = mutableListOf<ImageView>()

    private val preset get() = ReaderStyle.preset

    init { orientation = VERTICAL }

    fun render(items: List<LibrarySearchHit>, excludedReading: Set<String>) {
        targets.forEach(covers::unbind)
        targets.clear()
        removeAllViews()
        addView(context.text("Library", 37f, HomeStyle.ink, face = preset.headingFace).apply {
            isAccessibilityHeading = true
        }, LayoutParams(-1, -2).apply { bottomMargin = context.dp(12) })

        val resume = continueShelf(items, excludedReading)
        if (resume.isNotEmpty()) {
            addView(hero(resume.first()), LayoutParams(-1, -2))
            if (resume.size > 1) {
                addView(link("Continue list") { showContinueList(resume) },
                    LayoutParams(-1, context.dp(44)).apply { topMargin = context.dp(4) })
            }
        } else {
            val empty = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
                background = context.surface(HomeStyle.surface, 8)
                addView(context.text(
                    if (items.isEmpty()) "Add files to your library." else "Start a title to see it here.",
                    16f, HomeStyle.muted,
                ))
                if (items.isEmpty()) addView(link("Import files", import), LayoutParams(-2, context.dp(48)))
            }
            addView(empty, LayoutParams(-1, -2))
        }

        val sections = items.groupBy(LibrarySearchHit::kind)
        val kinds = LibrarySearchKind.entries.filter { it != LibrarySearchKind.ALL }
        for (pair in kinds.chunked(2)) addView(LinearLayout(context).apply {
            for (kind in pair) {
                val spacing = if (childCount > 0) context.dp(8) else 0
                addView(category(kind, sections[kind].orEmpty()), LayoutParams(0, -1, 1f).apply {
                    marginStart = spacing
                })
            }
        }, LayoutParams(-1, context.dp(94)).apply { topMargin = context.dp(8) })
        val utilities = LinearLayout(context).apply {
            addView(link("Shared libraries", shared), LayoutParams(0, context.dp(48), 1f))
            addView(link("Settings", settings), LayoutParams(0, context.dp(48), 1f))
        }
        addView(utilities, LayoutParams(-1, -2).apply { topMargin = context.dp(4) })
        post { covers.loadVisible() }
    }

    private fun hero(hit: LibrarySearchHit) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        val fill = HomeStyle.accent
        val foreground = HomeStyle.onAccent
        background = context.pressable(fill, 13)
        isFocusable = true
        setOnClickListener { open(hit, true) }
        setPadding(context.dp(10), context.dp(10), context.dp(10), context.dp(10))
        addView(art(hit.kind, hit, crop = false), LayoutParams(context.dp(83), context.dp(108)))
        addView(heroCopy(hit, foreground), LayoutParams(0, -2, 1f).apply { marginStart = context.dp(12) })
    }

    private fun heroCopy(hit: LibrarySearchHit, color: Int) =
        LinearLayout(context).apply {
            orientation = VERTICAL
            addView(context.text("Continue", 14f, color, "sans-serif-medium"))
            addView(context.text(hit.title, 23f, color, preset.headingFace).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            hit.progressPercent?.let { percent ->
                addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(android.widget.ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = 100
                        progress = percent
                        progressTintList = ColorStateList.valueOf(color)
                        progressBackgroundTintList = ColorStateList.valueOf(androidx.core.graphics.ColorUtils.setAlphaComponent(color, 60))
                        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LayoutParams(0, context.dp(6), 1f))
                    addView(context.text("$percent%", 13f, color),
                        LayoutParams(-2, -2).apply { marginStart = context.dp(8) })
                }, LayoutParams(-1, -2).apply { topMargin = context.dp(6) })
            }
            addView(context.text(hit.subtitle.ifBlank { hit.kind.label }, 14f, color).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }, LayoutParams(-1, -2).apply { topMargin = context.dp(5) })
        }

    private fun category(kind: LibrarySearchKind, section: List<LibrarySearchHit>): View {
        val palette = when (kind) {
            LibrarySearchKind.COMIC -> PaletteArea.COMICS
            LibrarySearchKind.BOOK -> PaletteArea.BOOKS
            LibrarySearchKind.AUDIOBOOK -> PaletteArea.AUDIO
            LibrarySearchKind.MUSIC -> PaletteArea.MUSIC
            LibrarySearchKind.VIDEO -> PaletteArea.VIDEO
            LibrarySearchKind.ALL -> error("Only media sections have a category tile")
        }
        val fill = if (preset == ColorPreset.COLOR_BLOCK || preset == ColorPreset.COLLECTORS) {
            palette.marker
        } else {
            blendARGB(HomeStyle.surface, palette.marker, if (ReaderStyle.light) .20f else .22f)
        }
        val color = readableOn(fill)
        return FrameLayout(context).apply {
            background = context.pressable(fill, 12)
            clipToOutline = true
            isFocusable = true
            setOnClickListener { openSection(kind) }
            section.firstOrNull()?.let { hit ->
                addView(art(kind, hit, crop = true).apply { alpha = .58f },
                    FrameLayout.LayoutParams(context.dp(88), -1, Gravity.END))
                addView(View(context).apply {
                    val direction = if (layoutDirection == LAYOUT_DIRECTION_RTL) {
                        GradientDrawable.Orientation.RIGHT_LEFT
                    } else GradientDrawable.Orientation.LEFT_RIGHT
                    background = GradientDrawable(direction, intArrayOf(fill, Color.TRANSPARENT))
                }, FrameLayout.LayoutParams(context.dp(88), -1, Gravity.END))
            }
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.BOTTOM or Gravity.START
                setPadding(context.dp(8), context.dp(6), context.dp(8), context.dp(6))
                addView(ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageDrawable(InkIconDrawable(kind.icon, color, context.dp(25)))
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LayoutParams(context.dp(36), context.dp(30)))
                addView(context.text(kind.label, 17f, color, preset.headingFace).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setShadowLayer(2f, 0f, 0f, fill)
                })
            }, FrameLayout.LayoutParams(-1, -1))
        }
    }

    private fun showContinueList(resume: List<LibrarySearchHit>) {
        android.app.AlertDialog.Builder(context).setTitle("Continue")
            .setItems(resume.map { "${it.title}\n${it.kind.label}" }.toTypedArray()) { _, index ->
                open(resume[index], true)
            }
            .setNegativeButton("Close", null).inkShow(DialogPalette.Home)
    }

    private fun art(kind: LibrarySearchKind, item: LibrarySearchHit?, crop: Boolean = false) = ImageView(context).apply {
        val fill = when (kind) {
            LibrarySearchKind.BOOK -> BookStyle.surface
            LibrarySearchKind.AUDIOBOOK -> AudioStyle.surface
            LibrarySearchKind.MUSIC -> MusicColors.surface
            LibrarySearchKind.VIDEO -> VideoColors.surface
            LibrarySearchKind.COMIC -> ReaderStyle.SURFACE
            else -> HomeStyle.surface
        }
        val tint = when (kind) {
            LibrarySearchKind.BOOK -> BookStyle.accent
            LibrarySearchKind.AUDIOBOOK -> AudioStyle.accent
            LibrarySearchKind.MUSIC -> MusicColors.accent
            LibrarySearchKind.VIDEO -> VideoColors.accent
            LibrarySearchKind.COMIC -> ReaderStyle.ACCENT
            else -> HomeStyle.ink
        }
        background = context.surface(fill, 6)
        clipToOutline = true
        scaleType = if (crop) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
        setImageDrawable(InkIconDrawable(kind.icon, tint, context.dp(24)))
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        val entry = item?.readingEntry
        if (entry != null) {
            covers.bind(entry, this)
            targets += this
        } else if (item != null) loadCover(item, this)
    }

    private fun link(label: String, run: () -> Unit) = context.text(label, 14f, HomeStyle.accent, "sans-serif-medium").apply {
        gravity = Gravity.CENTER
        setPadding(context.dp(9), 0, context.dp(9), 0)
        background = context.pressable(HomeStyle.background, 5)
        isFocusable = true
        setOnClickListener { run() }
    }
}
