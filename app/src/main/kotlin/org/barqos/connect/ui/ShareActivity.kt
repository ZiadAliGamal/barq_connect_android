// SPDX-License-Identifier: GPL-3.0-or-later
package org.barqos.connect.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import org.barqos.connect.LinkService
import org.barqos.connect.R
import org.barqos.connect.connect
import org.barqos.connect.device.Pc

/** The target of "Share": asks which computer when there are several, sends, and goes away. */
class ShareActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LinkService.start(this)
        val pcs = connect.registry.pcs.value.filter { it.isPaired && it.isConnected }
        when (pcs.size) {
            0 -> end(getString(R.string.share_no_pc))
            1 -> send(pcs.single())
            else -> MaterialAlertDialogBuilder(this)
                .setTitle(R.string.share_label)
                .setItems(pcs.map(Pc::name).toTypedArray()) { _, index -> send(pcs[index]) }
                .setOnCancelListener { finish() }
                .show()
        }
    }

    private fun send(pc: Pc) {
        val uris = sharedFiles(intent)
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        lifecycleScope.launch {
            val files = if (uris.isEmpty()) null else openFiles(applicationContext, uris)
            val isOnItsWay = when {
                files != null -> {
                    sendFiles(applicationContext, pc, files)
                    true
                }
                uris.isEmpty() && text != null -> connect.control.shareText(pc.id, text)
                else -> false
            }
            end(getString(if (isOnItsWay) R.string.share_sending else R.string.share_failed, pc.name))
        }
    }

    private fun end(message: String) {
        Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun sharedFiles(intent: Intent): List<Uri> =
        if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        }
}
