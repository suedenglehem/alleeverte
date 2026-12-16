package dev.rallypulse.capture.ui

import dev.rallypulse.capture.data.prefs.OnboardingStore
import dev.rallypulse.capture.data.repository.CaptureRepository
import dev.rallypulse.capture.domain.schedule.ClubSchedule
import dev.rallypulse.capture.domain.schedule.SlotEventView
import dev.rallypulse.capture.domain.schedule.SlotRoster
import dev.rallypulse.capture.domain.schedule.minutesLabel
import java.io.BufferedReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject

/**
 * LAN debug API (user 2026-12-11: "why don't you make api for communication
 * with app when the phone is on wifi ? you'd be on the same lan … at least for
 * debug … an app on pc would mirror the stuff on pc via api").
 *
 * Plain HTTP/1.0 on port [PORT], **debug only: no authentication** — the phone
 * shares its club data (senders, message texts) with anything on the local
 * network. Gated by the Paramètres switch ("API réseau local (debug)"), off by
 * default; turn it off when done.
 *
 * Endpoints (all JSON, GET only):
 *  - GET /              index + endpoint list
 *  - GET /health        {ok, version}
 *  - GET /events?limit= N extracted verdicts (person w/ sender fallback, dates,
 *                       times, intent, confidence, review flag, source text)
 *  - GET /messages?limit= N captured messages (sender, ts, text, completeness)
 *  - GET /schedule      the club fixture (days, slots, labels)
 *  - GET /planning?days=14  the mirrored Planning: per page (real ISO date)
 *                       every slot band with its engaged/playing/closed roster
 *                       — computed with the SAME SlotRoster rules the phone UI
 *                       uses (confidence ≥ 0.7 counts positive, sender = person
 *                       when the model named none, REJECTED never counted).
 *
 * Data is read fresh from Room on every request (`.first()` on the same
 * flows the UI observes), so a PC mirror sees updates immediately.
 */
