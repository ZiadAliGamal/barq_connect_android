// SPDX-License-Identifier: GPL-3.0-or-later
package org.barqos.connect.device

import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.barqos.connect.link.IncomingPayload
import org.barqos.connect.link.OutgoingPayload
import org.barqos.connect.link.PayloadListener
import org.barqos.connect.protocol.Packet
import org.barqos.connect.protocol.PacketTypes

/** The keys of the computer's keyboard that are not text, by KDE Connect's numbers. */
enum class SpecialKey(val wire: Int) {
    BACKSPACE(1), TAB(2), LEFT(4), UP(5), RIGHT(6), DOWN(7), PAGE_UP(8), PAGE_DOWN(9), HOME(10), END(11),
    ENTER(12), DELETE(13), ESCAPE(14), PRINT_SCREEN(15)
}

enum class MouseButton(val field: String) { LEFT("singleclick"), MIDDLE("middleclick"), RIGHT("rightclick") }

/** Ctrl, Alt, Shift and the Windows key, held for one key press. */
data class Modifiers(val ctrl: Boolean = false, val alt: Boolean = false, val shift: Boolean = false, val win: Boolean = false)

enum class MediaAction(val wire: String) { PLAY_PAUSE("PlayPause"), NEXT("Next"), PREVIOUS("Previous") }

/** Where files from the computer are kept: Downloads on a phone, a folder in the tests. */
interface FileStore {
    /** Runs [write] on a new file called [name], or one like it when that exists. A failed write leaves nothing. */
    fun save(name: String, write: (OutputStream) -> Unit)
}

/** Everything this phone does with a computer, and what the computer sends back. */
class PcControl(private val registry: PcRegistry, private val scope: CoroutineScope, private val files: FileStore) {
    /** This phone's battery, kept up to date by the service. */
    var battery: PcBattery? = null
        set(value) {
            if (field == value) return
            field = value
            registry.pcs.value.filter { it.isPaired && it.isConnected }.forEach { sendBattery(it.id) }
        }

    init {
        registry.receiver = PacketReceiver(::receive)
        registry.onConnected = { pcId ->
            sendBattery(pcId)
            registry.send(pcId, Packet.create(PacketTypes.BATTERY_REQUEST) { put("request", true) })
            registry.send(pcId, Packet.create(PacketTypes.MPRIS_REQUEST) { put("requestPlayerList", true) })
        }
    }

    // ---- touchpad and keyboard ----

    private fun input(pcId: String, body: org.json.JSONObject.() -> Unit) =
        registry.send(pcId, Packet.create(PacketTypes.MOUSEPAD_REQUEST, body))

    fun move(pcId: String, dx: Float, dy: Float) = input(pcId) {
        put("dx", dx.toDouble())
        put("dy", dy.toDouble())
    }

    fun scroll(pcId: String, dx: Float, dy: Float) = input(pcId) {
        put("scroll", true)
        put("dx", dx.toDouble())
        put("dy", dy.toDouble())
    }

    fun click(pcId: String, button: MouseButton) = input(pcId) { put(button.field, true) }

    /** Holds the left button for a drag; [drop] lets go. */
    fun grab(pcId: String) = input(pcId) { put("singlehold", true) }

    fun drop(pcId: String) = input(pcId) { put("singlerelease", true) }

    fun type(pcId: String, text: String, modifiers: Modifiers = Modifiers()) = input(pcId) {
        put("key", text)
        putModifiers(modifiers)
    }

    fun press(pcId: String, key: SpecialKey, modifiers: Modifiers = Modifiers()) = input(pcId) {
        put("specialKey", key.wire)
        putModifiers(modifiers)
    }

    /** The Windows key by itself. */
    fun pressWin(pcId: String) = input(pcId) { put("super", true) }

    private fun org.json.JSONObject.putModifiers(modifiers: Modifiers) {
        if (modifiers.ctrl) put("ctrl", true)
        if (modifiers.alt) put("alt", true)
        if (modifiers.shift) put("shift", true)
        if (modifiers.win) put("super", true)
    }

    // ---- the rest ----

    fun media(pcId: String, action: MediaAction): Boolean {
        val player = registry.find(pcId)?.player?.name ?: return false
        return registry.send(pcId, Packet.create(PacketTypes.MPRIS_REQUEST) {
            put("player", player)
            put("action", action.wire)
        })
    }

    fun ring(pcId: String) = registry.send(pcId, Packet.create(PacketTypes.FIND_MY_PHONE))

    /** Puts [text] on the computer's clipboard. */
    fun copyTo(pcId: String, text: String) =
        registry.send(pcId, Packet.create(PacketTypes.CLIPBOARD) { put("content", text) })

