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
val releaseBaseUrl: String = prop("appjs.release.baseUrl").trimEnd('/')
val releaseAppKey: String = prop("appjs.release.appKey").ifEmpty { appjsAppKey }
val releaseStoreFile: String = prop("release.storeFile")

android {
    namespace = "com.appjs.restyle"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.appjs.restyle"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        buildConfigField("String", "APPJS_BASE_URL", "\"$appjsBaseUrl\"")
        buildConfigField("String", "APPJS_APP_KEY", "\"$appjsAppKey\"")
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
    implementation(libs.okhttp)
    implementation(libs.razorpay.checkout)
    implementation(libs.play.billing)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

// A release build without its production settings would ship an app that can't sign in or pay.
val checkReleaseConfig = tasks.register("checkReleaseConfig") {
    val baseUrl = releaseBaseUrl
    val appKey = releaseAppKey
    val storeFile = releaseStoreFile
    doLast {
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
}
