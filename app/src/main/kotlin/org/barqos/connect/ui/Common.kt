// SPDX-License-Identifier: GPL-3.0-or-later
package org.barqos.connect.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.view.View
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.text.NumberFormat
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.barqos.connect.Languages
import org.barqos.connect.R
import org.barqos.connect.connect
import org.barqos.connect.device.Pc
import org.barqos.connect.device.PcControl
import org.barqos.connect.device.PcEvent
import org.barqos.connect.link.PayloadListener
import org.barqos.connect.protocol.DeviceType

@DrawableRes
fun Pc.icon() = if (type == DeviceType.LAPTOP) R.drawable.ic_laptop else R.drawable.ic_screen

fun percentText(percent: Int): String = NumberFormat.getPercentInstance().format(percent / 100.0)

/** The words for what went wrong with a pairing; null for events that a notification shows. */
fun PcEvent.message(context: Context): String? = when (this) {
    is PcEvent.PairingRefused -> context.getString(R.string.pairing_refused, pc)
    is PcEvent.PairingTimedOut -> context.getString(R.string.pairing_timed_out, pc)
    is PcEvent.ClocksDiffer -> context.getString(R.string.pairing_clocks, pc)
    is PcEvent.Unpaired -> context.getString(R.string.pairing_ended, pc)
    is PcEvent.Text -> context.getString(R.string.event_text, pc)
    else -> null
}

/** Keeps [view]'s content clear of the system bars, the camera and the keyboard. */
fun padForSystemBars(view: View) {
    ViewCompat.setOnApplyWindowInsetsListener(view) { padded, insets ->
        val bars = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime()
        )
        padded.updatePadding(bars.left, bars.top, bars.right, bars.bottom)
        insets
    }
}

/** A file of the phone, already open: the right to read what another app shared ends with the window that got it. */
class OpenFile(val name: String, val size: Long, val stream: InputStream)

/** Opens every file, or none: null when one of them can't be read. */
suspend fun openFiles(context: Context, uris: List<Uri>): List<OpenFile>? = withContext(Dispatchers.IO) {
    val files = mutableListOf<OpenFile>()
    try {
        for (uri in uris) {
            val (name, size) = describe(context, uri)
            files += OpenFile(name, size, context.contentResolver.openInputStream(uri) ?: throw IOException("$uri is gone"))
        }
        files
    } catch (_: Exception) { // whatever the other app's provider throws
        files.forEach { it.stream.close() }
        null
    }
}

/** Sends the files one after the other. True once the computer has them all. */
suspend fun PcControl.deliver(pcId: String, files: List<OpenFile>): Boolean =
    files.map { file -> file.stream.use { deliver(pcId, file) } }.all { it }

private suspend fun PcControl.deliver(pcId: String, file: OpenFile): Boolean = suspendCancellableCoroutine { waiting ->
    val listener = object : PayloadListener {
        override fun onFinished() = waiting.resume(true)
        override fun onFailed(error: Throwable) = waiting.resume(false)
    }
    if (!shareFile(pcId, file.name, file.size, listener) { file.stream }) waiting.resume(false)
}

/** Sends in the background, also after the window is gone, and says how it went. */
fun sendFiles(context: Context, pc: Pc, files: List<OpenFile>) {
    val app = context.connect
    app.scope.launch {
        val isDelivered = app.control.deliver(pc.id, files)
        val words = Languages.speaking(app).getString(if (isDelivered) R.string.share_sent else R.string.share_failed, pc.name)
        withContext(Dispatchers.Main) { Toast.makeText(app, words, Toast.LENGTH_SHORT).show() }
    }
}

private fun describe(context: Context, uri: Uri): Pair<String, Long> {
    val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
    context.contentResolver.query(uri, columns, null, null, null)?.use { row ->
        if (row.moveToFirst()) {
            val size = if (row.isNull(1)) -1 else row.getLong(1)
            return (row.getString(0) ?: uri.lastPathSegment ?: "file") to size
        }
    }
    return (uri.lastPathSegment ?: "file") to -1
}

/** An .rdp file for this computer. Every remote desktop app opens these; the user types the password there. */
fun rdpFile(address: String): String = listOf(
    "full address:s:$address:3389",
    "prompt for credentials:i:1",
    "authentication level:i:2",
    "audiomode:i:0",
    "redirectclipboard:i:1",
    "dynamic resolution:i:1",
).joinToString("\r\n", postfix = "\r\n")

private const val REMOTE_DESKTOP = "application/x-rdp"

/** The remote desktop app that Microsoft gives away, for a phone without any. */
val screenAppIntent: Intent get() = Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.microsoft.rdc.androidx"))

/** Apps for [files] of remote desktops: an app that takes [anything] as well, like a terminal, would only save the file. */
fun screenApps(files: List<String>, anything: List<String>): List<String> = files.distinct() - anything.toSet()

private fun appsFor(context: Context, uri: Uri, type: String): List<String> =
    context.packageManager.queryIntentActivities(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type), 0).map { it.activityInfo.packageName }

/** What opens the computer's screen, in the remote desktop app the user has. Without a package when there is no such app. */
fun screenIntent(context: Context, pc: Pc): Intent? {
    val address = pc.address ?: return null
    val folder = File(context.cacheDir, "rdp").apply { mkdirs() }
    val file = File(folder, "barq-pc.rdp").apply { writeText(rdpFile(address)) }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val apps = screenApps(appsFor(context, uri, REMOTE_DESKTOP), appsFor(context, uri, "application/x-barq-unknown"))
    return Intent(Intent.ACTION_VIEW).setDataAndType(uri, REMOTE_DESKTOP).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).setPackage(apps.firstOrNull())
}
