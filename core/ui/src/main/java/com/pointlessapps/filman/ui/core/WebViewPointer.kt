package com.pointlessapps.filman.ui.core

import android.os.SystemClock
import android.view.MotionEvent
import android.webkit.WebView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme

/** Lets a viewer with only a remote click on [webView]: the arrows move a pointer, OK taps where it stands. */
@Composable
fun WebViewPointer(webView: WebView, modifier: Modifier = Modifier) {
    val focusRequester = remember { FocusRequester() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var moved by remember { mutableStateOf<Offset?>(null) }
    val position = moved ?: Offset(size.width / 2f, size.height / 2f)
    val step = with(LocalDensity.current) { 25.dp.toPx() }
    val color = MaterialTheme.colorScheme.primary
    val borderColor = MaterialTheme.colorScheme.surfaceVariant

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { size = it }
            .onPreviewKeyEvent { event ->
                val direction = when (event.key) {
                    Key.DirectionLeft -> Offset(-step, 0f)
                    Key.DirectionRight -> Offset(step, 0f)
                    Key.DirectionUp -> Offset(0f, -step)
                    Key.DirectionDown -> Offset(0f, step)
                    Key.DirectionCenter, Key.Enter -> Offset.Zero
                    else -> return@onPreviewKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) {
                    if (direction != Offset.Zero) {
                        moved = Offset(
                            (position.x + direction.x).coerceIn(0f, size.width.toFloat()),
                            (position.y + direction.y).coerceIn(0f, size.height.toFloat()),
                        )
                    } else if (event.nativeKeyEvent.repeatCount == 0) {
                        webView.tap(position)
                    }
                }
                true
            }
            .focusRequester(focusRequester)
            .focusable(),
    ) {
        drawCircle(color = borderColor, radius = 9.dp.toPx(), center = position)
        drawCircle(color = color, radius = 8.dp.toPx(), center = position)
    }
}

private fun WebView.tap(position: Offset) {
    val downTime = SystemClock.uptimeMillis()
    for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, position.x, position.y, 0)
        dispatchTouchEvent(event)
        event.recycle()
    }
}
