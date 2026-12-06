package com.idroid.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.idroid.app.data.ClipboardSettings
import com.idroid.app.data.ClipboardSyncState
import com.idroid.app.data.FileShareResponder
import com.idroid.app.data.PairingRepository
import com.idroid.app.data.RelayApiClient
import com.idroid.app.data.SaveLocationRepository
import com.idroid.app.data.SharedFoldersRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

class IdroidApplication : Application() {

    val pairingRepository: PairingRepository by lazy { PairingRepository(this) }
    val relayApiClient: RelayApiClient by lazy { RelayApiClient() }
    val saveLocationRepository: SaveLocationRepository by lazy { SaveLocationRepository(this) }
    val clipboardSettings: ClipboardSettings by lazy { ClipboardSettings(this) }
    val clipboardSyncState = ClipboardSyncState()
    val sharedFoldersRepository: SharedFoldersRepository by lazy { SharedFoldersRepository(this) }
    val aiSettingsRepository: com.idroid.app.data.AiSettingsRepository by lazy { com.idroid.app.data.AiSettingsRepository(this) }
    val sshKeyStore: com.idroid.app.data.SshKeyStore by lazy { com.idroid.app.data.SshKeyStore(this) }
    val fileShareResponder: FileShareResponder by lazy { FileShareResponder(this, sharedFoldersRepository, relayApiClient) }

    /** Process-wide scope for fire-and-forget uploads that must outlive a short-lived activity. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Relay websocket events ("new_item", "devices_changed") forwarded by
     * RelaySyncService, so an open screen refreshes without polling.
     */
    val relayEvents = MutableSharedFlow<String>(extraBufferCapacity = 16)

    /** Whether RelaySyncService's websocket to the relay is currently open. */
    val relayConnected = MutableStateFlow(false)

    /** Relay picked by [relayFailover] instead of the saved one (ADR-0012); null = saved relay. */
    val activeRelay = MutableStateFlow<String?>(null)

    /** True while the group is on a backup relay (the primary is down). */
    val onFallbackRelay = MutableStateFlow(false)

    val relayFailover: com.idroid.app.data.RelayFailover by lazy { com.idroid.app.data.RelayFailover(this) }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        val manager = getSystemService(NotificationManager::class.java)

        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SYNC,
                getString(R.string.notification_channel_sync_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = getString(R.string.notification_channel_sync_description) },
        )

        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_INCOMING,
                getString(R.string.notification_channel_incoming_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = getString(R.string.notification_channel_incoming_description) },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_AGENTS,
                getString(R.string.notification_channel_agents_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = getString(R.string.notification_channel_agents_description) },
        )
    }

    companion object {
        const val CHANNEL_SYNC = "idroid_sync"
        const val CHANNEL_INCOMING = "idroid_incoming"
        const val CHANNEL_AGENTS = "idroid_agents"
    }
}
