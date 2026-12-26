// SPDX-License-Identifier: GPL-3.0-or-later
package org.barqos.connect.ui

import android.view.MotionEvent
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import org.barqos.connect.device.MouseButton

/** What the fingers on the touchpad mean. */
interface TouchpadActions {
    fun move(dx: Float, dy: Float)
    fun scroll(dx: Float, dy: Float)
    fun click(button: MouseButton)
    fun grab()
    fun drop()
}

/**
 * A laptop's touchpad: one finger moves, a tap clicks, two fingers scroll, a tap with two is the right button and with
 * three the middle one, and a tap followed at once by a slide drags. [slop] is how far a finger may wander in a tap;
 * [density] makes the speed the same on every phone.
 */
class TouchpadGestures(private val slop: Float, private val density: Float, private val actions: TouchpadActions) {
    private var lastX = 0f
    private var lastY = 0f
    private var travel = 0f
    private var fingers = 0
    private var downAt = 0L
    private var tappedAt = NEVER
    private var isDragging = false

    fun onTouch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> onFirstFinger(event)
            MotionEvent.ACTION_POINTER_DOWN -> {
                fingers = maxOf(fingers, event.pointerCount)
                anchor(event, without = -1)
            }
            MotionEvent.ACTION_POINTER_UP -> anchor(event, without = event.actionIndex)
            MotionEvent.ACTION_MOVE -> onSlide(event)
            MotionEvent.ACTION_UP -> onLastFinger(event)
            MotionEvent.ACTION_CANCEL -> endDrag()
        }
    }

    private fun onFirstFinger(event: MotionEvent) {
        fingers = 1
        travel = 0f
        downAt = event.eventTime
        anchor(event, without = -1)
    }

    private fun onSlide(event: MotionEvent) {
        val (x, y) = middle(event, without = -1)
        val dx = x - lastX
        val dy = y - lastY
        lastX = x
        lastY = y
        travel += hypot(dx, dy)
        if (travel < slop) return
        if (event.pointerCount >= 2) {
            actions.scroll(dx / density * SCROLL_SPEED, dy / density * SCROLL_SPEED)
            return
        }
        if (fingers > 1) return // the last finger of a scroll leaves the pointer where it is
        if (!isDragging && downAt - tappedAt < DRAG_AFTER_TAP_MS) {
            isDragging = true
            actions.grab()
        }
        val gain = gain(hypot(dx, dy) / density)
        actions.move(dx / density * gain, dy / density * gain)
    }

    private fun onLastFinger(event: MotionEvent) {
        val isTap = travel < slop && event.eventTime - downAt < TAP_MS
        if (isDragging) {
            endDrag()
        } else if (isTap) {
            actions.click(BUTTONS[fingers.coerceIn(1, 3) - 1])
            tappedAt = if (fingers == 1) event.eventTime else NEVER
        }
    }

    private fun endDrag() {
        if (isDragging) actions.drop()
        isDragging = false
        tappedAt = NEVER
    }

    /** A finger more or less moves the middle of them all: that jump is no movement. */
    private fun anchor(event: MotionEvent, without: Int) {
        val (x, y) = middle(event, without)
        lastX = x
        lastY = y
    }

    private fun middle(event: MotionEvent, without: Int): Pair<Float, Float> {
        val down = (0 until event.pointerCount).filter { it != without }
        return down.map(event::getX).average().toFloat() to down.map(event::getY).average().toFloat()
    }

    companion object {
        private const val TAP_MS = 220L
        private const val DRAG_AFTER_TAP_MS = 250L
        private const val SCROLL_SPEED = 1.6f
        private const val NEVER = Long.MIN_VALUE / 2
        private val BUTTONS = listOf(MouseButton.LEFT, MouseButton.RIGHT, MouseButton.MIDDLE)

        /** Slow movements stay precise, quick ones cross the screen. [speed] is in dp per event. */
        fun gain(speed: Float): Float = (1.2f + (abs(speed) / 6f).pow(1.2f)).coerceAtMost(5f)
    }
}
