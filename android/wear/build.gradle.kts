import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.google.services)
}

val keystoreProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val appVersionName = (findProperty("versionName") as String?) ?: "3.0.1"
val appVersionCode = (findProperty("versionCode") as String?)?.toInt() ?: 30001

// every values folder with app texts is a language
val appLanguages = listOf("en") + file("../app/src/main/res").list().orEmpty().filter { it.startsWith("values-") }.map { it.removePrefix("values-") }.sorted()

android {
    // The shared domain sources refer to this R, BuildConfig and MainActivity.
    namespace = "lt.oranges.orangtask"
    compileSdk = 36

    defaultConfig {
        applicationId = "lt.oranges.orangtask"
        minSdk = 26
        targetSdk = 36
        // Wear and phone releases share an app/signing key, with distinct codes.
        versionCode = 10_000_000 + appVersionCode
        versionName = appVersionName
        buildConfigField("String", "API_BASE_URL", "\"https://task.oranges.lt\"")
        buildConfigField("String", "LANGUAGES", "\"${appLanguages.joinToString(",")}\"")
        buildConfigField("boolean", "IS_WEAR_APP", "true")
    }

    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "../app/proguard-rules.pro",
            )
            signingConfig = if (keystoreProps.isNotEmpty()) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    sourceSets {
        getByName("main") {
            // Existing localized strings, icons, fonts and notification assets.
            res.srcDir("../app/src/main/res")
        }
        getByName("debug") {
            manifest.srcFile("src/debug/AndroidManifest.xml")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    bundle {
        // Built-in languages can be selected on the watch without reinstalling.
        language.enableSplit = false
    }
    lint {
        // Exact pre-existing translation issues from the shared phone resources.
        baseline = file("lint-baseline.xml")
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

// KSP/AGP do not consistently propagate Kotlin source-set exclusions. Stage the
// existing sources with one entry point removed, so every compiler sees the
// same files. Sync tracks changes and deletes stale staged files on rebuild.
val sharedWatchSources by tasks.registering(Sync::class) {
    from(files("../app/src/main/java", "../app/src/full/java")) { exclude("**/MainActivity.kt") }
    into(layout.buildDirectory.dir("generated/sharedWatchSources"))
}
kotlin.sourceSets.getByName("main").kotlin.srcDir(sharedWatchSources.map { it.destinationDir })
tasks.matching { it.name.startsWith("ksp") || it.name.startsWith("compile") }.configureEach {
    dependsOn(sharedWatchSources)
}

dependencies {
    implementation(libs.androidx.core.ktx)
    // shared phone sources and res include the Glance home screen widget
    implementation(libs.glance.appwidget)
    implementation(libs.androidx.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.wear.compose.foundation)
    implementation(libs.wear.compose.material)
    implementation(libs.wear.compose.navigation)
    implementation(libs.wear.input)
    implementation("androidx.wear:wear-remote-interactions:1.1.0")
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.browser)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.work.runtime)
    implementation(libs.hilt.work)
    ksp(libs.hilt.work.compiler)
    implementation(libs.coil.compose)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    implementation(libs.wearable.services)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    testImplementation("junit:junit:4.13.2")
}

