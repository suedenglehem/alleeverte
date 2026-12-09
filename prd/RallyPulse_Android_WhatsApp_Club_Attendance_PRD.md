# Product Requirements Document

## RallyPulse --- Automatic WhatsApp-Powered Club Attendance Intelligence

**Version:** 1.0\
**Date:** 5 December 2026\
**Status:** Implementation-ready product specification for Claude Code\
**Platform:** Android-first, local-first\
**Working name:** RallyPulse (renameable)

------------------------------------------------------------------------

## 1. Executive summary

RallyPulse is an Android application that automatically observes
WhatsApp notifications from two designated table-tennis club groups,
interprets relevant messages, and maintains a live estimate of who
intends to play and when the club is open.

The app is not a WhatsApp client, does not send messages to WhatsApp,
and must not require members to export chats, forward messages,
copy/paste text, or interact with WhatsApp after initial setup. The
intended operating model is:

1.  A club administrator installs RallyPulse on an Android phone that
    receives notifications for the relevant WhatsApp groups.
2.  The administrator grants Android notification access and
    selects/configures the two groups.
3.  RallyPulse processes incoming notification content automatically in
    the background.
4.  It extracts attendance intentions, changes, cancellations, and
    opening/closure announcements.
5.  A deterministic scheduling engine reconciles those events.
6.  A dashboard displays expected attendance by day and hour, plus
    prominent closure alerts.

The app should use a small on-device model where practical, with
optional Gemini and OpenAI API providers for more complex
interpretation. The system must remain useful without cloud AI.

**Critical platform constraint:** Android's NotificationListenerService
can only access information that WhatsApp actually exposes in
notifications. It cannot read WhatsApp's private database or guarantee
complete access to every group message. Messages may be missed or
truncated when notifications are disabled, suppressed, grouped, hidden
by privacy settings, received while notification behavior differs, or
otherwise not exposed. The app must clearly disclose this limitation and
show monitoring health. Do not promise complete or lossless WhatsApp
ingestion.

The MVP should therefore deliver reliable, transparent processing of
available notifications, not pretend to have unrestricted WhatsApp
access.

------------------------------------------------------------------------

## 2. Product vision and goals

### 2.1 Vision

Turn informal club WhatsApp discussions into a continuously updated,
easy-to-read operational board:

-   Who is planning to come?
-   On which date?
-   During which hours?
-   How many players are expected at each hour?
-   Is the club open, partially closed, or closed?
-   Which information is uncertain or stale?

### 2.2 Primary goals

1.  **Zero-touch operation after setup:** No routine user action inside
    WhatsApp.
2.  **Automatic capture:** Observe notifications from configured
    WhatsApp groups.
3.  **Accurate event extraction:** Interpret natural language in French
    initially, with architecture ready for other languages.
4.  **Correct updates:** Later messages revise or cancel previous
    intentions rather than creating duplicate attendance.
5.  **Closure precedence:** Official closure announcements override
    attendance expectations for affected periods.
6.  **Transparent estimates:** Distinguish stated intentions, inferred
    assumptions, and actual presence (which cannot be established from
    chat alone).
7.  **Privacy-first:** Store data locally by default; cloud processing
    is optional, explicit, and configurable.
8.  **Traceability:** Every displayed event can be traced to its source
    notification/message record, subject to what the notification
    exposed.
9.  **Resilience:** Survive app process death and device restarts within
    Android's background-execution constraints.

### 2.3 Non-goals

-   Replacing WhatsApp or providing a WhatsApp messaging interface.
-   Sending messages, joining groups, scraping WhatsApp's private
    storage, bypassing encryption, or automating WhatsApp UI.
-   Guaranteeing capture of every WhatsApp message.
-   Determining whether a person physically arrived.
-   Automatically posting attendance results back into WhatsApp in the
    MVP.
-   Building a public multi-tenant SaaS in the MVP.
-   Facial recognition, location tracking, or background tracking of
    members.
-   Inferring attendance from historical habits unless explicitly
    enabled as a separate, clearly labelled forecast.

------------------------------------------------------------------------

## 3. Users and primary use cases

### 3.1 Primary user

A club administrator or volunteer who has WhatsApp installed on an
Android phone and receives notifications from the club's groups.

### 3.2 Secondary users

Club members who consult the attendance board on the administrator's
phone or, in a later phase, through a shared read-only web view.

### 3.3 WhatsApp group roles

The initial configuration supports two logical sources:

**A. Playing / attendance group** - Members announce that they plan to
play. - Members ask who is coming. - Members change arrival times. -
Members cancel or say they cannot come. - Members discuss several
possible dates.

