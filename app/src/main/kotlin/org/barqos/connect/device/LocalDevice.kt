// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Mateus Seiboth. Changed for Barq Connect: licenses/NOTICE.md.
package org.barqos.connect.device

import android.content.Context
import android.os.Build
import android.provider.Settings
import org.barqos.connect.protocol.DeviceType
import org.barqos.connect.protocol.Identity
import org.barqos.connect.protocol.PROTOCOL_VERSION
import org.barqos.connect.protocol.generateDeviceId
import org.barqos.connect.protocol.isValidDeviceId
import org.barqos.connect.protocol.sanitizeDeviceName

/** This phone, as it introduces itself: a fixed id, the name the user gave it, and whether it is a tablet. */
class LocalDevice(private val context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    val deviceId: String = readOrCreateDeviceId()

    val deviceName: String
        get() = sanitizeDeviceName(Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL)

    val deviceType: DeviceType =
        if (context.resources.configuration.smallestScreenWidthDp >= TABLET_WIDTH_DP) DeviceType.TABLET else DeviceType.PHONE

    fun buildIdentity(incoming: List<String>, outgoing: List<String>): Identity =
        Identity(
            deviceId = deviceId,
            deviceName = deviceName,
            deviceType = deviceType,
            protocolVersion = PROTOCOL_VERSION,
            incomingCapabilities = incoming,
            outgoingCapabilities = outgoing,
        )

    private fun readOrCreateDeviceId(): String {
        val stored = prefs.getString(KEY_ID, null)
        if (stored != null && isValidDeviceId(stored)) return stored
        return generateDeviceId().also { prefs.edit().putString(KEY_ID, it).apply() }
    }

    private companion object {
        const val PREFS = "local_device"
        const val KEY_ID = "device_id"
        const val TABLET_WIDTH_DP = 600
    }
}
