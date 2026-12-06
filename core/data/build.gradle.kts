import java.util.Properties
import java.io.FileInputStream

plugins {
    id("com.android.library")
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.parcelize)
}

android {
    namespace = "com.pointlessapps.filman.core.data"
    compileSdk = 37
    compileSdkMinor = 1
    defaultConfig {
        minSdk = 24
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    
    buildTypes {
        val properties = Properties()
        val localPropertiesFile = rootProject.file("local.properties")
        if (localPropertiesFile.exists()) {
            properties.load(FileInputStream(localPropertiesFile))
        }
        val tmdbApiKey = properties.getProperty("TMDB_API_KEY", "")
        val openSubtitlesApiKey = properties.getProperty("OPEN_SUBTITLES_API_KEY", "")
        val wyzieSubsApiKey = properties.getProperty("WYZIE_SUBS_API_KEY", "")
        val streamApiBaseUrl = properties.getProperty("STREAM_API_BASE_URL", "")
            .replace("\\", "\\\\").replace("\"", "\\\"")
        val streamApiKey = properties.getProperty("STREAM_API_KEY", "")
            .replace("\\", "\\\\").replace("\"", "\\\"")
        val webBaseUrl = properties.getProperty("WEB_BASE_URL", "https://tiwi-player.duckdns.org")
            .replace("\\", "\\\\").replace("\"", "\\\"")
        val piperTtsBaseUrl = properties.getProperty("PIPER_TTS_BASE_URL", "https://pipistrelus.duckdns.org/tts")
            .replace("\\", "\\\\").replace("\"", "\\\"")

        debug {
            buildConfigField("String", "TMDB_API_KEY", "\"${tmdbApiKey}\"")
            buildConfigField("String", "OPEN_SUBTITLES_API_KEY", "\"${openSubtitlesApiKey}\"")
            buildConfigField("String", "WYZIE_SUBS_API_KEY", "\"${wyzieSubsApiKey}\"")
            buildConfigField("String", "STREAM_API_BASE_URL", "\"${streamApiBaseUrl}\"")
            buildConfigField("String", "STREAM_API_KEY", "\"${streamApiKey}\"")
            buildConfigField("String", "WEB_BASE_URL", "\"${webBaseUrl}\"")
            buildConfigField("String", "PIPER_TTS_BASE_URL", "\"${piperTtsBaseUrl}\"")
        }
        release {
            buildConfigField("String", "TMDB_API_KEY", "\"${tmdbApiKey}\"")
            buildConfigField("String", "OPEN_SUBTITLES_API_KEY", "\"${openSubtitlesApiKey}\"")
            buildConfigField("String", "WYZIE_SUBS_API_KEY", "\"${wyzieSubsApiKey}\"")
            buildConfigField("String", "STREAM_API_BASE_URL", "\"${streamApiBaseUrl}\"")
            buildConfigField("String", "STREAM_API_KEY", "\"${streamApiKey}\"")
            buildConfigField("String", "WEB_BASE_URL", "\"${webBaseUrl}\"")
            buildConfigField("String", "PIPER_TTS_BASE_URL", "\"${piperTtsBaseUrl}\"")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)

    implementation(platform(libs.koin.bom))
    implementation(libs.koin.android)

    implementation(libs.jsoup)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.newpipe.extractor)

    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.turbine)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockwebserver)
}
