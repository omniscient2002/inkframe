package dev.inkframe

import android.app.Activity
import android.app.Application
import android.app.AlertDialog
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.TextView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import java.lang.ref.WeakReference
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer

internal class InkframeApplication : Application(), Application.ActivityLifecycleCallbacks {
    private val preferences by lazy { getSharedPreferences("app-soundtrack", Context.MODE_PRIVATE) }
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private var visibleActivities = 0
    private var player: ExoPlayer? = null
    private var focus: AudioFocusRequest? = null
    private var foreground = WeakReference<Activity>(null)
    private var pausedForVisit = false
    private val controlTag = "inkframe-soundtrack-control"

    val soundtrackName: String? get() = preferences.getString("name", null)
    val soundtrackEnabled: Boolean get() = preferences.getBoolean("enabled", false) && soundtrackName != null

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(this)
    }

    fun selectSoundtrack(uri: Uri, name: String) {
        contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        preferences.edit().putString("uri", uri.toString()).putString("name", name)
            .putBoolean("enabled", true).apply()
        restartSoundtrack()
    }

    fun setSoundtrackEnabled(enabled: Boolean) {
        preferences.edit().putBoolean("enabled", enabled).apply()
        restartSoundtrack()
    }

    fun removeSoundtrack() {
        preferences.edit().clear().apply()
        stopSoundtrack()
    }

    private fun restartSoundtrack() {
        stopSoundtrack()
        pausedForVisit = false
        if (visibleActivities > 0) startSoundtrack()
        refreshControl()
    }

    private fun startSoundtrack() {
        if (!soundtrackEnabled || pausedForVisit || audio.isMusicActive || player != null) return
        val uri = preferences.getString("uri", null)?.let(Uri::parse) ?: return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener({ change ->
                if (change < AudioManager.AUDIOFOCUS_GAIN) stopSoundtrack()
            }, Handler(Looper.getMainLooper()))
            .build()
        if (audio.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        focus = request

        val next = ExoPlayer.Builder(this).build()
        player = next
        next.setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, false)
        next.repeatMode = Player.REPEAT_MODE_ONE
        next.volume = 0.20f
        next.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) = refreshControl()

            override fun onPlayerError(error: PlaybackException) {
                if (player === next) stopSoundtrack()
            }
        })
        next.setMediaItem(MediaItem.fromUri(uri))
        next.prepare()
        next.play()
    }

    private fun stopSoundtrack() {
        val current = player
        player = null
        current?.release()
        focus?.let(audio::abandonAudioFocusRequest)
        focus = null
        refreshControl()
    }

    private fun refreshControl() {
        val activity = foreground.get() ?: return
        val root = activity.findViewById<FrameLayout>(android.R.id.content) ?: return
        val old = root.findViewWithTag<TextView>(controlTag)
        if (!soundtrackEnabled) {
            if (old != null) root.removeView(old)
            return
        }
        val playing = player?.isPlaying == true
        val control = old ?: activity.homeText("", 13f, HomeStyle.onAccent, "sans-serif-medium").apply {
            tag = controlTag
            maxWidth = activity.dp(170)
            minHeight = activity.dp(48)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setPadding(activity.dp(12), 0, activity.dp(12), 0)
            setOnClickListener { showSoundtrackControl(activity) }
            val position = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            root.addView(this, position)
            // The content frame can draw edge-to-edge or start below the status bar.
            root.post {
                val origin = IntArray(2)
                root.getLocationInWindow(origin)
                val inset = root.rootWindowInsets?.let {
                    if (android.os.Build.VERSION.SDK_INT >= 30) it.getInsets(WindowInsets.Type.statusBars()).top
                    else @Suppress("DEPRECATION") (it.systemWindowInsetTop)
                } ?: 0
                position.topMargin = (inset - origin[1]).coerceAtLeast(0) + activity.dp(4)
                layoutParams = position
            }
        }
        control.text = soundtrackName
        control.setTextColor(HomeStyle.onAccent)
        control.background = activity.pressable(HomeStyle.accent, 18)
        control.compoundDrawablePadding = activity.dp(6)
        control.setCompoundDrawablesRelativeWithIntrinsicBounds(
            InkIconDrawable(InkIcon.NOTE, HomeStyle.onAccent, activity.dp(16)), null, null, null)
        control.contentDescription = "Soundtrack, ${soundtrackName.orEmpty()}, ${if (playing) "playing" else "paused"}. Open controls."
    }

    private fun showSoundtrackControl(activity: Activity) {
        val track = soundtrackName ?: return
        val active = player != null
        AlertDialog.Builder(activity).setTitle(track)
            .setMessage(if (player?.isPlaying == true) "Playing · App soundtrack" else "App soundtrack")
            .setNegativeButton("Close", null)
            .setPositiveButton(if (active) "Pause" else "Play") { _, _ ->
                pausedForVisit = active
                if (active) stopSoundtrack() else startSoundtrack()
                refreshControl()
            }
            .inkShow(DialogPalette.Home)
    }

    override fun onActivityStarted(activity: Activity) {
        if (++visibleActivities == 1) {
            pausedForVisit = false
            startSoundtrack()
        }
    }

    override fun onActivityStopped(activity: Activity) {
        if (--visibleActivities == 0) stopSoundtrack()
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) {
        foreground = WeakReference(activity)
        refreshControl()
    }

    override fun onActivityPaused(activity: Activity) {
        if (foreground.get() === activity) foreground.clear()
    }
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
