package dev.rallypulse.capture.capture

import android.app.Notification
import android.app.Person
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification

/**
 * Maps a raw StatusBarNotification onto a CaptureRecord.
 *
 * Intentionally WIDE: the Phase 0 goal is to learn what WhatsApp actually
 * exposes, so every readable extras key is dumped; content is clipped, not
 * hidden. Hidden/@UnsupportedAppUsage members are reached via reflection so
 * the spike compiles against any android.jar >= 26 and records null where the
 * runtime does not expose a field — exactly the honest-capture behavior the
 * PRD requires (PRD 5.4, 12).
 */
object NotificationExtrasExtractor {

    fun extract(sbn: StatusBarNotification, receivedAtEpochMs: Long, context: Context): CaptureRecord {
        val sbnPackage = runCatching { sbn.packageName }.getOrNull()
        val notification = runCatching { sbn.notification }.getOrNull()

        val key = if (Build.VERSION.SDK_INT >= 29) runCatching { sbn.key }.getOrNull() else null
        val groupKey = runCatching { sbn.groupKey }.getOrNull()
        val isGroupSummary = notification?.let { Reflection.callBoolean(it, "isGroupSummary") } ?: false
        val postTime = runCatching { sbn.postTime }.getOrNull()
        val visibility = runCatching { notification?.visibility }.getOrNull()
        val flags = runCatching { notification?.flags ?: 0 }.getOrDefault(0)

        val extras = runCatching { notification?.extras }.getOrNull()
        val template = notification?.let { Reflection.callString(it, "getTemplate") }
            // Hidden-API restriction blocks getTemplate on EMUI; the style class
            // is present as an extras entry, so fall back to it.
            ?: runCatching {
                extras?.getCharSequence("android.template")?.toString()
            }.getOrNull()
        val title = readCharSequence(extras, Notification.EXTRA_TITLE)
        val titleBig = readCharSequence(extras, Notification.EXTRA_TITLE_BIG)
        val text = readCharSequence(extras, Notification.EXTRA_TEXT)
        val bigText = readCharSequence(extras, Notification.EXTRA_BIG_TEXT)
        val subText = readCharSequence(extras, Notification.EXTRA_SUB_TEXT)
        val contentInfo = readCharSequence(extras, Notification.EXTRA_INFO_TEXT)
        val conversationTitle = readCharSequence(extras, Notification.EXTRA_CONVERSATION_TITLE)

        val textLines = runCatching {
            extras?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.map { it?.toString().orEmpty() }
                ?.filter { it.isNotEmpty() }
                ?.map { PureCapture.clip(it, MAX_LINE_CHARS).orEmpty() }
        }.getOrNull()?.takeIf { it.isNotEmpty() }

        val messages = runCatching { readMessages(extras) }.getOrNull()?.takeIf { it.isNotEmpty() }

        val extrasKeyNames = runCatching {
            extras?.keySet()?.sorted() ?: emptyList()
        }.getOrDefault(emptyList())

        val extrasSummary = runCatching { summarizeExtras(extras) }.getOrDefault(emptyMap())

        val completeness = PureCapture.classifyCompleteness(
            title = title,
            text = text,
            bigText = bigText,
            textLines = textLines,
            messages = messages,
        )

        val channel = runCatching {
            val channelId = notification?.channelId ?: return@runCatching null
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
                as android.app.NotificationManager
            manager.getNotificationChannel(channelId)?.let { ch ->
                "${ch.name} (id ${ch.id}, importance ${ch.importance})"
            }
        }.getOrNull()

        val contentForDedupe = buildString {
            append(title.orEmpty()); append('‖'); append(text.orEmpty()); append('‖')
            append(bigText.orEmpty()); append('‖')
            textLines?.forEach { append(it); append('‖') }
            messages?.forEach { append(it.text.orEmpty()); append('‖') }
        }

        return CaptureRecord(
            kind = PayloadKind.POSTED,
            receivedAtEpochMs = receivedAtEpochMs,
            packageName = sbnPackage,
            notificationKey = key,
            groupKey = groupKey,
            isGroupSummary = isGroupSummary,
            channel = channel,
            template = template,
            postTimeEpochMs = postTime,
            visibility = visibility,
            flags = PureCapture.decodeFlags(flags),
            rawFlagsHex = PureCapture.rawFlags(flags),
            title = PureCapture.clip(title, MAX_TEXT_CHARS),
            titleBig = PureCapture.clip(titleBig, MAX_TEXT_CHARS),
            text = PureCapture.clip(text, MAX_TEXT_CHARS),
            bigText = PureCapture.clip(bigText, MAX_TEXT_CHARS),
            subText = PureCapture.clip(subText, MAX_TEXT_CHARS),
            contentInfo = PureCapture.clip(contentInfo, MAX_TEXT_CHARS),
            textLines = textLines,
            messages = messages,
            extrasKeyNames = extrasKeyNames,
            extrasSummary = extrasSummary,
            contentCompleteness = completeness,
            conversationTitle = PureCapture.clip(conversationTitle, MAX_TEXT_CHARS),
            dedupeKey = PureCapture.dedupeKey(sbnPackage, key, contentForDedupe, postTime),
            isAppNotification = if (Build.VERSION.SDK_INT >= 29)
                Reflection.callBoolean(sbn, "isAppNotification") ?: true
            else true,
        )
    }

