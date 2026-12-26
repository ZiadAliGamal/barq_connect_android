// SPDX-License-Identifier: GPL-3.0-or-later
package org.barqos.connect.device

import java.net.InetAddress
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.barqos.connect.link.CertificateManager
import org.barqos.connect.link.DeviceLink
import org.barqos.connect.link.IncomingPayload
import org.barqos.connect.link.LinkListener
import org.barqos.connect.link.LinkSink
import org.barqos.connect.link.OutgoingPayload
import org.barqos.connect.link.PairedDeviceRecord
import org.barqos.connect.link.PayloadListener
import org.barqos.connect.link.Tls
import org.barqos.connect.link.TrustStore
import org.barqos.connect.protocol.Identity
import org.barqos.connect.protocol.Packet
import org.barqos.connect.protocol.PacketTypes
import org.barqos.connect.protocol.PairMessage
import org.barqos.connect.protocol.PairOutcome
import org.barqos.connect.protocol.PairState
import org.barqos.connect.protocol.applyPairMessage
import org.barqos.connect.protocol.buildPairRequest
import org.barqos.connect.protocol.buildPairResponse
import org.barqos.connect.protocol.verificationKey

/** Gets the packets of a paired computer. */
fun interface PacketReceiver {
    fun onPacket(pcId: String, packet: Packet, payload: IncomingPayload?)
}

