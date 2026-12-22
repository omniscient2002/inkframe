package dev.inkframe

import android.content.Context
import java.util.Locale
import kotlin.math.roundToInt

internal data class ReferralMilestone(
    val target: Int,
    val title: String,
    val reward: String,
    val reached: Boolean,
)

/**
 * Cross-platform Inkframe Growth, Coin Wallet, Creator Split & Pro Trial Engine.
 * Mirrors web/src/services/growthEngine.js & InkframeDevServer.java 1:1.
 */
internal object InkGrowthEngine {
    private const val PREFS = "inkframe-growth"
    private const val WELCOME_COINS = 50
    private const val FOURTEEN_DAYS_MS = 14L * 86_400_000L

    fun deriveReferralCode(handle: String?): String {
        val raw = (handle ?: "ALEX").replace(Regex("[^A-Za-z0-9]"), "").uppercase(Locale.ROOT)
        val base = if (raw.length >= 3) raw.take(6) else (raw + "INK").take(3)
        return "REF-${base}26"
    }

    /** 80% Creator / 20% Inkframe split for Indie Originals chapter unlocks. */
    fun creatorUnlockSplit(coinCost: Int): Pair<Int, Int> {
        val safe = coinCost.coerceAtLeast(0)
        val creator = (safe * 0.8f).roundToInt()
        return creator to (safe - creator)
    }

    /** 90% Creator / 10% Inkframe split for direct reader tips. */
    fun creatorTipSplit(coinCost: Int): Pair<Int, Int> {
        val safe = coinCost.coerceAtLeast(0)
        val creator = (safe * 0.9f).roundToInt()
        return creator to (safe - creator)
    }

    fun referralMilestones(referredCount: Int): List<ReferralMilestone> {
        val count = referredCount.coerceAtLeast(0)
        return listOf(
            ReferralMilestone(1, "Community Ambassador", "Ambassador Badge + 200 XP + 1 Streak Shield", count >= 1),
            ReferralMilestone(3, "Patron Circle", "+50 Inkframe Coins & Pro Theme Preview", count >= 3),
            ReferralMilestone(5, "Founding Luminary", "30-Day Inkframe Pro Pass (Free)", count >= 5),
        )
    }

    fun coins(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.contains("coins")) {
            prefs.edit().putInt("coins", WELCOME_COINS).apply()
            return WELCOME_COINS
        }
        return prefs.getInt("coins", WELCOME_COINS).coerceAtLeast(0)
    }

    fun addCoins(context: Context, delta: Int): Int {
        val safe = delta.coerceAtLeast(0)
        val next = coins(context) + safe
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt("coins", next).apply()
        return next
    }

    fun spendCoins(context: Context, amount: Int): Boolean {
        val cost = amount.coerceAtLeast(0)
        val current = coins(context)
        if (current < cost) return false
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt("coins", current - cost).apply()
        return true
    }

    fun isProActive(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val active = prefs.getBoolean("pro_active", false)
        val expiresAt = prefs.getLong("pro_expires_at", 0L)
        return active && (expiresAt == 0L || expiresAt > System.currentTimeMillis())
    }

    fun activateProTrial(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val bonusAwarded = !prefs.getBoolean("pro_bonus_claimed", false)
        val ed = prefs.edit()
            .putBoolean("pro_active", true)
            .putLong("pro_expires_at", System.currentTimeMillis() + FOURTEEN_DAYS_MS)
        if (bonusAwarded) {
            ed.putBoolean("pro_bonus_claimed", true)
                .putInt("coins", coins(context) + 50)
        }
        ed.apply()
        return bonusAwarded
    }

    fun referredCount(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("referred_count", 0)

    fun recordReferralReward(context: Context, code: String): Boolean {
        val clean = code.trim().uppercase(Locale.ROOT)
        if (!Regex("REF-[A-Z0-9]{4,14}").matches(clean)) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val claimed = prefs.getStringSet("claimed_refs", emptySet()).orEmpty().toMutableSet()
        if (!claimed.add(clean)) return false
        val nextCount = prefs.getInt("referred_count", 0) + 1
        prefs.edit()
            .putStringSet("claimed_refs", claimed)
            .putInt("referred_count", nextCount)
            .putInt("coins", coins(context) + 25)
            .apply()
        InkRewardsEngine.recordEvent(context, "community", xpDelta = 200)
        return true
    }
}