    private fun readCharSequence(extras: Bundle?, key: String): String? =
        runCatching { extras?.getCharSequence(key)?.toString() }.getOrNull()

    private fun readMessages(extras: Bundle?): List<CapturedMessage> {
        @Suppress("DEPRECATION")
        val raw = extras?.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return emptyList()
        val viaHelper = if (Build.VERSION.SDK_INT >= 28)
            runCatching {
                Notification.MessagingStyle.Message.getMessagesFromBundleArray(raw)
                    ?.filterNotNull()
                    ?.map { m ->
                        val person = runCatching { m.senderPerson }.getOrNull()
                        CapturedMessage(
                            senderName = extractSenderName(m),
                            senderPersonKey = runCatching { person?.key }.getOrNull(),
                            senderPersonUri = runCatching { person?.uri?.toString() }.getOrNull(),
                            text = runCatching { m.text?.toString() }.getOrNull(),
                            timestampMs = runCatching { m.timestamp }.getOrNull(),
                        )
                    }
            }.getOrNull().orEmpty()
        else emptyList()
        if (viaHelper.isNotEmpty()) return viaHelper

        // EMUI (and hidden-API restrictions) deliver elements as raw Bundles.
        // Decode them by their documented AOSP keys; record the bundle keySet
        // in extrasSummary so the Phase 0 report knows what THIS device exposes.
        return raw.mapNotNull { item ->
            val bundle = item as? Bundle ?: return@mapNotNull null
            decodeMessageBundle(bundle)
        }
    }

    private fun decodeMessageBundle(bundle: Bundle): CapturedMessage? = runCatching {
        val text = bundle.getCharSequence("text")?.toString()
        val timestamp = runCatching { bundle.getLong("time") }.getOrNull()
        var key: String? = null
        var uri: String? = null
        val sender = bundle.getCharSequence("sender")?.toString()
            ?: runCatching {
                // Person serialized as a sub-bundle under "sender".
                val person = bundle.getBundle("sender") ?: return@runCatching null
                // AOSP Person stores its fields flat in its own bundle: stable
                // identity (if WhatsApp set one) lives in "key" / "uri".
                key = person.getString("key")
                uri = person.getString("uri")
                person.getCharSequence("name")?.toString()
                    ?: person.getCharSequence("android.name")?.toString()
            }.getOrNull()
        CapturedMessage(
            senderName = sender,
            senderPersonKey = key,
            senderPersonUri = uri,
            text = text,
            timestampMs = timestamp,
        )
    }.getOrNull()

    private fun extractSenderName(m: Notification.MessagingStyle.Message): String? {
        if (Build.VERSION.SDK_INT >= 28) {
            val personName = runCatching { m.senderPerson?.name?.toString() }.getOrNull()
            if (!personName.isNullOrBlank()) return personName
        }
        return runCatching { m.sender?.toString() }.getOrNull()
    }

    private fun summarizeExtras(extras: Bundle?): Map<String, String> {
        if (extras == null) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (key in extras.keySet().sorted()) {
            val value = runCatching { extras.get(key) }.getOrNull() ?: continue
            val rendered = when (value) {
                is CharSequence -> value.toString()
                is Number, is Boolean -> value.toString()
                is IntArray, is LongArray, is BooleanArray -> value.toString()
                is Array<*> -> "Array[${value.size}] of ${value.firstOrNull()?.javaClass?.name ?: "null"}"
                is List<*> -> "List[${value.size}]"
                is Bundle -> "Bundle[${runCatching { value.keySet().size }.getOrDefault(0)}]"
                is android.os.Parcelable -> value.javaClass.simpleName
                is android.net.Uri -> value.toString()
                else -> value.javaClass.simpleName
            }
            out[key] = rendered.take(MAX_EXTRAS_VALUE_CHARS)
        }
        return out
    }

    const val MAX_TEXT_CHARS = 2000
    const val MAX_LINE_CHARS = 400
    const val MAX_EXTRAS_VALUE_CHARS = 120
}
