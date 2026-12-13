package com.pointlessapps.filman.ui.components

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.ui.core.TextValue

interface TiwiOverlayClickScope {
    fun popBack()
}

typealias FilmanOverlayClickScope = TiwiOverlayClickScope

@Composable
internal fun rememberTiwiOverlayClickScope(onPopBack: () -> Unit): TiwiOverlayClickScope =
    remember {
        object : TiwiOverlayClickScope {
            override fun popBack() = onPopBack()
        }
    }

@Composable
internal fun rememberFilmanOverlayClickScope(onPopBack: () -> Unit): TiwiOverlayClickScope =
    rememberTiwiOverlayClickScope(onPopBack)

internal fun defaultItemId(prefix: String, label: TextValue, value: TextValue? = null): String {
    val labelPart = when (label) {
        is TextValue.StringResource -> "r_${label.resId}"
        is TextValue.PluralResource -> "p_${label.resId}_${label.count}"
        is TextValue.DynamicString -> "s_${label.value}"
    }
    val valuePart = when (value) {
        is TextValue.StringResource -> "_vr_${value.resId}"
        is TextValue.PluralResource -> "_vp_${value.resId}_${value.count}"
        is TextValue.DynamicString -> "_vs_${value.value}"
        null -> ""
    }
    return "${prefix}_${labelPart}$valuePart"
}

@Immutable
sealed class TiwiOverlayMenuItem {
    abstract val id: String
    abstract val label: TextValue

    data class Header(
        override val id: String,
        override val label: TextValue,
    ) : TiwiOverlayMenuItem() {
        constructor(label: TextValue) : this(defaultItemId("hdr", label), label)
    }

    data class Footer(
        override val id: String,
        override val label: TextValue,
    ) : TiwiOverlayMenuItem() {
        constructor(label: TextValue) : this(defaultItemId("ftr", label), label)
    }

    data class Button(
        override val id: String,
        override val label: TextValue,
        val value: TextValue? = null,
        val isLoading: Boolean = false,
        @DrawableRes val icon: Int? = null,
        val onClick: TiwiOverlayClickScope.() -> Unit,
    ) : TiwiOverlayMenuItem() {
        constructor(
            label: TextValue,
            value: TextValue? = null,
            isLoading: Boolean = false,
            @DrawableRes icon: Int? = null,
            onClick: TiwiOverlayClickScope.() -> Unit,
        ) : this(defaultItemId("btn", label, value), label, value, isLoading, icon, onClick)

        constructor(
            id: String,
            label: TextValue,
            value: String,
            isLoading: Boolean = false,
            @DrawableRes icon: Int? = null,
            onClick: TiwiOverlayClickScope.() -> Unit,
        ) : this(id, label, TextValue.DynamicString(value), isLoading, icon, onClick)

        constructor(
            label: TextValue,
            value: String,
            isLoading: Boolean = false,
            @DrawableRes icon: Int? = null,
            onClick: TiwiOverlayClickScope.() -> Unit,
        ) : this(
            defaultItemId("btn", label, TextValue.DynamicString(value)),
            label,
            TextValue.DynamicString(value),
            isLoading,
            icon,
            onClick,
        )
    }

    data class Option(
        override val id: String,
        override val label: TextValue,
        val value: TextValue? = null,
        val isSelected: Boolean,
        val onClick: () -> Unit,
        /** Optional icon button shown after the row, reachable by moving right. */
        val trailingAction: OptionAction? = null,
    ) : TiwiOverlayMenuItem() {
        constructor(
            label: TextValue,
            value: TextValue? = null,
            isSelected: Boolean,
            onClick: () -> Unit,
        ) : this(defaultItemId("opt", label, value), label, value, isSelected, onClick)

        constructor(
            id: String,
            label: TextValue,
            value: String,
            isSelected: Boolean,
            onClick: () -> Unit,
        ) : this(id, label, TextValue.DynamicString(value), isSelected, onClick)

        constructor(
            label: TextValue,
            value: String,
            isSelected: Boolean,
            onClick: () -> Unit,
        ) : this(
            defaultItemId("opt", label, TextValue.DynamicString(value)),
            label,
            TextValue.DynamicString(value),
            isSelected,
            onClick,
        )
    }

