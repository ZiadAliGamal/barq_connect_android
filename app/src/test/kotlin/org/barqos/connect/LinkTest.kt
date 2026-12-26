package org.barqos.connect

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.barqos.connect.device.PairingStep
import org.barqos.connect.device.PcBattery
import org.barqos.connect.device.PcControl
import org.barqos.connect.device.PcEvent
import org.barqos.connect.link.PayloadListener
import org.barqos.connect.ui.OpenFile
import org.barqos.connect.ui.deliver
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Two ends of the link over real sockets and real TLS, on this machine. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class LinkTest {
    private fun together(block: (Side, Side) -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        Side(app, "one").use { one ->
            Side(app, "two").use { two ->
                one.links.start()
                two.links.start() // the last to bind the UDP port hears the announcement
                one.links.announceTo(LOOPBACK)
                waitUntil("both ends to connect") { one.other()?.isConnected == true && two.other()?.isConnected == true }
                block(one, two)
            }
        }
    }

    private fun pair(one: Side, two: Side) {
        one.registry.requestPairing(two.local.deviceId)
        waitUntil("the request") { two.other()?.pairing == PairingStep.PC_IS_ASKING }
        two.registry.acceptPairing(one.local.deviceId)
        waitUntil("the pairing") { one.other()?.isPaired == true && two.other()?.isPaired == true }
    }

    @Test
    fun `both ends show the same code and stay paired`() = together { one, two ->
        one.registry.requestPairing(two.local.deviceId)
        waitUntil("the request") { two.other()?.pairing == PairingStep.PC_IS_ASKING }
        assertNotNull(one.other()?.code)
        assertEquals(one.other()?.code, two.other()?.code)
        two.registry.acceptPairing(one.local.deviceId)
        waitUntil("the pairing") { one.other()?.isPaired == true && two.other()?.isPaired == true }
        assertTrue(one.trust.isTrusted(two.local.deviceId))
        assertTrue(two.trust.isTrusted(one.local.deviceId))
    }

    @Test
    fun `two connections opened in the same moment leave a working one`() = together { one, two ->
        pair(one, two)
        repeat(3) {
            one.registry.closeAll()
            waitUntil("both to notice") { one.other()?.isConnected == false && two.other()?.isConnected == false }
            ShadowLooper.idleMainLooper(1_100, TimeUnit.MILLISECONDS) // an address is heard once a second
            one.links.announceTo(LOOPBACK)
            one.links.broadcastIdentity()
            two.links.broadcastIdentity()
            waitUntil("both to connect") { one.other()?.isConnected == true && two.other()?.isConnected == true }
            Thread.sleep(300)
            one.control.battery = PcBattery(10 + it, isCharging = false)
            waitUntil("battery $it") { two.other()?.battery?.percent == 10 + it }
        }
    }

    @Test
    fun `nothing is sent before the pairing`() = together { one, two ->
        assertFalse(one.control.copyTo(two.local.deviceId, "secret"))
        one.registry.requestPairing(two.local.deviceId)
        waitUntil("the request") { two.other()?.pairing == PairingStep.PC_IS_ASKING }
        two.registry.cancelPairing(one.local.deviceId)
        waitUntil("the refusal") { one.other()?.pairing == PairingStep.NONE }
        assertFalse(one.other()!!.isPaired)
        assertFalse(one.control.copyTo(two.local.deviceId, "secret"))
    }

    @Test
    fun `a file arrives whole, and one that breaks off is reported`() = together { one, two ->
        pair(one, two)
        val events = CopyOnWriteArrayList<PcEvent>()
        two.scope.launch { two.registry.events.collect(events::add) }
        val content = ByteArray(3_000_000) { (it * 31).toByte() }
        assertTrue(one.control.shareFile(two.local.deviceId, "../../تقرير 2026.pdf", content.size.toLong(), object : PayloadListener {}) { content.inputStream() })
        waitUntil("the file") { events.any { it is PcEvent.FileReceived } }
        assertArrayEquals(content, two.received["تقرير 2026.pdf"])

        one.control.shareFile(two.local.deviceId, "cut.bin", 5_000, object : PayloadListener {}) { ByteArray(100).inputStream() }
        waitUntil("the failure") { events.any { it is PcEvent.FileFailed && it.name == "cut.bin" } }
        assertFalse("cut.bin" in two.received)
    }

    @Test
    fun `several shared files all arrive, and a computer that left is noticed`() = together { one, two ->
        pair(one, two)
        val files = listOf("a.txt" to 10, "b.bin" to 200_000, "c.txt" to 0)
        val sent = runBlocking {
            one.control.deliver(two.local.deviceId, files.map { (name, size) -> OpenFile(name, size.toLong(), ByteArray(size).inputStream()) })
        }
        assertTrue(sent)
        waitUntil("the files") { synchronized(two.received) { two.received.size } == 3 }
        assertEquals(200_000, two.received["b.bin"]?.size)

        one.registry.closeAll()
        waitUntil("the end") { one.other()?.isConnected == false }
        assertFalse(runBlocking { one.control.deliver(two.local.deviceId, listOf(OpenFile("late", 1, ByteArray(1).inputStream()))) })
    }

    @Test
    fun `battery and links cross the link`() = together { one, two ->
        val events = CopyOnWriteArrayList<PcEvent>()
        two.scope.launch { two.registry.events.collect(events::add) }
        one.control.battery = PcBattery(64, isCharging = true)
        pair(one, two)
        waitUntil("the battery") { two.other()?.battery == PcBattery(64, true) }
        one.control.shareText(two.local.deviceId, " https://example.org/a?b=1 ")
        one.control.shareText(two.local.deviceId, "see https://example.org")
        waitUntil("both") { events.count { it is PcEvent.Link || it is PcEvent.Text } == 2 }
        assertTrue(events.any { it is PcEvent.Link && it.url == "https://example.org/a?b=1" })
        assertTrue(events.any { it is PcEvent.Text && it.text == "see https://example.org" })
    }

    @Test
    fun `unpairing reaches the other end`() = together { one, two ->
        pair(one, two)
        one.registry.unpair(two.local.deviceId)
        waitUntil("the news") { two.other()?.isPaired == false }
        assertFalse(two.trust.isTrusted(one.local.deviceId))
    }

    @Test
    fun `a file name can't leave its folder`() {
        assertEquals("passwd", PcControl.safeFileName("../../etc/passwd"))
        assertEquals("a.txt", PcControl.safeFileName("C:\\x\\a.txt"))
        assertEquals("bashrc", PcControl.safeFileName(".bashrc"))
        assertEquals("file", PcControl.safeFileName("/"))
        assertEquals("file", PcControl.safeFileName(null))
    }
}
