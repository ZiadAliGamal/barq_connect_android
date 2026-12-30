// SPDX-License-Identifier: GPL-3.0-or-later
package org.barqos.connect.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewConfiguration
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.appcompat.widget.Toolbar
import androidx.core.view.WindowCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.barqos.connect.R
import org.barqos.connect.connect
import org.barqos.connect.device.MediaAction
import org.barqos.connect.device.Modifiers
import org.barqos.connect.device.MouseButton
import org.barqos.connect.device.Pc
import org.barqos.connect.device.SpecialKey

/** The phone as the computer's touchpad, keyboard and media remote. */
class RemoteActivity : Window() {
    private val pcId by lazy { intent.getStringExtra(EXTRA_PC).orEmpty() }
    private val control by lazy { connect.control }
    private lateinit var keyboard: RemoteKeyboardView
    private lateinit var modifierKeys: Map<TextView, (Modifiers) -> Modifiers>
    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), ::send)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.enableEdgeToEdge(window)
        setContentView(R.layout.activity_remote)
        padForSystemBars(findViewById(R.id.root))
        findViewById<Toolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }
        setUpTouchpad()
        setUpKeyboard()
        setUpMedia()
        setUpActions()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                connect.registry.pcs.map { pcs -> pcs.find { it.id == pcId } }.distinctUntilChanged().collect(::show)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility") // the two buttons below it do the same for TalkBack
    private fun setUpTouchpad() {
        val pad = findViewById<View>(R.id.touchpad)
        val gestures = TouchpadGestures(
            slop = ViewConfiguration.get(this).scaledTouchSlop.toFloat(),
            density = resources.displayMetrics.density,
            actions = object : TouchpadActions {
                override fun move(dx: Float, dy: Float) {
                    control.move(pcId, dx, dy)
                }

                override fun scroll(dx: Float, dy: Float) {
                    control.scroll(pcId, dx, dy)
                }

                override fun click(button: MouseButton) = clickButton(pad, button)

                override fun grab() {
                    pad.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    control.grab(pcId)
                }

                override fun drop() {
                    control.drop(pcId)
                }
            },
        )
        pad.setOnTouchListener { _, event ->
            gestures.onTouch(event)
            true
        }
        findViewById<View>(R.id.left_button).setOnClickListener { clickButton(it, MouseButton.LEFT) }
        findViewById<View>(R.id.right_button).setOnClickListener { clickButton(it, MouseButton.RIGHT) }
    }

    private fun clickButton(view: View, button: MouseButton) {
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        control.click(pcId, button)
    }

    private fun setUpKeyboard() {
        keyboard = findViewById(R.id.keyboard)
        keyboard.onText = { control.type(pcId, it, takeModifiers()) }
        keyboard.onKey = { control.press(pcId, it, takeModifiers()) }
        findViewById<View>(R.id.keyboard_button).setOnClickListener { keyboard.open() }

        val row = findViewById<LinearLayout>(R.id.keys)
        modifierKeys = MODIFIER_KEYS.associate { (label, hold) ->
            val key = addKey(row, label)
            key.setOnClickListener { key.isActivated = !key.isActivated }
            if (label == R.string.key_win) setUpWinKey(key)
            key to hold
        }
        for ((label, key) in PLAIN_KEYS) {
            addKey(row, label).setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                control.press(pcId, key, takeModifiers())
            }
        }
    }

    /** By itself the Windows key opens the start menu, so a tap presses it. Held down, it waits for the next key like the others. */
    private fun setUpWinKey(key: TextView) {
        key.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            if (key.isActivated) key.isActivated = false else control.pressWin(pcId)
        }
        key.setOnLongClickListener {
            key.isActivated = true
            say(R.string.win_held)
            true
        }
    }

    private fun addKey(row: LinearLayout, @StringRes label: Int): TextView {
        val key = layoutInflater.inflate(R.layout.item_key, row, false) as TextView
        key.setText(label)
        row.addView(key)
        return key
    }

    /** Ctrl, Alt, Shift and Win hold for the next key only, as on a phone's keyboard. */
    private fun takeModifiers(): Modifiers {
        val held = modifierKeys.filterKeys(View::isActivated)
        held.keys.forEach { it.isActivated = false }
        return held.values.fold(Modifiers()) { all, hold -> hold(all) }
    }

    private fun setUpMedia() {
        findViewById<View>(R.id.previous_button).setOnClickListener { control.media(pcId, MediaAction.PREVIOUS) }
        findViewById<View>(R.id.play_button).setOnClickListener { control.media(pcId, MediaAction.PLAY_PAUSE) }
        findViewById<View>(R.id.next_button).setOnClickListener { control.media(pcId, MediaAction.NEXT) }
    }

    private fun setUpActions() {
        findViewById<View>(R.id.screen_button).setOnClickListener { openScreen() }
        findViewById<View>(R.id.file_button).setOnClickListener { pickFiles.launch(arrayOf("*/*")) }
        findViewById<View>(R.id.clipboard_button).setOnClickListener { sendClipboard() }
        findViewById<View>(R.id.ring_button).setOnClickListener {
            say(if (control.ring(pcId)) R.string.ringing else R.string.not_connected)
        }
    }

    private fun sendClipboard() {
        val clip = getSystemService(ClipboardManager::class.java).primaryClip
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        when {
            text.isNullOrEmpty() -> say(R.string.clipboard_empty)
            control.copyTo(pcId, text) -> say(R.string.clipboard_sent)
            else -> say(R.string.not_connected)
        }
    }

    private fun send(uris: List<Uri>) {
        val pc = connect.registry.find(pcId) ?: return
        if (uris.isEmpty()) return
        lifecycleScope.launch {
            val files = openFiles(applicationContext, uris) ?: return@launch say(R.string.files_unreadable)
            say(R.string.files_sending)
            sendFiles(applicationContext, pc, files)
        }
    }

    /** The whole screen, through the remote desktop server that Barq OS has in Settings. */
    private fun openScreen() {
        val pc = connect.registry.find(pcId) ?: return
        val open = screenIntent(this, pc) ?: return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.screen_title)
            .setMessage(R.string.screen_text)
            .setPositiveButton(R.string.open) { _, _ ->
                val isReady = open.`package` != null
                if (!isReady) say(R.string.screen_no_app)
                try {
                    startActivity(if (isReady) open else screenAppIntent)
                } catch (_: ActivityNotFoundException) {
                    say(R.string.screen_no_app)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun show(pc: Pc?) {
        if (pc == null || !pc.isPaired) return finish()
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        toolbar.title = pc.name
        toolbar.subtitle = when {
            !pc.isConnected -> getString(R.string.not_connected)
            pc.battery != null -> getString(R.string.connected_battery, percentText(pc.battery.percent))
            else -> getString(R.string.connected)
        }
        val canControl = pc.isConnected && pc.takesInput && pc.allowsInput != false
        val hint = findViewById<TextView>(R.id.touchpad_hint)
        hint.setText(
            when {
                !pc.isConnected -> R.string.hint_disconnected
                !pc.takesInput -> R.string.hint_unsupported
                pc.allowsInput == false -> R.string.hint_switch_off
                else -> R.string.hint_touchpad
            }
        )
        for (id in listOf(R.id.touchpad, R.id.left_button, R.id.right_button, R.id.keyboard_button)) {
            findViewById<View>(id).isEnabled = canControl
        }
        findViewById<View>(R.id.media).isVisible = pc.player != null
        pc.player?.let { player ->
            findViewById<TextView>(R.id.media_title).text = player.title.ifEmpty { player.name }
            findViewById<TextView>(R.id.media_artist).apply {
                text = player.artist
                isVisible = player.artist.isNotEmpty()
            }
            findViewById<ImageButton>(R.id.play_button).apply {
                setImageResource(if (player.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
                contentDescription = getString(if (player.isPlaying) R.string.pause else R.string.play)
            }
        }
    }

    private fun say(@StringRes text: Int) = Snackbar.make(findViewById(R.id.root), text, Snackbar.LENGTH_SHORT).show()

    companion object {
        private const val EXTRA_PC = "pc"

        fun intent(context: Context, pcId: String) = Intent(context, RemoteActivity::class.java).putExtra(EXTRA_PC, pcId)

        private val MODIFIER_KEYS = listOf<Pair<Int, (Modifiers) -> Modifiers>>(
            R.string.key_ctrl to { it.copy(ctrl = true) },
            R.string.key_alt to { it.copy(alt = true) },
            R.string.key_shift to { it.copy(shift = true) },
            R.string.key_win to { it.copy(win = true) },
        )
        private val PLAIN_KEYS = listOf(
            R.string.key_esc to SpecialKey.ESCAPE,
            R.string.key_tab to SpecialKey.TAB,
            R.string.key_left to SpecialKey.LEFT,
            R.string.key_down to SpecialKey.DOWN,
            R.string.key_up to SpecialKey.UP,
            R.string.key_right to SpecialKey.RIGHT,
            R.string.key_enter to SpecialKey.ENTER,
            R.string.key_delete to SpecialKey.DELETE,
            R.string.key_home to SpecialKey.HOME,
            R.string.key_end to SpecialKey.END,
            R.string.key_page_up to SpecialKey.PAGE_UP,
            R.string.key_page_down to SpecialKey.PAGE_DOWN,
        )
    }
}