**B. Club announcements group** - Management announces full closures. -
Management announces partial closures or changed opening hours. -
Management announces exceptional openings, maintenance, events, or
access restrictions.

The group names must be configurable. Do not hardcode names or assume
that WhatsApp group titles are globally unique.

### 3.4 Example user stories

-   As a club administrator, I want to see expected players for each
    hour tomorrow without reading the WhatsApp discussions manually.
-   As a member, I want to know whether anyone is likely to be at the
    club around 19:00.
-   As a member, I want a prominent warning if the club is closed
    despite people announcing they will play.
-   As an administrator, I want to see the exact source message and
    confidence behind an extracted event.
-   As an administrator, I want to correct a wrongly interpreted event
    and have the board update immediately.
-   As an administrator, I want the app to explain when notification
    access is broken or WhatsApp notifications are unavailable.

------------------------------------------------------------------------

## 4. Core product behavior

### 4.1 Main dashboard

The home screen should show:

1.  **Monitoring status**
    -   Active / permission missing / paused / degraded.
    -   Last notification received.
    -   Last successful processing time.
    -   Warning if configured groups have not produced observable
        notifications for an unusual period. Do not claim this proves
        messages were missed.
2.  **Date navigation**
    -   Today, tomorrow, selected date.
    -   Weekly calendar/list view.
3.  **Hourly attendance board**
    -   Time slots configurable, default 30-minute or 60-minute
        intervals.
    -   Expected number of people per slot.
    -   Names of people with active attendance intentions.
    -   Confidence / certainty indicator.
    -   Clear distinction between explicit and inferred time ranges.
4.  **Club availability**
    -   Open, closed, partially closed, unknown.
    -   Red alert for full closure.
    -   Amber alert for partial closure or uncertain announcement.
    -   Show reason and source.
    -   Closure always takes precedence over attendance for overlapping
        periods.
5.  **Recent activity**
    -   Newly detected attendance.
    -   Updated arrival time.
    -   Cancellation.
    -   New closure or opening-hours change.
    -   Low-confidence item requiring review.

### 4.2 Attendance states

Use explicit states:

-   `PLANNED`: member explicitly says they intend to come.
-   `UPDATED`: a previous plan has changed.
-   `CANCELLED`: member explicitly withdraws.
-   `TENTATIVE`: member expresses uncertainty or asks a question rather
    than committing.
-   `UNKNOWN`: insufficient information.
-   `EXPIRED`: event date/time has passed.

Do not count `TENTATIVE` as a confirmed stated intention. It may be
shown separately.

### 4.3 Club availability states

-   `OPEN`: known normal or explicitly announced opening.
-   `CLOSED`: full closure.
-   `PARTIALLY_CLOSED`: closure for a defined interval.
-   `HOURS_CHANGED`: exceptional opening-hours schedule.
-   `UNKNOWN`: no reliable information for the period.

A closure event from the designated announcement group has priority over
ordinary opening assumptions and attendance events. If two official
announcements conflict, prefer the latest explicit announcement but mark
the conflict and preserve both sources.

### 4.4 Attendance time semantics

A message such as "I'll be there at 19:00" provides a start time but not
necessarily an end time. The app must not silently invent a precise
departure time.

Support configurable display policies: - **Strict mode (default):** show
attendance from stated arrival time onward as "end time unknown"; count
the person only in a clearly labelled "arrived by / expected from"
estimate, not as a definite full-hour attendee. - **Estimated duration
mode (optional):** apply a club-configured default duration (for example
90 minutes), visually label the end time as estimated, and never present
it as explicit. - Explicit ranges such as "18h à 20h" are used as
stated.

For useful hourly planning, provide separate metrics: - Explicitly
overlapping attendance. - Expected attendance including configured
duration estimates. - Tentative interest.

------------------------------------------------------------------------

## 5. Automatic WhatsApp notification ingestion

### 5.1 Supported mechanism

Use Android `NotificationListenerService` as the primary capture
mechanism.

The app must: - Declare the notification listener service correctly in
the Android manifest. - Explain why notification access is needed. -
Deep-link the user to Android's notification access settings. - Detect
whether permission is granted. - Receive notification posted/removed
callbacks. - Filter notifications by WhatsApp package identifier(s),
configurable and validated against installed package metadata. - Parse
notification extras safely, including title, text, big text, text lines,
messaging-style messages and conversation title where available. -
Handle notification updates, summaries, bundled messages and group
conversation notifications. - Avoid duplicate processing when WhatsApp
updates the same notification. - Record only data actually available
from the notification.

