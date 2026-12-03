package com.pointlessapps.filman.ui.core

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController

class TvTextFieldKeyboard internal constructor(
    val modifier: Modifier,
    val showKeyboardOnFocus: Boolean,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberTvTextFieldKeyboard(): TvTextFieldKeyboard {
    val keyboardController = LocalSoftwareKeyboardController.current
    val isKeyboardVisible = WindowInsets.isImeVisible
    var keyboardRequested by remember { mutableStateOf(false) }
    var consumeKeyUp by remember { mutableStateOf(false) }

    val modifier =
        Modifier
            .onFocusChanged {
                if (!it.isFocused) {
                    keyboardRequested = false
                    consumeKeyUp = false
                }
            }
            .onPreviewKeyEvent { event ->
                val isSelectKey =
                    event.key == Key.DirectionCenter ||
                            event.key == Key.Enter ||
                            event.key == Key.NumPadEnter
                when {
                    !isSelectKey -> false
                    event.type == KeyEventType.KeyUp && consumeKeyUp -> {
                        consumeKeyUp = false
                        true
                    }

                    event.type == KeyEventType.KeyDown && consumeKeyUp -> true
                    event.type == KeyEventType.KeyDown && !isKeyboardVisible -> {
                        consumeKeyUp = true
                        if (keyboardRequested) {
                            keyboardController?.show()
                        } else {
                            keyboardRequested = true
                        }
                        true
                    }

                    else -> false
                }
            }

    return TvTextFieldKeyboard(modifier, keyboardRequested)
}
