package org.barqos.connect.ui

import android.graphics.Color
import android.util.TypedValue
import androidx.appcompat.view.ContextThemeWrapper
import org.barqos.connect.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Material fills whatever a theme leaves out with its own purple. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ThemeTest {
    private fun purples(): List<String> {
        val theme = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_Barq).theme
        val value = TypedValue()
        val hsv = FloatArray(3)
        val roles = com.google.android.material.R.attr::class.java.fields.filter { it.name.startsWith("color") }
        assertTrue(roles.size > 40)
        return roles.filter { role ->
            if (!theme.resolveAttribute(role.getInt(null), value, true)) return@filter false
            if (value.type !in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT) return@filter false
            Color.colorToHSV(value.data, hsv)
            hsv[0] in 240f..330f && hsv[1] > 0.02f
        }.map { "${it.name} ${Integer.toHexString(it.let { role -> theme.resolveAttribute(role.getInt(null), value, true); value.data })}" }
    }

    @Test
    fun nothingIsPurpleInTheLight() = assertEquals(emptyList<String>(), purples())

    @Test
    @Config(qualifiers = "night")
    fun nothingIsPurpleInTheDark() = assertEquals(emptyList<String>(), purples())
}
