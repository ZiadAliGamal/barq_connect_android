// SPDX-License-Identifier: GPL-3.0-or-later
package org.barqos.connect.ui

import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.barqos.connect.ConnectApp
import org.barqos.connect.LinkService
import org.barqos.connect.R
import org.barqos.connect.device.DownloadStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-ldltr-w411dp-h891dp")
class ScreensTest {
    @get:Rule val folder = TemporaryFolder()

    private fun View.x(): Int = IntArray(2).also(::getLocationInWindow)[0]

    @Test
    fun `the list of computers follows the language, both ways`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        for ((language, direction) in listOf("+ar-ldrtl" to 1, "+en-ldltr" to 0, "+ar-ldrtl" to 1)) {
            RuntimeEnvironment.setQualifiers(language)
            controller.configurationChange(RuntimeEnvironment.getApplication().resources.configuration)
            controller.visible()
            ShadowLooper.idleMainLooper()
            val root = controller.get().findViewById<View>(R.id.root)
            assertEquals(direction, root.layoutDirection)
            val isLeft = root.findViewById<View>(R.id.add_button).x() < root.width / 2
            assertEquals("the add button is at the end of the line", direction == 1, isLeft)
        }
    }

    @Test
    @Config(qualifiers = "ar-ldrtl-w411dp-h891dp")
    fun `keys and mouse buttons keep their sides in Arabic`() {
        val root = View.inflate(
            androidx.appcompat.view.ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_Barq), R.layout.activity_remote, null,
        )
        val keys = root.findViewById<LinearLayout>(R.id.keys)
        for (label in listOf("←", "→")) keys.addView(TextView(root.context).apply { text = label })
        root.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.EXACTLY))
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        root.layout(0, 0, 1000, 2000)
        assertTrue(root.findViewById<View>(R.id.left_button).left < root.findViewById<View>(R.id.right_button).left)
        assertTrue(keys.getChildAt(0).left < keys.getChildAt(1).left)
    }

    @Test
    fun `a tap presses Win, holding it keeps it for the next key`() {
        val app = RuntimeEnvironment.getApplication()
        val activity = Robolectric.buildActivity(RemoteActivity::class.java, RemoteActivity.intent(app, "pc")).setup().get()
        val keys = activity.findViewById<LinearLayout>(R.id.keys)
        val win = (0 until keys.childCount).map(keys::getChildAt).first { (it as TextView).text == "Win" }
        win.performClick()
        assertFalse(win.isActivated)
        win.performLongClick()
        assertTrue(win.isActivated)
        win.performClick()
        assertFalse(win.isActivated)
    }

    @Test
    fun `the service listens while it runs, and closes its ports when it is stopped`() {
        val app = RuntimeEnvironment.getApplication() as ConnectApp
        val service = Robolectric.buildService(LinkService::class.java).create().startCommand(0, 1)
        assertNotNull(app.links.tcpPort)
        service.destroy()
        assertNull(app.links.tcpPort)
    }

    @Test
    fun `the phone asks quickly at first, then twice a minute`() {
        val seconds = LinkService.retryDelays().take(8).map { it.inWholeSeconds }.toList()
        assertEquals(listOf(1L, 2, 4, 8, 16, 30, 30, 30), seconds)
    }

    @Test
    fun `a second file of the same name gets a number`() {
        val downloads = folder.root
        downloads.resolve("report.pdf").createNewFile()
        assertEquals("report (1).pdf", DownloadStore.freeFile(downloads, "report.pdf").name)
        downloads.resolve("report (1).pdf").createNewFile()
        assertEquals("report (2).pdf", DownloadStore.freeFile(downloads, "report.pdf").name)
        assertEquals("notes", DownloadStore.freeFile(downloads, "notes").name)
    }

    @Test
    fun `the remote desktop file names the computer and asks for the password`() {
        val lines = rdpFile("192.168.1.20").trim().split("\r\n")
        assertTrue("full address:s:192.168.1.20:3389" in lines)
        assertTrue("prompt for credentials:i:1" in lines)
        assertTrue(lines.none { it.startsWith("password") })
    }

    @Test
    fun `the screen is not given to an app that takes every file`() {
        assertEquals(listOf("desktop"), screenApps(listOf("terminal", "desktop", "desktop"), listOf("terminal", "files")))
        assertEquals(emptyList<String>(), screenApps(listOf("terminal"), listOf("terminal")))
    }
}
