package com.pointlessapps.filman

import android.os.Parcelable
import com.pointlessapps.filman.data.model.DetailsRequest
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable

@Serializable
sealed interface Route : Parcelable {
    val showNavigationBar: Boolean
        get() = true

    val showBackButton: Boolean
        get() = false

    @Serializable
    @Parcelize
    data class Login(
        val returnRoute: Route? = null,
        val replaceCurrentRoute: Boolean = true,
    ) : Route {
        override val showNavigationBar: Boolean
            get() = false
    }

    /** First-run picker shown after a registration; see OnboardingScreen. */
    @Serializable
    @Parcelize
    data object Onboarding : Route {
        override val showNavigationBar: Boolean
            get() = false
    }

    @Serializable
    @Parcelize
    data object Search : Route

    @Serializable
    @Parcelize
    data class Theme(
        val keywordId: Int,
        val label: String,
        val excludeUrl: String,
        val isTvShow: Boolean,
    ) : Route {
        override val showBackButton: Boolean
            get() = true
    }

    @Serializable
    @Parcelize
    data object Home : Route

    /** The feed of fullscreen trailers, opened from its card on Home. */
    @Serializable
    @Parcelize
    data object Discover : Route {
        override val showNavigationBar: Boolean
            get() = false
    }

    @Serializable
    @Parcelize
    data object Movies : Route

    @Serializable
    @Parcelize
    data object TvShows : Route

    @Serializable
    @Parcelize
    data object ForKids : Route

    @Serializable
    @Parcelize
    data object WatchHistory : Route {
        override val showNavigationBar: Boolean
            get() = false

        override val showBackButton: Boolean
            get() = true
    }

    @Serializable
    @Parcelize
    data object Favorites : Route {
        override val showNavigationBar: Boolean
            get() = false

        override val showBackButton: Boolean
            get() = true
    }

    /** All titles of the TMDB collection that [url] (a movie) belongs to. */
    @Serializable
    @Parcelize
    data class Collection(
        val url: String,
        val title: String,
    ) : Route {
        override val showNavigationBar: Boolean
            get() = false

        override val showBackButton: Boolean
            get() = true
    }

    @Serializable
    @Parcelize
    data class Details(
        val request: DetailsRequest,
        val autoPlay: Boolean = false,
        val episodeUrl: String? = null,
        val replaceCurrentRoute: Boolean = false,
    ) : Route {
        override val showNavigationBar: Boolean
            get() = false

        override val showBackButton: Boolean
            get() = true
    }

    @Serializable
    @Parcelize
    data class Actor(
        val url: String,
    ) : Route {
        override val showNavigationBar: Boolean
            get() = false

        override val showBackButton: Boolean
            get() = true
    }

    @Serializable
    @Parcelize
    data class Player(
        val url: String,
        val title: String? = null,
        val description: String? = null,
        val isTrailer: Boolean = false,
        val year: Int? = null,
        val titleEn: String? = null,
    ) : Route {
        override val showNavigationBar: Boolean
            get() = false
    }
}
