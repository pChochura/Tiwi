package com.pointlessapps.filman.ui.core

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.input.key.KeyInputModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import kotlinx.coroutines.launch

/**
 * Focus/press feedback: scales the content and draws a pulsing border while focused.
 *
 * Implemented as a [Modifier.Node] so an unfocused element holds no animation state, no
 * coroutines and no composition state; animated values are only read in the draw phase.
 */
@Composable
fun Modifier.selectablePulse(
    interactionSource: InteractionSource? = null,
    shape: Shape = MaterialTheme.shapes.medium,
    borderColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    borderWidth: Dp? = 2.dp,
    focusedScale: Float = 1f,
    pressedScale: Float = 0.9f,
    // Pass false while the element is hidden but keeps focus (e.g. player controls over video);
    // an infinite pulse would otherwise force a new frame on every vsync.
    animatePulse: Boolean = true,
): Modifier = this.then(
    SelectablePulseElement(
        interactionSource = interactionSource,
        shape = shape,
        borderColor = borderColor,
        borderWidth = borderWidth,
        focusedScale = focusedScale,
        pressedScale = pressedScale,
        animatePulse = animatePulse,
        animationScale = getComposeAnimationScale(),
    ),
)

private data class SelectablePulseElement(
    val interactionSource: InteractionSource?,
    val shape: Shape,
    val borderColor: Color,
    val borderWidth: Dp?,
    val focusedScale: Float,
    val pressedScale: Float,
    val animatePulse: Boolean,
    val animationScale: Float,
) : ModifierNodeElement<SelectablePulseNode>() {
    override fun create() = SelectablePulseNode(
        interactionSource, shape, borderColor, borderWidth,
        focusedScale, pressedScale, animatePulse, animationScale,
    )

    override fun update(node: SelectablePulseNode) = node.update(
        interactionSource, shape, borderColor, borderWidth,
        focusedScale, pressedScale, animatePulse, animationScale,
    )
}

