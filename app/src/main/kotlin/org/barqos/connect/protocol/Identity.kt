// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Mateus Seiboth. Changed for Barq Connect: licenses/NOTICE.md.
package org.barqos.connect.protocol

import java.util.UUID

const val PROTOCOL_VERSION: Int = 8

private const val MAX_DEVICE_NAME = 32
private const val FORBIDDEN_NAME_CHARS = "\"',;:.!?()[]<>"
private const val DEFAULT_DEVICE_NAME = "Computer"

enum class DeviceType(val wire: String) {
    DESKTOP("desktop"),
    LAPTOP("laptop"),
    PHONE("phone"),
    TABLET("tablet"),
    TV("tv");

    val isHandheld: Boolean
        get() = this == PHONE || this == TABLET

    companion object {
        /** An unknown type is a desktop: the type only picks the icon. */
        fun parse(text: String?): DeviceType = entries.firstOrNull { it.wire == text } ?: DESKTOP
    }
}

/** The full identity, exchanged after TLS. */
data class Identity(
    val deviceId: String,
    val deviceName: String,
    val deviceType: DeviceType,
    val protocolVersion: Int,
    val incomingCapabilities: List<String>,
    val outgoingCapabilities: List<String>,
    /** What the device speaks, as "ar-EG". Our own addition, and only after TLS; others leave it out. */
    val language: String? = null,
) {
    fun toPacket(): Packet =
        toShortPacket().withBody {
            put("incomingCapabilities", jsonArrayOf(incomingCapabilities))
            put("outgoingCapabilities", jsonArrayOf(outgoingCapabilities))
            if (language != null) put("language", language)
        }

    /** The UDP broadcast. */
    fun toDiscoveryPacket(tcpPort: Int): Packet = toShortPacket().withBody { put("tcpPort", tcpPort) }

    /** What the side that opens the TCP connection sends in plain text, before TLS. */
    fun toConnectionPacket(targetDeviceId: String, targetProtocolVersion: Int): Packet =
        toShortPacket().withBody {
            put("targetDeviceId", targetDeviceId)
            put("targetProtocolVersion", targetProtocolVersion)
        }

    fun canReceive(type: String): Boolean = type in incomingCapabilities

    fun canSend(type: String): Boolean = type in outgoingCapabilities

    private fun toShortPacket(): Packet =
        Packet.create(PacketTypes.IDENTITY) {
            put("deviceId", deviceId)
            put("deviceName", deviceName)
            put("deviceType", deviceType.wire)
            put("protocolVersion", protocolVersion)
        }

    companion object {
        fun fromPacket(packet: Packet): Identity {
            val announcement = Announcement.fromPacket(packet)
            return Identity(
                deviceId = announcement.deviceId,
                deviceName = announcement.deviceName,
                deviceType = announcement.deviceType,
                protocolVersion = announcement.protocolVersion,
                incomingCapabilities = packet.strings("incomingCapabilities"),
                outgoingCapabilities = packet.strings("outgoingCapabilities"),
                language = packet.string("language")?.takeIf(languagePattern::matches),
            )
        }
    }
}

/** What is known of a device before TLS (UDP broadcast or plain text identity). */
data class Announcement(
    val deviceId: String,
    val deviceName: String,
    val deviceType: DeviceType,
    val protocolVersion: Int,
    val tcpPort: Int?,
    val targetDeviceId: String?,
    val targetProtocolVersion: Int?,
) {
    companion object {
        fun fromPacket(packet: Packet): Announcement {
            if (!packet.isType(PacketTypes.IDENTITY)) throw ProtocolException("invalid identity: type ${packet.type}")
            val deviceId = packet.string("deviceId").orEmpty()
            if (!isValidDeviceId(deviceId)) throw ProtocolException("invalid identity: deviceId \"$deviceId\"")
            val protocolVersion =
                packet.int("protocolVersion")?.takeIf { it >= 0 }
                    ?: throw ProtocolException("invalid identity: no protocolVersion")
            return Announcement(
                deviceId = deviceId,
                deviceName = sanitizeDeviceName(packet.string("deviceName").orEmpty()),
                deviceType = DeviceType.parse(packet.string("deviceType")),
                protocolVersion = protocolVersion,
                tcpPort = packet.int("tcpPort")?.takeIf { it in 1..65535 },
                targetDeviceId = packet.string("targetDeviceId"),
                targetProtocolVersion = packet.int("targetProtocolVersion"),
            )
        }
    }
}

private val languagePattern = Regex("^[a-zA-Z]{2,3}(-[a-zA-Z0-9]{1,8}){0,7}$")
private val deviceIdPattern = Regex("^[a-zA-Z0-9_-]{32,38}$")

/** 32 to 38 characters of `[a-zA-Z0-9_-]`. */
fun isValidDeviceId(deviceId: String): Boolean = deviceIdPattern.matches(deviceId)

/** A UUIDv4 without dashes, as the specification asks. */
fun generateDeviceId(): String = UUID.randomUUID().toString().replace("-", "")

fun sanitizeDeviceName(name: String): String {
    val cleaned = name.filterNot { it in FORBIDDEN_NAME_CHARS }
    val trimmed =
        cleaned.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").take(MAX_DEVICE_NAME).trimEnd()
    return trimmed.ifEmpty { DEFAULT_DEVICE_NAME }
}
