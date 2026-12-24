package dev.inkframe

internal object AppEdition {
    @Volatile
    internal var playStoreOverride: Boolean? = null

    val isPlayStore: Boolean get() = playStoreOverride ?: BuildConfig.PLAYSTORE_EDITION
    val showCommunity: Boolean get() = !isPlayStore
    val showAuthGate: Boolean get() = !isPlayStore
    val showBookstore: Boolean get() = !isPlayStore
    val showSharedLibrary: Boolean get() = !isPlayStore
    val showCompetition: Boolean get() = !isPlayStore
    val showMembership: Boolean get() = !isPlayStore
    val showCloudSync: Boolean get() = !isPlayStore
    val showSupportPage: Boolean get() = isPlayStore

    val supportUrl: String get() = BuildConfig.SUPPORT_URL.trim()
    val privacyPolicyUrl: String get() = BuildConfig.PRIVACY_POLICY_URL.trim()
    val supportUpiId: String get() = BuildConfig.SUPPORT_UPI_ID.trim()
    val supportPayeeName: String get() = BuildConfig.SUPPORT_PAYEE_NAME.trim().ifBlank { "Inkframe" }
}
