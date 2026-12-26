// SPDX-License-Identifier: GPL-3.0-or-later
package org.barqos.connect.device

import org.barqos.connect.protocol.DeviceType

data class PcBattery(val percent: Int, val isCharging: Boolean)

/** What plays on the computer. */
data class PcPlayer(val name: String, val title: String, val artist: String, val isPlaying: Boolean)

enum class PairingStep { NONE, WAITING_FOR_PC, PC_IS_ASKING }

/** One computer as the screens show it. */
data class Pc(
    val id: String,
    val name: String,
    val type: DeviceType,
    val address: String?,
    val isPaired: Boolean,
    val isConnected: Boolean,
    val pairing: PairingStep = PairingStep.NONE,
    /** The 8 characters both devices show while pairing. */
    val code: String? = null,
    val battery: PcBattery? = null,
    /** False while the computer's own switch for remote control is off; null when it has not said. */
    val allowsInput: Boolean? = null,
    val takesInput: Boolean = false,
    val players: List<String> = emptyList(),
    val player: PcPlayer? = null,
    /** What the computer speaks, as "ar-EG"; null when it does not say. */
    val language: String? = null,
)

/** Things worth a message to the user. */
sealed interface PcEvent {
    val pc: String

    data class PairingRefused(override val pc: String) : PcEvent
    data class PairingTimedOut(override val pc: String) : PcEvent
    data class ClocksDiffer(override val pc: String) : PcEvent
    data class Unpaired(override val pc: String) : PcEvent
    data class Ping(override val pc: String, val text: String?) : PcEvent
    data class Ring(override val pc: String) : PcEvent
    data class Text(override val pc: String, val text: String) : PcEvent
    data class Link(override val pc: String, val url: String) : PcEvent
    data class FileReceived(override val pc: String, val name: String) : PcEvent
    data class FileFailed(override val pc: String, val name: String) : PcEvent
}
