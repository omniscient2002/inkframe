import java.net.URI
import java.util.Properties

plugins {
    id("com.android.application") version "8.13.0"
    id("org.jetbrains.kotlin.android") version "2.2.20"
}

val communityOrigin = providers.gradleProperty("inkframeCommunityUrl").orElse("https://inkframe-staging.onrender.com").get().trim()
val supportUrl = providers.gradleProperty("inkframeSupportUrl").orElse("https://omniscient2002.github.io/inkframe/support.html").get().trim()
val privacyPolicyUrl = providers.gradleProperty("inkframePrivacyPolicyUrl").orElse("https://omniscient2002.github.io/inkframe/privacy.html").get().trim()
val supportUpiId = providers.gradleProperty("inkframeSupportUpiId").orElse("").get().trim()
val supportPayeeName = providers.gradleProperty("inkframeSupportPayeeName").orElse("Inkframe").get().trim()
val podcastIndexKey = providers.gradleProperty("inkframePodcastIndexKey").orElse("").get().trim()
val podcastIndexSecret = providers.gradleProperty("inkframePodcastIndexSecret").orElse("").get().trim()
fun escapeForJavaString(raw: String): String = raw.replace("\\", "\\\\").replace("\"", "\\\"")
if (communityOrigin.isNotEmpty()) {
    val address = runCatching { URI(communityOrigin) }.getOrNull()
    require(address != null && address.scheme == "https" && address.host != null &&
        address.rawUserInfo == null && address.rawQuery == null && address.rawFragment == null &&
        (address.port == -1 || address.port in 1..65535)) {
        "inkframeCommunityUrl must be an HTTPS HumHub site URL without credentials, a query or a fragment."
    }
}
for ((name, value) in listOf("inkframeSupportUrl" to supportUrl, "inkframePrivacyPolicyUrl" to privacyPolicyUrl)) {
    if (value.isNotEmpty()) {
        val address = runCatching { URI(value) }.getOrNull()
        require(address != null && address.scheme == "https" && address.host != null &&
            address.rawUserInfo == null) {
            "$name must be an HTTPS URL without embedded credentials."
        }
    }
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.isFile) {
        keystorePropsFile.inputStream().use(::load)
    }
}
fun releaseProp(propKey: String, gradleKey: String): String =
    keystoreProps.getProperty(propKey)?.trim().orEmpty()
        .ifEmpty { providers.gradleProperty(gradleKey).orElse("").get().trim() }

val releaseKeystorePath = releaseProp("storeFile", "inkframeKeystorePath")
val releaseKeystoreFile = if (releaseKeystorePath.isNotEmpty()) rootProject.file(releaseKeystorePath) else null
val hasReleaseSigning = releaseKeystoreFile != null && releaseKeystoreFile.isFile &&
    releaseProp("storePassword", "inkframeKeystorePassword").isNotEmpty() &&
    releaseProp("keyAlias", "inkframeKeyAlias").isNotEmpty() &&
    releaseProp("keyPassword", "inkframeKeyPassword").isNotEmpty()

android {
    namespace = "dev.inkframe"
    compileSdk = 36

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        applicationId = "dev.inkframe"
        minSdk = 28
        targetSdk = 36
        versionCode = 53
        versionName = "0.50.0"
        resValue("string", "inkframe_community_origin", communityOrigin)
        resValue("string", "inkframe_podcast_index_key", podcastIndexKey)
        resValue("string", "inkframe_podcast_index_secret", podcastIndexSecret)
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        if (hasReleaseSigning && releaseKeystoreFile != null) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = releaseProp("storePassword", "inkframeKeystorePassword")
                keyAlias = releaseProp("keyAlias", "inkframeKeyAlias")
                keyPassword = releaseProp("keyPassword", "inkframeKeyPassword")
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    flavorDimensions += "edition"
    productFlavors {
        create("studio") {
            dimension = "edition"
            applicationId = "dev.inkframe"
            buildConfigField("boolean", "PLAYSTORE_EDITION", "false")
            buildConfigField("String", "SUPPORT_URL", "\"${escapeForJavaString(supportUrl)}\"")
            buildConfigField("String", "PRIVACY_POLICY_URL", "\"${escapeForJavaString(privacyPolicyUrl)}\"")
            buildConfigField("String", "SUPPORT_UPI_ID", "\"${escapeForJavaString(supportUpiId)}\"")
            buildConfigField("String", "SUPPORT_PAYEE_NAME", "\"${escapeForJavaString(supportPayeeName)}\"")
        }
        create("playstore") {
            dimension = "edition"
            applicationId = "dev.inkframe.reader"
            versionNameSuffix = "-play"
            resValue("string", "inkframe_community_origin", "")
            buildConfigField("boolean", "PLAYSTORE_EDITION", "true")
            buildConfigField("String", "SUPPORT_URL", "\"${escapeForJavaString(supportUrl)}\"")
            buildConfigField("String", "PRIVACY_POLICY_URL", "\"${escapeForJavaString(privacyPolicyUrl)}\"")
            buildConfigField("String", "SUPPORT_UPI_ID", "\"${escapeForJavaString(supportUpiId)}\"")
            buildConfigField("String", "SUPPORT_PAYEE_NAME", "\"${escapeForJavaString(supportPayeeName)}\"")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
}

dependencies {
    implementation(files("libs/libarchive-android-1.1.7.aar"))
    implementation(files("libs/sherpa-onnx-2.0.4.aar"))
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")
    implementation("androidx.media3:media3-ui:1.11.1")
    implementation("androidx.recyclerview:recyclerview:1.3.0")
    implementation("androidx.core:core:1.9.0")
    testImplementation("junit:junit:4.13.2")
}
