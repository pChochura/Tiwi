package com.pointlessapps.filman

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.stringResource
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem
import com.pointlessapps.filman.ui.core.TextValue

@Composable
@ReadOnlyComposable
internal fun MutableList<TiwiOverlayMenuItem>.buildDetailsTrailerSettings(
    isEnabled: Boolean,
    onToggled: (Boolean) -> Unit,
) {
    add(
        TiwiOverlayMenuItem.NestedMenu(
            id = "details_trailer_autoplay",
            label = TextValue.StringResource(R.string.details_trailer_autoplay),
            value = stringResource(
                if (isEnabled) R.string.common_enabled_true else R.string.common_enabled_false,
            ),
            items = listOf(
                TiwiOverlayMenuItem.Header(
                    id = "header_details_trailer_autoplay",
                    label = TextValue.StringResource(R.string.details_trailer_autoplay_description),
                ),
                TiwiOverlayMenuItem.Option(
                    id = "details_trailer_autoplay_true",
                    label = TextValue.StringResource(R.string.common_enabled_true),
                    isSelected = isEnabled,
                    onClick = { onToggled(true) },
                ),
                TiwiOverlayMenuItem.Option(
                    id = "details_trailer_autoplay_false",
                    label = TextValue.StringResource(R.string.common_enabled_false),
                    isSelected = !isEnabled,
                    onClick = { onToggled(false) },
                ),
            ),
        ),
    )
}
