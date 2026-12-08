package com.pointlessapps.filman.ui.core

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * App-wide entry point for short confirmations. The host in `MainActivity` collects [messages]
 * and shows each one with `TiwiToast`, so ViewModels can post a toast without owning screen UI.
 */
object AppToaster {
    private val _messages = MutableSharedFlow<TextValue>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val messages: SharedFlow<TextValue> = _messages.asSharedFlow()

    fun show(message: TextValue) {
        _messages.tryEmit(message)
    }

    fun show(resId: Int, vararg args: Any) {
        show(TextValue.StringResource(resId, *args))
    }
}
