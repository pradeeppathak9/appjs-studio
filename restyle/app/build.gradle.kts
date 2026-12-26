import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun prop(key: String): String = localProps.getProperty(key, "").trim()

// AppJs Studio backend: the app "restyle-ai". The emulator reaches the Mac's localhost as 10.0.2.2.
//   appjs.baseUrl=http://10.0.2.2:8010
//   appjs.appKey=cak_...
val appjsBaseUrl: String = (prop("appjs.baseUrl").ifEmpty { "http://10.0.2.2:8010" }).trimEnd('/')
val appjsAppKey: String = prop("appjs.appKey")

// Release builds (Play Store) talk to the production Studio and are signed with the upload key:
//   appjs.release.baseUrl=https://<studio domain>/api
//   appjs.release.appKey=cak_...          (blank = appjs.appKey)
//   release.storeFile=/path/to/upload-keystore.jks
//   release.storePassword=...
//   release.keyAlias=upload
//   release.keyPassword=...
// Google sign-in needs no build setting: the Web client id comes from Studio (GET /v1/app).
//
// Firebase phone sign-in (when Studio's phone provider is Firebase): the Android app registered in the
// Firebase project Studio names (Firebase console → Project settings → Your apps; or google-services.json's
// mobilesdk_app_id and current_key). The project id itself comes from Studio.
//   firebase.appId=1:1234567890:android:abc123
//   firebase.apiKey=AIza...
val releaseBaseUrl: String = prop("appjs.release.baseUrl").trimEnd('/')
val releaseAppKey: String = prop("appjs.release.appKey").ifEmpty { appjsAppKey }
// Meta (Facebook) app events, for ads that bring in installs and trials (data/MetaEvents.kt). Release builds only;
// blank = the SDK stays off. Both are in the Meta app's settings (developers.facebook.com → Basic / Advanced):
//   meta.appId=1234567890
//   meta.clientToken=...
val metaAppId: String = prop("meta.appId")
val metaClientToken: String = prop("meta.clientToken")
val metaEvents: Boolean = metaAppId.isNotEmpty() && metaClientToken.isNotEmpty()

val releaseStoreFile: String = prop("release.storeFile")

// Copies installed outside Play only: `./gradlew assembleRelease -PupiDirect=true` sells plans with UPI
// Autopay through Razorpay and never uses Play Billing. Play's payments policy doesn't allow that in a
// Play app, so bundleRelease (the Play upload) refuses it unless `-PupiDirectBundle=true` says the owner
// accepts that risk.
val upiDirect: Boolean = providers.gradleProperty("upiDirect").orNull == "true"
val upiDirectBundle: Boolean = providers.gradleProperty("upiDirectBundle").orNull == "true"

android {
    namespace = "com.appjs.restyle"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.appjs.restyle"
        minSdk = 29
        targetSdk = 37
        versionCode = 11
        versionName = "0.1.10"
        if (upiDirect && !upiDirectBundle) versionNameSuffix = "-upi"
        buildConfigField("boolean", "UPI_DIRECT", "$upiDirect")
        buildConfigField("String", "APPJS_BASE_URL", "\"$appjsBaseUrl\"")
        buildConfigField("String", "APPJS_APP_KEY", "\"$appjsAppKey\"")
        buildConfigField("String", "FIREBASE_APP_ID", "\"${prop("firebase.appId")}\"")
        buildConfigField("String", "FIREBASE_API_KEY", "\"${prop("firebase.apiKey")}\"")
        buildConfigField("boolean", "META_EVENTS", "false")
        manifestPlaceholders["metaAppId"] = ""
        manifestPlaceholders["metaClientToken"] = ""
    }

    signingConfigs {
        if (releaseStoreFile.isNotEmpty()) {
            create("release") {
                storeFile = file(releaseStoreFile)
                storePassword = prop("release.storePassword")
                keyAlias = prop("release.keyAlias")
                keyPassword = prop("release.keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
            buildConfigField("String", "APPJS_BASE_URL", "\"$releaseBaseUrl\"")
            buildConfigField("String", "APPJS_APP_KEY", "\"$releaseAppKey\"")
            if (metaEvents) {
                buildConfigField("boolean", "META_EVENTS", "true")
                manifestPlaceholders["metaAppId"] = metaAppId
                manifestPlaceholders["metaClientToken"] = metaClientToken
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services)
    implementation(libs.googleid)
    implementation(libs.play.services.auth)
    implementation(libs.okhttp)
    implementation(libs.razorpay.checkout)
    implementation(libs.razorpay.customui)
    implementation(libs.play.billing)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.facebook.core)
    implementation(libs.zxing.core)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

// A release build without its production settings would ship an app that can't sign in or pay.
val checkReleaseConfig = tasks.register("checkReleaseConfig") {
    val baseUrl = releaseBaseUrl
    val appKey = releaseAppKey
    val storeFile = releaseStoreFile
    val meta = metaEvents
    doLast {
        if (!meta) logger.warn("Release build without meta.appId / meta.clientToken: Meta ads can't see its installs or trials.")
        val missing = buildList {
            if (!baseUrl.startsWith("https://")) add("appjs.release.baseUrl (an https:// URL)")
            if (appKey.isEmpty()) add("appjs.release.appKey or appjs.appKey")
            if (storeFile.isEmpty()) add("release.storeFile and its passwords")
        }
        if (missing.isNotEmpty()) {
            throw GradleException("Release build: set ${missing.joinToString(", ")} in local.properties.")
        }
    }
}
tasks.configureEach {
    if (name == "preReleaseBuild") dependsOn(checkReleaseConfig)
    // packageReleaseBundle writes the .aab, so stop before it, not only at bundleRelease
    if (upiDirect && !upiDirectBundle && (name == "packageReleaseBundle" || name == "bundleRelease")) {
        doFirst { throw GradleException("upiDirect breaks Play's payments policy. To build the bundle anyway, add -PupiDirectBundle=true.") }
    }
}
