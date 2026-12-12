package com.nemotech.webapp

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * Receives Firebase Cloud Messaging pushes.
 * Send from Firebase console (topic "all") or your server with optional data key "url"
 * pointing at a page on your own domain — any other URL is ignored.
 */
class PushService : FirebaseMessagingService() {

    override fun onMessageReceived(message: RemoteMessage) {
        val title = (message.notification?.title ?: message.data["title"])
            ?.take(80)?.ifBlank { null } ?: getString(R.string.app_name)
        val body = (message.notification?.body ?: message.data["body"])
            ?.take(400)?.ifBlank { null } ?: return
        val url = message.data[Notifications.EXTRA_URL]?.takeIf { UrlPolicy.isInternal(it) }
        Notifications.show(this, title, body, url)
    }

    override fun onNewToken(token: String) {
        // Broadcasts go to the "all" topic (subscribed in MainActivity).
        // To target single users, send this token to your backend over HTTPS here.
    }
}