Do not assume one notification equals one WhatsApp message. A single
notification can contain multiple messages, a summary, or truncated
text.

### 5.2 Initial setup flow

1.  Welcome and explain the app's purpose and limitations.
2.  Ask the administrator to confirm they are authorized to process the
    group content and to inform participants as appropriate.
3.  Explain that notification access may expose notification content
    from other apps; minimize capture to WhatsApp and configured groups.
4.  Request notification listener access through Android settings.
5.  Verify permission state.
6.  Guide the administrator to enable WhatsApp group message previews
    and notifications for the two club groups.
7.  Ask the administrator to select/configure the playing group and
    announcements group from observed notification titles. If group
    titles cannot be reliably enumerated, use a guided "wait for a
    notification / identify this group" flow.
8.  Configure club timezone, locale, opening hours, time-slot size, and
    optional default playing duration.
9.  Run a test message / test notification walkthrough and show what the
    app can and cannot capture.
10. Finish with monitoring status.

Do not request WhatsApp credentials, QR codes, session cookies, database
keys, or backups.

### 5.3 Group identification

Notification title and conversation metadata are not guaranteed to
expose a stable group identifier. Use a composite identity where
needed: - WhatsApp package name. - Available conversation title. -
Available conversation/shortcut identifiers, if exposed. -
User-confirmed group role. - A stable internal group ID assigned by
RallyPulse.

If title ambiguity exists, ask for a one-time identification action
within RallyPulse, not a WhatsApp export or message forwarding workflow.

### 5.4 Capture limitations and degraded modes

The app must prominently document and detect as much as possible of
these conditions: - Notification access revoked. - WhatsApp
notifications disabled. - Group notifications muted or disabled. -
Message previews hidden on lock screen / notification content
redacted. - Notification content truncated or summarized. - WhatsApp
notification bundling. - Device Do Not Disturb or notification
suppression. - Battery optimization / background restrictions. - Android
OS killing or restricting the app. - WhatsApp updates changing
notification structure. - App is not installed or package identifier
differs. - Notifications received while app/device state changes.

The app cannot reliably detect every missed notification. Show "capture
is best-effort" rather than a false guarantee.

### 5.5 No Accessibility scraping in MVP

Do not use AccessibilityService to read WhatsApp screens in the MVP. It
is fragile, can expose unrelated screen content, may conflict with Play
policy, and is not an appropriate primary integration. Do not scrape
WhatsApp private databases or reverse engineer its encrypted storage.

A future alternative integration may be evaluated only if it is
supported, compliant, and technically reliable.

------------------------------------------------------------------------

## 6. Message understanding and AI architecture

### 6.1 Pipeline

1.  Notification received.
2.  Normalize notification payload.
3.  Identify source group and sender where available.
4.  Deduplicate notification/message payload.
5.  Classify message intent.
6.  Extract structured event candidates.
7.  Resolve relative dates using message timestamp, device timezone, and
    club locale.
8.  Validate extracted fields.
9.  Apply deterministic event resolution.
10. Update local database and dashboard.
11. Optionally request cloud interpretation for uncertain cases.
12. Store model/provider/version, confidence, and source trace.

### 6.2 Intent taxonomy

At minimum: - `ATTENDANCE_COMMITMENT` - `ATTENDANCE_TENTATIVE` -
`ATTENDANCE_UPDATE` - `ATTENDANCE_CANCELLATION` -
`ASKING_WHO_IS_COMING` - `CLUB_CLOSURE` - `PARTIAL_CLOSURE` -
`OPENING_HOURS_CHANGE` - `SPECIAL_OPENING` - `GENERAL_ANNOUNCEMENT` -
`IRRELEVANT_CHAT` - `AMBIGUOUS`

Questions such as "Anyone playing tonight?" must not be interpreted as
the sender committing to attend.

### 6.3 Structured extraction schema

Use a versioned JSON schema. Example:

``` json
{
  "schema_version": 1,
  "source": {
    "group_role": "attendance",
    "sender_name": "Pierre",
    "notification_timestamp": "2026-12-08T15:22:00+01:00"
  },
  "intent": "ATTENDANCE_COMMITMENT",
  "person": {
    "display_name": "Pierre",
    "member_id": null
  },
  "event": {
    "date_start": "2026-12-09",
    "date_end": null,
    "time_start": "19:00",
    "time_end": null,
    "timezone": "Europe/Paris",
    "duration_kind": "unknown",
    "status": "PLANNED"
  },
  "interpretation": {
    "confidence": 0.96,
    "explicitness": "explicit",
    "language": "fr",
    "requires_review": false,
    "reason": "The sender explicitly says they will arrive around 19:00."
  },
  "source_message_id": "internal-message-id"
}
```