    data class NestedMenu(
        override val id: String,
        override val label: TextValue,
        val value: TextValue? = null,
        @DrawableRes val icon: Int? = null,
        val items: List<TiwiOverlayMenuItem>,
    ) : TiwiOverlayMenuItem() {
        constructor(
            label: TextValue,
            value: TextValue? = null,
            @DrawableRes icon: Int? = null,
            items: List<TiwiOverlayMenuItem>,
        ) : this(defaultItemId("menu", label, value), label, value, icon, items)

        constructor(
            id: String,
            label: TextValue,
            value: String,
            @DrawableRes icon: Int? = null,
            items: List<TiwiOverlayMenuItem>,
        ) : this(id, label, TextValue.DynamicString(value), icon, items)

        constructor(
            label: TextValue,
            value: String,
            @DrawableRes icon: Int? = null,
            items: List<TiwiOverlayMenuItem>,
        ) : this(
            defaultItemId("menu", label, TextValue.DynamicString(value)),
            label,
            TextValue.DynamicString(value),
            icon,
            items,
        )
    }

    data class ReorderableOption(
        override val id: String,
        override val label: TextValue,
        val value: TextValue? = null,
        val trailingButtons: List<TrailingButton> = emptyList(),
        val onMoveUp: (() -> Unit)? = null,
        val onMoveDown: (() -> Unit)? = null,
    ) : TiwiOverlayMenuItem() {
        constructor(
            label: TextValue,
            value: TextValue? = null,
            trailingButtons: List<TrailingButton> = emptyList(),
            onMoveUp: (() -> Unit)? = null,
            onMoveDown: (() -> Unit)? = null,
        ) : this(
            defaultItemId("reorder", label, value),
            label,
            value,
            trailingButtons,
            onMoveUp,
            onMoveDown,
        )

        constructor(
            id: String,
            label: TextValue,
            value: String,
            trailingButtons: List<TrailingButton> = emptyList(),
            onMoveUp: (() -> Unit)? = null,
            onMoveDown: (() -> Unit)? = null,
        ) : this(id, label, TextValue.DynamicString(value), trailingButtons, onMoveUp, onMoveDown)

        constructor(
            label: TextValue,
            value: String,
            trailingButtons: List<TrailingButton> = emptyList(),
            onMoveUp: (() -> Unit)? = null,
            onMoveDown: (() -> Unit)? = null,
        ) : this(
            defaultItemId("reorder", label, TextValue.DynamicString(value)),
            label,
            TextValue.DynamicString(value),
            trailingButtons,
            onMoveUp,
            onMoveDown,
        )

        sealed interface TrailingButton {
            data class Toggle(
                val isEnabled: Boolean,
                val onToggle: () -> Unit,
                val contentDescription: Int? = null,
            ) : TrailingButton

            data class NestedMenu(
                val icon: Int = R.drawable.ic_more_vert,
                val items: List<TiwiOverlayMenuItem>,
                val contentDescription: Int? = null,
            ) : TrailingButton
        }
    }
}

/** An icon button attached to an [TiwiOverlayMenuItem.Option]. Its description is also its tooltip. */
@Immutable
data class OptionAction(
    @DrawableRes val icon: Int,
    @StringRes val contentDescription: Int,
    val onClick: () -> Unit,
)

/** One icon button of the compact quick-action row shown before the full overlay menu. */
@Immutable
data class QuickAction(
    val id: String,
    @DrawableRes val icon: Int,
    val label: TextValue,
    val onClick: () -> Unit,
)

@Immutable
data class OverlayMenuData(
    val title: TextValue,
    val items: List<TiwiOverlayMenuItem>,
    val initialMenuId: String? = null,
    /** When not empty, the menu opens as a compact icon row with a "More" button for [items]. */
    val quickActions: List<QuickAction> = emptyList(),
)

typealias FilmanOverlayMenuItem = TiwiOverlayMenuItem
