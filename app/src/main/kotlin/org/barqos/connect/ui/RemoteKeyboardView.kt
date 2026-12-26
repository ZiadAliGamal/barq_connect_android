// SPDX-License-Identifier: GPL-3.0-or-later
package org.barqos.connect.ui

import android.content.Context
import android.text.InputType
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import org.barqos.connect.device.SpecialKey

/** Takes what the phone's keyboard types and hands it on. It shows nothing and keeps nothing. */
class RemoteKeyboardView(context: Context, attributes: AttributeSet?) : View(context, attributes) {
    var onText: (String) -> Unit = {}
    var onKey: (SpecialKey) -> Unit = {}

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun open() {
        requestFocus()
        context.getSystemService(InputMethodManager::class.java).showSoftInput(this, 0)
    }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(info: EditorInfo): InputConnection {
        info.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        info.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_ACTION_NONE
        return Connection()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val key = KEYS[keyCode]
        val text = event.unicodeChar.takeIf { it != 0 }?.let { String(Character.toChars(it)) }
        when {
            key != null -> onKey(key)
            text != null -> onText(text)
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    /**
     * Some keyboards, Arabic ones among them, keep changing a word until it is finished. The computer already has what
     * was typed before, so each change is sent as the letters to take back and the letters to add.
     */
    inner class Connection : BaseInputConnection(this, false) {
        private var word = ""

        override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
            replaceWord(text.toString())
            return true
        }

        override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
            replaceWord(text.toString())
            word = ""
            return true
        }

        override fun finishComposingText(): Boolean {
            word = ""
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            repeat(beforeLength) { onKey(SpecialKey.BACKSPACE) }
            repeat(afterLength) { onKey(SpecialKey.DELETE) }
            return true
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (event.action == KeyEvent.ACTION_DOWN) onKeyDown(event.keyCode, event)
            return true
        }

        private fun replaceWord(next: String) {
            val kept = word.commonPrefixWith(next)
            val gone = word.substring(kept.length)
            repeat(gone.codePointCount(0, gone.length)) { onKey(SpecialKey.BACKSPACE) }
            next.substring(kept.length).split('\n').forEachIndexed { line, part ->
                if (line > 0) onKey(SpecialKey.ENTER)
                if (part.isNotEmpty()) onText(part)
            }
            word = next
        }
    }

    private companion object {
        val KEYS = mapOf(
            KeyEvent.KEYCODE_DEL to SpecialKey.BACKSPACE,
            KeyEvent.KEYCODE_FORWARD_DEL to SpecialKey.DELETE,
            KeyEvent.KEYCODE_ENTER to SpecialKey.ENTER,
            KeyEvent.KEYCODE_TAB to SpecialKey.TAB,
            KeyEvent.KEYCODE_ESCAPE to SpecialKey.ESCAPE,
            KeyEvent.KEYCODE_DPAD_LEFT to SpecialKey.LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT to SpecialKey.RIGHT,
            KeyEvent.KEYCODE_DPAD_UP to SpecialKey.UP,
            KeyEvent.KEYCODE_DPAD_DOWN to SpecialKey.DOWN,
        )
    }
}