The example is illustrative. Never use a fabricated person, date or time
in production data.

For closure events, include: - start date/time - end date/time -
full/partial closure - reason, if stated - announcement
authority/source - confidence - whether the announcement supersedes an
earlier schedule

### 6.4 Local AI

The architecture must support a local inference provider through a
provider interface. Evaluate: - llama.cpp Android integration (GGUF
quantized model). - ONNX Runtime Mobile for a compact classifier or
extraction model. - Rule-based parsing for simple, high-confidence
patterns.

Do not make a large language model a hard dependency for basic
operation. A hybrid design is preferred: - Rules and deterministic
parsing for clear dates/times, cancellations and standard phrases. -
Small on-device model for intent classification and ambiguous
language. - Deterministic validation and scheduling after model output.

The app must not silently accept malformed JSON or unsupported dates
from a model.

### 6.5 Cloud AI providers

Implement optional provider adapters: - Gemini API. - OpenAI API.

Use official documented APIs and current supported SDK/API patterns at
implementation time. Do not hardcode model names; make model IDs
configurable and validate them.

Provider settings: - Provider selection: local only / Gemini / OpenAI /
hybrid. - Model ID. - API key entry. - Test connection. - Request
timeout and retry policy. - Maximum content length. - Cloud processing
consent toggle. - Per-message or per-batch routing. - Redaction
settings.

API keys must be stored using Android Keystore-backed encrypted storage.
Never include API keys in logs, analytics, crash reports, source code,
or exported diagnostics.

**Billing note:** Gemini API and OpenAI API access is separate from
consumer Gemini or ChatGPT subscriptions unless the provider explicitly
documents otherwise. The app must clearly communicate that cloud API
usage may incur charges.

### 6.6 Cloud privacy and data minimization

-   Local-only mode must be fully usable.
-   Never send all chat history by default.
-   Send only the minimum message/context required to interpret an
    event.
-   Prefer pseudonymous internal member IDs where practical.
-   Provide a preview / explanation of what will be sent in cloud mode.
-   Allow users to delete stored messages and derived events.
-   Avoid sending unrelated notification content.
-   Do not use cloud AI for every message if local rules/model can
    handle it.
-   Do not use provider conversation storage or training features where
    opt-out controls are available and appropriate.
-   Make provider retention/data handling clear in the app's privacy
    information.

------------------------------------------------------------------------

## 7. Event resolution and scheduling engine

This is the most important business-logic component. Keep it
deterministic, unit-tested, and independent from the AI provider.

### 7.1 Identity resolution

-   Normalize sender names while preserving original display name.
-   Treat sender identity as uncertain if WhatsApp does not expose a
    stable identifier.
-   Support administrator-managed member aliases (e.g. "JP",
    "Jean-Pierre", "Jean P.").
-   Never merge two members solely because their display names look
    similar.
-   Provide a manual merge/split correction workflow.

### 7.2 Updates and cancellations

Examples: - "I'll come at 18:00" followed by "Actually, 19:00" =\>
update the original attendance event. - "I can't come after all" =\>
cancel the relevant active event. - "Maybe around 20:00" =\> tentative
event. - "I will be there Wednesday and Friday" =\> two date-specific
event candidates. - "Not tonight, tomorrow" =\> cancellation for tonight
and new candidate for tomorrow only if the language clearly indicates
both.

Use sender, date, conversational context, and source timestamps to link
updates. If linkage is ambiguous, preserve both records and mark for
review rather than silently deleting or merging.

### 7.3 Relative date resolution

Resolve "today", "tonight", "tomorrow", weekdays, "next Wednesday",
"this weekend", and French variants using: - Notification timestamp, not
processing time. - `Europe/Paris` by default, configurable. -
Locale/language. - Explicit date if present.

Ambiguous expressions such as "Friday" near a week boundary must follow
a documented deterministic rule and be flagged if uncertain. Store
original text and normalized date.

### 7.4 Opening hours and closures

-   Store normal weekly opening hours separately from exceptions.
-   Support full-day closures and time-window closures.
-   Support temporary opening-hour changes.
-   An explicit official closure overrides the normal schedule.
-   Attendance remains in the database even if the club is closed; the
    dashboard should show the conflict and not count those people as
    expected playable attendance.
-   A later official reopening announcement can supersede an earlier
    closure if its scope is clear.
-   Conflicting announcements are shown as conflicts, not silently
    discarded.

### 7.5 Attendance aggregation

