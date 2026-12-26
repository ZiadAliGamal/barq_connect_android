// SPDX-License-Identifier: GPL-3.0-or-later
package org.barqos.connect

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.barqos.connect.device.DownloadStore
import org.barqos.connect.device.LocalDevice
import org.barqos.connect.device.PcControl
import org.barqos.connect.device.PcRegistry
import org.barqos.connect.link.CertificateManager
import org.barqos.connect.link.LanLinkProvider
import org.barqos.connect.link.TrustStore

/** The app's objects, one of each per process. */
class ConnectApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val localDevice by lazy { LocalDevice(this) }
    private val certificates by lazy { CertificateManager(this, localDevice.deviceId) }
    private val trustStore by lazy { TrustStore(this) }

    val registry by lazy { PcRegistry(localDevice, certificates, trustStore, scope) }
    val control by lazy { PcControl(registry, scope, DownloadStore(this)) }
    val links by lazy { LanLinkProvider(this, localDevice, certificates, trustStore, registry) }

    override fun onCreate() {
        super.onCreate()
        Languages.start(this)
        control // takes the registry's packets from the first connection on
    }
}

val Context.connect: ConnectApp get() = applicationContext as ConnectApp
