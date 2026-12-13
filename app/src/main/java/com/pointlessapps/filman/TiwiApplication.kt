package com.pointlessapps.filman

import android.app.Application
import android.os.Build
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.ImageLoaderFactory
import coil.intercept.Interceptor
import coil.request.ImageResult
import com.pointlessapps.filman.config.DevicePerformanceTier
import com.pointlessapps.filman.data.api.AlignmentTelemetry
import com.pointlessapps.filman.data.local.DiagnosticsPreferences
import com.pointlessapps.filman.data.telemetry.Analytics
import com.pointlessapps.filman.data.telemetry.AnalyticsEvent
import com.pointlessapps.filman.data.telemetry.IoFailures
import com.pointlessapps.filman.data.telemetry.Telemetry
import com.pointlessapps.filman.data.telemetry.UmamiAnalytics
import com.pointlessapps.filman.data.telemetry.UmamiClientInfo
import com.pointlessapps.filman.data.telemetry.scrubUrls
import com.pointlessapps.filman.data.api.NetworkClient
import com.pointlessapps.filman.data.api.extractors.NewPipeInitializer
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.SessionManager
import com.pointlessapps.filman.data.local.distinctBySeries
import com.pointlessapps.filman.data.local.toActiveContinueWatchingItems
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.data.sync.SyncManager
import com.pointlessapps.filman.data.tv.TvRecommendationManager
import com.pointlessapps.filman.data.worker.NewEpisodeWorker
import com.pointlessapps.filman.data.worker.SyncWorker
import io.sentry.Sentry
import io.sentry.android.core.SentryAndroid
import io.sentry.protocol.User
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.koin.android.ext.android.inject
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.context.startKoin
import org.koin.core.logger.Level
import java.util.Locale
import java.util.concurrent.TimeUnit

