package dev.rallypulse.capture.capture

import java.security.MessageDigest

/**
 * Pure (framework-free) capture logic — the part the Phase 0 spike can unit
 * test on the JVM without Robolectric. Deterministic helpers only.
 */
object PureCapture {

    /** Stable dedupe key: same package + key + content hash = same logical message. */
    fun dedupeKey(packageName: String?, notificationKey: String?, content: String?, postTimeMs: Long?): String {
        val contentHash = sha1((content ?: "") + "|" + (postTimeMs?.toString() ?: ""))
        return "$packageName|$notificationKey|$contentHash"
    }

    fun sha1(input: String): String =
        MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun clip(s: String?, maxChars: Int): String? = s?.take(maxChars)

    /**
     * Completeness heuristic. Deliberately conservative: we mark "suspected
     * truncated" on ellipsis markers and "EMPTY" when nothing readable exists,
     * but a clean payload is only FULL_SUSPECTED — the platform can never
     * prove a message was delivered complete.
     */
    fun classifyCompleteness(
        title: String?,
        text: String?,
        bigText: String?,
        textLines: List<String>?,
        messages: List<CapturedMessage>?,
    ): ContentCompleteness {
        val readable = listOfNotNull(title, text, bigText)
            .any { it.isNotBlank() } ||
            textLines?.isNotEmpty() == true ||
            messages?.isNotEmpty() == true
        if (!readable) return ContentCompleteness.EMPTY

        val hasEllipsis = listOfNotNull(text, bigText)
            .any { t -> t.trimEnd().endsWith("…") || t.trimEnd().endsWith("...") }
        return if (hasEllipsis) ContentCompleteness.SUSPECTED_TRUNCATED
        else ContentCompleteness.FULL_SUSPECTED
    }

    /**
     * Flag-bit decoder (only flags relevant to capture health, PRD 5.4).
     * Public constants (FLAG_GROUP_SUMMARY/AUTO_CANCEL/NO_CLEAR/
     * FOREGROUND_SERVICE/LOCAL_ONLY) decoded exactly; LOW_EMPHASIS is a hidden
     * flag (best-effort bit). Unknown bits are left to the raw hex field.
     */
    fun decodeFlags(flags: Int): List<String> = buildList {
        if (flags and FLAG_GROUP_SUMMARY != 0) add("GROUP_SUMMARY")
        if (flags and FLAG_AUTO_CANCEL != 0) add("AUTO_CANCEL")
        if (flags and FLAG_NO_CLEAR != 0) add("NO_CLEAR")
        if (flags and FLAG_LOW_EMPHASIS != 0) add("LOW_EMPHASIS?")
        if (flags and FLAG_FOREGROUND_SERVICE != 0) add("FOREGROUND_SERVICE")
        if (flags and FLAG_LOCAL_ONLY != 0) add("LOCAL_ONLY")
    }

    fun rawFlags(flags: Int): String = "0x%04x".format(flags)

    // Public android.app.Notification constants (values fixed by the platform).
    const val FLAG_GROUP_SUMMARY = 1 shl 9
    const val FLAG_AUTO_CANCEL = 1 shl 2
    const val FLAG_NO_CLEAR = 1 shl 1
    const val FLAG_FOREGROUND_SERVICE = 1 shl 11
    const val FLAG_LOCAL_ONLY = 1 shl 16
    // Hidden flag, best-effort bit — labeled with '?' in decodeFlags.
    const val FLAG_LOW_EMPHASIS = 1 shl 12

    /**
     * Package filter (PRD 13.1: non-target notifications discarded without
     * storing content). Spike watches the WhatsApp family; the listener also
     * accepts the spike's OWN package so the built-in test notifications
     * exercise the full capture path without WhatsApp.
     */
    fun isTargetPackage(packageName: String?, selfPackage: String? = null): Boolean =
        packageName in TARGET_PACKAGES || (selfPackage != null && packageName == selfPackage)

    val TARGET_PACKAGES: Set<String> = setOf(
        "com.whatsapp",
        "com.whatsapp.w4b",
    )
}
