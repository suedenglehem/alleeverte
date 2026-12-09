# RallyPulse — Phase 0 capture spike

**Product spec:** [`prd/RallyPulse_Android_WhatsApp_Club_Attendance_PRD.md`](prd/RallyPulse_Android_WhatsApp_Club_Attendance_PRD.md)

This repository is at **Phase 0 (PRD §14)**: a minimal Android app that answers one
question before anything is built — *what do WhatsApp's notifications actually expose
on the target device?* The spike captures every notification via
`NotificationListenerService`, records the full readable payload to a local
JSON-lines log, and exports it for analysis.

**Gate:** full implementation (Phases 1–5) must not start until the feasibility
report on the target phone proves that group title, sender and message text are
available with sufficient reliability. If they are not, the product scope is revised
(PRD §14, Phase 0 gate) — we do not build on assumed data.

## What the spike is

- Kotlin + Jetpack Compose, minSdk 26 (Android 8.0), target/compileSdk 34.
- One service: `CaptureListenerService` (notification listener).
- Callbacks do minimal work: filter by package → normalize → enqueue → append to
  app-private log. No parsing, no network, no models.
- **Permissions declared: none** except the notification listener binding
  (user-granted in system settings). No internet, no storage, no accessibility,
  no package-visibility permissions. Captured content never leaves the phone
  except when the administrator explicitly taps Export.
- Non-WhatsApp notifications: content is discarded, metadata-only line stored
  (PRD 11 data minimization).
- Duplicate notification updates are deduped by `package|key|content-hash|postTime`.
- Completeness is labeled honestly: `FULL_SUSPECTED` is the best case; the
  platform can never prove a message was delivered complete.

## Build & run (Windows, no Android Studio required)

Toolchain installed on this machine:

| Component | Path | Notes |
|---|---|---|
| JDK 17 (Temurin) | `H:\tools\jdk\jdk-17.0.21.1+2` | AGP 8.2 requires JDK 17 |
| Gradle 8.9 | `H:\tools\gradle\gradle-8.9` | project uses the wrapper |
| Android SDK | `H:\Android\Sdk` | platform android-34, build-tools 34.0.0, platform-tools |

```powershell
# point Gradle at the JDK (use your real JDK dir name)
$env:JAVA_HOME = 'H:\tools\jdk\jdk-17.0.21.1+2'
cd H:\vscode\alleverte
.\gradlew.bat assembleDebug

# install on the target phone (USB debugging enabled)
H:\Android\Sdk\platform-tools\adb.exe install -r app\build\outputs\apk\debug\app-debug.apk
```

`local.properties` must contain `sdk.dir=H\:\\Android\\Sdk` (machine-local, not committed).

### Environment quirk: reduced android.jar (documented finding)

`H:\Android\Sdk\platforms\android-34\android.jar` (26 MB) is a **reduced stub**:
it lacks public API members (e.g. `NotificationListenerService$NotificationRecord`,
`getActiveNotifications()`, `Notification.getVisibility()`, `StatusBarNotification.isAppNotification`,
`Notification.EXTRA_TEXT_INFO`). `sdkmanager` reinstall re-downloads an identical file;
the official `platform-34-ext7_r03.zip` (63 MB) contains the same 26 MB jar, so
Google's distribution matches what is on disk.

**How the spike handles it (and why Phase 1 benefits):** all hidden members are
read via reflection (`capture/Reflection.kt`) — the spike compiles against any
SDK jar, records real values on-device, and records `null` where a member is
truly unavailable. This is exactly the honest-capture stance the PRD requires
(§5.4, §12). Consequence for later phases: prefer the public `StatusBarNotification`
API; `NotificationRecord` (API 33) is not compilable with this jar and is not used.

## Walkthrough on the target phone (Phase 0 procedure)

1. Install the spike. Open it: "Notification access: NOT granted" → tap
   **Notification access…** → enable *RallyPulse Spike*. Banner turns green within ~1 s.
2. In WhatsApp: Settings → Notifications → enable **Group notifications** and
   **message previews**; un-mute the two club groups.
3. **Test local notifications** (no WhatsApp needed): the Plain / Messaging /
   Bundle / Long buttons post synthetic notifications through the same code path
   the real app will use. Confirm each appears in the feed with sender names,
   conversation title, bundle summary and — for Long — full big-text.
4. **Real WhatsApp capture:** have a member send the test phrases to each club
   group (e.g. "je viens ce soir vers 19h", "le club sera fermé demain").
   Observe per group: group title present? sender name present? full text,
   truncated, summary-only? What happens when WhatsApp is open, screen locked,
   group muted, notifications bundled, Do Not Disturb on?
5. Tap **Export .jsonl** → save the file. Fill in
   [`docs/FEASIBILITY_REPORT_TEMPLATE.md`](docs/FEASIBILITY_REPORT_TEMPLATE.md)
   from the log and close the Phase 0 gate.

## What the captured fields mean

Each log line is one `CaptureRecord` (schema version 1): kind, package,
notification key, group key + isGroupSummary, channel (name + importance),
template, title/text/bigText/subText/contentInfo/conversationTitle,
`textLines`, `messages` (sender, text, per-message timestamp — the
MessagingStyle structure WhatsApp group chats use), all extras key names with
type summaries, decoded flags, visibility, completeness label, dedupe key.

Fields we *hope* WhatsApp populates: `conversationTitle` (group name),
`messages[].senderName`, `text`/`bigText` (full text), `messages[].timestampMs`
(real message time, not notification-arrival time). The report decides which
of these are real on the target device.

## Known limitations (by design, PRD §5.4)

- The spike cannot detect notifications it never receives. No green
  "all messages captured" state exists, and none will exist in Phase 1.
- A notification is not one message: bundles, summaries and updates are normal.
- Notification arrival time ≠ message time.
- Lock-screen content hiding, OEM notification limits and battery optimization
  can suppress content entirely; the spike records what survives, not what was lost.

## Repo layout

```
app/src/main/java/dev/rallypulse/capture/
  MainActivity.kt                  Compose UI: permission state, tests, feed, export
  SpikeViewModel.kt                permission check, test triggers, export
  capture/CaptureListenerService.kt  listener callbacks (minimal work)
  capture/NotificationExtrasExtractor.kt  payload → CaptureRecord
  capture/CaptureRecord.kt           versioned capture schema (v1)
  capture/PureCapture.kt             dedupe / flags / completeness (unit-testable)
  capture/CaptureStore.kt            JSON-lines store, dedupe window
  util/LocalNotifier.kt              synthetic test notifications
docs/FEASIBILITY_REPORT_TEMPLATE.md
prd/RallyPulse_Android_WhatsApp_Club_Attendance_PRD.md
```