class TiwiApplication :
    Application(),
    ImageLoaderFactory {

    private val applicationScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
                CoroutineExceptionHandler { _, t ->
                    Telemetry.instance.error(t, tags = mapOf("source" to "applicationScope"))
                },
    )
    private val okHttpClient: OkHttpClient by inject()

    override fun newImageLoader(): ImageLoader {
        val isLowTier = DevicePerformanceTier.of(this).isLow
        return ImageLoader
            .Builder(this)
            .okHttpClient { okHttpClient.newBuilder().cache(null).build() }
            // Explicit caches: TMDB image URLs are immutable, so skip header revalidation.
            .memoryCache {
                MemoryCache
                    .Builder(this)
                    .maxSizePercent(if (isLowTier) 0.15 else 0.20)
                    .build()
            }
            .diskCache {
                DiskCache
                    .Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(if (isLowTier) 80L * 1024 * 1024 else 150L * 1024 * 1024)
                    .build()
            }
            .respectCacheHeaders(false)
            .apply {
                if (isLowTier) {
                    // Half the bitmap memory, and posters that are no larger than a 720p UI needs.
                    allowRgb565(true)
                    components { add(LowTierTmdbImageSizeInterceptor()) }
                }
            }
            .build()
    }

    override fun onCreate() {
        super.onCreate()

        val diagnostics = DiagnosticsPreferences.get(this)
        val telemetry = SentryTelemetry(isEnabled = { diagnostics.enabled.value })
        SentryAndroid.init(this) { options ->
            // Rustrak (Sentry protocol). Override with RUSTRAK_DSN in local.properties.
            options.dsn = BuildConfig.RUSTRAK_DSN
            options.isAnrEnabled = true
            options.isSendDefaultPii = false
            options.maxBreadcrumbs = 100
            options.release = "$packageName@${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}"
            options.dist = BuildConfig.VERSION_CODE.toString()
            options.environment = if (BuildConfig.DEBUG) "debug" else "release"
            options.setTag("device_type", deviceFormFactor())
            options.setTag("locale", Locale.getDefault().toLanguageTag())
            options.setTag("sdk_int", Build.VERSION.SDK_INT.toString())
            options.setTag("device_tier", if (DevicePerformanceTier.of(this).isLow) "low" else "normal")
            // Covers crashes and ANRs too, which bypass SentryTelemetry.
            options.setBeforeSend { event, _ ->
                if (!diagnostics.enabled.value) return@setBeforeSend null
                event.message?.let { it.formatted = it.formatted?.let(::scrubUrls) }
                event.exceptions?.forEach { ex -> ex.value = ex.value?.let(::scrubUrls) }
                event.request = null
                event
            }
            options.logs.isEnabled = true
            options.logs.setBeforeSend { log ->
                if (!diagnostics.enabled.value) return@setBeforeSend null
                log.body = scrubUrls(log.body)
                log
            }
            options.setBeforeBreadcrumb { crumb, _ ->
                if (!diagnostics.enabled.value) return@setBeforeBreadcrumb null
                crumb.message = crumb.message?.let(::scrubUrls)
                crumb
            }
        }
        Sentry.configureScope { scope -> scope.user = User().apply { id = diagnostics.installId } }
        Telemetry.instance = telemetry
        AlignmentTelemetry.instance = telemetry
        telemetry.breadcrumb("lifecycle", "app_start", mapOf("form_factor" to deviceFormFactor()))
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var started = 0
            override fun onActivityStarted(activity: android.app.Activity) {
                if (started++ == 0) {
                    telemetry.breadcrumb("lifecycle", "foreground")
                    Analytics.instance.track(AnalyticsEvent.APP_FOREGROUND)
                }
            }

            override fun onActivityStopped(activity: android.app.Activity) {
                if (--started == 0) {
                    telemetry.breadcrumb("lifecycle", "background")
                    Analytics.instance.track(AnalyticsEvent.APP_BACKGROUND)
                    applicationScope.launch { IoFailures.flush() }
                }
            }

            override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) = Unit
            override fun onActivityResumed(activity: android.app.Activity) = Unit
            override fun onActivityPaused(activity: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) = Unit
            override fun onActivityDestroyed(activity: android.app.Activity) = Unit
        })

        startKoin {
            androidLogger(if (BuildConfig.DEBUG) Level.INFO else Level.ERROR)
            androidContext(this@TiwiApplication)
            modules(appModule)
        }


        installAnalytics(diagnostics)

        NetworkClient.init(okHttpClient)
        // Only YouTube search needs NewPipe (it awaits this), and it forces the OkHttpClient to be
        // built, so keep both off the main thread before the first frame.
        NewPipeInitializer.start(applicationScope) { okHttpClient }

        // Nothing below is needed for the first frame, so it must not delay the cold start.
        applicationScope.launch {
            setupTvRecommendations()
            setupWorkManager()
        }
    }

    private fun setupWorkManager() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<NewEpisodeWorker>(24, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        androidx.work.WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "NewEpisodeWorker",
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    @OptIn(FlowPreview::class)
    private fun setupTvRecommendations() {
        val tvRecommendationManager: TvRecommendationManager by inject()
        val progressManager: ProgressManager by inject()

        tvRecommendationManager.removeWatchlistChannel()

        applicationScope.launch {
            progressManager.progressItemsFlow
                .map { items ->
                    items.distinctBySeries().toActiveContinueWatchingItems(allProgressItems = items)
                }
                // The channel only shows title and poster, so a progress tick that changes neither is skipped.
                .distinctUntilChanged { old, new -> old.channelEntries() == new.channelEntries() }
                .debounce(CHANNEL_SYNC_DEBOUNCE_MS)
                .collect { mapped ->
                    // Deleting and inserting programs is blocking ContentProvider IPC.
                    withContext(Dispatchers.IO) { tvRecommendationManager.syncContinueWatchingChannel(mapped) }
                }
        }

        SyncWorker.schedule(this)
        val appSession: SessionManager by inject()
        val syncManager: SyncManager by inject()
        if (appSession.isLoggedIn()) {
            syncManager.triggerSync()
        }
    }

    /** Usage analytics (Umami), behind the same "Send diagnostics" switch. Needs Koin for the OkHttpClient. */
    private fun installAnalytics(diagnostics: DiagnosticsPreferences) {
        val metrics = resources.displayMetrics
        val formFactor = deviceFormFactor()
        Analytics.instance = UmamiAnalytics(
            baseUrl = BuildConfig.UMAMI_URL,
            websiteId = BuildConfig.UMAMI_WEBSITE_ID,
            // Debug builds land on their own hostname, so Umami can filter them out.
            hostname = if (BuildConfig.DEBUG) "android.debug" else "android",
            installId = { diagnostics.installId },
            clientInfo = UmamiClientInfo(
                device = formFactor,
                os = "Android ${Build.VERSION.RELEASE}",
                browser = "Tiwi ${BuildConfig.VERSION_NAME}",
                screen = "${maxOf(metrics.widthPixels, metrics.heightPixels)}x${minOf(metrics.widthPixels, metrics.heightPixels)}",
                language = Locale.getDefault().toLanguageTag(),
            ),
            isEnabled = { diagnostics.enabled.value },
            client = { okHttpClient },
        )
        Analytics.instance.track(
            AnalyticsEvent.APP_OPEN,
            mapOf(
                "form_factor" to formFactor,
                "app_version" to BuildConfig.VERSION_NAME,
                "sdk_int" to Build.VERSION.SDK_INT,
                "device_tier" to if (DevicePerformanceTier.of(this).isLow) "low" else "normal",
                "debug" to BuildConfig.DEBUG,
            ),
        )
    }

    private fun deviceFormFactor(): String {
        val uiMode = getSystemService(UI_MODE_SERVICE) as? android.app.UiModeManager
        return when {
            uiMode?.currentModeType == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION -> "tv"
            resources.configuration.smallestScreenWidthDp >= 600 -> "tablet"
            else -> "phone"
        }
    }
}

private const val CHANNEL_SYNC_DEBOUNCE_MS = 2_000L

private data class ChannelEntry(
    val url: String,
    val parentUrl: String?,
    val title: String,
    val posterUrl: String,
    val isNextEpisode: Boolean,
)

private fun List<ProgressItem>.channelEntries(): List<ChannelEntry> = map {
    ChannelEntry(it.url, it.parentUrl, it.displayTitle, it.posterUrl, it is ProgressItem.NextEpisode)
}

typealias FilmanApplication = TiwiApplication

/** Requests the smaller TMDB poster rendition; w342 is plenty for a poster card on a low-end TV. */
private class LowTierTmdbImageSizeInterceptor : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val data = chain.request.data
        if (data is String && data.contains(LARGE_POSTER_PATH)) {
            val request = chain.request.newBuilder()
                .data(data.replace(LARGE_POSTER_PATH, SMALL_POSTER_PATH))
                .build()
            return chain.proceed(request)
        }
        return chain.proceed(chain.request)
    }

    private companion object {
        const val LARGE_POSTER_PATH = "image.tmdb.org/t/p/w500/"
        const val SMALL_POSTER_PATH = "image.tmdb.org/t/p/w342/"
    }
}
