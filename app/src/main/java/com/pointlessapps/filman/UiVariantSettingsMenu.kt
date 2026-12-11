package com.pointlessapps.filman

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.stringResource
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem
import com.pointlessapps.filman.ui.core.TextValue

/** Advanced setting choosing the Compose or the XML implementation of the Home and Details screens. */
@Composable
@ReadOnlyComposable
internal fun MutableList<TiwiOverlayMenuItem>.buildUiVariantSettings(
    useXml: Boolean,
    onSelected: (Boolean) -> Unit,
) {
    add(
        TiwiOverlayMenuItem.NestedMenu(
            id = "ui_variant",
            label = TextValue.StringResource(R.string.overlay_menu_ui_variant),
            value = stringResource(
                if (useXml) R.string.overlay_menu_ui_variant_xml else R.string.overlay_menu_ui_variant_compose,
            ),
            items = listOf(
                TiwiOverlayMenuItem.Header(
                    id = "header_ui_variant",
                    label = TextValue.StringResource(R.string.overlay_menu_ui_variant_description),
                ),
                TiwiOverlayMenuItem.Option(
                    id = "ui_variant_compose",
                    label = TextValue.StringResource(R.string.overlay_menu_ui_variant_compose),
                    isSelected = !useXml,
                    onClick = { onSelected(false) },
                ),
                TiwiOverlayMenuItem.Option(
                    id = "ui_variant_xml",
                    label = TextValue.StringResource(R.string.overlay_menu_ui_variant_xml),
                    isSelected = useXml,
                    onClick = { onSelected(true) },
                ),
            ),
        ),
    )
}
