package dev.rallypulse.capture.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Person
import android.content.Context
import android.os.Build

/**
 * Generates synthetic notifications on this device so the administrator can
 * run a capture walkthrough (PRD 5.2 step 9) without depending on WhatsApp:
 * plain message, messaging-style with senders, a bundled group with a
 * summary, and a long-message truncation probe.
 *
 * The listener receives its own app's notifications, so what the spike records
 * here is exactly what the extraction pipeline sees.
 */
object LocalNotifier {

    private const val CHANNEL_ID = "spike_test"

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "RallyPulse spike test",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
    }

    fun postPlain(context: Context, title: String, text: String) {
        ensureChannel(context)
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_def_app_icon)
            .setContentTitle(title)
            .setContentText(text)
            .build()
        notify(context, 1001, notification)
    }

    fun postMessagingStyle(context: Context, conversationTitle: String, messages: List<Triple<String, String, Long>>) {
        ensureChannel(context)
        if (Build.VERSION.SDK_INT >= 28) {
            val style = Notification.MessagingStyle(Person.Builder().setName("You").build())
            messages.forEach { (sender, text, ts) ->
                style.addMessage(
                    Notification.MessagingStyle.Message(text, ts, Person.Builder().setName(sender).build()),
                )
            }
            postWithConversationTitle(conversationTitle, style, 1002, context)
        } else {
            @Suppress("DEPRECATION")
            val style = Notification.MessagingStyle("You")
            messages.forEach { (sender, text, ts) ->
                @Suppress("DEPRECATION")
                style.addMessage(
                    Notification.MessagingStyle.Message(text, ts, sender),
                )
            }
            postWithConversationTitle(conversationTitle, style, 1002, context)
        }
    }

    private fun postWithConversationTitle(
        conversationTitle: String,
        style: Notification.Style,
        id: Int,
        context: Context,
    ) {
        val extras = android.os.Bundle().apply {
            // Conversation title key — the same key WhatsApp group
            // notifications use; the extractor reads it defensively.
            putCharSequence("android.conversationTitle", conversationTitle)
        }
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_def_app_icon)
            .setStyle(style)
            .setExtras(extras)
            .build()
        notify(context, id, notification)
    }

    fun postBundle(context: Context) {
        ensureChannel(context)
        val groupKey = "spike_group_${System.currentTimeMillis()}"
        for (i in 1..3) {
            val child = Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.sym_def_app_icon)
                .setContentTitle("Membre $i")
                .setContentText("Je viens à ${18 + i}h (spike bundle $i)")
                .setGroup(groupKey)
                .build()
            notify(context, 2000 + i, child)
        }
        val summary = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_def_app_icon)
            .setContentTitle("Club Ping — spike bundle")
            .setStyle(Notification.InboxStyle().setSummaryText("3 messages"))
            .setGroup(groupKey)
            .setGroupSummary(true)
            .build()
        notify(context, 2100, summary)
    }

    /** Long text probe: does the platform deliver full EXTRA_BIG_TEXT to listeners? */
    fun postLongMessage(context: Context) {
        ensureChannel(context)
        val long = (1..40).joinToString(" ") { n -> "mot$n je viens à 19h club ping" }
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_def_app_icon)
            .setContentTitle("Long-message probe")
            .setContentText("je viens à 19h (aperçu)")
            .setStyle(Notification.BigTextStyle().bigText(long))
            .build()
        notify(context, 1003, notification)
    }

    private fun notify(context: Context, id: Int, notification: Notification) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { manager.notify(id, notification) }
    }
}
