package com.pointlessapps.filman

import android.app.Application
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
import com.pointlessapps.filman.data.api.NetworkClient
import com.pointlessapps.filman.data.api.extractors.NewPipeInitializer
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.SessionManager
import com.pointlessapps.filman.data.local.distinctBySeries
import com.pointlessapps.filman.data.local.toActiveContinueWatchingItems
import com.pointlessapps.filman.data.sync.SyncManager
import com.pointlessapps.filman.data.tv.TvRecommendationManager
import com.pointlessapps.filman.data.worker.NewEpisodeWorker
import com.pointlessapps.filman.data.worker.SyncWorker
import io.sentry.android.core.SentryAndroid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.koin.android.ext.android.inject
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.context.startKoin
import org.koin.core.logger.Level
import java.util.concurrent.TimeUnit

class TiwiApplication :
    Application(),
    ImageLoaderFactory {

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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

        SentryAndroid.init(this) { options ->
            options.dsn =
                "https://45df68d3b6da409a8383b152bc750de5@pipistrelus-glitchtip-a927ea-89-168-108-145.sslip.io/1"
            options.setTag("device_type", "android_tv")
            options.isAnrEnabled = true
        }

        startKoin {
            androidLogger(if (BuildConfig.DEBUG) Level.INFO else Level.ERROR)
            androidContext(this@TiwiApplication)
            modules(appModule)
        }

        val alignmentTelemetry: AlignmentTelemetry by inject()
        AlignmentTelemetry.instance = alignmentTelemetry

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

    private fun setupTvRecommendations() {
        val tvRecommendationManager: TvRecommendationManager by inject()
        val progressManager: ProgressManager by inject()

        tvRecommendationManager.removeWatchlistChannel()

        applicationScope.launch {
            progressManager.progressItemsFlow.collect { items ->
                val mapped =
                    items.distinctBySeries().toActiveContinueWatchingItems(allProgressItems = items)
                tvRecommendationManager.syncContinueWatchingChannel(mapped)
            }
        }

        SyncWorker.schedule(this)
        val appSession: SessionManager by inject()
        val syncManager: SyncManager by inject()
        if (appSession.isLoggedIn()) {
            syncManager.triggerSync()
        }
    }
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
