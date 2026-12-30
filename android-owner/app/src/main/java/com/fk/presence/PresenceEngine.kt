package com.fk.presence

import kotlinx.coroutines.CancellationException

/** Only exercised through a separately named SDK adapter; no Firebase instance in this logic. */
interface PresenceStore {
    var consent: Boolean
    var deletePending: Boolean
    var hadData: Boolean
    var boundUid: String?
    var lastAttemptMs: Long
    var connections: Set<String>
}
interface PresenceTransport {
    suspend fun open(permitNewAnonymousUser: Boolean): Boolean
    val connected: Boolean
    val epoch: Long
    val uid: String?
    suspend fun registerDisconnectRemoval(connection: String): Boolean
    suspend fun setPresenceTimestamp(connection: String): Boolean
    suspend fun setLastSeenTimestamp(): Boolean
    suspend fun removePresence(connection: String): Boolean
    suspend fun removeLastSeen(): Boolean
    suspend fun deleteIdentity(): Boolean
    fun purge()
    fun disconnect()
}
enum class PresenceResult { OFF, WAITING, RECORDED, BACKOFF, DELETION_PENDING, DELETED }
class PresenceEngine(private val store: PresenceStore, private val transport: PresenceTransport,
    private val now: () -> Long, private val connectionId: () -> String,
    private val foregroundAllowed: () -> Boolean) {
    private var activeConnection: String? = null
    private var activeEpoch = -1L
    private var lastBeatMs = Long.MIN_VALUE
    private fun enabled() = foregroundAllowed() && store.consent && !store.deletePending
    private fun ready() = enabled() && transport.connected
    private fun valid(s: String) = s.matches(Regex("[A-Za-z0-9_-]{22,64}"))
    private fun failed(): PresenceResult {
        transport.purge()
        transport.disconnect()
        activeConnection = null
        activeEpoch = -1
        return PresenceResult.BACKOFF
    }

    suspend fun step(): PresenceResult {
        if (!foregroundAllowed()) return PresenceResult.OFF
        if (store.deletePending) return deleteOwn()
        if (!enabled()) return PresenceResult.OFF
        try {
            if (!transport.open(!store.hadData && store.boundUid == null)) return failed()
            if (!ready()) return PresenceResult.WAITING
            val uid = transport.uid ?: return failed()
            if (store.boundUid != null && store.boundUid != uid) return failed()
            if (store.boundUid == null) store.boundUid = uid
            val epoch = transport.epoch
            if (activeConnection == null || activeEpoch != epoch) {
                // Only locally remembered connection paths; never look up anyone else's IDs.
                for (id in store.connections.toList()) {
                    if (!ready()) return failed()
                    if (!valid(id) || !transport.removePresence(id)) return failed()
                    store.connections = store.connections - id
                }
                if (!ready() || transport.epoch != epoch || store.connections.size >= 16) return failed()
                val id = connectionId()
                if (!valid(id) || id in store.connections) return failed()
                // Persist before registering or writing. Never discard an unconfirmed path.
                store.connections = store.connections + id
                store.hadData = true
                if (!transport.registerDisconnectRemoval(id)) return failed()
                if (!ready() || transport.epoch != epoch) return failed()
                activeConnection = id
                activeEpoch = epoch
                lastBeatMs = Long.MIN_VALUE
            }
            val id = activeConnection ?: return failed()
            val current = now()
            if (lastBeatMs != Long.MIN_VALUE && current >= lastBeatMs && current-lastBeatMs < 60_000) return PresenceResult.WAITING
            if (!ready() || transport.epoch != activeEpoch) return failed()
            // Both values are SDK server timestamps. No wall-clock value is uploaded.
            if (!transport.setPresenceTimestamp(id)) return failed()
            lastBeatMs = current
            if (!ready() || transport.epoch != activeEpoch) return failed()
            val last = store.lastAttemptMs
            if (last == 0L || current >= last && current-last >= 60_000) {
                store.lastAttemptMs = current // pessimistic throttle also after uncertain acknowledgment
                if (!transport.setLastSeenTimestamp()) return failed()
            }
            return PresenceResult.RECORDED
        } catch (cancel: CancellationException) {
            transport.purge()
            throw cancel
        } catch (_: Exception) { return failed() }
    }

    /** Remove only presence on background; keep daily lastSeen. No new timestamp writes. */
    suspend fun stop() {
        try {
            transport.purge()
            if (transport.connected) {
                for (id in store.connections.toList()) {
                    if (!valid(id) || !transport.connected || !transport.removePresence(id)) break
                    store.connections = store.connections - id
                }
            }
        } finally {
            activeConnection = null; activeEpoch = -1
            transport.purge(); transport.disconnect()
        }
    }

    /** Revoke is persisted before calling this; retry only deletes until confirmed. */
    suspend fun deleteOwn(): PresenceResult {
        if (!foregroundAllowed() || !store.deletePending) return PresenceResult.DELETION_PENDING
        try {
            transport.purge()
            if (!transport.open(false)) return PresenceResult.DELETION_PENDING
            if (transport.uid != null && store.boundUid != null && transport.uid != store.boundUid) return PresenceResult.DELETION_PENDING
            if (transport.uid == null) {
                // Lost credentials cannot be represented as confirmed deletion.
                if (store.hadData || store.connections.isNotEmpty()) return PresenceResult.DELETION_PENDING
            } else {
                if (!transport.connected) return PresenceResult.DELETION_PENDING
                for (id in store.connections.toList()) {
                    if (!foregroundAllowed() || !transport.connected || !valid(id) || !transport.removePresence(id))
                        return PresenceResult.DELETION_PENDING
                    store.connections = store.connections - id
                }
                if (!foregroundAllowed() || !transport.connected || !transport.removeLastSeen())
                    return PresenceResult.DELETION_PENDING
                // Remote data is confirmed absent even if auth deletion is interrupted.
                store.hadData = false; store.lastAttemptMs = 0
                if (!transport.deleteIdentity()) return PresenceResult.DELETION_PENDING
            }
            store.hadData = false; store.lastAttemptMs = 0; store.boundUid = null; store.deletePending = false
            return PresenceResult.DELETED
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { return PresenceResult.DELETION_PENDING }
        finally {
            activeConnection = null; activeEpoch = -1
            transport.purge(); transport.disconnect()
        }
    }
}
