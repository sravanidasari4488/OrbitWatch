package com.orbitwatch.app.notifications

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.orbitwatch.app.data.DeviceRepository
import com.orbitwatch.app.data.local.SessionStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Registers this device's FCM token with the backend so it can send server-driven alerts.
 * Push is optional: without a google-services.json Firebase is not initialised and this is a no-op,
 * while on-device WorkManager alerts keep working.
 */
@Singleton
class PushRegistrar @Inject constructor(
    @ApplicationContext private val context: Context,
    private val devices: DeviceRepository,
    private val session: SessionStore,
) {
    val isConfigured: Boolean get() = FirebaseApp.getApps(context).isNotEmpty()

    suspend fun sync(): Boolean {
        if (!isConfigured || !session.isLoggedIn.first()) return false
        val token = FirebaseMessaging.getInstance().token.await()
        devices.register(token)
        return true
    }

    suspend fun register(token: String) {
        if (session.isLoggedIn.first()) devices.register(token)
    }
}
