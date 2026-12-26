package org.barqos.connect

import android.content.Context
import android.content.ContextWrapper
import java.io.File
import java.io.OutputStream
import java.net.InetAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.barqos.connect.device.FileStore
import org.barqos.connect.device.LocalDevice
import org.barqos.connect.device.Pc
import org.barqos.connect.device.PcControl
import org.barqos.connect.device.PcRegistry
import org.barqos.connect.link.CertificateManager
import org.barqos.connect.link.LanLinkProvider
import org.barqos.connect.link.TrustStore
import org.robolectric.shadows.ShadowLooper

/** One end of a link, with keys and files of its own, so that two of them can meet in one process. */
class Side(base: Context, private val folder: String) : AutoCloseable {
    private val context = object : ContextWrapper(base) {
        override fun getFilesDir() = File(super.getFilesDir(), folder).apply { mkdirs() }
        override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences("$folder-$name", mode)
        override fun getApplicationContext(): Context = this
    }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val received = mutableMapOf<String, ByteArray>()
    val local = LocalDevice(context)
    val trust = TrustStore(context)
    private val certificates = CertificateManager(context, local.deviceId)
    val registry = PcRegistry(local, certificates, trust, scope)
    val control = PcControl(registry, scope, object : FileStore {
        override fun save(name: String, write: (OutputStream) -> Unit) {
            val out = java.io.ByteArrayOutputStream()
            write(out)
            synchronized(received) { received[name] = out.toByteArray() }
        }
    })
    val links = LanLinkProvider(context, local, certificates, trust, registry)

    fun other(): Pc? = registry.pcs.value.singleOrNull()

    override fun close() {
        links.stop()
        scope.cancel()
    }
}

/** The link runs on threads of its own; this waits for them and lets the main thread's messages through. */
fun waitUntil(what: String, seconds: Int = 10, isDone: () -> Boolean) {
    val end = System.nanoTime() + seconds * 1_000_000_000L
    while (!isDone()) {
        check(System.nanoTime() < end) { "waited $seconds s for: $what" }
        ShadowLooper.idleMainLooper()
        Thread.sleep(20)
    }
}

val LOOPBACK: String = InetAddress.getLoopbackAddress().hostAddress!!
