package com.offgrid.messenger

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.content.ContentValues

/** Durable queue and duplicate cache. A packet ID is accepted only once. */
class RelayStore(context: Context) : SQLiteOpenHelper(context, "offgrid_mesh.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE packets(
              id TEXT PRIMARY KEY, origin TEXT NOT NULL, destination TEXT NOT NULL,
              body TEXT NOT NULL, created_at INTEGER NOT NULL, expires_at INTEGER NOT NULL,
              hops INTEGER NOT NULL, status TEXT NOT NULL, last_hop TEXT
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX packets_destination_status ON packets(destination, status)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) { }

    @Synchronized fun acceptOnce(packet: MeshPacket): Boolean {
        val values = ContentValues().apply {
            put("id", packet.id); put("origin", packet.originId); put("destination", packet.destinationId)
            put("body", packet.payload); put("created_at", packet.createdAt); put("expires_at", packet.expiresAt)
            put("hops", packet.hopsRemaining); put("status", "QUEUED"); put("last_hop", packet.lastHopId)
        }
        return writableDatabase.insertWithOnConflict("packets", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    @Synchronized fun updateStatus(id: String, status: String) {
        writableDatabase.update("packets", ContentValues().apply { put("status", status) }, "id=?", arrayOf(id))
    }

    @Synchronized fun recent(limit: Int = 60): List<StoredPacket> {
        val result = mutableListOf<StoredPacket>()
        readableDatabase.rawQuery(
            "SELECT id, origin, destination, body, created_at, status FROM packets ORDER BY created_at DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) result += StoredPacket(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4), c.getString(5))
        }
        return result
    }

    @Synchronized fun pruneExpired(now: Long = System.currentTimeMillis()) {
        writableDatabase.delete("packets", "expires_at < ?", arrayOf(now.toString()))
    }
}

data class StoredPacket(val id: String, val origin: String, val destination: String, val body: String, val createdAt: Long, val status: String)
