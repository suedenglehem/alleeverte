package dev.rallypulse.capture.data.prefs

import android.content.Context
import java.util.TimeZone

/**
 * Onboarding + club configuration state (PRD 5.2/5.3, §8 club config).
 * Small by design: everything durable (groups, messages) lives in Room;
 * this holds only what Room does not model (steps completed, timezone, slots).
 */
class OnboardingStore(context: Context) {

    private val prefs = context.getSharedPreferences("onboarding", Context.MODE_PRIVATE)

    var onboarded: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDED, false)
        set(value) = prefs.edit().putBoolean(KEY_ONBOARDED, value).apply()

    /** Club group presets are seeded once (names are redefinable later in settings). */
    var presetsSeeded: Boolean
        get() = prefs.getBoolean(KEY_PRESETS, false)
        set(value) = prefs.edit().putBoolean(KEY_PRESETS, value).apply()

    /** Europe/Paris for the club (PRD §3.3) — stored as ID, resolved at use site. */
    var timezoneId: String
        get() = prefs.getString(KEY_TZ, "Europe/Paris") ?: "Europe/Paris"
        set(value) = prefs.edit().putString(KEY_TZ, value).apply()

    /** Attendance slot size in minutes (PRD: slot 30/60 configurable). */
    var slotMinutes: Int
        get() = prefs.getInt(KEY_SLOT, 30)
        set(value) = prefs.edit().putInt(KEY_SLOT, value.coerceIn(15, 120)).apply()

    var diagnosticsEnabled: Boolean
        get() = prefs.getBoolean(KEY_DIAG, false)
        set(value) = prefs.edit().putBoolean(KEY_DIAG, value).apply()

    private companion object {
        const val KEY_ONBOARDED = "onboarded"
        const val KEY_PRESETS = "presets_seeded"
        const val KEY_TZ = "timezone_id"
        const val KEY_SLOT = "slot_minutes"
        const val KEY_DIAG = "diagnostics_enabled"
    }
}