For each time slot: - Count unique members with explicit active
commitments overlapping the slot. - Separately count tentative
members. - Separately show estimated-duration members if that feature is
enabled. - Exclude cancelled and expired events. - Mark slots as
unavailable if club closure overlaps. - Avoid double-counting a member
with multiple overlapping commitments.

Provide a clear explanation of how each count was calculated.

### 7.6 Confidence

Use confidence as a decision-support signal, not a claim of statistical
certainty. Confidence should combine: - extraction confidence -
date/time explicitness - sender identity confidence - event-linkage
confidence - source group authority

Suggested display: - High: explicit commitment / clear official
closure. - Medium: natural-language ambiguity but plausible
interpretation. - Low: unresolved date, person, intent or scope.

Do not present a numeric model confidence as calibrated probability
unless calibration has been validated.

------------------------------------------------------------------------

## 8. Data model

Use Room (SQLite) as the primary local database. Design migrations from
the beginning.

Suggested entities:

### `SourceGroup`

-   `id`
-   `displayName`
-   `role` (`ATTENDANCE`, `ANNOUNCEMENTS`)
-   `packageName`
-   `conversationKey` (nullable)
-   `enabled`
-   `createdAt`
-   `updatedAt`

### `CapturedNotification`

-   `id`
-   `dedupeKey`
-   `packageName`
-   `notificationKey`
-   `postedAt`
-   `receivedAt`
-   `groupId` (nullable until matched)
-   `senderDisplayName`
-   `rawTextEncrypted` or minimized raw text
-   `payloadKind`
-   `isTruncatedOrSummary`
-   `captureQuality`
-   `processingStatus`
-   `errorCode`

### `Message`

-   `id`
-   `groupId`
-   `senderDisplayName`
-   `senderMemberId` (nullable)
-   `messageTimestamp`
-   `text`
-   `sourceNotificationId`
-   `contentCompleteness`
-   `createdAt`

### `Member`

-   `id`
-   `canonicalName`
-   `aliases`
-   `identityConfidence`
-   `isActive`

### `ExtractedEvent`

-   `id`
-   `eventType`
-   `memberId` (nullable)
-   `startDateTime`
-   `endDateTime`
-   `endTimeKind`
-   `status`
-   `confidence`
-   `explicitness`
-   `originalText`
-   `sourceMessageId`
-   `supersedesEventId` (nullable)
-   `requiresReview`
-   `modelProvider`
-   `modelId`
-   `schemaVersion`
-   `createdAt`
-   `updatedAt`

### `OpeningHours`

-   `id`
-   `weekday`
-   `openTime`
-   `closeTime`
-   `validFrom`
-   `validUntil`

### `AvailabilityException`

-   `id`
-   `type`
-   `startDateTime`
-   `endDateTime`
-   `reason`
-   `sourceEventId`
-   `authority`
-   `confidence`
-   `status`

### `ProcessingRun`

-   `id`
-   `startedAt`
-   `finishedAt`
-   `provider`
-   `modelId`
-   `status`
-   `errorSummary`

### `AppSettings`

-   timezone
-   locale
-   time-slot size
-   default duration policy
-   cloud AI enabled
-   provider selection
-   privacy settings
-   retention policy

Keep source references even if the raw notification text is later
deleted, where legally and technically appropriate. Provide configurable
retention and deletion.

------------------------------------------------------------------------

## 9. User interface and screens

### 9.1 Dashboard

-   Today / tomorrow / date picker.
-   Hourly or half-hourly attendance grid.
-   Expected player count and names.
-   Explicit vs tentative vs estimated attendance.
-   Club status banner.
-   Red full-closure alert.
-   Amber partial-closure / uncertain alert.
-   Source and last-updated information.

### 9.2 Event details

For each attendance/closure event: - Interpreted event. - Person /
group. - Date and time. - Confidence and explicitness. - Original
captured text. - Capture completeness warning. - AI provider/model
used. - Edit, cancel, mark incorrect, or restore actions.

### 9.3 Activity feed

Chronological list of: - New attendance intentions. - Time changes. -
Cancellations. - Announcements. - Closure changes. - Processing errors
and capture-health changes.

### 9.4 Configuration

-   Group roles and identification.
-   Club opening hours.
-   Timezone and language.
-   Attendance slot size.
-   Default estimated duration (disabled by default).
-   AI provider and API keys.
-   Local model selection.
-   Privacy and retention.
-   Export/delete data.
-   Monitoring health.

### 9.5 Monitoring diagnostics

Display: - Notification permission state. - WhatsApp notification
visibility test. - Last notification observed per configured group. -
Last processing error. - Battery/background restriction guidance. - App
version and Android version.

Never display a green "all messages captured" state, because the
platform cannot prove this.

