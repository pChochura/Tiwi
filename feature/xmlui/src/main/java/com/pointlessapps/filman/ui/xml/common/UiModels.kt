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

    /** A title of the "New from people you follow" row; its payload is the movie. */
    FOLLOWED_RELEASE,

    /** The same for a title that is not out yet: clicking it offers the watchlist first. */
    FOLLOWED_UPCOMING,
    THEME,

    /** The collection banner; its payload is the movie the collection belongs to. */
    COLLECTION,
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
    /** Second line of the styled rows: episode label, year and genre, collection size. */
    val subtitle: String? = null,
    /** Rank of a numbered "Top 10" card. */
    val rank: Int? = null,
    /** "In cinemas" or the release day. */
    val releaseBadge: String? = null,
    /** A person the user follows. */
    val isFollowed: Boolean = false,
)

/** One slide of the spotlight slideshow: a big backdrop with the content on top of it. */
data class SpotlightSlide(
    val card: CardUi,
    val backdropUrl: String?,
    val year: String?,
    /** Shown with the IMDb badge; takes precedence over [tiwiRating], as in the details hero. */
    val imdbRating: Float?,
    /** Shown with a star when there is no IMDb rating. */
    val tiwiRating: Float?,
    val description: String,
)

/** Look of a [ScreenItem.StyledRow]; each style has its own card layout. */
enum class RowStyle { TOP_TEN }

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
    /** "In cinemas" or the release day of a title that is not out at home yet. */
    val releaseBadge: String? = null,
    val countries: List<String>,
    val categories: List<String>,
    val description: String,
    val descriptionExpanded: Boolean,
    val watchText: String,
    val watchEnabled: Boolean,
    /** Label of the "next random" button; null when the title was not picked at random. */
    val nextRandomText: String? = null,
    /** The page was opened with that button, so it gets the focus first: press again for another. */
    val focusNextRandom: Boolean = false,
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
        val isFollowed: Boolean = false,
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
    data class TopSpacer(val heightPx: Int, override val key: String = "top_spacer") : ScreenItem

    /**
     * Search field with its clear and filter buttons (Compose `searchBarSection`). [text] is only
     * written into the field when [textVersion] changes, so typing is never overwritten by a rebind.
     */
    data class SearchBar(
        val text: String,
        val textVersion: Int,
        val hasActiveFilters: Boolean,
    ) : ScreenItem {
        override val key: String get() = "search_bar_section_header"
    }

    /** "Recently searched" chips with the clear-all chip (Compose `SearchHistorySection`). */
    data class SearchHistory(val title: String, val queries: List<String>, val clearAll: String) : ScreenItem {
        override val key: String get() = "search_history_section"
    }

    /**
     * Home prompt card ("did you like", "finish what you started", "what do you think",
     * "surprise me"). [id] is the prompt id; the host maps button presses back to its prompt.
     */
    data class Prompt(
        val id: String,
        val title: String,
        val subtitle: String?,
        val description: String?,
        /** Horizontal image of the title, left of the text. Null: no image. */
        val imageUrl: String?,
        /** Shown blurred behind the card, side by side; empty: no background. */
        val backgroundUrls: List<String>,
        /** Surprise me: the question inside the card, centered with the text and buttons. */
        val centered: Boolean,
        val primaryLabel: String,
        @DrawableRes val primaryIconRes: Int?,
        val secondaryLabel: String?,
        @DrawableRes val secondaryIconRes: Int?,
        val isBusy: Boolean,
        /** Optional third button (rating and mood questions). */
        val tertiaryLabel: String? = null,
        @DrawableRes val tertiaryIconRes: Int? = null,
    ) : ScreenItem {
        override val key: String get() = "prompt_$id"
    }

    /** Horizontal slideshow of big backdrops with the title, description and a gradient on top. */
    data class Spotlight(override val key: String, val slides: List<SpotlightSlide>) : ScreenItem

    /** A row of cards in one of the [RowStyle]s. */
    data class StyledRow(override val key: String, val style: RowStyle, val cards: List<CardUi>) : ScreenItem

    /** One wide banner of a collection: its backdrop, its name and a stack of its posters. */
    data class CollectionBanner(
        val card: CardUi,
        val title: String,
        val subtitle: String,
        val backdropUrl: String?,
        val posterUrls: List<String>,
        /** Extra space above the banner, e.g. to separate it from the details hero. */
        val topGapDp: Int = 0,
    ) : ScreenItem {
        override val key: String get() = "collection_${card.key}"
    }

    /** One horizontal row of pill buttons (themes); each is a [CardUi] whose title is the label. */
    data class ChipRow(override val key: String, val chips: List<CardUi>) : ScreenItem

    /** A placeholder row of category tiles while the categories load. */
    data class TileSkeletonRow(val index: Int, val rowCount: Int) : ScreenItem {
        override val key: String get() = "categories_grid_section_skeleton_$index"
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
    val onNextRandomClick: () -> Unit = {},
    val onDescriptionToggle: (expanded: Boolean) -> Unit = {},
    val onFollowToggle: () -> Unit = {},
    val onHeaderAction: (HeaderAction) -> Unit = {},
    val onEmptyAction: (ScreenItem.Empty) -> Unit = {},
    val onLoadNextPage: (sectionTitleRes: Int) -> Unit = {},
    val onClearHistory: () -> Unit = {},
    val onPromptPrimary: (ScreenItem.Prompt) -> Unit = {},
    val onPromptSecondary: (ScreenItem.Prompt) -> Unit = {},
    val onPromptTertiary: (ScreenItem.Prompt) -> Unit = {},
    val onPromptDismiss: (ScreenItem.Prompt) -> Unit = {},
    val search: SearchCallbacks = SearchCallbacks(),
)

/** Search bar and search history actions. */
class SearchCallbacks(
    val onTextChanged: (String) -> Unit = {},
    val onSubmit: (String) -> Unit = {},
    val onClear: () -> Unit = {},
    val onOpenFilters: () -> Unit = {},
    val onHistoryClick: (String) -> Unit = {},
    val onHistoryLongClick: (String) -> Unit = {},
    val onClearAllHistory: () -> Unit = {},
)

/** Window insets the Compose version receives as `paddingValues`, in pixels. */
data class ScreenConfig(
    val topPaddingPx: Int,
    val bottomPaddingPx: Int,
    val screenHeightPx: Int,
)
