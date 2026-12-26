// SPDX-License-Identifier: GPL-3.0-or-later
package org.barqos.connect.device

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** Files from the computer, in Download/Barq Connect. */
class DownloadStore(private val context: Context) : FileStore {
    override fun save(name: String, write: (OutputStream) -> Unit) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) saveToDownloads(name, write) else saveToAppFolder(name, write)

    /** MediaStore numbers a second file of the same name, and keeps an unfinished one out of sight. */
    private fun saveToDownloads(name: String, write: (OutputStream) -> Unit) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("no place for $name")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("cannot write $name")).use(write)
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    /** Before Android 10 the shared folder takes a storage permission; the app's own one takes none. */
    private fun saveToAppFolder(name: String, write: (OutputStream) -> Unit) {
        val folder = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), FOLDER).apply { mkdirs() }
        val file = freeFile(folder, name)
        try {
            file.outputStream().use(write)
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }

    companion object {
        private const val FOLDER = "Barq Connect"

        /** "report.pdf", then "report (1).pdf", "report (2).pdf"... */
        fun freeFile(folder: File, name: String): File {
            val base = name.substringBeforeLast('.', name)
            val extension = name.substring(base.length)
            return generateSequence(0) { it + 1 }
                .map { File(folder, if (it == 0) name else "$base ($it)$extension") }
                .first { !it.exists() }
        }
    }
}
