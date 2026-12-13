import java.net.URI

plugins {
    id("com.android.application") version "8.13.0"
    id("org.jetbrains.kotlin.android") version "2.2.20"
}

val communityOrigin = providers.gradleProperty("inkframeCommunityUrl").orElse("").get().trim()
if (communityOrigin.isNotEmpty()) {
    val address = runCatching { URI(communityOrigin) }.getOrNull()
    require(address != null && address.scheme == "https" && address.host != null &&
        address.rawUserInfo == null && address.rawQuery == null && address.rawFragment == null &&
        (address.port == -1 || address.port in 1..65535)) {
        "inkframeCommunityUrl must be an HTTPS HumHub site URL without credentials, a query or a fragment."
    }
}

android {
    namespace = "dev.inkframe"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.inkframe"
        minSdk = 28
        targetSdk = 36
        versionCode = 53
        versionName = "0.50.0"
        resValue("string", "inkframe_community_origin", communityOrigin)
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
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")
    implementation("androidx.media3:media3-ui:1.11.1")
    implementation("androidx.recyclerview:recyclerview:1.3.0")
    implementation("androidx.core:core:1.9.0")
    testImplementation("junit:junit:4.13.2")
}