------------------------------------------------------------------------

## 10. Technical architecture

### 10.1 Android stack

-   Kotlin.
-   Jetpack Compose.
-   AndroidX lifecycle and navigation.
-   Room database.
-   Kotlin Coroutines and Flow.
-   NotificationListenerService.
-   WorkManager for deferrable/retry processing.
-   Android Keystore for secrets.
-   DataStore for preferences.
-   Hilt or another established dependency-injection framework.
-   Unit tests for parsing and scheduling.
-   Instrumentation tests for Android integration.

Use a currently supported Android Gradle Plugin, Kotlin, compile SDK and
target SDK at implementation time. Set a sensible minimum SDK based on
required APIs and device coverage; document the decision.

### 10.2 Module boundaries

Suggested modules/packages:

``` text
app/
  ui/
    dashboard/
    activity/
    eventdetails/
    settings/
    onboarding/
    diagnostics/
  capture/
    NotificationCaptureService
    NotificationPayloadParser
    GroupMatcher
    CaptureHealthMonitor
  domain/
    models/
    intent/
    date_resolution/
    event_resolution/
    scheduling/
    availability/
  ai/
    AiProvider
    LocalAiProvider
    GeminiProvider
    OpenAiProvider
    PromptTemplates
    JsonSchemaValidator
  data/
    database/
    dao/
    repository/
    migrations/
  background/
    ProcessingWorker
    RetentionWorker
  security/
    SecretStore
    DataProtection
```

### 10.3 Provider interface

Define a provider-neutral interface such as:

``` kotlin
interface EventInterpretationProvider {
    suspend fun interpret(
        input: InterpretationInput
    ): InterpretationResult
}
```

The result must be validated against a versioned schema. AI providers
must not write directly to the database or modify schedule state. They
only propose structured candidates; domain logic validates and applies
them.

### 10.4 Processing strategy

-   Capture callback should do minimal work and persist a normalized
    payload promptly.
-   Avoid long network calls inside the notification listener callback.
-   Enqueue processing using WorkManager or a carefully designed
    coroutine/foreground strategy where justified.
-   Local inference may be scheduled according to device capability and
    battery constraints.
-   Cloud calls should use bounded timeouts, retry with backoff, and
    idempotency.
-   Never block notification delivery while waiting for a model.
-   Process a notification exactly once logically, even if Android
    redelivers or the app restarts.

### 10.5 Offline behavior

-   Local database and dashboard work offline.
-   Rule-based extraction works offline.
-   Local model works offline if installed and compatible.
-   Cloud requests queue or fail gracefully when offline.
-   Never lose captured notifications solely because cloud AI is
    unavailable.

------------------------------------------------------------------------

## 11. Privacy, security, and compliance

WhatsApp group messages are communications involving other people. The
club must determine an appropriate legal basis and provide transparent
notice to participants before processing their messages. The app should
support privacy-by-design and data minimization.

Requirements: - Explain what notification access can expose. - Filter by
WhatsApp package and configured club groups as early as possible. - Do
not retain unrelated app notifications. - Minimize retention of raw
message text. - Encrypt sensitive local data at rest where practical;
protect encryption keys with Android Keystore. - Protect API keys with
Keystore-backed encryption. - No analytics containing message content. -
No message content in logs, crash reports, or debug traces. - Provide
export and deletion controls. - Provide retention settings. - Make cloud
AI opt-in and explain provider data handling. - No hidden collection or
covert monitoring. - Do not bypass Android security controls or WhatsApp
protections. - Do not request WhatsApp passwords, session tokens,
backups, or database files. - Document that Play Store distribution must
comply with current Google Play policies, including notification
listener and user-data policies.

The app should be usable privately by a club administrator, but any
shared dashboard must have authentication and access controls before
publication.

------------------------------------------------------------------------

## 12. Reliability and error handling

Handle: - Missing notification access. - Unsupported / unexpected
notification payload format. - Group title not recognized. - Unknown
sender. - Duplicate notification. - Bundled or truncated messages. -
Empty or redacted content. - Local model unavailable. - Cloud API
unavailable / rate-limited / quota exceeded. - Invalid model JSON. -
Ambiguous date/time. - Conflicting event updates. - Database migration
failure. - Device reboot. - Timezone and daylight-saving transitions. -
Battery restrictions. - WhatsApp package update.

A processing failure must not silently erase the captured notification.
Keep a recoverable queue and show diagnostics without exposing message
content unnecessarily.

------------------------------------------------------------------------

## 13. Testing and acceptance criteria

### 13.1 Notification capture

