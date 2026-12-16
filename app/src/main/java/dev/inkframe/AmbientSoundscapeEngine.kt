package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.inkTrack
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.text
import java.util.concurrent.CopyOnWriteArraySet

/**
 * 12 real field recordings bundled offline in `assets/ambience/` (CC0 / Public Domain only,
 * see `assets/ambience/CREDITS.txt`). Free to bundle and keep in Inkframe forever.
 */
internal enum class SoundscapePreset(val label: String, val subtitle: String, val asset: String) {
    GENTLE_RAIN("Gentle Rain", "Steady rain in a quiet forest", "gentle_rain.ogg"),
    THUNDERSTORM("Rain & Thunder", "Distant thunder & heavy rain", "rain_thunder.mp3"),
    FIREPLACE("Cozy Fireplace", "Real crackling hearth fire", "fireplace.ogg"),
    OCEAN_WAVES("Ocean Waves", "Surf against coastal rocks", "ocean_waves.mp3"),
    FOREST_BIRDS("Forest Birds", "Morning birdsong in the trees", "forest_birds.ogg"),
    STREAM("Woodland Stream", "Clear babbling forest brook", "stream.ogg"),
    WATERFALL("Waterfall", "Gentle mountain cascade", "waterfall.mp3"),
    WIND("Soft Wind", "Breeze through open air", "wind.ogg"),
    SUMMER_NIGHT("Summer Night", "Peaceful crickets after dark", "summer_night.ogg"),
    COFFEE_SHOP("Coffee Shop", "Warm quiet cafe murmur", "coffee_shop.ogg"),
    QUIET_LIBRARY("Quiet Library", "Calm study hall room tone", "quiet_library.ogg"),
    TRAIN_CABIN("Train Cabin", "Rhythmic rail journey", "train_cabin.ogg"),
}

/**
 * Process-wide gapless offline ambient focus player powered by Media3 [ExoPlayer].
 * Prepares and decodes asynchronously on ExoPlayer's audio thread (zero UI lag),
 * updates [activePreset] synchronously for instant highlight feedback, and loops
 * both OGG Vorbis and MP3 recordings seamlessly behind Books, Feeds, or Focus Studio.
 */
internal object AmbientSoundscapeEngine {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private var player: ExoPlayer? = null
    private var fadeFactor = 1f

    @Volatile
    var activePreset: SoundscapePreset? = null
        private set

    @Volatile
    var volume: Float = 0.55f
        set(v) {
            field = v.coerceIn(0.05f, 1f)
            main.post { applyVolume() }
        }

    @Volatile
    var sleepDeadlineMs: Long = 0L

    private val sleepCheck = object : Runnable {
        override fun run() {
            if (activePreset == null) return
            val deadline = sleepDeadlineMs
            if (deadline > 0L) {
                val rem = deadline - System.currentTimeMillis()
                if (rem <= 0L) {
                    stop()
                    return
                }
                fadeFactor = (rem / 8_000f).coerceIn(0f, 1f)
                applyVolume()
            } else if (fadeFactor < 1f) {
                fadeFactor = (fadeFactor + 0.25f).coerceAtMost(1f)
                applyVolume()
            }
            main.postDelayed(this, 400L)
        }
    }

