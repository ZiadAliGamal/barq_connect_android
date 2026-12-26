// SPDX-License-Identifier: GPL-3.0-or-later
package org.barqos.connect.protocol

/** The KDE Connect packets this phone sends or understands. */
object PacketTypes {
    const val IDENTITY = "kdeconnect.identity"
    const val PAIR = "kdeconnect.pair"

    const val PING = "kdeconnect.ping"
    const val BATTERY = "kdeconnect.battery"
    const val BATTERY_REQUEST = "kdeconnect.battery.request"
    const val CLIPBOARD = "kdeconnect.clipboard"
    const val FIND_MY_PHONE = "kdeconnect.findmyphone.request"
    const val MOUSEPAD_REQUEST = "kdeconnect.mousepad.request"
    const val MOUSEPAD_KEYBOARD_STATE = "kdeconnect.mousepad.keyboardstate"
    const val MPRIS = "kdeconnect.mpris"
    const val MPRIS_REQUEST = "kdeconnect.mpris.request"
    const val SHARE_REQUEST = "kdeconnect.share.request"

    val INCOMING = listOf(BATTERY, BATTERY_REQUEST, CLIPBOARD, FIND_MY_PHONE, MOUSEPAD_KEYBOARD_STATE, MPRIS, PING, SHARE_REQUEST)
    val OUTGOING = listOf(BATTERY, BATTERY_REQUEST, CLIPBOARD, FIND_MY_PHONE, MOUSEPAD_REQUEST, MPRIS_REQUEST, SHARE_REQUEST)
}
