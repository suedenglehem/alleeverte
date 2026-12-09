package dev.rallypulse.capture

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.core.app.ApplicationProvider
import dev.rallypulse.capture.data.extract.DeepseekExtractor
import dev.rallypulse.capture.data.extract.LiteRtLmExtractor
import dev.rallypulse.capture.domain.extraction.ExtractionInput
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Headless on-device proof for the LiteRT-LM backend (2026-12-08): loads the
 * Qwen3 bundle from the models dir and runs one extraction on SYNTHETIC
 * messages only — no club content, no DB (PRD §11). Run via
 * connectedDebugAndroidTest; needs the model file present at
 * files/models/Qwen3_1.7B.litertlm (pushed manually).
 */
@RunWith(AndroidJUnit4::class)
class LiteRtLmModelLoadTest {

    @Test
    fun loadModel_and_extractSyntheticBatch() = runBlocking {
        // In an instrumentation process, getApplicationContext() IS the test
        // app's context (package dev.rallypulse.capture.test) — the only
        // external dir readable by the code under test. The model must be
        // pushed to .../Android/data/dev.rallypulse.capture.test/files/models/.
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val ex = LiteRtLmExtractor(ctx)
        // The instrumentation runs in the MAIN app's process (target uid), so the
        // native loader opens with the main app's permissions. Public /sdcard is
        // openable once READ_EXTERNAL_STORAGE is granted on dev.rallypulse.capture
        // (adb, run before the test). Model path comes in as an instrumentation arg.
        val args = InstrumentationRegistry.getArguments()
        val target = (args["modelPath"] as? String)?.let { File(it) }?.takeIf { it.isFile }
            ?: ex.availableModels.firstOrNull { it.name.startsWith("Qwen3") }
            ?: ex.availableModels.firstOrNull()
            ?: throw AssertionError("no model — pass modelPath= and grant storage to dev.rallypulse.capture")
        assertTrue("engine not initialized", ex.isLoaded)
        android.util.Log.i("litertest", "LOADED ${ex.model}")

        val batch = listOf(
            ExtractionInput(1, "Test", "ATTENDANCE", "2026-12-08T18:20:00+01:00", "Je viens ce soir vers 19h."),
            ExtractionInput(2, "Test", "ANNOUNCEMENTS", "2026-12-08T19:00:00+01:00", "Le club sera fermé demain."),
        )
        val result = ex.extract("Europe/Paris", batch)
        android.util.Log.i("litertest", "events=${result.events.size} preview=${result.rawPreview.take(80)}")
        result.events.forEach {
            android.util.Log.i("litertest", "intent=${it.intent} person=${it.person} date=${it.dateStart}")
        }
        // Grammar decoding should give at least one parsable event; if the
        // model can generate at all, prove it by a non-empty parse.
        assertTrue("no events extracted", result.events.isNotEmpty())
        ex.unload()
    }
}
