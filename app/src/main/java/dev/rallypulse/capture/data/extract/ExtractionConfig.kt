package dev.rallypulse.capture.data.extract

import android.content.Context

/**
 * DeepSeek/API settings in app-private SharedPreferences (API key never in
 * Room, never in logs or exports). Empty key = API mode disabled.
 */
class ExtractionConfig(context: Context) {

    private val prefs = context.getSharedPreferences("extraction", Context.MODE_PRIVATE)

    var baseUrl: String
        get() = prefs.getString(KEY_BASE, DEFAULT_BASE) ?: DEFAULT_BASE
        set(value) = prefs.edit().putString(KEY_BASE, value.trim()).apply()

    var apiKey: String
        get() = prefs.getString(KEY_KEY, "") ?: ""
        set(value) = prefs.edit().putString(KEY_KEY, value.trim()).apply()

    var model: String
        get() = prefs.getString(KEY_MODEL, DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(value) = prefs.edit().putString(KEY_MODEL, value.trim()).apply()

    val isConfigured: Boolean get() = apiKey.isNotBlank() && baseUrl.isNotBlank()

    companion object {
        const val DEFAULT_BASE = "https://api.deepseek.com/v1"
        // Current DeepSeek chat model (docs: served by DeepSeek-V4.1-Flash-1017).
        const val DEFAULT_MODEL = "deepseek-flash"
        private const val KEY_BASE = "api_base"
        private const val KEY_KEY = "api_key"
        private const val KEY_MODEL = "api_model"
    }
}