class LanApiServer(
    private val repo: CaptureRepository,
    private val prefs: OnboardingStore,
    private val getSchedule: () -> ClubSchedule?,
    private val diagnostics: () -> Map<String, Any?> = { emptyMap() },
) {

    private var socket: ServerSocket? = null
    private var running = false
    private val pool = Executors.newSingleThreadExecutor()

    val isRunning: Boolean get() = running

    fun start() {
        if (running) return
        pool.execute {
            try {
                val s = ServerSocket(PORT).apply { reuseAddress = true }
                socket = s
                running = true
                android.util.Log.i("LANAPI", "listening on $PORT")
                while (!s.isClosed) {
                    val client = try {
                        s.accept()
                    } catch (_: Exception) {
                        break
                    }
                    try {
                        client.soTimeout = 5_000
                        handle(client)
                    } catch (e: Exception) {
                        android.util.Log.w("LANAPI", "handle: $e")
                    } finally {
                        runCatching { client.close() }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("LANAPI", "bind: $e")
            } finally {
                running = false
            }
        }
    }

    fun stop() {
        running = false
        runCatching { socket?.close() }
        socket = null
    }

    private fun handle(client: Socket) {
        val reader = client.getInputStream().bufferedReader()
        val requestLine = readRequest(reader) ?: return
        val parts = requestLine.split(" ")
        if (parts.size < 2 || parts[0].uppercase() != "GET") {
            respond(client, 405, buildJsonObject { put("erreur", JsonPrimitive("GET seulement")) })
            return
        }
        val (path, query) = parts[1].substringBefore('#').let { u ->
            // No "?" in the URL = 1-element list — destructuring THAT is what
            // killed every queryless request (IndexOutOfBounds, 2026-12-11).
            u.substringBefore("?") to u.substringAfter("?", "")
        }
        val q = parseQuery(query.orEmpty())
        try {
            when (path.trimEnd('/').ifEmpty { "/" }) {
                "/" -> respond(client, 200, buildJsonObject {
                    put("application", JsonPrimitive("AVTT"))
                    put("endpoints", buildJsonArray {
                        add(JsonPrimitive("/health"))
                        add(JsonPrimitive("/events?limit=50"))
                        add(JsonPrimitive("/messages?limit=50"))
                        add(JsonPrimitive("/schedule"))
                        add(JsonPrimitive("/planning?days=14"))
                    })
                })
                "/health" -> respond(client, 200, buildJsonObject {
                    put("ok", JsonPrimitive(true))
                    put("version", JsonPrimitive(dev.rallypulse.capture.BuildConfig.GIT_COMMIT))
                    // Engine state (user 2026-12-13: "llm hasn't been fired a
                    // single time … why llm is not fired?!") — the debug API
                    // reports WHY a run did not happen, not just that it didn't.
                    put("etat", buildJsonObject {
                        diagnostics().forEach { (k, v) ->
                            when (v) {
                                null -> put(k, JsonPrimitive(null as Boolean?))
                                is Number -> put(k, JsonPrimitive(v))
                                is Boolean -> put(k, JsonPrimitive(v))
                                else -> put(k, JsonPrimitive(v.toString()))
                            }
                        }
                    })
                })
                "/events" -> respond(client, 200, eventsJson(q.int("limit", 50)))
                "/messages" -> respond(client, 200, messagesJson(q.int("limit", 50)))
                "/schedule" -> respond(client, 200, scheduleJson())
                "/planning" -> respond(client, 200, planningJson(q.int("days", 14)))
                else -> respond(client, 404, buildJsonObject { put("erreur", JsonPrimitive("inconnu: $path")) })
            }
        } catch (e: Exception) {
            respond(client, 500, buildJsonObject { put("erreur", JsonPrimitive(e.message ?: "erreur interne")) })
        }
    }

    /** Consume headers until the blank line so a keep-alive client can't starve the reader. */
    private fun readRequest(reader: BufferedReader): String? {
        val first = reader.readLine() ?: return null
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
        }
        return first
    }

    private fun eventsJson(limit: Int): JsonElement = runBlocking {
        repo.observeExtractedEvents(limit.coerceIn(1, 200)).first().let { rows ->
            buildJsonArray {
                for (e in rows) add(buildJsonObject {
                    put("id", JsonPrimitive(e.event.id))
                    put("intent", JsonPrimitive(e.event.intent))
                    put(
                        "person",
                        JsonPrimitive(
                            e.event.person?.takeIf { it.isNotBlank() } ?: e.messageSender,
                        ),
                    )
                    put("dateStart", JsonPrimitive(e.event.dateStart))
                    put("timeStart", JsonPrimitive(e.event.timeStart))
                    put("timeEnd", JsonPrimitive(e.event.timeEnd))
                    put("confidence", JsonPrimitive(e.event.confidence))
                    put("requiresReview", JsonPrimitive(e.event.requiresReview))
                    put("humanStatus", JsonPrimitive(e.event.humanStatus))
                    put("reason", JsonPrimitive(e.event.reason))
                    put("messageText", JsonPrimitive(e.messageText))
                    put("messageSender", JsonPrimitive(e.messageSender))
                    put("messageTs", JsonPrimitive(e.messageTs))
                    put("messageGroup", JsonPrimitive(e.messageGroup))
                })
            }
        }
    }

    private fun messagesJson(limit: Int): JsonElement = runBlocking {
        repo.observeRecentMessages(limit.coerceIn(1, 200)).first().let { rows ->
            buildJsonArray {
                for (m in rows) add(buildJsonObject {
                    put("id", JsonPrimitive(m.id))
                    put("sender", JsonPrimitive(m.senderDisplayName))
                    put("timestampMs", JsonPrimitive(m.messageTimestampMs))
                    put("text", JsonPrimitive(m.text))
                    put("completeness", JsonPrimitive(m.contentCompleteness))
                })
            }
        }
    }

    private fun scheduleJson(): JsonElement {
        val schedule = getSchedule() ?: return buildJsonObject { put("erreur", JsonPrimitive("planning absent")) }
        return buildJsonObject {
            put("season", JsonPrimitive(schedule.season))
            put("source", JsonPrimitive(schedule.source))
            put("days", buildJsonArray {
                for (d in schedule.days) add(buildJsonObject {
                    put("day", JsonPrimitive(d.day))
                    put("openStart", JsonPrimitive(minutesLabel(d.openStartMin)))
                    put("openEnd", JsonPrimitive(minutesLabel(d.openEndMin)))
                    put("slots", buildJsonArray {
                        for (s in d.slots) add(buildJsonObject {
                            put("start", JsonPrimitive(minutesLabel(s.start)))
                            put("end", JsonPrimitive(minutesLabel(s.end)))
                            put("kind", JsonPrimitive(s.kind))
                            put("label", JsonPrimitive(s.label))
                            put("responsibles", JsonPrimitive(s.responsibles?.joinToString(", ").orEmpty()))
                        })
                    })
                })
            })
        }
    }

    /**
     * The mirrored Planning: pages exactly like the phone (page < 7 = the coming
     * occurrence of each weekday, page ≥ 7 = same weekdays +7), each page with
     * its real ISO date and every band's roster computed by [SlotRoster.compute].
     */
    private fun planningJson(days: Int): JsonElement {
        val schedule = getSchedule() ?: return buildJsonObject { put("erreur", JsonPrimitive("planning absent")) }
        val zone = ZoneId.of(prefs.timezoneId)
        val today = LocalDate.now(zone)
        val week = schedule.days.size
        val n = days.coerceIn(1, 21)
        val events = runBlocking {
            repo.observeExtractedEvents(300).first().mapNotNull { e ->
                SlotRoster.event(
                    SlotEventView(
                        // Same rule as the phone (user 2026-12-11): the sender is
                        // the person when the model stated none.
                        person = e.event.person?.trim()?.takeIf { it.isNotEmpty() }
                            ?: e.messageSender?.trim()?.takeIf { it.isNotEmpty() },
                        intentRaw = e.event.intent,
                        dateStart = e.event.dateStart,
                        timeStart = e.event.timeStart,
                        timeEnd = e.event.timeEnd,
                        status = e.event.humanStatus,
                        stampMs = e.event.extractedAtMs,
                        id = e.event.id,
                        // Same gate as the phone (user 2026-12-11).
                        confidence = e.event.confidence,
                        groupRole = e.messageGroup,
                    ),
                )
            }
        }
        return buildJsonObject {
            put("today", JsonPrimitive(today.toString()))
            put("timezone", JsonPrimitive(prefs.timezoneId))
            put("pages", buildJsonArray {
                for (page in 0 until n) {
                    val base = SlotRoster.upcomingDateIso(today, page % week)
                    val date = if (page < week) base else LocalDate.parse(base).plusDays(7).toString()
                    val day = schedule.days[page % week]
                    add(buildJsonObject {
                        put("page", JsonPrimitive(page))
                        put("day", JsonPrimitive(day.day))
                        put("date", JsonPrimitive(date))
                        put("isToday", JsonPrimitive(page == schedule.todayIndex(zone)))
                        put("bands", buildJsonArray {
                            for (slot in day.slots) {
                                // day.slots → a time-less person intent shows on
                                // exactly ONE band (SlotRoster, user 2026-12-16).
                                val r = SlotRoster.compute(date, events, slot, day.slots)
                                add(buildJsonObject {
                                    put("start", JsonPrimitive(minutesLabel(slot.start)))
                                    put("end", JsonPrimitive(minutesLabel(slot.end)))
                                    put("kind", JsonPrimitive(slot.kind))
                                    put("label", JsonPrimitive(slot.label))
                                    put("engaged", JsonArray(r.engaged.map { JsonPrimitive(it) }))
                                    put("playing", JsonArray(r.playing.map { JsonPrimitive(it) }))
                                    put("closed", JsonArray(r.closed.map { JsonPrimitive(it) }))
                                })
                            }
                        })
                    })
                }
            })
        }
    }

    private fun respond(client: Socket, code: Int, body: JsonElement) {
        val bytes = kotlinx.serialization.json.Json.encodeToString(JsonElement.serializer(), body).toByteArray()
        val out: OutputStream = client.getOutputStream()
        val head = "HTTP/1.0 $code OK\r\n" +
            "Content-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray())
        out.write(bytes)
        out.flush()
    }

    companion object {
        const val PORT = 8444

        /** Best-guess LAN IPv4 of the phone (wlan preferred), null on wifi-off. */
        fun lanAddress(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
                .flatMap { nif -> nif.inetAddresses.toList().map { nif to it } }
                .firstOrNull { (nif, a) -> a is Inet4Address && !a.isLoopbackAddress && nif.name.startsWith("wlan") }
                ?.second?.hostAddress
                ?: NetworkInterface.getNetworkInterfaces().toList()
                    .filter { it.isUp && !it.isLoopback }
                    .flatMap { nif -> nif.inetAddresses.toList() }
                    .firstOrNull { it is Inet4Address && !it.isLoopbackAddress && it.isSiteLocalAddress }
                    ?.hostAddress
        }.getOrNull()

        fun baseUrl(): String? = lanAddress()?.let { "http://$it:$PORT" }
    }
}

private fun parseQuery(q: String): Map<String, String> =
    q.split("&").mapNotNull {
        val kv = it.split("=", limit = 2)
        if (kv.size == 2) kv[0] to java.net.URLDecoder.decode(kv[1], "UTF-8") else null
    }.toMap()

private fun Map<String, String>.int(key: String, default: Int): Int =
    this[key]?.toIntOrNull() ?: default
