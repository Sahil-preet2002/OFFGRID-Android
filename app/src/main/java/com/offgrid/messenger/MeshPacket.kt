package com.offgrid.messenger

import org.json.JSONObject
import java.util.UUID

/**
 * End-to-end payload envelope used by the mesh router.
 * Payload is opaque to relay devices. Encryption/key exchange is a separate milestone.
 */
data class MeshPacket(
    val id: String = UUID.randomUUID().toString(),
    val originId: String,
    val destinationId: String,
    val payload: String,
    val createdAt: Long = System.currentTimeMillis(),
    val expiresAt: Long = System.currentTimeMillis() + DEFAULT_TTL_MS,
    val hopsRemaining: Int = DEFAULT_HOPS,
    val lastHopId: String? = null
) {
    fun isExpired(now: Long = System.currentTimeMillis()) = now >= expiresAt || hopsRemaining <= 0

    fun forwardedBy(peerId: String): MeshPacket =
        copy(hopsRemaining = hopsRemaining - 1, lastHopId = peerId)

    fun toJson(): String = JSONObject().apply {
        put("id", id); put("originId", originId); put("destinationId", destinationId)
        put("payload", payload); put("createdAt", createdAt); put("expiresAt", expiresAt)
        put("hopsRemaining", hopsRemaining); put("lastHopId", lastHopId)
    }.toString()

    companion object {
        const val DEFAULT_HOPS = 8
        const val DEFAULT_TTL_MS = 24L * 60L * 60L * 1000L
        fun fromJson(raw: String): MeshPacket {
            val j = JSONObject(raw)
            return MeshPacket(
                id = j.getString("id"), originId = j.getString("originId"),
                destinationId = j.getString("destinationId"), payload = j.getString("payload"),
                createdAt = j.getLong("createdAt"), expiresAt = j.getLong("expiresAt"),
                hopsRemaining = j.getInt("hopsRemaining"),
                lastHopId = if (j.isNull("lastHopId")) null else j.getString("lastHopId")
            )
        }
    }
}
