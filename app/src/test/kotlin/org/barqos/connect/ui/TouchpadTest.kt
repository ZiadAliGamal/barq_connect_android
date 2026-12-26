// SPDX-License-Identifier: GPL-3.0-or-later
package org.barqos.connect.ui

import android.view.MotionEvent
import org.barqos.connect.device.MouseButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TouchpadTest {
    private val seen = mutableListOf<String>()
    private var movedX = 0f
    private val pad = TouchpadGestures(slop = 10f, density = 1f, actions = object : TouchpadActions {
        override fun move(dx: Float, dy: Float) {
            movedX += dx
            if (seen.lastOrNull() != "move") seen += "move"
        }

        override fun scroll(dx: Float, dy: Float) {
            if (seen.lastOrNull() != "scroll") seen += "scroll"
        }

        override fun click(button: MouseButton) {
            seen += button.name
        }

        override fun grab() {
            seen += "grab"
        }

        override fun drop() {
            seen += "drop"
        }
    })

    private fun touch(action: Int, time: Long, vararg fingers: Pair<Float, Float>) {
        val properties = Array(fingers.size) { MotionEvent.PointerProperties().apply { id = it } }
        val places = Array(fingers.size) { i -> MotionEvent.PointerCoords().apply { x = fingers[i].first; y = fingers[i].second } }
        val event = MotionEvent.obtain(0, time, action, fingers.size, properties, places, 0, 0, 1f, 1f, 0, 0, 0, 0)
        pad.onTouch(event)
        event.recycle()
    }

    private fun secondFinger(action: Int) = action or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)

    private fun tap(time: Long) {
        touch(MotionEvent.ACTION_DOWN, time, 50f to 50f)
        touch(MotionEvent.ACTION_UP, time + 60, 51f to 50f)
    }

    @Test
    fun `a slide moves and does not click`() {
        touch(MotionEvent.ACTION_DOWN, 1000, 50f to 50f)
        for (i in 1..10) touch(MotionEvent.ACTION_MOVE, 1000L + i * 10, 50f + i * 8 to 50f)
        touch(MotionEvent.ACTION_UP, 1110, 130f to 50f)
        assertEquals(listOf("move"), seen)
        assertTrue(movedX > 60)
    }

    @Test
    fun `a tap clicks and a tap with two fingers is the right button`() {
        tap(1000)
        touch(MotionEvent.ACTION_DOWN, 3000, 50f to 50f)
        touch(secondFinger(MotionEvent.ACTION_POINTER_DOWN), 3020, 50f to 50f, 150f to 50f)
        touch(secondFinger(MotionEvent.ACTION_POINTER_UP), 3080, 50f to 50f, 150f to 50f)
        touch(MotionEvent.ACTION_UP, 3090, 50f to 50f)
        assertEquals(listOf("LEFT", "RIGHT"), seen)
    }

    @Test
    fun `a tap and a slide at once drags until the finger leaves`() {
        tap(1000)
        touch(MotionEvent.ACTION_DOWN, 1150, 50f to 50f)
        for (i in 1..5) touch(MotionEvent.ACTION_MOVE, 1150L + i * 10, 50f + i * 8 to 50f)
        touch(MotionEvent.ACTION_UP, 1300, 90f to 50f)
        assertEquals(listOf("LEFT", "grab", "move", "drop"), seen)
    }

    @Test
    fun `two fingers scroll and the last one to leave moves nothing`() {
        touch(MotionEvent.ACTION_DOWN, 1000, 50f to 50f)
        touch(secondFinger(MotionEvent.ACTION_POINTER_DOWN), 1010, 50f to 50f, 150f to 50f)
        for (i in 1..5) touch(MotionEvent.ACTION_MOVE, 1010L + i * 10, 50f to 50f + i * 8, 150f to 50f + i * 8)
        touch(secondFinger(MotionEvent.ACTION_POINTER_UP), 1070, 50f to 90f, 150f to 90f)
        touch(MotionEvent.ACTION_MOVE, 1080, 80f to 90f)
        touch(MotionEvent.ACTION_UP, 1090, 80f to 90f)
        assertEquals(listOf("scroll"), seen)
        assertEquals(0f, movedX)
    }
}
