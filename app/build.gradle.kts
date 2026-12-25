import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.parcelize)
    alias(libs.plugins.androidx.baselineprofile)
    alias(libs.plugins.sentry.android)
}

android {
    namespace = "com.pointlessapps.filman"
    compileSdk = 37
    compileSdkMinor = 1
    defaultConfig {
        applicationId = "com.pointlessapps.filman"
        minSdk = 24
        targetSdk = 37
        versionCode = 209
        versionName = "2.140"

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

    // Diagnostics (Rustrak, Sentry protocol) and usage analytics (Umami). Public ingest values, not secrets;
    // local.properties can point a build at another instance.
    fun configValue(key: String, default: String) =
        "\"${localProperties.getProperty(key)?.takeIf { it.isNotBlank() } ?: default}\""
    defaultConfig {
        buildConfigField(
            "String",
            "RUSTRAK_DSN",
            configValue(
                "RUSTRAK_DSN",
                "https://435ef0ec1e15456fafbc75827cc81c26@pipistrelus-rustrak-586a4e-89-168-108-145.sslip.io/2",
            ),
        )
        buildConfigField(
            "String",
            "UMAMI_URL",
            configValue("UMAMI_URL", "https://pipistrelus-umami-8dfcbf-89-168-108-145.sslip.io"),
        )
        buildConfigField(
            "String",
            "UMAMI_WEBSITE_ID",
            configValue("UMAMI_WEBSITE_ID", "a3e55689-3868-4a30-97ee-95edbefa486f"),
        )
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
    implementation(project(":feature:discover"))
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

// Uploads the R8 mapping and source context of release builds to Rustrak, so obfuscated stack traces are
// readable. Needs RUSTRAK_AUTH_TOKEN (local.properties or env, scope source-maps:create); without it the
// build works and nothing is uploaded. Only the upload is used: no SDK auto-install, no bytecode tracing.
run {
    val props = Properties().apply {
        rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
    }
    fun setting(key: String) = (System.getenv(key) ?: props.getProperty(key))?.takeIf { it.isNotBlank() }
    val rustrakToken = setting("RUSTRAK_AUTH_TOKEN")

    sentry {
        url.set(setting("RUSTRAK_URL") ?: "https://pipistrelus-rustrak-586a4e-89-168-108-145.sslip.io")
        org.set("tiwi") // Rustrak ignores it, sentry-cli requires one
        projectName.set(setting("RUSTRAK_PROJECT") ?: "tiwi")
        rustrakToken?.let { authToken.set(it) }

        includeProguardMapping.set(true)
        autoUploadProguardMapping.set(rustrakToken != null)
        includeSourceContext.set(rustrakToken != null)
        autoUploadSourceContext.set(rustrakToken != null)
        uploadNativeSymbols.set(false)
        includeDependenciesReport.set(false)
        ignoredBuildTypes.set(setOf("debug"))

        autoInstallation { enabled.set(false) }
        tracingInstrumentation { enabled.set(false) }
        telemetry.set(false)
    }
}
