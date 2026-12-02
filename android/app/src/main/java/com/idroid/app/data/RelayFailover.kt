package com.idroid.app.data

import com.idroid.app.IdroidApplication
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Picks the relay to use (ADR-0012), same rules as the Mac's RelayFailover:
 * every device walks the same ordered list (GET /relays, primary first) and
 * uses the first one whose /healthz answers, so the whole group meets on the
 * same relay. The current relay is only dropped after two failed checks in a
 * row; moving back up the list happens on the first good check.
 */
class RelayFailover(private val app: IdroidApplication) {

    private val mutex = Mutex()
    private var failures = 0

    /** Returns true when the active relay changed (the caller reconnects). */
    suspend fun check(): Boolean = mutex.withLock {
        val repo = app.pairingRepository
        val home = repo.loadHome() ?: return false
        val relays = normalized(repo.relays().ifEmpty { listOf(home.relayBaseUrl) })
        val active = repo.activeRelay ?: normalized(listOf(home.relayBaseUrl)).first()

        for (relay in relays) {
            if (relay == active) {
                if (app.relayApiClient.isHealthy(relay)) {
                    failures = 0
                    return false
                }
                failures += 1
                if (failures < 2) return false
                continue
            }
            if (app.relayApiClient.isHealthy(relay)) {
                failures = 0
                // Back on the saved relay: clear the override.
                repo.activeRelay = relay.takeUnless { it == normalized(listOf(home.relayBaseUrl)).first() }
                app.activeRelay.value = repo.activeRelay
                app.onFallbackRelay.value = relays.isNotEmpty() && relay != relays.first()
                return true
            }
        }
        return false
    }

    /** Stores the list the relay handed out; true when it changed. */
    fun updateRelays(list: List<String>): Boolean {
        val normalized = normalized(list)
        if (normalized.isEmpty() || normalized == app.pairingRepository.relays()) return false
        app.pairingRepository.saveRelays(normalized)
        return true
    }

    /** True when the current relay is not the primary: its 401s mean "not synced yet", not "unpaired". */
    fun isOnFallback(): Boolean = app.onFallbackRelay.value

    companion object {
        fun normalized(list: List<String>): List<String> =
            list.map { it.trim().trimEnd('/') }.filter { it.isNotEmpty() }.distinct()
    }
}