-   Permission onboarding correctly detects grant/revocation.
-   WhatsApp notifications are filtered by package.
-   Non-WhatsApp notifications are discarded without storing content.
-   Configured groups are matched correctly for supported payload
    formats.
-   Duplicate notification updates do not create duplicate events.
-   Bundled notification payloads are handled without assuming one
    message.
-   Truncated/hidden notifications are marked incomplete.
-   Reboot and process restart do not corrupt the queue.

### 13.2 Natural-language extraction

Build a fixture dataset of anonymized French messages, with expected
structured results.

Test at minimum: - "Je viens ce soir vers 19h." - "Je serai là demain à
18h." - "Je passerai mercredi de 17h à 20h." - "Finalement plutôt 19h
que 18h." - "Désolé, je ne peux plus venir." - "Peut-être vers 20h." -
"Qui vient ce soir ?" - "Je viens mardi et jeudi." - "Je serai là dans
une heure." - "Le club sera fermé demain." - "Fermeture de 14h à 17h
samedi." - "Ouverture exceptionnelle à 15h." - Ambiguous weekdays near
week boundaries. - Messages containing jokes, sarcasm, quoted replies,
or unrelated conversation.

Expected behavior: - Questions do not become attendance commitments. -
Tentative plans remain tentative. - Updates revise prior plans where
linkage is clear. - Cancellations remove active attendance from the
board. - Official closures override open/attendance display. - Ambiguity
is surfaced, not silently guessed.

### 13.3 Scheduling

-   No double counting per member/time slot.
-   Explicit times are distinguished from estimated durations.
-   Closure overlap is correctly represented.
-   Timezone and daylight-saving changes are tested.
-   Cancelled and expired events are excluded.
-   Conflicting announcements remain auditable.

### 13.4 Performance

Targets (to be validated on representative devices): - Notification
capture and persistence: fast, bounded callback work. - Rule-based
extraction: under 500 ms for ordinary short messages on target
devices. - Local model: device-dependent; measure cold and warm latency
and battery use. - Dashboard initial load: under 2 seconds for a typical
club dataset. - No unbounded background polling. - No excessive wake
locks or battery drain.

### 13.5 Product acceptance criteria

The MVP is acceptable when: 1. Administrator can complete setup without
exporting or forwarding messages. 2. New notifications from the two
configured WhatsApp groups are captured when WhatsApp exposes them. 3.
The app automatically produces structured attendance and closure events.
4. The board updates without manual intervention for unambiguous
messages. 5. Updates and cancellations correctly revise prior events. 6.
Full and partial closures appear prominently and override availability.
7. Every event has source traceability and confidence/ambiguity
information. 8. The app works in local-only mode. 9. Cloud AI is
optional and requires explicit configuration/consent. 10. The app
accurately communicates capture limitations and never claims complete
ingestion.

------------------------------------------------------------------------

## 14. Delivery plan

### Phase 0 --- Technical feasibility spike

Before building the full app: - Create a minimal Android app with
NotificationListenerService. - Capture notification extras from the
target phone and WhatsApp version. - Inspect actual payload formats for
the two club groups. - Test group title, sender, text, timestamp,
bundled messages, previews, muted groups, and app-in-foreground
behavior. - Determine what content is actually available. - Produce a
capture feasibility report.

**Gate:** Do not proceed to full implementation until the target device
proves that the required group notifications expose enough information
for the MVP. If sender or message text is unavailable, revise the
product scope rather than pretending it is available.

### Phase 1 --- Reliable local capture

-   Onboarding and permissions.
-   Group identification.
-   Notification persistence and deduplication.
-   Diagnostics and monitoring health.
-   Basic activity feed.

### Phase 2 --- Rules and event engine

-   French intent parser.
-   Date/time normalization.
-   Attendance state machine.
-   Closure/opening-hours state machine.
-   Deterministic schedule aggregation.
-   Source traceability.

### Phase 3 --- Dashboard

-   Today/tomorrow/weekly views.
-   Hourly player counts.
-   Names and event details.
-   Full/partial closure alerts.
-   Uncertainty indicators.

### Phase 4 --- AI providers

-   Local inference adapter.
-   Gemini adapter.
-   OpenAI adapter.
-   Schema validation.
-   Provider configuration and privacy controls.
-   Confidence and review workflow.

### Phase 5 --- Hardening and release

-   Device compatibility tests.
-   Battery/background behavior.
-   Data retention and deletion.
-   Security review.
-   Play policy review if publishing.
-   Signed APK/AAB build and installation guide.

------------------------------------------------------------------------

