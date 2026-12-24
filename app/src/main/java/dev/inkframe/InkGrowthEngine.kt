package dev.inkframe

import android.content.Context
import java.util.Locale

internal data class ReferralMilestone(
    val target: Int,
    val title: String,
    val reward: String,
    val reached: Boolean,
)

internal enum class MembershipTier(val id: String, val displayName: String, val monthlyInr: Int, val annualInr: Int, val monthlyUsdCents: Int, val annualUsdCents: Int) {
    FREE("free", "Free Reader", 0, 0, 0, 0),
    PLUS("plus", "Inkframe Plus", 149, 1199, 599, 4900),
    ATELIER("atelier", "Inkframe Atelier", 299, 2499, 1199, 9900);

    companion object {
        fun fromId(id: String?): MembershipTier = when (id?.lowercase(Locale.ROOT)) {
            "plus" -> PLUS
            "atelier" -> ATELIER
            else -> FREE
        }
    }
}

/**
 * Cross-platform Inkframe Recurring Membership, Password Policy & Growth Engine.
 * Strictly recurring Free / Plus / Atelier plans — zero virtual coins, zero lifetime offers.
 */
internal object InkGrowthEngine {
    private const val PREFS = "inkframe-growth"
    private val COMMON_BAD_PASSWORDS = setOf(
        "password", "password123", "password1234", "inkframe123", "inkframe2026",
        "1234567890", "123456789012", "qwerty12345", "qwertyuiop", "admin12345",
        "letmein123", "welcome123", "iloveyou123", "changeme123", "abc12345678",
    )

    val supportedBillingCycles = listOf("monthly", "annual")
    val availableTiers = MembershipTier.values().toList()

    fun validatePasswordStrength(password: String, email: String = "", handle: String = ""): String? {
        if (password.length < 10) return "Password must be at least 10 characters."
        if (password.length > 128) return "Password must be 128 characters or fewer."
        val low = password.lowercase(Locale.ROOT)
        if (low in COMMON_BAD_PASSWORDS) return "That password is too common. Choose a stronger password."
        val local = email.substringBefore('@').lowercase(Locale.ROOT)
        if (local.length >= 4 && low.contains(local)) return "Password cannot contain your email username."
        val cleanHandle = handle.trimStart('@').lowercase(Locale.ROOT)
        if (cleanHandle.length >= 4 && low.contains(cleanHandle)) return "Password cannot contain your @handle."
        var classes = 0
        if (password.any { it.isLowerCase() }) classes++
        if (password.any { it.isUpperCase() }) classes++
        if (password.any { it.isDigit() }) classes++
        if (password.any { !it.isLetterOrDigit() }) classes++
        if (password.length < 14 && classes < 3) {
            return "Use at least 3 of: lowercase, uppercase, numbers, symbols (or a 14+ char passphrase)."
        }
        return null
    }

    fun deriveReferralCode(handle: String?): String {
        val raw = (handle ?: "INK").replace(Regex("[^A-Za-z0-9]"), "").uppercase(Locale.ROOT)
        val base = if (raw.length >= 3) raw.take(6) else (raw + "INK").take(3)
        return "REF-${base}26"
    }

    fun referralMilestones(referredCount: Int): List<ReferralMilestone> {
        val count = referredCount.coerceAtLeast(0)
        return listOf(
            ReferralMilestone(1, "Community Ambassador", "Ambassador Badge + 200 XP + 1 Streak Shield", count >= 1),
            ReferralMilestone(3, "Patron Circle", "+14 Days Inkframe Plus & Priority Sync", count >= 3),
            ReferralMilestone(5, "Founding Luminary", "30-Day Inkframe Plus Pass (Free)", count >= 5),
        )
    }

    fun currentTier(context: Context): MembershipTier {
        val saved = AuthSessionStore(context).load()?.plan
        if (!saved.isNullOrBlank()) return MembershipTier.fromId(saved)
        return MembershipTier.fromId(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("plan", "free"))
    }

    fun isProActive(context: Context): Boolean {
        val t = currentTier(context)
        return t == MembershipTier.PLUS || t == MembershipTier.ATELIER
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
            .apply()
        InkRewardsEngine.recordEvent(context, "community", xpDelta = 200)
        return true
    }
}