/** Every known computer: takes the ready connections from the network, runs the pairing, and routes the packets. */
class PcRegistry(
    private val localDevice: LocalDevice,
    private val certificates: CertificateManager,
    private val trustStore: TrustStore,
    private val scope: CoroutineScope,
) : LinkSink, LinkListener {
    /** What changes while a computer is known; [Pc] is the picture the screens get of it. */
    private class Entry(@Volatile var pc: Pc) {
        /**
         * The open connections, newest first. When both devices find each other in the same moment they open one each.
         * The computer keeps the one that got ready last for it, which need not be the last one here, and closes the
         * other. So this side closes neither: what is left after that is the connection.
         */
        val links = CopyOnWriteArrayList<DeviceLink>()
        val link: DeviceLink? get() = links.firstOrNull()
        val identity: Identity? get() = link?.identity
        val certificate: X509Certificate? get() = link?.peerCertificate
        @Volatile var pairState: PairState = PairState.NotPaired
        var timer: Job? = null
    }

    private val tls = Tls(certificates)
    private val entries = ConcurrentHashMap<String, Entry>()
    private val state = MutableStateFlow<List<Pc>>(emptyList())
    private val happenings = MutableSharedFlow<PcEvent>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val pcs: StateFlow<List<Pc>> = state.asStateFlow()
    val events: SharedFlow<PcEvent> = happenings.asSharedFlow()

    var receiver: PacketReceiver = PacketReceiver { _, _, _ -> }
    var onConnected: (String) -> Unit = {}

    init {
        for (record in trustStore.all()) {
            val pc = Pc(record.deviceId, record.name, record.deviceType, record.lastAddress, isPaired = true, isConnected = false)
            entries[record.deviceId] = Entry(pc).apply { pairState = PairState.Paired }
        }
        publish()
    }

    fun tell(event: PcEvent) {
        happenings.tryEmit(event)
    }

    fun find(pcId: String): Pc? = state.value.find { it.id == pcId }

    fun change(pcId: String, change: (Pc) -> Pc) {
        val entry = entries[pcId] ?: return
        synchronized(entry) { entry.pc = change(entry.pc) }
        publish()
    }

    /** Only paired computers get packets, and only the kinds they said they take. */
    fun send(pcId: String, packet: Packet): Boolean {
        val entry = entries[pcId] ?: return false
        if (!entry.takes(packet.type)) return false
        return entry.link?.send(packet) == true
    }

    fun sendWithPayload(pcId: String, packet: Packet, payload: OutgoingPayload, listener: PayloadListener): Boolean {
        val entry = entries[pcId] ?: return false
        if (!entry.takes(packet.type)) return false
        return entry.link?.sendWithPayload(packet, payload, listener) == true
    }

    /** The link was switched off: every connection ends, and the paired computers stay paired. */
    fun closeAll() = entries.values.flatMap { it.links }.forEach(DeviceLink::close)

    private fun Entry.takes(type: String) = pairState == PairState.Paired && identity?.canReceive(type) == true

    // ---- the network's side ----

    override fun currentIdentity(): Identity = localDevice.buildIdentity(PacketTypes.INCOMING, PacketTypes.OUTGOING)

    override fun isConnected(deviceId: String): Boolean = entries[deviceId]?.link?.isOpen == true

    override fun onLinkReady(identity: Identity, certificate: X509Certificate, socket: SSLSocket, address: InetAddress, tcpPort: Int?) {
        val link = DeviceLink(socket, identity, certificate, tls, this)
        val fresh = Pc(identity.deviceId, identity.deviceName, identity.deviceType, address.hostAddress, isPaired = false, isConnected = true)
        val entry = entries.getOrPut(identity.deviceId) { Entry(fresh) }
        val strangers = synchronized(entry) {
            entry.pc = entry.pc.copy(
                name = identity.deviceName,
                type = identity.deviceType,
                address = address.hostAddress,
                isConnected = true,
                takesInput = identity.canReceive(PacketTypes.MOUSEPAD_REQUEST),
                language = identity.language,
            )
            entry.links.add(0, link)
            // The same id with another certificate is another device. It must not stay on when this one is paired, nor
            // take over a pairing that the other one began.
            entry.links.filter { it.peerCertificate != certificate }.also { others ->
                entry.links.removeAll(others)
                if (others.isNotEmpty() && entry.pairState.isPending) entry.pairState = PairState.NotPaired
            }
        }
        strangers.forEach(DeviceLink::close)
        if (entry.pairState == PairState.Paired) {
            trustStore.update(identity.deviceId) { it.copy(name = identity.deviceName, lastAddress = address.hostAddress) }
        }
        link.start()
        publish()
        if (entry.pairState == PairState.Paired) onConnected(identity.deviceId)
    }

    override fun onClosed(link: DeviceLink) {
        val entry = entries[link.deviceId] ?: return
        val isLast = synchronized(entry) {
            if (!entry.links.remove(link)) return
            entry.links.isEmpty().also { if (it) onDisconnected(entry) }
        }
        if (isLast) publish() else sendAgain(entry)
    }

    /** What went out through the connection that just closed may not have arrived. */
    private fun sendAgain(entry: Entry) {
        when (val state = entry.pairState) {
            PairState.Paired -> onConnected(entry.pc.id)
            is PairState.Requested -> entry.link?.send(buildPairRequest(state.timestamp))
            else -> Unit
        }
    }

    private fun onDisconnected(entry: Entry) {
        entry.timer?.cancel()
        if (entry.pairState.isPending) entry.pairState = PairState.NotPaired
        entry.pc = entry.pc.copy(isConnected = false, battery = null, player = null, players = emptyList(), allowsInput = null)
        if (entry.pairState != PairState.Paired) entries.remove(entry.pc.id)
    }

    override fun onPacket(link: DeviceLink, packet: Packet, payload: IncomingPayload?) {
        val entry = entries[link.deviceId] ?: return
        when {
            packet.isType(PacketTypes.PAIR) -> onPairPacket(entry, packet)
            entry.pairState == PairState.Paired -> receiver.onPacket(link.deviceId, packet, payload)
            // It still thinks it is paired with this phone: tell it that it is not.
            else -> link.send(buildPairResponse(false))
        }
    }

    // ---- pairing ----

    fun requestPairing(pcId: String) {
        val entry = entries[pcId] ?: return
        when (entry.pairState) {
            is PairState.RequestedByPeer -> return acceptPairing(pcId)
            is PairState.Requested, PairState.Paired -> return
            PairState.NotPaired -> Unit
        }
        val now = System.currentTimeMillis() / 1000
        if (entry.link?.send(buildPairRequest(now)) != true) return
        entry.pairState = PairState.Requested(now)
        startTimer(entry)
        publish()
    }

    fun acceptPairing(pcId: String) {
        val entry = entries[pcId] ?: return
        if (entry.pairState !is PairState.RequestedByPeer) return
        if (entry.link?.send(buildPairResponse(true)) == true) onPaired(entry)
    }

    /** Declines a request, or takes ours back. */
    fun cancelPairing(pcId: String) {
        val entry = entries[pcId] ?: return
        if (!entry.pairState.isPending) return
        entry.link?.send(buildPairResponse(false))
        endPairing(entry, null)
    }

    fun unpair(pcId: String) {
        val entry = entries[pcId] ?: return
        entry.link?.send(buildPairResponse(false))
        forget(entry)
        if (!isConnected(pcId)) entries.remove(pcId)
        publish()
    }

    private fun onPairPacket(entry: Entry, packet: Packet) {
        val message = PairMessage.fromPacket(packet) ?: return
        val outcome = synchronized(entry) {
            val (next, outcome) = applyPairMessage(entry.pairState, message, System.currentTimeMillis() / 1000)
            entry.pairState = next
            outcome
        }
        when (outcome) {
            PairOutcome.NOTHING -> Unit
            PairOutcome.INCOMING_REQUEST -> startTimer(entry)
            PairOutcome.UNPAIRED_AND_REQUESTED -> {
                trustStore.remove(entry.pc.id)
                startTimer(entry)
            }
            PairOutcome.PAIRED -> onPaired(entry)
            PairOutcome.REJECTED -> endPairing(entry, PcEvent.PairingRefused(entry.pc.name))
            PairOutcome.CLOCK_SKEW -> endPairing(entry, PcEvent.ClocksDiffer(entry.pc.name))
            PairOutcome.UNPAIRED -> {
                forget(entry)
                tell(PcEvent.Unpaired(entry.pc.name))
            }
        }
        publish()
    }

    private fun onPaired(entry: Entry) {
        val certificate = entry.certificate ?: return
        entry.timer?.cancel()
        entry.pairState = PairState.Paired
        val pc = entry.pc
        trustStore.save(
            PairedDeviceRecord(
                deviceId = pc.id,
                name = pc.name,
                type = pc.type.wire,
                protocolVersion = entry.identity?.protocolVersion ?: 0,
                certificate = TrustStore.encodeCertificate(certificate),
                lastAddress = pc.address,
            )
        )
        publish()
        onConnected(pc.id)
    }

    private fun endPairing(entry: Entry, event: PcEvent?) {
        entry.timer?.cancel()
        entry.pairState = PairState.NotPaired
        event?.let(::tell)
        publish()
    }

    private fun forget(entry: Entry) {
        entry.pairState = PairState.NotPaired
        trustStore.remove(entry.pc.id)
    }

    private fun startTimer(entry: Entry) {
        entry.timer?.cancel()
        entry.timer = scope.launch {
            delay(PAIR_TIMEOUT_MS)
            if (entry.pairState.isPending) endPairing(entry, PcEvent.PairingTimedOut(entry.pc.name))
        }
    }

    private fun codeOf(entry: Entry): String? {
        val timestamp = entry.pairState.pendingTimestamp ?: return null
        val remote = entry.certificate ?: return null
        return verificationKey(certificates.publicKeyBytes, remote.publicKey.encoded, timestamp)
    }

    private fun publish() {
        state.value = entries.values.map { entry ->
            entry.pc.copy(
                isPaired = entry.pairState == PairState.Paired,
                pairing = when (entry.pairState) {
                    is PairState.Requested -> PairingStep.WAITING_FOR_PC
                    is PairState.RequestedByPeer -> PairingStep.PC_IS_ASKING
                    else -> PairingStep.NONE
                },
                code = codeOf(entry),
            )
        }.sortedWith(compareByDescending<Pc> { it.isPaired }.thenByDescending { it.isConnected }.thenBy { it.name })
    }

    private companion object {
        const val PAIR_TIMEOUT_MS = 30_000L
    }
}