## 15. Risks and mitigations

  -----------------------------------------------------------------------
  Risk                    Impact                  Mitigation
  ----------------------- ----------------------- -----------------------
  WhatsApp notifications  High                    Phase 0 feasibility
  do not expose complete                          spike; honest
  message text                                    capture-health warnings

  Notifications are       High                    Parse all available
  grouped or truncated                            notification
                                                  structures; mark
                                                  completeness

  Android kills or        Medium/high             Minimal listener
  restricts background                            callback, persistent
  work                                            queue, WorkManager,
                                                  device guidance

  AI misinterprets a      High                    Schema validation,
  message                                         deterministic rules,
                                                  confidence, source
                                                  traceability

  Relative date           High                    Use notification
  interpreted incorrectly                         timestamp and
                                                  configured timezone;
                                                  test boundary cases

  Sender identity         Medium/high             Alias management and
  ambiguous                                       manual correction;
                                                  never merge based only
                                                  on similar names

  API key leakage         High                    Android Keystore, no
                                                  secrets in logs

  Cloud processing raises High                    Local-first default,
  privacy concerns                                explicit opt-in, data
                                                  minimization

  Members assume estimate Medium                  Label as "announced /
  means actual presence                           expected", never
                                                  "currently present"

  Club closure conflicts  High                    Closure precedence and
  with attendance                                 visible conflict
                                                  explanation
  -----------------------------------------------------------------------

------------------------------------------------------------------------

## 16. Future roadmap

Potential later enhancements: - Read-only web dashboard for members. -
Secure synchronization between administrator devices. - Multiple clubs
and multiple WhatsApp group pairs. - Calendar export (ICS). - Optional
club attendance QR check-in to distinguish actual arrivals from
intentions. - Table availability and occupancy estimation. - Weekly
attendance reports. - Historical trends and busiest-hour forecasts. -
Additional messaging integrations, only through supported and compliant
mechanisms. - Voice-note transcription only if notification or another
explicitly authorized source provides the audio.

Do not include these features in the MVP unless they are needed to
validate the core product.

------------------------------------------------------------------------

## 17. Instructions to Claude Code

You are implementing a production-minded Android application from this
PRD.

### Required engineering behavior

1.  Start with Phase 0. Do not assume NotificationListenerService can
    access the content the product needs.
2.  Inspect the current Android/WhatsApp notification payload on the
    target device and document actual observed behavior.
3.  Build a feasibility report and a small working capture prototype
    before implementing the full feature set.
4.  Use Kotlin and Jetpack Compose; keep capture, AI, domain logic,
    persistence and UI cleanly separated.
5.  Treat AI output as untrusted input. Validate every field and never
    let the model directly mutate domain state.
6.  Write deterministic unit tests for event resolution and scheduling
    before building complex UI.
7.  Maintain a realistic capture-health status. Never claim that every
    WhatsApp message is captured.
8.  Use local-first storage and make cloud inference optional.
9.  Do not implement private WhatsApp database access, reverse
    engineering, credential extraction, Accessibility-based scraping, or
    WhatsApp UI automation.
10. Do not silently invent an end time, member identity, date, or
    attendance commitment.
11. Add structured, privacy-safe diagnostics.
12. Keep a `README.md`, architecture notes, setup instructions, test
    instructions, and release/build instructions current.
13. Use versioned database migrations and versioned AI JSON schemas.
14. Make all secrets configurable outside source control.
15. Do not claim a feature is complete until tests and acceptance
    criteria pass.

### Required repository deliverables

-   Android Studio/Gradle project.
-   Source code and modular architecture.
-   Unit and instrumentation tests.
-   Anonymized French test fixtures.
-   Database schema and migrations.
-   AI provider interface and adapters.
-   Sample local model configuration (do not bundle large model weights
    by default).
-   README and developer setup guide.
-   Privacy/data-flow documentation.
-   Notification capture feasibility report.
-   APK build instructions and, if configured, release AAB instructions.
-   Known limitations document.

### Definition of done

The MVP is done when a club administrator can install the app, grant
notification access once, identify the two WhatsApp groups, configure
opening hours, and then leave the app to automatically build and update
a transparent attendance/closure board from the notifications that
Android and WhatsApp actually expose.

The product must prefer an honest "data unavailable / uncertain" state
over a confident but fabricated answer.

------------------------------------------------------------------------

## 18. Final product principle

**RallyPulse should turn informal plans into useful club intelligence
without pretending that chat messages are ground truth.**

The app is an assistant to club members and administrators: it estimates
who has announced an intention to play, when they may arrive, and
whether the club is available. It must always preserve the distinction
between an announced plan, an AI interpretation, a scheduled opening,
and actual physical attendance.
