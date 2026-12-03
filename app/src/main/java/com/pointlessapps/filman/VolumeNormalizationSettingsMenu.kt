package com.pointlessapps.filman

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.stringResource
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem
import com.pointlessapps.filman.ui.core.TextValue

@Composable
@ReadOnlyComposable
internal fun MutableList<TiwiOverlayMenuItem>.buildVolumeNormalizationSettings(
    isEnabled: Boolean,
    onToggled: (Boolean) -> Unit,
) {
    add(
        TiwiOverlayMenuItem.NestedMenu(
            id = "volume_normalization",
            label = TextValue.StringResource(R.string.player_volume_normalization),
            value = stringResource(
                if (isEnabled) R.string.common_enabled_true else R.string.common_enabled_false,
            ),
            items = listOf(
                TiwiOverlayMenuItem.Header(
                    id = "header_volume_normalization",
                    label = TextValue.StringResource(R.string.player_volume_normalization_description),
                ),
                TiwiOverlayMenuItem.Option(
                    id = "volume_normalization_true",
                    label = TextValue.StringResource(R.string.common_enabled_true),
                    isSelected = isEnabled,
                    onClick = { onToggled(true) },
                ),
                TiwiOverlayMenuItem.Option(
                    id = "volume_normalization_false",
                    label = TextValue.StringResource(R.string.common_enabled_false),
                    isSelected = !isEnabled,
                    onClick = { onToggled(false) },
                ),
            ),
        ),
    )
}
