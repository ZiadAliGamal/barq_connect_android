// SPDX-License-Identifier: GPL-3.0-or-later
package org.barqos.connect.ui

import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import org.barqos.connect.device.SpecialKey
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** What the computer ends up with must be what the phone's keyboard shows. */
@RunWith(RobolectricTestRunner::class)
class KeyboardTest {
    private val typed = StringBuilder()
    private val view = RemoteKeyboardView(RuntimeEnvironment.getApplication(), null).apply {
        onText = { typed.append(it) }
        onKey = { key ->
            when (key) {
                SpecialKey.BACKSPACE -> typed.setLength(typed.length - 1)
                SpecialKey.ENTER -> typed.append('\n')
                else -> error("$key")
            }
        }
    }
    private val connection = view.onCreateInputConnection(EditorInfo())

    @Test
    fun `an Arabic word that grows letter by letter arrives once`() {
        for (word in listOf("م", "مر", "مرح", "مرحب", "مرحبا")) connection.setComposingText(word, 1)
        connection.commitText("مرحبا", 1)
        connection.commitText(" ", 1)
        assertEquals("مرحبا ", typed.toString())
    }

    @Test
    fun `a corrected word replaces the first one`() {
        connection.setComposingText("teh", 1)
        connection.commitText("the", 1)
        connection.commitText("\n", 1)
        connection.commitText("ok", 1)
        assertEquals("the\nok", typed.toString())
    }

    @Test
    fun `backspace works for keyboards that delete text and for those that press the key`() {
        connection.commitText("abc", 1)
        connection.deleteSurroundingText(1, 0)
        connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
        connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
        assertEquals("a", typed.toString())
    }
}
