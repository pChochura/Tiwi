package com.pointlessapps.filman

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.stringResource
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem
import com.pointlessapps.filman.ui.core.TextValue

@Composable
@ReadOnlyComposable
internal fun MutableList<TiwiOverlayMenuItem>.buildDiagnosticsSettings(
    isEnabled: Boolean,
    onToggled: (Boolean) -> Unit,
) {
    add(
        TiwiOverlayMenuItem.NestedMenu(
            id = "diagnostics",
            label = TextValue.StringResource(R.string.diagnostics),
            value = stringResource(
                if (isEnabled) R.string.common_enabled_true else R.string.common_enabled_false,
            ),
            items = listOf(
                TiwiOverlayMenuItem.Header(
                    id = "header_diagnostics",
                    label = TextValue.StringResource(R.string.diagnostics_description),
                ),
                TiwiOverlayMenuItem.Option(
                    id = "diagnostics_true",
                    label = TextValue.StringResource(R.string.common_enabled_true),
                    isSelected = isEnabled,
                    onClick = { onToggled(true) },
                ),
                TiwiOverlayMenuItem.Option(
                    id = "diagnostics_false",
                    label = TextValue.StringResource(R.string.common_enabled_false),
                    isSelected = !isEnabled,
                    onClick = { onToggled(false) },
                ),
            ),
        ),
    )
}
