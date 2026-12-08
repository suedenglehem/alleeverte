package dev.rallypulse.capture.capture

/**
 * Reflective accessors for notification APIs.
 *
 * The SDK android.jar on this machine is a reduced stub missing several
 * public API members (getActiveNotifications, NotificationRecord,
 * isAppNotification, visibility/flags/template getters, …). Reflection makes
 * the spike compile against ANY android.jar >= 26 and record what the runtime
 * actually offers — on devices below the API level of a method, the lookup
 * simply fails and the field stays null. That is exactly the honest-capture
 * behavior the PRD requires (PRD 5.4, 12).
 */
object Reflection {

    fun callAny(target: Any, methodName: String): Any? =
        runCatching { target.javaClass.getMethod(methodName).invoke(target) }.getOrNull()

    inline fun <reified T> call(target: Any, methodName: String): T? =
        runCatching { target.javaClass.getMethod(methodName).invoke(target) as? T }.getOrNull()

    fun callInt(target: Any, methodName: String): Int? =
        runCatching { target.javaClass.getMethod(methodName).invoke(target) as? Int }.getOrNull()

    fun callLong(target: Any, methodName: String): Long? =
        runCatching { target.javaClass.getMethod(methodName).invoke(target) as? Long }.getOrNull()

    fun callBoolean(target: Any, methodName: String): Boolean? =
        runCatching { target.javaClass.getMethod(methodName).invoke(target) as? Boolean }.getOrNull()

    fun callString(target: Any, methodName: String): String? =
        runCatching { target.javaClass.getMethod(methodName).invoke(target) as? String }.getOrNull()
}
