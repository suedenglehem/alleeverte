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

    /** Periodic auto-extraction interval in minutes (user 2026-12-09: default 15,
     *  allowed 5..60). Clamped on write so a bad value can never reach the ticker. */
    var llmPeriodMinutes: Int
        get() = prefs.getInt(KEY_LLM_PERIOD, DEFAULT_LLM_PERIOD)
        set(value) = prefs.edit().putInt(KEY_LLM_PERIOD, value.coerceIn(MIN_LLM_PERIOD, MAX_LLM_PERIOD)).apply()

    /** Wall-clock ms of the last LLM extraction run — shown in Paramètres as
     *  "il y a N min" (user 2026-12-09). 0 = never ran. */
    var lastLlmRunMs: Long
        get() = prefs.getLong(KEY_LLM_LAST_RUN, 0L)
        set(value) = prefs.edit().putLong(KEY_LLM_LAST_RUN, value).apply()

    /** Capture suspended by the user (Messages → "suspendre", user 2026-12-11):
     *  the listener ignores every posted notification while this is set; the
     *  app re-shows the "capture arrêtée" warning at each launch. */
    var captureSuspended: Boolean
        get() = prefs.getBoolean(KEY_SUSPENDED, false)
        set(value) = prefs.edit().putBoolean(KEY_SUSPENDED, value).apply()

    /** LAN debug API switch (user 2026-12-11: Paramètres option "API réseau
     *  local (debug)") — starts the no-auth HTTP mirror on port 8444. Default
     *  OFF; never persisted as on across launches is NOT required, the switch
     *  is a debug tool the user flips deliberately. */
    var lanApiEnabled: Boolean
        get() = prefs.getBoolean(KEY_LAN_API, false)
        set(value) = prefs.edit().putBoolean(KEY_LAN_API, value).apply()

    /** Watchdog (user 2026-12-15: "capture of messages stops without any
     *  reason! is there any way to restart app periodically?"): an alarm every
     *  llmPeriodMinutes re-assures the keep-alive service, re-requests the
     *  listener binding, and relaunches the UI when the phone allows it.
     *  Default ON. */
    var watchdogEnabled: Boolean
        get() = prefs.getBoolean(KEY_WATCHDOG, true)
        set(value) = prefs.edit().putBoolean(KEY_WATCHDOG, value).apply()

    /** Sub-option: the watchdog may raise the AVTT screen (full-screen-intent
     *  notification). Default ON, per the user's 2026-12-15 request. */
    var watchdogUiRestart: Boolean
        get() = prefs.getBoolean(KEY_WATCHDOG_UI, true)
        set(value) = prefs.edit().putBoolean(KEY_WATCHDOG_UI, value).apply()

    /** Stop flag (user 2027-01-01: "Arrêter l'appli" in Paramètres). Persisted
     *  so a process that survives the kill (START_STICKY service, or the
     *  keeper job / watchdog alarm firing later) sees it and stays down.
     *  Cleared only by an explicit reopen (MainActivity.onCreate). */
    var appStopped: Boolean
        get() = prefs.getBoolean(KEY_APP_STOPPED, false)
        set(value) = prefs.edit().putBoolean(KEY_APP_STOPPED, value).apply()

    /** When the next watchdog alarm is due (0 = not armed) — shown in
     *  Paramètres so the user sees the heartbeat is live. */
    var watchdogNextMs: Long
        get() = prefs.getLong(KEY_WATCHDOG_NEXT, 0L)
        set(value) = prefs.edit().putLong(KEY_WATCHDOG_NEXT, value).apply()

    private companion object {
        const val KEY_ONBOARDED = "onboarded"
        const val KEY_PRESETS = "presets_seeded"
        const val KEY_TZ = "timezone_id"
        const val KEY_SLOT = "slot_minutes"
        const val KEY_DIAG = "diagnostics_enabled"
        const val KEY_LLM_PERIOD = "llm_period_minutes"
        const val KEY_LLM_LAST_RUN = "llm_last_run_ms"
        const val KEY_SUSPENDED = "capture_suspended"
        const val KEY_LAN_API = "lan_api_enabled"
        const val KEY_WATCHDOG = "watchdog_enabled"
        const val KEY_WATCHDOG_UI = "watchdog_ui_restart"
        const val KEY_WATCHDOG_NEXT = "watchdog_next_ms"
        const val KEY_APP_STOPPED = "app_stopped"
        const val DEFAULT_LLM_PERIOD = 15
        const val MIN_LLM_PERIOD = 5
        const val MAX_LLM_PERIOD = 60
    }
}
