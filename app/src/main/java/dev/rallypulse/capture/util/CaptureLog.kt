package dev.rallypulse.capture.util

import android.util.Log

private const val TAG = "RallyPulse"

/** Thin log wrapper — one tag for the whole capture pipeline, no PII in tag lines. */
object CaptureLog {
    fun d(message: String) = runCatching { Log.d(TAG, message) }
    fun w(message: String) = runCatching { Log.w(TAG, message) }
    fun e(message: String, t: Throwable? = null) = runCatching { Log.e(TAG, message, t) }
}
