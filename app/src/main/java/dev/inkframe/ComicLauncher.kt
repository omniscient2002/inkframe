package dev.inkframe

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Icon
import android.os.Build

internal class ComicLauncher(private val context: Context) {
    private val shortcuts = context.getSystemService(ShortcutManager::class.java)
    private val palettes = listOf("Gold", "Rose", "Ocean", "Forest", "Violet")

    fun update(cover: Bitmap, title: String) {
        val palette = colorFor(cover)
        val launcher = applyColor(palette)
        val icon = Bitmap.createBitmap(108, 108, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(icon)
        canvas.drawColor(Color.rgb(24, 24, 24))
        val height = 82f
        val width = (height * cover.width / cover.height).coerceAtMost(80f)
        canvas.drawBitmap(cover, null, RectF(54 - width / 2, 13f, 54 + width / 2, 95f),
            Paint(Paint.FILTER_BITMAP_FLAG))
        val shortcut = ShortcutInfo.Builder(context, SHORTCUT)
            .setActivity(launcher)
            .setShortLabel("Continue reading")
            .setLongLabel(comicDisplayTitle(title).take(72))
            .setIcon(Icon.createWithAdaptiveBitmap(icon))
            .setIntent(Intent(RESUME, null, context, ReaderActivity::class.java))
            .build()
        shortcuts?.addDynamicShortcuts(listOf(shortcut))
    }

    fun reset() {
        shortcuts?.removeDynamicShortcuts(listOf(SHORTCUT))
        applyColor("Gold")
    }

    fun pin(): Boolean {
        val manager = shortcuts ?: return false
        if (!manager.isRequestPinShortcutSupported) return false
        val current = manager.dynamicShortcuts.firstOrNull { it.id == SHORTCUT } ?: return false
        return manager.requestPinShortcut(current, null)
    }

    private fun applyColor(requested: String): ComponentName {
        val selected = if (Build.VERSION.SDK_INT >= 33) requested else "Gold"
        val pm = context.packageManager
        val launcherNamespace = ReaderActivity::class.java.packageName
        fun component(name: String) = ComponentName(context.packageName, "$launcherNamespace.Launcher$name")
        if (Build.VERSION.SDK_INT >= 33) {
            val changes = palettes.mapNotNull { name ->
                val alias = component(name)
                val state = if (name == selected) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                val current = pm.getComponentEnabledSetting(alias)
                val effective = current == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
                    (current == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && name == "Gold")
                if (effective == (name == selected)) null
                else PackageManager.ComponentEnabledSetting(alias, state, PackageManager.DONT_KILL_APP)
            }
            if (changes.isNotEmpty()) pm.setComponentEnabledSettings(changes)
        }
        return component(selected)
    }

    private fun colorFor(cover: Bitmap): String {
        val votes = IntArray(5)
        val hsv = FloatArray(3)
        val step = (minOf(cover.width, cover.height) / 22).coerceAtLeast(1)
        for (y in 0 until cover.height step step) for (x in 0 until cover.width step step) {
            Color.colorToHSV(cover.getPixel(x, y), hsv)
            if (hsv[1] < .24f || hsv[2] < .20f) continue
            val hue = hsv[0]
            val index = when {
                hue < 17 || hue >= 330 -> 1
                hue < 68 -> 0
                hue < 165 -> 3
                hue < 255 -> 2
                else -> 4
            }
            votes[index] += (hsv[1] * 10).toInt()
        }
        return palettes[votes.indices.maxBy { votes[it] }]
    }

    companion object {
        const val RESUME = "dev.inkframe.RESUME"
        private const val SHORTCUT = "current-comic"
    }
}
