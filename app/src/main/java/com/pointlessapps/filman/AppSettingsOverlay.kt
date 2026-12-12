package com.pointlessapps.filman

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.local.SettingsConstants.NextEpisodeAppearance
import com.pointlessapps.filman.data.model.ContentCategory
import com.pointlessapps.filman.data.model.ContentRule
import com.pointlessapps.filman.data.model.ContentRulesPreferences
import com.pointlessapps.filman.data.model.LektorEdgeVoiceOptions
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.player.lektor.engine.SystemVoiceList
import com.pointlessapps.filman.ui.components.TiwiOverlayClickScope
import com.pointlessapps.filman.ui.components.TiwiOverlayMenu
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem
import com.pointlessapps.filman.ui.core.TextValue

@Composable
internal fun AppOverlayMenu(
    isLoggedIn: Boolean,
    loggedInUsername: String? = null,
    preferredQuality: String,
    autoPlayNextEpisode: Boolean,
    appVersion: String,
    effectiveLanguage: String,
    initialAppearanceType: NextEpisodeAppearance,
    initialAppearanceOffset: Long,
    secondaryAppearanceType: NextEpisodeAppearance,
    secondaryAppearanceOffset: Long,
    secondaryTimerAmount: Long,
    isScreensaverEnabled: Boolean,
    isVolumeNormalizationEnabled: Boolean,
    screensaverInactivityTime: Long,
    screensaverSlideDuration: Long,
    isScreensaverTrailersEnabled: Boolean = true,
    isDetailsTrailerAutoplayEnabled: Boolean = true,
    isDiagnosticsEnabled: Boolean = true,
    isLektorEnabled: Boolean,
    lektorHideSubtitles: Boolean,
    lektorVoiceId: String,
    lektorDuckingVolume: Float,
    lektorTimingOffsetMs: Int,
    lektorEdgeRate: String = LektorEdgeVoiceOptions.DEFAULT_RATE,
    lektorEdgePitch: String = LektorEdgeVoiceOptions.DEFAULT_PITCH,
    lektorEdgeVolume: String = LektorEdgeVoiceOptions.DEFAULT_VOLUME,
    lektorEdgeCalmMode: Boolean = LektorEdgeVoiceOptions.DEFAULT_CALM_MODE,
    downloadedLektorVoices: Set<String>,
    lektorModelDownloadProgress: Float?,
    isLektorModelExtracting: Boolean,
    systemVoices: SystemVoiceList,
    contentRules: ContentRulesPreferences = ContentRulesPreferences(),
    hiddenTitles: List<MovieItem> = emptyList(),
    onRecommendAgain: (String) -> Unit = {},
    isUpdateAvailable: Boolean = false,
    onUpdateClicked: () -> Unit = {},
    onContentRuleChanged: (ContentCategory, ContentRule) -> Unit = { _, _ -> },
    onDismissRequest: () -> Unit,
    onInitialAppearanceTypeToggled: (NextEpisodeAppearance) -> Unit,
    onInitialAppearanceOffsetToggled: (Long) -> Unit,
    onSecondaryAppearanceTypeToggled: (NextEpisodeAppearance) -> Unit,
    onSecondaryAppearanceOffsetToggled: (Long) -> Unit,
    onSecondaryTimerAmountToggled: (Long) -> Unit,
    onScreensaverEnabledToggled: (Boolean) -> Unit,
    onVolumeNormalizationToggled: (Boolean) -> Unit,
    onScreensaverInactivityTimeChanged: (Long) -> Unit,
    onScreensaverSlideDurationChanged: (Long) -> Unit,
    onScreensaverTrailersToggled: (Boolean) -> Unit = {},
    onDetailsTrailerAutoplayToggled: (Boolean) -> Unit = {},
    onDiagnosticsToggled: (Boolean) -> Unit = {},
    onToggleLektor: (Boolean) -> Unit,
    onSetLektorHideSubtitles: (Boolean) -> Unit,
    onSelectLektorVoice: (String) -> Unit,
    onChangeLektorDuckingVolume: (Float) -> Unit,
    onChangeLektorTimingOffset: (Int) -> Unit,
    onChangeLektorEdgeRate: (String) -> Unit = {},
    onChangeLektorEdgePitch: (String) -> Unit = {},
    onChangeLektorEdgeVolume: (String) -> Unit = {},
    onChangeLektorEdgeCalmMode: (Boolean) -> Unit = {},
    onDownloadLektorModel: (String) -> Unit,
    onDeleteLektorModel: (String) -> Unit,
    onPreviewSystemVoice: (String?) -> Unit,
    onRefreshSystemVoices: () -> Unit,
    onTestVoice: () -> Unit = {},
    onLogoutClicked: () -> Unit,
    onSyncNowClicked: () -> Unit = {},
    onLoginClicked: () -> Unit,
    onPreferredQualitySelected: (String) -> Unit,
    onLanguageSelected: (String) -> Unit,
    onAutoPlayNextEpisodeToggled: (Boolean) -> Unit,
    onWatchHistoryClicked: TiwiOverlayClickScope.() -> Unit,
    onFavoritesClicked: TiwiOverlayClickScope.() -> Unit,
) {
    val items = mutableListOf<TiwiOverlayMenuItem>()

    if (isUpdateAvailable) {
        items.add(
            TiwiOverlayMenuItem.Button(
                id = "app_update",
                label = TextValue.StringResource(R.string.overlay_menu_update_available),
                icon = R.drawable.ic_arrow_up,
                onClick = { onUpdateClicked() },
            ),
        )
    }

    items.addAll(
        getPlaybackSettings(
            preferredQuality = preferredQuality,
            autoPlayNextEpisode = autoPlayNextEpisode,
            initialAppearanceType = initialAppearanceType,
            initialAppearanceOffset = initialAppearanceOffset,
            secondaryAppearanceType = secondaryAppearanceType,
            secondaryAppearanceOffset = secondaryAppearanceOffset,
            secondaryTimerAmount = secondaryTimerAmount,
            isLektorEnabled = isLektorEnabled,
            lektorHideSubtitles = lektorHideSubtitles,
            lektorVoiceId = lektorVoiceId,
            lektorDuckingVolume = lektorDuckingVolume,
            lektorTimingOffsetMs = lektorTimingOffsetMs,
            lektorEdgeRate = lektorEdgeRate,
            lektorEdgePitch = lektorEdgePitch,
            lektorEdgeVolume = lektorEdgeVolume,
            lektorEdgeCalmMode = lektorEdgeCalmMode,
            downloadedLektorVoices = downloadedLektorVoices,
            lektorModelDownloadProgress = lektorModelDownloadProgress,
            isLektorModelExtracting = isLektorModelExtracting,
            systemVoices = systemVoices,
            contentRules = contentRules,
            onContentRuleChanged = onContentRuleChanged,
            onInitialAppearanceTypeToggled = onInitialAppearanceTypeToggled,
            onInitialAppearanceOffsetToggled = onInitialAppearanceOffsetToggled,
            onSecondaryAppearanceTypeToggled = onSecondaryAppearanceTypeToggled,
            onSecondaryAppearanceOffsetToggled = onSecondaryAppearanceOffsetToggled,
            onSecondaryTimerAmountToggled = onSecondaryTimerAmountToggled,
            onPreferredQualitySelected = onPreferredQualitySelected,
            onAutoPlayNextEpisodeToggled = onAutoPlayNextEpisodeToggled,
            onToggleLektor = onToggleLektor,
            onSetLektorHideSubtitles = onSetLektorHideSubtitles,
            onSelectLektorVoice = onSelectLektorVoice,
            onChangeLektorDuckingVolume = onChangeLektorDuckingVolume,
            onChangeLektorTimingOffset = onChangeLektorTimingOffset,
            onChangeLektorEdgeRate = onChangeLektorEdgeRate,
            onChangeLektorEdgePitch = onChangeLektorEdgePitch,
            onChangeLektorEdgeVolume = onChangeLektorEdgeVolume,
            onChangeLektorEdgeCalmMode = onChangeLektorEdgeCalmMode,
            onDownloadLektorModel = onDownloadLektorModel,
            onDeleteLektorModel = onDeleteLektorModel,
            onPreviewSystemVoice = onPreviewSystemVoice,
            onRefreshSystemVoices = onRefreshSystemVoices,
            onTestVoice = onTestVoice,
        ),
    )

    items.add(
        TiwiOverlayMenuItem.Header(
            id = "library_header",
            label = TextValue.StringResource(R.string.overlay_menu_header_library),
        ),
    )

    items.add(
        TiwiOverlayMenuItem.Button(
            id = "watch_history",
            label = TextValue.StringResource(R.string.overlay_menu_watch_history),
            icon = R.drawable.ic_calendar,
            onClick = onWatchHistoryClicked,
        ),
    )

    items.add(
        TiwiOverlayMenuItem.Button(
            id = "favorites",
            label = TextValue.StringResource(R.string.overlay_menu_favorites),
            icon = R.drawable.ic_favorite,
            onClick = onFavoritesClicked,
        ),
    )

    items.add(hiddenTitlesNestedMenu(hiddenTitles, onRecommendAgain))

    items.add(
        TiwiOverlayMenuItem.Header(
            id = "other_header",
            label = TextValue.StringResource(R.string.overlay_menu_header_other),
        ),
    )

    items.buildLanguageSettings(
        effectiveLanguage = effectiveLanguage,
        onLanguageSelected = onLanguageSelected,
    )

    val advancedItems = buildList {
        buildPreferredQualitySettings(preferredQuality, onPreferredQualitySelected)
        buildContentRulesSettings(contentRules, onContentRuleChanged)
        buildAutoPlaySettings(
            autoPlayNextEpisode = autoPlayNextEpisode,
            initialAppearanceType = initialAppearanceType,
            initialAppearanceOffset = initialAppearanceOffset,
            secondaryAppearanceType = secondaryAppearanceType,
            secondaryAppearanceOffset = secondaryAppearanceOffset,
            secondaryTimerAmount = secondaryTimerAmount,
            onInitialAppearanceTypeToggled = onInitialAppearanceTypeToggled,
            onInitialAppearanceOffsetToggled = onInitialAppearanceOffsetToggled,
            onSecondaryAppearanceTypeToggled = onSecondaryAppearanceTypeToggled,
            onSecondaryAppearanceOffsetToggled = onSecondaryAppearanceOffsetToggled,
            onSecondaryTimerAmountToggled = onSecondaryTimerAmountToggled,
            onAutoPlayNextEpisodeToggled = onAutoPlayNextEpisodeToggled,
        )
        buildVolumeNormalizationSettings(
            isEnabled = isVolumeNormalizationEnabled,
            onToggled = onVolumeNormalizationToggled,
        )
        buildDetailsTrailerSettings(
            isEnabled = isDetailsTrailerAutoplayEnabled,
            onToggled = onDetailsTrailerAutoplayToggled,
        )
        buildDiagnosticsSettings(
            isEnabled = isDiagnosticsEnabled,
            onToggled = onDiagnosticsToggled,
        )
        buildScreensaverSettings(
            isScreensaverEnabled = isScreensaverEnabled,
            screensaverInactivityTime = screensaverInactivityTime,
            screensaverSlideDuration = screensaverSlideDuration,
            isScreensaverTrailersEnabled = isScreensaverTrailersEnabled,
            onScreensaverEnabledToggled = onScreensaverEnabledToggled,
            onScreensaverInactivityTimeChanged = onScreensaverInactivityTimeChanged,
            onScreensaverSlideDurationChanged = onScreensaverSlideDurationChanged,
            onScreensaverTrailersToggled = onScreensaverTrailersToggled,
        )
    }

    items.add(
        TiwiOverlayMenuItem.NestedMenu(
            id = "advanced_settings",
            label = TextValue.StringResource(R.string.overlay_menu_advanced),
            icon = R.drawable.ic_settings,
            items = advancedItems,
        ),
    )

    if (isLoggedIn) {
        val userLabel = if (!loggedInUsername.isNullOrBlank()) {
            TextValue.StringResource(R.string.overlay_menu_logged_in_as, loggedInUsername)
        } else {
            TextValue.StringResource(R.string.overlay_menu_account)
        }
        items.add(
            TiwiOverlayMenuItem.Button(
                id = "sync_now",
                label = TextValue.StringResource(R.string.overlay_menu_sync_now),
                icon = R.drawable.ic_swap,
                onClick = { onSyncNowClicked() },
            ),
        )
        items.add(
            confirmActionNestedMenu(
                id = "logout",
                labelRes = R.string.overlay_menu_logout,
                value = userLabel,
                onConfirm = onLogoutClicked,
            ),
        )
    } else {
        items.add(
            TiwiOverlayMenuItem.Button(
                id = "login",
                label = TextValue.StringResource(R.string.overlay_menu_login),
                icon = R.drawable.ic_login,
                onClick = { onLoginClicked() },
            ),
        )
    }

    items.add(
        TiwiOverlayMenuItem.Footer(
            id = "footer_tmdb",
            label = TextValue.StringResource(R.string.overlay_menu_tmdb_attribution),
        ),
    )
    items.add(
        TiwiOverlayMenuItem.Footer(
            id = "footer_version",
            label = TextValue.StringResource(R.string.overlay_menu_app_version, appVersion),
        ),
    )

    TiwiOverlayMenu(
        title = TextValue.StringResource(R.string.overlay_menu_settings),
        onDismissRequest = onDismissRequest,
        items = items,
    )
}