    fun activePresetLabel(): String? = activePreset?.label

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        for (l in listeners) l()
    }

    private fun applyVolume() {
        val v = (volume * fadeFactor).coerceIn(0f, 1f)
        runCatching { player?.volume = v }
    }

    private fun ensurePlayer(app: Context): ExoPlayer {
        player?.let { return it }
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        return ExoPlayer.Builder(app).build().apply {
            // Do not steal audio focus so focus ambience layers softly behind reading/narration
            setAudioAttributes(attrs, false)
            setHandleAudioBecomingNoisy(true)
            repeatMode = Player.REPEAT_MODE_ONE
            addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    activePreset = null
                    notifyListeners()
                }
            })
            player = this
        }
    }

    fun start(context: Context, preset: SoundscapePreset, initialVolume: Float = volume) {
        val app = context.applicationContext
        // Update state synchronously so buttons highlight immediately on tap
        volume = initialVolume.coerceIn(0.05f, 1f)
        activePreset = preset
        fadeFactor = 0.2f
        notifyListeners()

        val task = Runnable {
            if (activePreset != preset) return@Runnable
            val exo = ensurePlayer(app)
            val uri = Uri.parse("asset:///ambience/${preset.asset}")
            exo.setMediaItem(MediaItem.fromUri(uri))
            applyVolume()
            exo.prepare()
            exo.playWhenReady = true
            main.removeCallbacks(sleepCheck)
            main.postDelayed(sleepCheck, 120L)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) task.run() else main.post(task)
    }

    fun stop() {
        activePreset = null
        sleepDeadlineMs = 0L
        fadeFactor = 1f
        notifyListeners()

        val task = Runnable {
            main.removeCallbacks(sleepCheck)
            player?.let { exo ->
                runCatching {
                    exo.playWhenReady = false
                    exo.stop()
                    exo.clearMediaItems()
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) task.run() else main.post(task)
    }

    fun showDialog(activity: Activity, palette: DialogPalette = DialogPalette.Home, onDismiss: () -> Unit = {}) {
        val listCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(20), activity.dp(8), activity.dp(20), activity.dp(6))
        }
        val buttons = mutableMapOf<SoundscapePreset, TextView>()
        fun syncButtons() {
            buttons.forEach { (preset, btn) ->
                val on = activePreset == preset
                btn.text = if (on) "● ${preset.label} — ${preset.subtitle}" else "${preset.label} — ${preset.subtitle}"
                btn.background = activity.pressable(if (on) HomeStyle.accent else Color.TRANSPARENT, 10)
                btn.setTextColor(if (on) HomeStyle.onAccent else HomeStyle.ink)
            }
        }
        SoundscapePreset.entries.forEach { preset ->
            val btn = activity.text("", 14f, HomeStyle.ink, "sans-serif-medium").apply {
                setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
                setOnClickListener {
                    if (activePreset == preset) stop() else {
                        activity.getSharedPreferences("reader", Context.MODE_PRIVATE)
                            .edit().putString("last-soundscape", preset.name).apply()
                        start(activity, preset)
                    }
                    syncButtons()
                }
            }
            buttons[preset] = btn
            listCol.addView(btn, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(4) })
        }
        syncButtons()

        val volLabel = activity.text("Ambience volume: ${(volume * 100).toInt()}%", 13f, HomeStyle.muted)
        val volBar = SeekBar(activity).apply {
            inkTrack()
            max = 95
            progress = ((volume * 100).toInt() - 5).coerceIn(0, 95)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                    if (fromUser) {
                        volume = (value + 5) / 100f
                        volLabel.text = "Ambience volume: ${value + 5}%"
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        }
        listCol.addView(volLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(10) })
        listCol.addView(volBar, LinearLayout.LayoutParams(-1, activity.dp(44)))

        val timerLabel = activity.text(
            if (sleepDeadlineMs > System.currentTimeMillis()) {
                val mins = ((sleepDeadlineMs - System.currentTimeMillis()) / 60_000L).coerceAtLeast(1)
                "Sleep timer: ${mins}m left (tap to cycle)"
            } else "Sleep timer: Off (tap to set 15 / 30 / 60m)",
            13f, HomeStyle.accent, "sans-serif-medium",
        ).apply {
            setPadding(activity.dp(8), activity.dp(8), activity.dp(8), activity.dp(8))
            setOnClickListener {
                val nextMins = when {
                    sleepDeadlineMs <= System.currentTimeMillis() -> 15
                    sleepDeadlineMs - System.currentTimeMillis() <= 20 * 60_000L -> 30
                    sleepDeadlineMs - System.currentTimeMillis() <= 45 * 60_000L -> 60
                    else -> 0
                }
                sleepDeadlineMs = if (nextMins > 0) System.currentTimeMillis() + nextMins * 60_000L else 0L
                text = if (nextMins > 0) "Sleep timer: ${nextMins}m (tap to cycle)" else "Sleep timer: Off (tap to set 15 / 30 / 60m)"
            }
        }
        listCol.addView(timerLabel)

        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(listCol)
        }

        val listener: () -> Unit = { main.post { syncButtons() } }
        addListener(listener)

        AlertDialog.Builder(activity)
            .setTitle("Focus Ambience (12 Real Sounds)")
            .setView(scroll)
            .setNeutralButton("Stop Ambience") { _, _ ->
                stop()
                activity.inkNotice("Focus ambience stopped", palette)
            }
            .setPositiveButton("Done", null)
            .setOnDismissListener {
                removeListener(listener)
                onDismiss()
            }
            .inkShow(palette)
    }
}
