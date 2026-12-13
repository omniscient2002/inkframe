package dev.inkframe

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.os.Build
import android.view.View
import android.view.animation.AnimationUtils

internal object MediaCategoryMotion {
    private val enter get() = if (ReaderStyle.motionAllowed) R.anim.category_enter else 0
    private val hold get() = if (ReaderStyle.motionAllowed) R.anim.category_hold else 0

    fun show(view: View) {
        view.clearAnimation()
        if (ReaderStyle.motionAllowed) {
            view.startAnimation(AnimationUtils.loadAnimation(view.context, R.anim.category_enter))
        }
    }

    fun open(activity: Activity, intent: Intent) {
        activity.startActivity(intent, ActivityOptions.makeCustomAnimation(activity, enter, hold).toBundle())
    }

    fun configureClose(activity: Activity) {
        if (Build.VERSION.SDK_INT >= 34) {
            activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, enter, hold)
        }
    }

    @Suppress("DEPRECATION")
    fun finishLegacy(activity: Activity) {
        if (Build.VERSION.SDK_INT < 34) activity.overridePendingTransition(enter, hold)
    }
}
