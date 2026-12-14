package com.offgrid.messenger

/**
 * Radio-independent store/carry/forward router.
 * A BLE / Wi-Fi Aware transport implements MeshTransport and hands received packets here.
 */
interface MeshTransport {
    fun broadcast(packet: MeshPacket, excludePeerId: String? = null)
}

class MeshRouter(
    private val localNodeId: String,
    private val store: RelayStore,
    private val transport: MeshTransport? = null
) {
    fun createMessage(destinationId: String, text: String): MeshPacket {
        val packet = MeshPacket(originId = localNodeId, destinationId = destinationId, payload = text)
        store.acceptOnce(packet)
        // No radio is attached in this milestone; the durable queue remains available.
        transport?.broadcast(packet)
        return packet
    }

    /** Called by a future radio adapter after receiving a packet from a peer. */
    fun onPacketReceived(packet: MeshPacket, fromPeerId: String): ReceiveResult {
        if (packet.isExpired()) return ReceiveResult.EXPIRED
        if (packet.destinationId == localNodeId) {
            return if (store.acceptOnce(packet)) ReceiveResult.DELIVERED else ReceiveResult.DUPLICATE
        }
        if (!store.acceptOnce(packet)) return ReceiveResult.DUPLICATE
        val forwarded = packet.forwardedBy(localNodeId)
        if (!forwarded.isExpired()) transport?.broadcast(forwarded, excludePeerId = fromPeerId)
        return ReceiveResult.RELAY_QUEUED
    }
}

enum class ReceiveResult { DELIVERED, RELAY_QUEUED, DUPLICATE, EXPIRED }
