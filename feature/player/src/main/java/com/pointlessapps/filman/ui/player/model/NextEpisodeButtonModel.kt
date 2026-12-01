package com.pointlessapps.filman.ui.player.model

import androidx.compose.runtime.Immutable

@Immutable
data class NextEpisodeButtonModel(
    val initialAppearanceModel: AppearanceModel? = null,
    val appearanceModel: AppearanceModel? = null,
) {
    @Immutable
    sealed interface AppearanceModel {
        val delayAfterLastLineMs: Long

        @Immutable
        data class Show(
            override val delayAfterLastLineMs: Long,
        ) : AppearanceModel

        @Immutable
        data class ShowInOverlay(
            override val delayAfterLastLineMs: Long,
        ) : AppearanceModel

        @Immutable
        data class ShowWithTimer(
            override val delayAfterLastLineMs: Long,
            val timerDuration: Long,
        ) : AppearanceModel
    }
}
