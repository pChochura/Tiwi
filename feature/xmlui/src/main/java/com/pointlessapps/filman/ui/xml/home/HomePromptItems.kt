package com.pointlessapps.filman.ui.xml.home

import android.content.res.Resources
import com.pointlessapps.filman.core.ui.R as UiR
import com.pointlessapps.filman.data.home.HomePrompt
import com.pointlessapps.filman.data.home.Mood
import com.pointlessapps.filman.data.home.PromptType
import com.pointlessapps.filman.ui.xml.common.ScreenItem

/**
 * Texts and images of a Home prompt card, resolved from its [HomePrompt]. [surpriseBackdrops] are
 * the random backdrops blurred together behind the Surprise me card.
 */
internal fun HomePrompt.toScreenItem(
    resources: Resources,
    isBusy: Boolean,
    surpriseBackdrops: List<String> = emptyList(),
): ScreenItem.Prompt {
    val title = movie?.titlePl.orEmpty()
    val dontRecommend = resources.getString(UiR.string.common_dont_recommend)
    val imageUrl = movie?.backgroundUrl?.takeIf { it.isNotBlank() } ?: movie?.posterUrl
    // The title (and year) of the movie or series, shown inside the card under the question.
    val titleLine = listOfNotNull(title.takeIf { it.isNotBlank() }, movie?.year?.let { "($it)" })
        .joinToString(" ")
        .takeIf { it.isNotBlank() }
    return when (type) {
        PromptType.DID_YOU_LIKE -> ScreenItem.Prompt(
            id = id,
            title = resources.getString(UiR.string.home_prompt_did_you_like_title),
            subtitle = titleLine,
            description = if (daysAgo == 0) {
                resources.getString(UiR.string.home_prompt_finished_today)
            } else {
                resources.getQuantityString(UiR.plurals.home_prompt_finished_days_ago, daysAgo, daysAgo)
            },
            imageUrl = imageUrl,
            backgroundUrls = listOfNotNull(imageUrl),
            centered = false,
            primaryLabel = resources.getString(UiR.string.home_prompt_like_it),
            primaryIconRes = UiR.drawable.ic_favorite,
            secondaryLabel = dontRecommend,
            secondaryIconRes = UiR.drawable.ic_block,
            isBusy = false,
        )

        PromptType.FINISH_STARTED -> ScreenItem.Prompt(
            id = id,
            title = resources.getString(UiR.string.home_prompt_finish_title),
            subtitle = titleLine,
            description = if (season != null && episode != null) {
                resources.getString(UiR.string.home_prompt_finish_desc_episode, season, episode, percent)
            } else {
                resources.getString(UiR.string.home_prompt_finish_desc, percent)
            },
            imageUrl = imageUrl,
            backgroundUrls = listOfNotNull(imageUrl),
            centered = false,
            primaryLabel = resources.getString(UiR.string.home_prompt_resume),
            primaryIconRes = UiR.drawable.ic_play,
            secondaryLabel = dontRecommend,
            secondaryIconRes = UiR.drawable.ic_block,
            isBusy = false,
        )

        PromptType.WHAT_THINK -> ScreenItem.Prompt(
            id = id,
            title = resources.getString(UiR.string.home_prompt_think_title),
            subtitle = titleLine,
            description = movie?.description?.takeIf { it.isNotBlank() }
                ?: resources.getString(UiR.string.home_prompt_think_fallback),
            imageUrl = imageUrl,
            backgroundUrls = listOfNotNull(imageUrl),
            centered = false,
            primaryLabel = resources.getString(UiR.string.common_add_to_watchlist),
            primaryIconRes = UiR.drawable.ic_bookmark_border,
            secondaryLabel = dontRecommend,
            secondaryIconRes = UiR.drawable.ic_block,
            isBusy = false,
        )

        PromptType.SURPRISE -> ScreenItem.Prompt(
            id = id,
            title = resources.getString(UiR.string.home_prompt_surprise_title),
            subtitle = null,
            description = resources.getString(UiR.string.home_prompt_surprise_desc),
            imageUrl = null,
            backgroundUrls = surpriseBackdrops,
            centered = true,
            primaryLabel = resources.getString(UiR.string.home_prompt_surprise_button),
            primaryIconRes = UiR.drawable.ic_casino,
            secondaryLabel = null,
            secondaryIconRes = null,
            isBusy = isBusy,
        )

        PromptType.DISCOVER -> ScreenItem.Prompt(
            id = id,
            title = resources.getString(UiR.string.home_prompt_discover_title),
            subtitle = null,
            description = resources.getString(UiR.string.home_prompt_discover_desc),
            imageUrl = null,
            backgroundUrls = surpriseBackdrops,
            centered = true,
            primaryLabel = resources.getString(UiR.string.home_prompt_discover_button),
            primaryIconRes = UiR.drawable.ic_trailer,
            secondaryLabel = null,
            secondaryIconRes = null,
            isBusy = false,
        )

        PromptType.REWATCH -> ScreenItem.Prompt(
            id = id,
            title = resources.getString(UiR.string.home_prompt_rewatch_title),
            subtitle = titleLine,
            description = relatedTitle?.let { resources.getString(UiR.string.home_prompt_rewatch_desc, it) }
                ?: movie?.description?.takeIf { it.isNotBlank() },
            imageUrl = imageUrl,
            backgroundUrls = listOfNotNull(imageUrl),
            centered = false,
            primaryLabel = resources.getString(UiR.string.home_prompt_rewatch_button),
            primaryIconRes = UiR.drawable.ic_replay,
            secondaryLabel = resources.getString(UiR.string.home_prompt_not_now),
            secondaryIconRes = UiR.drawable.ic_close,
            isBusy = false,
        )

        PromptType.SIMILAR -> ScreenItem.Prompt(
            id = id,
            title = resources.getString(UiR.string.home_prompt_similar_title, relatedTitle.orEmpty()),
            subtitle = titleLine,
            description = movie?.description?.takeIf { it.isNotBlank() }
                ?: resources.getString(UiR.string.home_prompt_similar_desc),
            imageUrl = imageUrl,
            backgroundUrls = listOfNotNull(imageUrl),
            centered = false,
            primaryLabel = resources.getString(UiR.string.home_prompt_open),
            primaryIconRes = UiR.drawable.ic_play,
            secondaryLabel = resources.getString(UiR.string.home_prompt_not_interested),
            secondaryIconRes = UiR.drawable.ic_block,
            isBusy = false,
        )

        PromptType.NEW_SEASON -> ScreenItem.Prompt(
            id = id,
            title = resources.getString(UiR.string.home_prompt_new_season_title),
            subtitle = titleLine,
            description = season?.let { resources.getString(UiR.string.home_prompt_new_season_desc, it) },
            imageUrl = imageUrl,
            backgroundUrls = listOfNotNull(imageUrl),
            centered = false,
            primaryLabel = resources.getString(UiR.string.common_watch_now),
            primaryIconRes = UiR.drawable.ic_play,
            secondaryLabel = resources.getString(UiR.string.home_prompt_later),
            secondaryIconRes = UiR.drawable.ic_bookmark,
            isBusy = false,
        )

        PromptType.RATE -> ScreenItem.Prompt(
            id = id,
            title = resources.getString(UiR.string.home_prompt_rate_title),
            subtitle = titleLine,
            description = resources.getString(UiR.string.home_prompt_rate_desc),
            imageUrl = imageUrl,
            backgroundUrls = listOfNotNull(imageUrl),
            centered = false,
            primaryLabel = resources.getString(UiR.string.home_prompt_rate_loved),
            primaryIconRes = UiR.drawable.ic_favorite,
            secondaryLabel = resources.getString(UiR.string.home_prompt_rate_ok),
            secondaryIconRes = UiR.drawable.ic_check,
            isBusy = false,
            tertiaryLabel = resources.getString(UiR.string.home_prompt_rate_not_for_me),
            tertiaryIconRes = UiR.drawable.ic_block,
        )

        PromptType.WATCHLIST_NUDGE -> ScreenItem.Prompt(
            id = id,
            title = resources.getString(UiR.string.home_prompt_watchlist_title),
            subtitle = titleLine,
            description = resources.getString(UiR.string.home_prompt_watchlist_desc),
            imageUrl = imageUrl,
            backgroundUrls = listOfNotNull(imageUrl),
            centered = false,
            primaryLabel = resources.getString(UiR.string.common_watch_now),
            primaryIconRes = UiR.drawable.ic_play,
            secondaryLabel = resources.getString(UiR.string.home_prompt_remove),
            secondaryIconRes = UiR.drawable.ic_close,
            isBusy = false,
        )

        PromptType.MOOD -> {
            val labels = moods.map { resources.getString(it.labelRes()) }
            ScreenItem.Prompt(
                id = id,
                title = resources.getString(UiR.string.home_prompt_mood_title),
                subtitle = null,
                description = resources.getString(UiR.string.home_prompt_mood_desc),
                imageUrl = null,
                backgroundUrls = surpriseBackdrops,
                centered = true,
                primaryLabel = labels.getOrElse(0) { "" },
                primaryIconRes = null,
                secondaryLabel = labels.getOrNull(1),
                secondaryIconRes = null,
                isBusy = isBusy,
                tertiaryLabel = labels.getOrNull(2),
                tertiaryIconRes = null,
            )
        }
    }
}

private fun Mood.labelRes(): Int = when (this) {
    Mood.LAUGH -> UiR.string.home_prompt_mood_laugh
    Mood.THRILL -> UiR.string.home_prompt_mood_thrill
    Mood.RELAX -> UiR.string.home_prompt_mood_relax
    Mood.CRY -> UiR.string.home_prompt_mood_cry
    Mood.ADVENTURE -> UiR.string.home_prompt_mood_adventure
    Mood.ESCAPE -> UiR.string.home_prompt_mood_escape
    Mood.LEARN -> UiR.string.home_prompt_mood_learn
    Mood.ACTION -> UiR.string.home_prompt_mood_action
    Mood.PUZZLE -> UiR.string.home_prompt_mood_puzzle
    Mood.SPACE_OUT -> UiR.string.home_prompt_mood_space_out
}
