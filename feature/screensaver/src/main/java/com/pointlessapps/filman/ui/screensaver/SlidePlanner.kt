package com.pointlessapps.filman.ui.screensaver

import kotlin.random.Random

enum class SlideLayout {
    /** Full-bleed backdrop with the title block in the bottom left corner. */
    Backdrop,

    /** Dimmed backdrop with a poster card and the title block beside it. */
    PosterShowcase,

    /** Backdrop with the leading actors of a title whose cast is trending. */
    CastSpotlight,
}

/** Chooses the layout of a slide. Pure, so the rules can be tested without Compose. */
internal object SlidePlanner {
    private val weights = mapOf(
        SlideLayout.Backdrop to 40,
        SlideLayout.PosterShowcase to 25,
        SlideLayout.CastSpotlight to 35,
    )

    /**
     * @param previous layout of the slide shown before, which is never repeated
     * @param castEligible the title has a leading actor who is trending
     * @param posterAvailable the title has a poster, which the poster showcase needs
     */
    fun choose(
        previous: SlideLayout?,
        castEligible: Boolean,
        random: Random,
        posterAvailable: Boolean = true,
    ): SlideLayout {
        val candidates = weights.filterKeys { layout ->
            layout != previous &&
                (layout != SlideLayout.CastSpotlight || castEligible) &&
                (layout != SlideLayout.PosterShowcase || posterAvailable)
        }
        // Only the backdrop is always allowed, so it is the fallback when it was shown last.
        if (candidates.isEmpty()) return SlideLayout.Backdrop

        var roll = random.nextInt(candidates.values.sum())
        for ((layout, weight) in candidates) {
            if (roll < weight) return layout
            roll -= weight
        }
        return SlideLayout.Backdrop
    }
}
