import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val version = Properties().apply { file("version.properties").inputStream().use { load(it) } }
// release.json at the top of the repo is the one place the version is written: the server, the website and the app all read it.
val release = groovy.json.JsonSlurper().parse(rootProject.file("../release.json")) as Map<*, *>

android {
    namespace = "com.abinaavk.songs"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.abinaavk.songs"
        minSdk = 26
        targetSdk = 35
        versionCode = version.getProperty("versionCode").toInt()
        versionName = release["version"] as String
        buildConfigField("int", "MIN_SUPPORTED_VERSION_CODE", version.getProperty("minSupportedVersionCode"))
        manifestPlaceholders["authScheme"] = "songs"
        // The one Songs server the app talks to. Tests point the app elsewhere with AppGraph.setServer.
        buildConfigField("String", "DEFAULT_SERVER", "\"https://songs.abinaavk.com/\"")
        resValue("string", "app_name", "Songs")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        // A fixed, public test key so test builds from CI install over each other. Not used for releases.
        create("ci") {
            storeFile = file("debug-ci.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        // The release key comes from GitHub secrets (see android/README.md). Without it the release build is unsigned.
        val ks = System.getenv("SONGS_KEYSTORE_FILE")
        if (!ks.isNullOrBlank() && file(ks).exists()) {
            create("release") {
                storeFile = file(ks)
                storePassword = System.getenv("SONGS_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("SONGS_KEY_ALIAS") ?: "songs"
                keyPassword = System.getenv("SONGS_KEY_PASSWORD") ?: System.getenv("SONGS_KEYSTORE_PASSWORD")
                storeType = if (ks.endsWith(".p12")) "pkcs12" else null
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-test"
            signingConfig = signingConfigs.getByName("ci")
            manifestPlaceholders["authScheme"] = "songs-debug"
            resValue("string", "app_name", "Songs (test)")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    packaging { resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/9/previous-compilation-data.bin") }
    lint {
        abortOnError = true
        checkReleaseBuilds = false
        textReport = true
        textOutput = file("stdout")
        // Media3 marks much of its API "unstable" (it may change between versions); the app pins one Media3 version.
        disable += setOf("UnsafeOptInUsageError", "MissingTranslation", "GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi")
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    implementation(project(":core"))

    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")   // compiles the libraries' startup profiles on sideloaded installs
    implementation("androidx.palette:palette-ktx:1.0.0")
    implementation("androidx.browser:browser:1.8.0")

    val media3 = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    implementation("androidx.media3:media3-database:$media3")

    // Chromecast and Google speakers. Phones without Google Play services simply don't offer them (see playback/Cast.kt).
    implementation("com.google.android.gms:play-services-cast-framework:22.0.0")
    implementation("androidx.mediarouter:mediarouter:1.7.0")

    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    testImplementation("junit:junit:4.13.2")

    // On-device smoke test (CI runs it on an emulator against a test Songs server)
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
