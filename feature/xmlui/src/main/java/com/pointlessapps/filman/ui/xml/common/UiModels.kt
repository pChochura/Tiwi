package com.pointlessapps.filman.ui.xml.common

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes

/** Where a card came from; the host screens map it to the same actions the Compose rows trigger. */
enum class CardSource {
    FEATURED,
    CONTINUE,
    JUMP_BACK,
    NEW_EPISODES,
    WATCHLIST,
    GRID,
    EPISODE,
    DETAILS_MOVIE_ROW,
    ACTOR,
    THEME,
}

/** Discrete overlay state of a card; the progress float is only used for [PROGRESS]. */
enum class Overlay { NONE, PROGRESS, WATCHED }

data class CardUi(
    /** Unique within its list; used for DiffUtil. */
    val key: String,
    /** Same id the Compose screens use for focus restoration (`"$sectionPrefix$url"`). */
    val focusKey: String,
    val title: String,
    val imageUrl: String?,
    val aspect: Float,
    val source: CardSource,
    val payload: Any?,
    val overlay: Overlay = Overlay.NONE,
    val progress: Float = 0f,
    val badge: String? = null,
    val rating: Float? = null,
    /** Section prefix (Compose `sectionPrefix`) the click handler needs to remember focus. */
    val sectionPrefix: String = "",
)

data class FeaturedPoster(
    val card: CardUi,
    val backdropUrl: String?,
    val logoUrl: String?,
    val title: String,
    val certification: String?,
    val description: String,
)

enum class RowKind(val widthDp: Int) {
    POSTER(200),
    LANDSCAPE(300),
}

data class HeroUi(
    val url: String,
    val title: String,
    val backdropUrl: String?,
    val imdbRating: Float?,
    val tiwiRating: Float?,
    val seasonsNumber: Int?,
    val duration: String?,
    val year: Int?,
    val countries: List<String>,
    val categories: List<String>,
    val description: String,
    val descriptionExpanded: Boolean,
    val watchText: String,
    val watchEnabled: Boolean,
)

/** An icon button at the end of a section header (the catalog filter / reset buttons). */
data class HeaderAction(
    /** Also the focus restoration key (Compose `withFocusRestoration` id). */
    val id: String,
    @DrawableRes val iconRes: Int,
    val contentDescription: String,
    /** Tinted with the primary color, like the filter button while filters are active. */
    val highlighted: Boolean = false,
)

/** A line of the actor facts row: birth date, birth place or height, with its icon. */
data class ActorFact(@DrawableRes val iconRes: Int, val label: String)

sealed interface ScreenItem {
    val key: String

    data class Header(
        override val key: String,
        val title: String,
        val actions: List<HeaderAction> = emptyList(),
    ) : ScreenItem

    data class Row(override val key: String, val kind: RowKind, val cards: List<CardUi>) : ScreenItem

    data class GridCard(
        val card: CardUi,
        /**
         * Set on the last card of a section that pages automatically (no "show more" tile): binding
         * it asks for the next page of that section, like the Compose `onLoadNextPageRequest`.
         */
        @StringRes val loadsNextPageOf: Int? = null,
    ) : ScreenItem {
        override val key: String get() = "grid_${card.key}"
    }

    data class ThemeCard(val card: CardUi, val index: Int) : ScreenItem {
        override val key: String get() = "theme_${card.key}"
    }

    data class ShowMore(
        override val key: String,
        @StringRes val sectionTitleRes: Int?,
        val rowId: String?,
        /** Focus key of the last card of the section; focus moves there once more cards load. */
        val lastCardFocusKey: String?,
    ) : ScreenItem

    data class Featured(override val key: String, val posters: List<FeaturedPoster>) : ScreenItem

    data class ActorsRow(override val key: String, val title: String, val cards: List<CardUi>) :
        ScreenItem

    data class Hero(val hero: HeroUi) : ScreenItem {
        override val key: String get() = "hero"
    }

    data object StaleBanner : ScreenItem {
        override val key: String = "stale_banner"
    }

    data object Error : ScreenItem {
        override val key: String = "error"
    }

    data class Loader(val isGenerating: Boolean, val rowCount: Int) : ScreenItem {
        override val key: String get() = "loader"
    }

    /** Actor header (Compose `actorInfoSection`); its description expands like the Compose one. */
    data class ActorInfo(
        val name: String,
        val avatarUrl: String?,
        val rating: Float?,
        val facts: List<ActorFact>,
        val description: String?,
        val descriptionExpanded: Boolean,
    ) : ScreenItem {
        override val key: String get() = "actor_info_section"
    }

    /** Watch history totals with the clear-history button (Compose `summarySection`). */
    data class WatchSummary(val totalTime: String, val moviesCount: Int, val episodesCount: Int) : ScreenItem {
        override val key: String get() = "watch_history_summary_header"
    }

    /** "Loading more…" with a spinner (Compose `LoadingMoreFooter`). */
    data class LoadingFooter(override val key: String) : ScreenItem

    /** Centered message with an optional button (Compose `emptySection` / `emptyFilterResultsSection`). */
    data class Empty(
        override val key: String,
        val message: String,
        val actionText: String? = null,
        @DrawableRes val actionIconRes: Int? = null,
    ) : ScreenItem

    /** Pushes content below the navigation bar when the screen has no featured section. */
    data class TopSpacer(val heightPx: Int) : ScreenItem {
        override val key: String get() = "top_spacer"
    }
}

/** Everything the item holders need from the host screen. */
class ScreenCallbacks(
    val onCardClick: (CardUi) -> Unit = {},
    val onCardLongClick: (CardUi) -> Unit = {},
    val onShowMore: (ScreenItem.ShowMore) -> Unit = {},
    val onRetry: () -> Unit = {},
    val onNeedNextRow: (rowCount: Int) -> Unit = {},
    val onWatchClick: () -> Unit = {},
    val onTrailerClick: () -> Unit = {},
    val onMoreOptionsClick: () -> Unit = {},
    val onDescriptionToggle: (expanded: Boolean) -> Unit = {},
    val onHeaderAction: (HeaderAction) -> Unit = {},
    val onEmptyAction: (ScreenItem.Empty) -> Unit = {},
    val onLoadNextPage: (sectionTitleRes: Int) -> Unit = {},
    val onClearHistory: () -> Unit = {},
)

/** Window insets the Compose version receives as `paddingValues`, in pixels. */
data class ScreenConfig(
    val topPaddingPx: Int,
    val bottomPaddingPx: Int,
    val screenHeightPx: Int,
)
