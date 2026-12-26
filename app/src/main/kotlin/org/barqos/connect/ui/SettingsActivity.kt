// SPDX-License-Identifier: GPL-3.0-or-later
package org.barqos.connect.ui

import android.icu.text.Collator
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.widget.Toolbar
import androidx.core.view.WindowCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.barqos.connect.Languages
import org.barqos.connect.R

/** The language of the app, and its version. */
class SettingsActivity : Window() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.enableEdgeToEdge(window)
        setContentView(R.layout.activity_settings)
        padForSystemBars(findViewById(R.id.root))
        findViewById<Toolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }
        findViewById<View>(R.id.language_row).setOnClickListener { askLanguage() }
        findViewById<TextView>(R.id.version).text = getString(R.string.version, packageManager.getPackageInfo(packageName, 0).versionName)
    }

    override fun onStart() {
        super.onStart()
        // Android's own settings may have changed it meanwhile.
        findViewById<TextView>(R.id.language).text = nameOf(Languages.chosen(this))
    }

    private fun nameOf(tag: String) = if (tag == Languages.PHONE) getString(R.string.language_phone) else Languages.nameOf(tag)

    private fun askLanguage() {
        val first = listOf(Languages.PHONE, "en", "ar")
        val collator = Collator.getInstance()
        val tags = first + (Languages.all(this) - first.toSet()).sortedWith { a, b -> collator.compare(nameOf(a), nameOf(b)) }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.language)
            .setSingleChoiceItems(tags.map(::nameOf).toTypedArray(), tags.indexOf(Languages.chosen(this))) { dialog, which ->
                dialog.dismiss()
                Languages.set(this, tags[which])
                findViewById<TextView>(R.id.language).text = nameOf(tags[which])
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
