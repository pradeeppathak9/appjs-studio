import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun prop(key: String): String = localProps.getProperty(key, "").trim()

// AppJs Studio backend: the app "mirra-ai".
val appjsBaseUrl: String = (prop("appjs.baseUrl").ifEmpty { "https://studio.appjs.tech/api" }).trimEnd('/')
val appjsAppKey: String = prop("appjs.appKey")
val releaseBaseUrl: String = prop("appjs.release.baseUrl").ifEmpty { appjsBaseUrl }.trimEnd('/')
val releaseAppKey: String = prop("appjs.release.appKey").ifEmpty { appjsAppKey }
val metaAppId: String = prop("meta.appId")
val metaClientToken: String = prop("meta.clientToken")
val metaEvents: Boolean = metaAppId.isNotEmpty() && metaClientToken.isNotEmpty()
val releaseStoreFile: String = prop("release.storeFile")

val upiDirect: Boolean = providers.gradleProperty("upiDirect").orNull == "true"
val upiDirectBundle: Boolean = providers.gradleProperty("upiDirectBundle").orNull == "true"

android {
    namespace = "com.appjs.mirra"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.appjs.mirra"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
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
    implementation(libs.cashfree.pg)
    implementation(libs.play.billing)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.facebook.core)
    implementation(libs.zxing.core)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

gradle.taskGraph.whenReady {
    val releasing = allTasks.any { it.name.contains("Release") }
    if (releasing && releaseBaseUrl.isEmpty()) {
        throw GradleException("Release build needs appjs.release.baseUrl in local.properties")
    }
    if (releasing && upiDirect && !upiDirectBundle && allTasks.any { it.name.contains("bundleRelease") }) {
        throw GradleException("Refusing bundleRelease with -PupiDirect=true unless -PupiDirectBundle=true is also set")
    }
}