    /** A link opens in the computer's browser, other text lands on its clipboard. */
    fun shareText(pcId: String, text: String): Boolean {
        val field = if (LINK.matches(text.trim())) "url" else "text"
        return registry.send(pcId, Packet.create(PacketTypes.SHARE_REQUEST) { put(field, text.trim()) })
    }

    fun shareFile(pcId: String, name: String, size: Long, listener: PayloadListener, open: () -> InputStream) =
        registry.sendWithPayload(
            pcId,
            Packet.create(PacketTypes.SHARE_REQUEST) { put("filename", name) },
            OutgoingPayload(size, open),
            listener,
        )

    private fun sendBattery(pcId: String) {
        val level = battery ?: return
        registry.send(pcId, Packet.create(PacketTypes.BATTERY) {
            put("currentCharge", level.percent)
            put("isCharging", level.isCharging)
            put("thresholdEvent", if (level.percent <= LOW_BATTERY && !level.isCharging) 1 else 0)
        })
    }

    // ---- what the computer sends ----

    private fun receive(pcId: String, packet: Packet, payload: IncomingPayload?) {
        val name = registry.find(pcId)?.name ?: return
        when (packet.type) {
            PacketTypes.BATTERY -> registry.change(pcId) { pc ->
                val percent = packet.int("currentCharge")?.takeIf { it in 0..100 }
                pc.copy(battery = percent?.let { PcBattery(it, packet.bool("isCharging") == true) })
            }
            PacketTypes.BATTERY_REQUEST -> sendBattery(pcId)
            PacketTypes.MOUSEPAD_KEYBOARD_STATE -> registry.change(pcId) { it.copy(allowsInput = packet.bool("state")) }
            PacketTypes.MPRIS -> onMedia(pcId, packet)
            PacketTypes.PING -> registry.tell(PcEvent.Ping(name, packet.string("message")))
            PacketTypes.FIND_MY_PHONE -> registry.tell(PcEvent.Ring(name))
            PacketTypes.CLIPBOARD -> packet.string("content")?.let { registry.tell(PcEvent.Text(name, it)) }
            PacketTypes.SHARE_REQUEST -> onShare(name, packet, payload)
        }
    }

    private fun onMedia(pcId: String, packet: Packet) {
        if (packet.has("playerList")) {
            val players = packet.strings("playerList")
            registry.change(pcId) { pc -> pc.copy(players = players, player = pc.player?.takeIf { it.name in players }) }
            for (player in players) {
                registry.send(pcId, Packet.create(PacketTypes.MPRIS_REQUEST) {
                    put("player", player)
                    put("requestNowPlaying", true)
                })
            }
            return
        }
        val name = packet.string("player") ?: return
        registry.change(pcId) { pc ->
            val now = PcPlayer(
                name = name,
                title = packet.string("title") ?: pc.player?.title.orEmpty(),
                artist = packet.string("artist") ?: pc.player?.artist.orEmpty(),
                isPlaying = packet.bool("isPlaying") ?: (pc.player?.isPlaying == true),
            )
            // With several players the one that plays is the one the buttons move.
            val isBetter = pc.player == null || pc.player.name == name || (now.isPlaying && !pc.player.isPlaying)
            if (isBetter) pc.copy(player = now) else pc
        }
    }

    private fun onShare(pc: String, packet: Packet, payload: IncomingPayload?) {
        val url = packet.string("url")
        val text = packet.string("text")
        when {
            payload != null -> receiveFile(pc, safeFileName(packet.string("filename")), payload)
            url != null && LINK.matches(url) -> registry.tell(PcEvent.Link(pc, url))
            text != null -> registry.tell(PcEvent.Text(pc, text))
        }
    }

    private fun receiveFile(pc: String, name: String, payload: IncomingPayload) {
        scope.launch(Dispatchers.IO) {
            val isSaved = runCatching {
                files.save(name) { out ->
                    val copied = payload.open().use { it.copyTo(out) }
                    // A lost connection ends the stream early without an error of its own.
                    check(payload.size < 0 || copied == payload.size) { "$copied of ${payload.size} bytes" }
                }
            }.isSuccess
            registry.tell(if (isSaved) PcEvent.FileReceived(pc, name) else PcEvent.FileFailed(pc, name))
        }
    }

    companion object {
        private const val LOW_BATTERY = 15
        private val LINK = Regex("https?://\\S+", RegexOption.IGNORE_CASE)

        /** The last part of the name the computer gave, without anything that points to another folder. */
        fun safeFileName(name: String?): String {
            val last = name.orEmpty().substringAfterLast('/').substringAfterLast('\\')
            val clean = last.filterNot { it.isISOControl() || it in ":*?\"<>|" }.trim().trimStart('.').take(120)
            return clean.ifEmpty { "file" }
        }
    }
}
