package com.pointlessapps.filman


import com.pointlessapps.filman.core.data.BuildConfig
import com.pointlessapps.filman.data.api.StreamApiLinkSource
import com.pointlessapps.filman.data.api.TelemetryInterceptor
import com.pointlessapps.filman.data.api.SubtitleRepository
import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.api.VideoUrlResolver
import com.pointlessapps.filman.data.api.YoutubeSearchService
import com.pointlessapps.filman.data.api.createOkHttpClient
import com.pointlessapps.filman.data.api.tmdb.TmdbApiClient
import com.pointlessapps.filman.data.api.tmdb.TmdbLocaleProvider
import com.pointlessapps.filman.data.device.RemoteDeviceManager
import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.NewEpisodesManager
import com.pointlessapps.filman.data.local.LocalDataCleaner
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.SearchHistoryManager
import com.pointlessapps.filman.data.local.SessionManager
import com.pointlessapps.filman.data.local.SettingsManager
import com.pointlessapps.filman.data.intro.IntroMemoryManager
import com.pointlessapps.filman.data.intro.IntroSegmentAggregator
import com.pointlessapps.filman.data.intro.okHttpIntroFetch
import com.pointlessapps.filman.data.local.TvShowSettingsManager
import com.pointlessapps.filman.data.local.DiagnosticsPreferences
import com.pointlessapps.filman.data.local.DislikedManager
import com.pointlessapps.filman.data.local.PromptStateManager
import com.pointlessapps.filman.data.local.WatchlistManager
import com.pointlessapps.filman.data.recommendation.RecommendationManager
import com.pointlessapps.filman.data.sync.SyncManager
import com.pointlessapps.filman.data.sync.api.SyncApiClient
import com.pointlessapps.filman.data.tv.TvRecommendationManager
import com.pointlessapps.filman.debug.RequestCounter
import com.pointlessapps.filman.player.lektor.engine.LektorModelManager
import com.pointlessapps.filman.player.lektor.engine.LektorVoiceTester
import com.pointlessapps.filman.player.lektor.engine.SystemVoiceCatalog
import com.pointlessapps.filman.ui.actor.ActorViewModel
import com.pointlessapps.filman.ui.details.CollectionViewModel
import com.pointlessapps.filman.ui.details.MovieDetailsViewModel
import com.pointlessapps.filman.ui.components.trailer.YoutubeTrailerResolver
import com.pointlessapps.filman.ui.discover.DiscoverViewModel
import com.pointlessapps.filman.ui.favorites.FavoritesViewModel
import com.pointlessapps.filman.ui.forkids.ForKidsViewModel
import com.pointlessapps.filman.ui.home.HomeSnapshotStore
import com.pointlessapps.filman.ui.home.HomeViewModel
import com.pointlessapps.filman.ui.login.LoginViewModel
import com.pointlessapps.filman.ui.login.OnboardingViewModel
import com.pointlessapps.filman.ui.movies.MoviesViewModel
import com.pointlessapps.filman.ui.player.PlayerViewModel
import com.pointlessapps.filman.ui.screensaver.ScreensaverViewModel
import com.pointlessapps.filman.ui.search.SearchViewModel
import com.pointlessapps.filman.ui.tvshows.TvShowsViewModel
import com.pointlessapps.filman.ui.watchhistory.WatchHistoryViewModel
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.singleOf
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import com.pointlessapps.filman.data.follow.FollowedPeopleManager
import com.pointlessapps.filman.data.follow.FollowedReleasesManager
import java.io.File

private val networkModule = module {
    single { createOkHttpClient(androidContext().cacheDir).withTelemetry().let { if (BuildConfig.DEBUG) it.newBuilder().eventListenerFactory(RequestCounter.instance.eventListenerFactory()).build() else it } }
    single { TmdbLocaleProvider { get<SettingsManager>().getEffectiveLocale() } }
    singleOf(::TmdbApiClient)
    single {
        StreamApiLinkSource(
            get(),
            BuildConfig.STREAM_API_BASE_URL,
            File(androidContext().cacheDir, "stream_responses"),
            apiKey = BuildConfig.STREAM_API_KEY,
            languageSupplier = { get<SettingsManager>().getEffectiveLanguage() },
            preferredQualitySupplier = { get<SettingsManager>().preferredQualityFlow.value },
            isNetworkAvailable = { hasValidatedNetwork(androidContext()) },
        )
    }
    single {
        SyncApiClient(
            get(),
            BuildConfig.STREAM_API_BASE_URL,
            apiKey = BuildConfig.STREAM_API_KEY,
        )
    }
    single { SubtitleRepository(httpClient = get()) }
    single { IntroSegmentAggregator(okHttpIntroFetch { get() }) }
    single { DiagnosticsPreferences.get(androidContext()) }
}

