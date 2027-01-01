package dev.rallypulse.capture.data.db

import dev.rallypulse.capture.domain.extraction.EventGroups
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import androidx.room.Room

/**
 * "purger" (user 2026-12-11, reported broken 2027-01-01): the old
 * `id NOT IN (SELECT DISTINCT messageId ...)` returned EMPTY whenever ANY
 * detached verdict (messageId = NULL, schema v5) existed — NULL inside a
 * NOT IN set poisons the comparison for every row. The NOT EXISTS rewrite
 * must return the pure-noise messages regardless of detached verdicts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IdsWithoutUsefulEventsTest {

    private val usefulIntents =
        (EventGroups.ENGAGED + EventGroups.PLAYING + EventGroups.CLOSED).map { it.name }

    private fun db(): RallyPulseDatabase =
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), RallyPulseDatabase::class.java)
            .allowMainThreadQueries()
            .build()

    private fun message(id: Long) = MessageEntity(
        id = id,
        dedupeKey = "k$id",
        text = "msg $id",
        contentCompleteness = "FULL",
        createdAtMs = 1_000L + id,
    )

    private fun event(messageId: Long?, intent: String, humanStatus: String = "UNREVIEWED") =
        ExtractedEventEntity(
            messageId = messageId,
            intent = intent,
            intentRaw = intent,
            person = null,
            dateStart = "2026-12-16",
            timeStart = null,
            timeEnd = null,
            confidence = 0.9,
            requiresReview = false,
            reason = null,
            provider = "litertlm",
            modelId = null,
            extractedAtMs = 1_000L,
            humanStatus = humanStatus,
        )

    @Test
    fun purgeCandidateQuery_returnsNoiseEvenWithDetachedVerdictPresent() = runBlocking {
        val db = db()
        db.messages().insert(message(1))
        db.messages().insert(message(2))
        db.messages().insert(message(3))
        // 1: useful (engaged), 2: only a REJECTED useful verdict + noise,
        // 3: pure noise; plus a DETACHED useful verdict (the NULL poison).
        db.extractedEvents().insert(event(1, "ATTENDANCE_COMMITMENT"))
        db.extractedEvents().insert(event(2, "ATTENDANCE_COMMITMENT", humanStatus = "REJECTED"))
        db.extractedEvents().insert(event(2, "GENERAL_ANNOUNCEMENT"))
        db.extractedEvents().insert(event(3, "GENERAL_ANNOUNCEMENT"))
        db.extractedEvents().insert(event(null, "ATTENDANCE_COMMITMENT"))

        val ids = db.messages().idsWithoutUsefulEvents(usefulIntents)
        assertEquals(listOf(2L, 3L), ids)
        db.close()
    }

    @Test
    fun purgeCandidateQuery_usefulMessageKeptWithoutDetachedVerdicts() = runBlocking {
        val db = db()
        db.messages().insert(message(1))
        db.messages().insert(message(2))
        db.extractedEvents().insert(event(1, "CLUB_CLOSURE"))
        val ids = db.messages().idsWithoutUsefulEvents(usefulIntents)
        assertEquals(listOf(2L), ids)
        db.close()
    }
}
