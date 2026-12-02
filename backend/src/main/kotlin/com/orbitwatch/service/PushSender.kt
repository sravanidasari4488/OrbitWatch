package com.orbitwatch.service

import com.google.auth.oauth2.GoogleCredentials
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.AndroidConfig
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingException
import com.google.firebase.messaging.Message
import com.google.firebase.messaging.MessagingErrorCode
import com.google.firebase.messaging.Notification
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.io.FileInputStream

enum class PushResult { SENT, INVALID_TOKEN, FAILED }

interface PushSender {
    suspend fun send(token: String, title: String, body: String, data: Map<String, String>): PushResult
}

/** Used when no Firebase credentials are configured: alerts are written to the log so the pipeline can be exercised. */
class LoggingPushSender : PushSender {
    private val log = LoggerFactory.getLogger(LoggingPushSender::class.java)

    override suspend fun send(token: String, title: String, body: String, data: Map<String, String>): PushResult {
        log.info("[push:dry-run] to=...{} title='{}' body='{}' data={}", token.takeLast(6), title, body, data)
        return PushResult.SENT
    }
}

/** Sends real Android notifications through Firebase Cloud Messaging (HTTP v1 via the Admin SDK). */
class FcmPushSender(credentialsPath: String) : PushSender {
    private val log = LoggerFactory.getLogger(FcmPushSender::class.java)
    private val messaging: FirebaseMessaging

    init {
        val app = FirebaseApp.getApps().firstOrNull() ?: FileInputStream(credentialsPath).use { stream ->
            FirebaseApp.initializeApp(
                FirebaseOptions.builder().setCredentials(GoogleCredentials.fromStream(stream)).build(),
            )
        }
        messaging = FirebaseMessaging.getInstance(app)
    }

    override suspend fun send(token: String, title: String, body: String, data: Map<String, String>): PushResult =
        withContext(Dispatchers.IO) {
            val message = Message.builder()
                .setToken(token)
                .setNotification(Notification.builder().setTitle(title).setBody(body).build())
                .putAllData(data)
                .setAndroidConfig(AndroidConfig.builder().setPriority(AndroidConfig.Priority.HIGH).build())
                .build()
            try {
                messaging.send(message)
                PushResult.SENT
            } catch (e: FirebaseMessagingException) {
                when (e.messagingErrorCode) {
                    MessagingErrorCode.UNREGISTERED, MessagingErrorCode.INVALID_ARGUMENT -> PushResult.INVALID_TOKEN
                    else -> {
                        log.warn("FCM send failed: {}", e.message)
                        PushResult.FAILED
                    }
                }
            }
        }

    companion object {
        fun create(path: String): PushSender =
            if (path.isBlank()) LoggingPushSender() else FcmPushSender(path)
    }
}