private val dataModule = module {
    singleOf(::SessionManager)
    singleOf(::SettingsManager)
    singleOf(::TvShowSettingsManager)
    single { IntroMemoryManager(androidContext()) }
    singleOf(::FavoritesManager)
    singleOf(::WatchlistManager)
    singleOf(::DislikedManager)
    singleOf(::PromptStateManager)
    singleOf(::FollowedPeopleManager)
    single { FollowedReleasesManager(get(), get(), File(androidContext().cacheDir, "followed_releases.json")) }
    singleOf(::NewEpisodesManager)
    singleOf(::SearchHistoryManager)
    singleOf(::ProgressManager)
    singleOf(::LocalDataCleaner)
    singleOf(::TvRecommendationManager)
    singleOf(::SyncManager)
    single {
        AppUpdateHelper(
            context = androidContext(),
            okHttpClient = get(),
            baseUrl = BuildConfig.STREAM_API_BASE_URL,
            apiKey = BuildConfig.STREAM_API_KEY,
        )
    }
    single {
        RemoteDeviceManager(
            context = androidContext(),
            okHttpClient = get(),
            sessionManager = get(),
            baseUrl = BuildConfig.STREAM_API_BASE_URL,
            apiKey = BuildConfig.STREAM_API_KEY,
        )
    }
    singleOf(::TiwiRepository)
    singleOf(::VideoUrlResolver)
    singleOf(::YoutubeSearchService)
    singleOf(::RecommendationManager)
    single { HomeSnapshotStore(File(androidContext().cacheDir, "home_snapshot.json")) }
}

private val playerModule = module {
    single { LektorModelManager(androidContext()) }
    single { SystemVoiceCatalog(androidContext()) }
    single { LektorVoiceTester(androidContext(), get(), get()) }
}

private val viewModelModule = module {
    viewModelOf(::HomeViewModel)
    viewModelOf(::LoginViewModel)
    viewModelOf(::OnboardingViewModel)
    viewModelOf(::SearchViewModel)
    viewModelOf(::MoviesViewModel)
    viewModelOf(::TvShowsViewModel)
    viewModelOf(::ForKidsViewModel)
    viewModel {
        MovieDetailsViewModel(
            repository = get(),
            videoUrlResolver = get(),
            youtubeSearchService = get(),
            favoritesManager = get(),
            watchlistManager = get(),
            progressManager = get(),
            dislikedManager = get(),
            promptStateManager = get(),
            heroTrailerResolver = YoutubeTrailerResolver(
                language = { get<TiwiRepository>().currentLanguageTag().substringBefore('-') },
                searchService = get(),
            ),
            heroTrailerEnabled = { get<SettingsManager>().isDetailsTrailerAutoplayEnabled.value },
            followedPeopleManager = get(),
        )
    }
    viewModel {
        DiscoverViewModel(
            repository = get(),
            recommendationManager = get(),
            favoritesManager = get(),
            watchlistManager = get(),
            progressManager = get(),
            dislikedManager = get(),
            trailerResolver = YoutubeTrailerResolver(
                language = { get<TiwiRepository>().currentLanguageTag().substringBefore('-') },
                searchService = get(),
                // Fullscreen and nothing else plays next to it.
                preferredHeight = 1080,
                checkLinks = true,
            ),
        )
    }
    viewModelOf(::CollectionViewModel)
    viewModelOf(::PlayerViewModel)
    viewModelOf(::ActorViewModel)
    viewModelOf(::MainViewModel)
    viewModel {
        ScreensaverViewModel(
            repository = get(),
            watchlistManager = get(),
            favoritesManager = get(),
            progressManager = get(),
            dislikedManager = get(),
            trailersEnabled = { get<SettingsManager>().isScreensaverTrailersEnabled.value },
        )
    }
    viewModelOf(::WatchHistoryViewModel)
    viewModelOf(::FavoritesViewModel)
}

val appModule = module {
    includes(networkModule, dataModule, playerModule, viewModelModule)
}

/** Reports failures of our own API (stream and sync) and leaves breadcrumbs for other hosts. */
private fun OkHttpClient.withTelemetry(): OkHttpClient {
    val apiHost = BuildConfig.STREAM_API_BASE_URL.toHttpUrlOrNull()?.host
    return newBuilder()
        .addInterceptor(TelemetryInterceptor(monitoredHosts = setOfNotNull(apiHost)))
        .build()
}

private fun hasValidatedNetwork(context: android.content.Context): Boolean {
    val manager = context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
        as? android.net.ConnectivityManager ?: return true
    val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
    return capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}