private class SelectablePulseNode(
    private var interactionSource: InteractionSource?,
    private var shape: Shape,
    private var borderColor: Color,
    private var borderWidth: Dp?,
    private var focusedScale: Float,
    private var pressedScale: Float,
    private var animatePulse: Boolean,
    private var animationScale: Float,
) : Modifier.Node(), FocusEventModifierNode, KeyInputModifierNode, DrawModifierNode {

    private var isFocused = false
    private var isPressed = false

    // Created lazily: cards that are never focused never allocate them.
    private var scaleAnimatable: Animatable<Float, AnimationVector1D>? = null
    private var pulseAnimatable: Animatable<Float, AnimationVector1D>? = null

    private var cachedOutline: Outline? = null
    private var cachedSize = Size.Unspecified
    private var cachedDirection: LayoutDirection? = null
    private var cachedShape: Shape? = null

    private var interactionJob: kotlinx.coroutines.Job? = null
    private val focusInteractions = mutableListOf<Interaction>()
    private val pressInteractions = mutableListOf<PressInteraction.Press>()

    override fun onAttach() {
        observeInteractionSource()
    }

    fun update(
        interactionSource: InteractionSource?,
        shape: Shape,
        borderColor: Color,
        borderWidth: Dp?,
        focusedScale: Float,
        pressedScale: Float,
        animatePulse: Boolean,
        animationScale: Float,
    ) {
        val sourceChanged = this.interactionSource != interactionSource
        this.interactionSource = interactionSource
        this.shape = shape
        this.borderColor = borderColor
        this.borderWidth = borderWidth
        this.focusedScale = focusedScale
        this.pressedScale = pressedScale
        this.animatePulse = animatePulse
        this.animationScale = animationScale
        if (sourceChanged) {
            isFocused = false
            isPressed = false
            focusInteractions.clear()
            pressInteractions.clear()
            interactionJob?.cancel()
            observeInteractionSource()
        }
        updateScale()
        updatePulse()
        invalidateDraw()
    }

    private fun observeInteractionSource() {
        val source = interactionSource ?: return
        interactionJob = coroutineScope.launch {
            source.interactions.collect { interaction ->
                when (interaction) {
                    is FocusInteraction.Focus -> focusInteractions.add(interaction)
                    is FocusInteraction.Unfocus -> focusInteractions.remove(interaction.focus)
                    is PressInteraction.Press -> pressInteractions.add(interaction)
                    is PressInteraction.Release -> pressInteractions.remove(interaction.press)
                    is PressInteraction.Cancel -> pressInteractions.remove(interaction.press)
                }
                setState(
                    focused = focusInteractions.isNotEmpty(),
                    pressed = pressInteractions.isNotEmpty(),
                )
            }
        }
    }

    override fun onFocusEvent(focusState: FocusState) {
        if (interactionSource == null) {
            setState(focused = focusState.isFocused, pressed = isPressed)
        }
    }

    override fun onPreKeyEvent(event: KeyEvent): Boolean {
        if (interactionSource == null) {
            val isActionKey =
                event.key == Key.DirectionCenter ||
                    event.key == Key.Enter ||
                    event.key == Key.NumPadEnter
            if (isActionKey) {
                when (event.type) {
                    KeyEventType.KeyDown -> setState(focused = isFocused, pressed = true)
                    KeyEventType.KeyUp -> setState(focused = isFocused, pressed = false)
                }
            }
        }
        return false
    }

    override fun onKeyEvent(event: KeyEvent): Boolean = false

    private fun setState(focused: Boolean, pressed: Boolean) {
        if (focused == isFocused && pressed == isPressed) return
        val focusChanged = focused != isFocused
        isFocused = focused
        isPressed = pressed
        updateScale()
        if (focusChanged) {
            updatePulse()
            invalidateDraw()
        }
    }

    private fun animationContext() = object : MotionDurationScale {
        override val scaleFactor: Float = animationScale
    }

    private fun updateScale() {
        val target = when {
            isPressed -> pressedScale
            isFocused -> focusedScale
            else -> 1f
        }
        var animatable = scaleAnimatable
        if (animatable == null) {
            if (target == 1f) return
            animatable = Animatable(1f).also { scaleAnimatable = it }
        }
        if (animatable.targetValue == target) return
        coroutineScope.launch(animationContext()) { animatable.animateTo(target, spring()) }
    }

    private fun updatePulse() {
        if (isFocused && animatePulse) {
            val animatable = pulseAnimatable ?: Animatable(1f).also { pulseAnimatable = it }
            val duration = (PULSE_DURATION / animationScale).toInt()
            coroutineScope.launch(animationContext()) {
                animatable.animateTo(
                    targetValue = 2f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(duration),
                        repeatMode = RepeatMode.Reverse,
                    ),
                )
            }
        } else {
            val animatable = pulseAnimatable ?: return
            coroutineScope.launch(animationContext()) {
                animatable.animateTo(1f)
                animatable.stop()
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val scaleValue = scaleAnimatable?.value ?: 1f
        val width = borderWidth
        val drawBorder = isFocused && width != null
        if (scaleValue == 1f && !drawBorder) {
            drawContent()
            return
        }
        scale(scaleValue, scaleValue) {
            this@draw.drawContent()
            if (drawBorder) {
                if (cachedOutline == null || cachedSize != size ||
                    cachedDirection != layoutDirection || cachedShape != shape
                ) {
                    cachedOutline = shape.createOutline(size, layoutDirection, this)
                    cachedSize = size
                    cachedDirection = layoutDirection
                    cachedShape = shape
                }
                drawOutline(
                    outline = cachedOutline!!,
                    color = borderColor,
                    style = Stroke(width = (pulseAnimatable?.value ?: 1f) * width.toPx()),
                )
            }
        }
    }
}

private const val PULSE_DURATION = 800
