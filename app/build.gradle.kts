import org.jetbrains.kotlin.compose.compiler.gradle.ComposeFeatureFlag
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.androidx.baselineprofile)
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use(::load)
    }
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use(::load)
}

/** Build setting from local.properties, else a Gradle property (gradle.properties or -P), else [default]. */
fun reelhouseSetting(name: String, default: String = ""): String =
    (localProps.getProperty(name) ?: findProperty(name)?.toString() ?: default).trim()

/** A URL setting as a Java string literal. Empty stays empty; anything else must be a plain http(s) URL. */
fun urlSetting(name: String, default: String = ""): String {
    val value = reelhouseSetting(name, default).trimEnd('/')
    require(value.isEmpty() || Regex("https?://[A-Za-z0-9.:/_~%+-]+").matches(value)) {
        "$name must be empty or a plain http(s) URL"
    }
    return "\"$value\""
}

/** TMDB read token: reelhouse.tmdbReadToken, else TMDB_READ_TOKEN in the environment, else a TMDB_READ_TOKEN= line in the file named by reelhouse.tmdbTokenFile. */
fun tmdbReadToken(): String {
    val file = reelhouseSetting("reelhouse.tmdbTokenFile").takeIf { it.isNotBlank() }?.let(::File)
    val raw = reelhouseSetting("reelhouse.tmdbReadToken").takeIf { it.isNotBlank() }
        ?: System.getenv("TMDB_READ_TOKEN")?.takeIf { it.isNotBlank() }
        ?: file?.takeIf { it.isFile }?.readLines()
            ?.firstOrNull { it.trim().startsWith("TMDB_READ_TOKEN=") }
            ?.substringAfter('=')
    // A JWT only holds these characters; anything else could break the generated Java string.
    return raw.orEmpty().trim().trim('"', '\'').filter { it.isLetterOrDigit() || it in "._-" }
}

android {
    namespace = "dev.wattz.plexui"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.wattz.reelhouse"
        minSdk = 28
        targetSdk = 36
        versionCode = 21
        versionName = "1.0.20"
        // Optional read-only downloads relay (see relay/). Empty hides Downloads and turns crash upload off.
        buildConfigField("String", "RELAY_URL", urlSetting("reelhouse.relayUrl"))
        // In-app update feed (your own version.json). Empty turns updates off.
        buildConfigField(
            "String",
            "UPDATE_FEED_URL",
            urlSetting("reelhouse.updateFeedUrl"),
        )
        // GitHub "owner/repo" whose release assets may also serve the APK. Empty allows only the feed's host.
        val updateRepo = reelhouseSetting("reelhouse.updateGithubRepo")
        require(updateRepo.isEmpty() || Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+").matches(updateRepo)) {
            "reelhouse.updateGithubRepo must be empty or owner/repo"
        }
        buildConfigField("String", "UPDATE_GITHUB_REPO", "\"$updateRepo\"")
        // TMDB read token for genre pages. Empty turns the TMDB rows off. Never commit the value.
        buildConfigField("String", "TMDB_READ_TOKEN", "\"${tmdbReadToken()}\"")
    }

    signingConfigs {
        if (keystorePropsFile.exists()) {
            create("release") {
                val storeFilePath = keystoreProps.getProperty("storeFile")
                if (!storeFilePath.isNullOrBlank()) {
                    storeFile = rootProject.file(storeFilePath)
                }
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
                "proguard-rules.pro",
            )
            if (keystorePropsFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        create("preview") {
            initWith(getByName("release"))
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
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

    packaging {
        resources {
            excludes += "DebugProbesKt.bin"
        }
    }

    lint {
        abortOnError = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

composeCompiler {
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose-stability.conf"))
    featureFlags.add(ComposeFeatureFlag.OptimizeNonSkippingGroups)
}

baselineProfile {
    automaticGenerationDuringBuild = false
    saveInSrc = true
    dexLayoutOptimization = true
}

dependencies {
    baselineProfile(project(":baselineprofile"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.tv.material)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.profileinstaller)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.androidx.media3.datasource.okhttp)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.media3.session)
    implementation(libs.zxing.core)
    implementation(libs.androidx.tvprovider)

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
