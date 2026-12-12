import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.parcelize)
    alias(libs.plugins.androidx.baselineprofile)
}

android {
    namespace = "com.pointlessapps.filman"
    compileSdk = 37
    compileSdkMinor = 1
    defaultConfig {
        applicationId = "com.pointlessapps.filman"
        minSdk = 24
        targetSdk = 37
        versionCode = 176
        versionName = "2.107"

        ndk {
            abiFilters.addAll(listOf("armeabi-v7a", "arm64-v8a", "x86_64"))
        }
    }

    val localProperties = Properties().apply {
        val localPropertiesFile = rootProject.file("local.properties")
        if (localPropertiesFile.exists()) {
            load(localPropertiesFile.inputStream())
        }
    }

    signingConfigs {
        create("release") {
            storeFile = localProperties.getProperty("storeFile")?.let { file(it) }
            storePassword = localProperties.getProperty("storePassword")
            keyAlias = localProperties.getProperty("keyAlias")
            keyPassword = localProperties.getProperty("keyPassword")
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
            val releaseSigning = signingConfigs.findByName("release")
            signingConfig = if (releaseSigning?.storeFile?.exists() == true) {
                releaseSigning
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        aidl = false
        buildConfig = true
        shaders = false
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    jvmToolchain(17)
}

composeCompiler {
    stabilityConfigurationFiles.add(
        rootProject.layout.projectDirectory.file("compose_stability.txt"),
    )
}

baselineProfile {
    // Orders classes in the dex by startup use, which shortens cold start on slow storage.
    dexLayoutOptimization = true
}

dependencies {
    baselineProfile(project(":benchmark"))

    implementation(platform(libs.androidx.compose.bom))

    // Core Android
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.work.runtime.ktx)

    implementation(project(":core:data"))
    implementation(project(":core:ui"))
    implementation(project(":feature:watchhistory"))
    implementation(project(":feature:favorites"))
    implementation(project(":feature:tvshows"))
    implementation(project(":feature:search"))
    implementation(project(":feature:screensaver"))
    implementation(project(":feature:player"))
    implementation(project(":feature:movies"))
    implementation(project(":feature:login"))
    implementation(project(":feature:home"))
    implementation(project(":feature:forkids"))
    implementation(project(":feature:details"))
    implementation(project(":feature:actor"))
    implementation(project(":feature:xmlui"))
    implementation(project(":core:player"))
    implementation(platform(libs.koin.bom))
    implementation(libs.koin.android)
    implementation(libs.koin.androidx.compose)
    implementation(libs.koin.compose.navigation3)

    // Bundles
    implementation(libs.bundles.androidx.lifecycle)
    implementation(libs.bundles.androidx.compose)
    implementation(libs.bundles.androidx.media3)
    implementation(libs.bundles.androidx.tv)

    // Tooling
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Third-party
    implementation(libs.coil.compose)
    implementation(libs.jsoup)
    implementation(libs.nanohttpd)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.newpipe.extractor)
    implementation(libs.zxing.core)
    implementation(libs.sentry.android)
    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.turbine)
    testImplementation(libs.kotlinx.coroutines.test)
}
