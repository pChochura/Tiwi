package com.pointlessapps.filman.ui.base

import androidx.annotation.StringRes
import com.pointlessapps.filman.core.ui.R

/** Maps the string keys used by the data layer's row recipes to string resources. */
object RowTitles {
    private val titles: Map<String, Int> = mapOf(
        "row_best_of_genre" to R.string.row_best_of_genre,
        "row_popular_genre" to R.string.row_popular_genre,
        "row_genre_decade" to R.string.row_genre_decade,
        "row_decade_best" to R.string.row_decade_best,
        "row_hidden_gems" to R.string.row_hidden_gems,
        "row_hidden_gems_genre" to R.string.row_hidden_gems_genre,
        "row_from_studio" to R.string.row_from_studio,
        "row_because_you_watched" to R.string.row_because_you_watched,
        "row_more_from_director" to R.string.row_more_from_director,
        "row_starring" to R.string.row_starring,
        "row_like_keyword" to R.string.row_like_keyword,
        "row_kw_superhero" to R.string.row_kw_superhero,
        "row_kw_dystopia" to R.string.row_kw_dystopia,
        "row_kw_zombie" to R.string.row_kw_zombie,
        "row_kw_space" to R.string.row_kw_space,
        "row_kw_musical" to R.string.row_kw_musical,
        "row_kw_romcom" to R.string.row_kw_romcom,
        "row_kw_revenge" to R.string.row_kw_revenge,
        "row_kw_true_story" to R.string.row_kw_true_story,
        "row_kw_based_on_book" to R.string.row_kw_based_on_book,
        "row_kw_serial_killer" to R.string.row_kw_serial_killer,
        "row_kids_tv_best" to R.string.row_kids_tv_best,
        "row_kids_tv_popular" to R.string.row_kids_tv_popular,
        "row_kids_tv_decade" to R.string.row_kids_tv_decade,
        "row_kids_tv_gems" to R.string.row_kids_tv_gems,
    )

    @StringRes
    fun resFor(key: String): Int = titles[key] ?: R.string.row_hidden_gems
}
