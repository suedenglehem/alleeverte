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

    /** Active backend tab ("litert" | "deepseek") — persisted 2026-12-08 so the
     *  user's LiteRT-LM pick survives "Retour" *and* app restarts. */
    var backend: String
        get() = prefs.getString(KEY_BACKEND, DEFAULT_BACKEND) ?: DEFAULT_BACKEND
        set(value) = prefs.edit().putString(KEY_BACKEND, value.trim()).apply()

    /** Last LiteRT-LM bundle the app loaded — auto-load target (user 2026-12-08:
     *  the model must load by itself when the LiteRT tab is active, no manual tap). */
    var lastLitertModel: String
        get() = prefs.getString(KEY_LITERT_MODEL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LITERT_MODEL, value.trim()).apply()

    /** .litertlm download source (user 2026-12-08: "download model" button;
     *  the URL is pre-configured in the install package —
     *  [DEFAULT_MODEL_URL] — and overridable here for admins who want
     *  another model). Empty field = use the baked default. */
    var modelUrl: String
        get() = prefs.getString(KEY_MODEL_URL, DEFAULT_MODEL_URL) ?: DEFAULT_MODEL_URL
        set(value) = prefs.edit().putString(KEY_MODEL_URL, value.trim()).apply()

    /** First-run consent asked once (user 2026-12-08: on first launch the app
     *  ASKS before downloading the 1.7 Go model; OK = download, decline = never ask again). */
    var litertAsked: Boolean
        get() = prefs.getBoolean(KEY_LITERT_ASKED, false)
        set(value) = prefs.edit().putBoolean(KEY_LITERT_ASKED, value).apply()

    /** User accepted the model download — silent auto-fetch is allowed ONLY
     *  after this yes (never fetch 1.7 Go of network without the user's OK). */
    var litertAccepted: Boolean
        get() = prefs.getBoolean(KEY_LITERT_ACCEPTED, false)
        set(value) = prefs.edit().putBoolean(KEY_LITERT_ACCEPTED, value).apply()

    val isConfigured: Boolean get() = apiKey.isNotBlank() && baseUrl.isNotBlank()

    companion object {
        const val DEFAULT_BASE = "https://api.deepseek.com/v1"
        // Current DeepSeek chat model (docs: served by DeepSeek-V4.1-Flash-1017).
        const val DEFAULT_MODEL = "deepseek-flash"
        const val BACKEND_LITERT = "litert"
        const val BACKEND_DEEPSEEK = "deepseek"
        const val DEFAULT_BACKEND = BACKEND_LITERT // on-device is the primary path
        // Model source (user 2026-12-08, model switched 2026-12-09): the app
        // ships knowing where the .litertlm lives. The slim APK fetches it on
        // first run with progress; the "AVTT complet" APK carries it baked in
        // the assets (as ordered chunks — see LiteRtLmExtractor.installBakedModel).
        // URL VERIFIED 2026-12-10 by HEAD request: X-Linked-Size 2342895616 —
        // byte-for-byte the file on the phone (Ministral-3-3B-Reasoning-2512).
        const val DEFAULT_MODEL_URL =
            "https://huggingface.co/litert-community/Ministral-3-3B-Reasoning-2512/resolve/main/model.litertlm"
        private const val KEY_BASE = "api_base"
        private const val KEY_KEY = "api_key"
        private const val KEY_MODEL = "api_model"
        private const val KEY_BACKEND = "extract_backend"
        private const val KEY_LITERT_MODEL = "litert_model"
        private const val KEY_MODEL_URL = "litert_model_url"
        private const val KEY_LITERT_ASKED = "litert_asked"
        private const val KEY_LITERT_ACCEPTED = "litert_accepted"
    }
}
