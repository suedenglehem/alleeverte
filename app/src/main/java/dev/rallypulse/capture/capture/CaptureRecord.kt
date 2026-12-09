package dev.rallypulse.capture.capture

import kotlinx.serialization.Serializable

/**
 * Versioned record of ONE notification as captured by the Phase 0 spike.
 *
 * The point of this spike (PRD §14 Phase 0) is to document exactly what a
 * notification exposes on the target device — no assumptions. Every field is
 * nullable because notification payloads are inconsistent; "absent" must stay
 * visibly absent, never guessed.
 */
@Serializable
data class CaptureRecord(
    val schemaVersion: Int = SCHEMA_VERSION,
    val kind: PayloadKind,
    val receivedAtEpochMs: Long,
    val packageName: String? = null,
    val notificationKey: String? = null,
    val groupKey: String? = null,
    val isGroupSummary: Boolean = false,
    val channel: String? = null,
    val template: String? = null,
    val postTimeEpochMs: Long? = null,
    val visibility: Int? = null,
    val flags: List<String> = emptyList(),
    val rawFlagsHex: String? = null,
    val title: String? = null,
    val titleBig: String? = null,
    val text: String? = null,
    val bigText: String? = null,
    val subText: String? = null,
    val contentInfo: String? = null,
    val textLines: List<String>? = null,
    val messages: List<CapturedMessage>? = null,
    val extrasKeyNames: List<String> = emptyList(),
    val extrasSummary: Map<String, String> = emptyMap(),
    val contentCompleteness: ContentCompleteness = ContentCompleteness.UNKNOWN,
    val dedupeKey: String? = null,
    val contentStored: Boolean = true,
    /** Group/conversation title as exposed by the notification, when present. */
    val conversationTitle: String? = null,
    /** NotificationRecord.isEssential (API 29+): policy-relevant conversation flag. */
    val isEssential: Boolean = false,
    /** NotificationRecord.isAppNotification (API 29+). */
    val isAppNotification: Boolean = true,
) {
    companion object {
        const val SCHEMA_VERSION = 1
    }
}

@Serializable
enum class PayloadKind {
    POSTED,
    REMOVED,
    LISTENER_CONNECTED,
    LISTENER_DISCONNECTED,
    NON_TARGET_METADATA,
    TEST_LOCAL,
}

@Serializable
data class CapturedMessage(
    val senderName: String? = null,
    val text: String? = null,
    val timestampMs: Long? = null,
    /**
     * Android Person.key — an app-provided stable per-sender identifier
     * (WhatsApp may set it; when present it beats display-name matching,
     * which cannot separate two members sharing a nickname).
     */
    val senderPersonKey: String? = null,
    /** Android Person.uri when present (contact lookup hint, never used for network). */
    val senderPersonUri: String? = null,
)

/**
 * Honest completeness label (PRD 5.4, 9.5): we can suspect truncation from
 * ellipsis and empty payloads, but we can never prove completeness.
 */
@Serializable
enum class ContentCompleteness {
    FULL_SUSPECTED,
    SUSPECTED_TRUNCATED,
    EMPTY,
    PARTIAL_METADATA_ONLY,
    UNKNOWN,
}
