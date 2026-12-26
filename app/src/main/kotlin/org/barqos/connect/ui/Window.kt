// SPDX-License-Identifier: GPL-3.0-or-later
package org.barqos.connect.ui

import android.content.Context
import androidx.appcompat.app.AppCompatActivity
import org.barqos.connect.Languages

/** A window in the app's language from its first moment: the system tells the first one of a new app too late. */
abstract class Window : AppCompatActivity() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(Languages.speaking(base))
}