private fun confirmActionNestedMenu(
    id: String,
    @StringRes labelRes: Int,
    value: TextValue? = null,
    onConfirm: () -> Unit,
): TiwiOverlayMenuItem.NestedMenu = TiwiOverlayMenuItem.NestedMenu(
    id = id,
    label = TextValue.StringResource(labelRes),
    value = value,
    items = listOf(
        TiwiOverlayMenuItem.Header(
            id = "${id}_header",
            label = TextValue.StringResource(R.string.overlay_menu_are_you_sure),
        ),
        TiwiOverlayMenuItem.Button(
            id = "${id}_yes",
            label = TextValue.StringResource(R.string.overlay_menu_yes),
            onClick = {
                onConfirm()
                popBack()
            },
        ),
        TiwiOverlayMenuItem.Button(
            id = "${id}_no",
            label = TextValue.StringResource(R.string.overlay_menu_no),
            onClick = { popBack() },
        ),
    ),
)

private fun hiddenTitlesNestedMenu(
    hiddenTitles: List<MovieItem>,
    onRecommendAgain: (String) -> Unit,
): TiwiOverlayMenuItem.NestedMenu = TiwiOverlayMenuItem.NestedMenu(
    id = "hidden_titles",
    label = TextValue.StringResource(R.string.overlay_menu_hidden_titles),
    value = hiddenTitles.takeIf { it.isNotEmpty() }?.let { TextValue.DynamicString(it.size.toString()) },
    icon = R.drawable.ic_block,
    items = if (hiddenTitles.isEmpty()) {
        listOf(
            TiwiOverlayMenuItem.Header(
                id = "hidden_titles_empty",
                label = TextValue.StringResource(R.string.overlay_menu_hidden_titles_empty),
            ),
        )
    } else {
        hiddenTitles.map { movie ->
            TiwiOverlayMenuItem.Button(
                id = "hidden_${movie.url}",
                label = TextValue.DynamicString(movie.titlePl),
                value = TextValue.StringResource(R.string.overlay_menu_hidden_titles_restore),
                isLoading = false,
                icon = R.drawable.ic_replay,
                onClick = { onRecommendAgain(movie.url) },
            )
        }
    },
)
