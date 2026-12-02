package com.orbitwatch.app.notifications

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class OrbitMessagingService : FirebaseMessagingService() {
    @Inject lateinit var registrar: PushRegistrar

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        scope.launch { runCatching { registrar.register(token) } }
    }

    /** Called when a message arrives while the app is in the foreground (background messages are shown by the system). */
    override fun onMessageReceived(message: RemoteMessage) {
        val title = message.notification?.title ?: message.data["title"] ?: return
        val body = message.notification?.body ?: message.data["body"].orEmpty()
        val isStorm = message.data["type"] == "storm"
        Notifications.show(
            context = this,
            notificationId = (message.messageId ?: title).hashCode(),
            channel = if (isStorm) Notifications.CHANNEL_WEATHER else Notifications.CHANNEL_PASSES,
            title = title,
            text = body,
            passId = message.data["passId"],
        )
    }
}
