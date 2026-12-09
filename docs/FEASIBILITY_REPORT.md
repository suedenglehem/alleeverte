# Phase 0 — Notification capture feasibility report (FILLED)

**Date:** 6 December 2026
**Target device:** Huawei P30 (VOG-L29), Android 10 (API 29), EMUI
**WhatsApp version:** 2.26.47.82 (versionCode 264708200)
**Spike build:** `dev.rallypulse.capture` debug, notification access granted
**Evidence:** `captures/live.jsonl` (95 records, rounds 1–5 + reboot),
`captures/wa_analysis.txt`, `docs/PHASE0_FIELD_NOTES.md`
**Groups observed:** "ping" (attendance role), "ping administratif" (announcements role)
**Test sender:** second WhatsApp account ("АК Other") → admin phone. Self-sent
messages never notify the sending account, so all real capture tests used the
second account.

## 1. Group identification

| Question | Attendance ("ping") | Announcements ("ping administratif") |
|---|---|---|
| `conversationTitle` visible? | ✅ "ping" (MessagingStyle payload) | ✅ "ping administratif" |
| Title stable? | ✅ (with ` (N messages)` counter suffix on bursts) | ✅ |
| Distinct from 1:1 chats? | ✅ (1:1 payloads carry contact names, not group titles) | ✅ |
| Channel visible? | ❌ (EMUI: `getNotificationChannel` returned null for WhatsApp — channel matching NOT usable; title is the key) | ❌ |
| `messages[].timestampMs` (real send time)? | ✅ (≠ postTime, e.g. 1.7 s gap) | ✅ |

**Normalization required:** strip ` (N messages)` suffix, zero-width chars
(`​`, `‎`), non-breaking space (` `) separators from titles.

## 2. Sender identification

| Question | Attendance | Announcements |
|---|---|---|
| Sender in `messages[].senderName`? | ✅ always (Bundle-decoded; hidden-API path blocked on EMUI) | ✅ |
| Sender in `text` prefix? | ✅ summary twin: "АК Other: message" | ✅ |
| Sender in summary `textLines`? | ✅ "АК Other @ ping: text" | ✅ |
| Contact name vs number? | saved contact name shown ("АК Other") | — |

Sender is available on **every observed payload shape**.

## 3. Message content

| Question | Result |
|---|---|
| Full text for normal message? | ✅ (`EXTRA_TEXT` complete; no ellipsis) |
| Long message (>200 chars)? | ✅ full text in `text` for group messages; synthetic probe: `EXTRA_BIG_TEXT` truncates at 1024 chars |
| Multi-message burst? | ✅ evolved notification carries whole list (~7-message window; older entries slide out) |
| Merge into existing notification? | ⚠️ content arrives ONLY in summary `textLines` (no rich payload re-post) — summary lines are a first-class source |
| Photos/media? | placeholder text "📷 Photo" only (no content — out of attendance scope) |
| French accents/formatting? | ✅ preserved, incl. « » and diacritics |

## 4. Behavior matrix

| Scenario | Captured? | Completeness | Notes |
|---|---|---|---|
| WhatsApp background, screen on | ✅ | FULL_SUSPECTED | recs 42–43 |
| WhatsApp foreground (chat open) | ✅ | FULL_SUSPECTED | recs 46–48; full content |
| Screen off (lock previews hidden) | ✅ | FULL_SUSPECTED | rec 54; lock-screen setting irrelevant to listener |
| Group muted | ❌ NOTHING posted | — | the documented capture gap (PRD 5.4) |
| Rapid burst (6 msgs / 40 s) | ✅ | FULL_SUSPECTED | evolved notification + summaries; window slide at ~7 |
| Do Not Disturb on | ⚠️ EMUI default blocks `messages` category (messagesFrom=contacts) | — | DND = capture gap for non-contacts |
| Process killed by EMUI | ⚠️ confirmed once (PID change, no capture window) | — | fixed by battery/app-launch exemption |
| Reboot | ⚠️ grant+queue survive; listener NOT auto-bound after reboot → gap window; capture resumes after app start + rebind (manual `allow_listener` = toggle in Settings; Phase 1 = requestRebind + health monitor) | — | rec 94 proves resumption; queue intact (88 records survived) |

## 5. Dedup / lifecycle (settled designs)

- Same message re-posted (updates, reboot replays): dedupe by
  `pkg + sender + text + msgTs` (msgTs stable across re-posts; postTime is not).
- One notification ≠ one message: parse MessagingStyle list AND summary
  `textLines`; merge by content.
- `onNotificationRemoved` seen with usable key → monitoring-health signal.
- Listener connect snapshot: `getActiveNotifications()` returns empty at
  connect (system race) → Phase 1 needs delayed snapshot + requestRebind loop.
- Queue survives reboot intact (JSON-lines store on app-private storage).

## 6. Gate decision (PRD §14 Phase 0 gate)

- Group identification reliable: **YES** (title present; normalization required)
- Sender identification reliable: **YES** (present in every payload shape)
- Message text reliable for §13.2 test phrases: **YES** (full text, normal length)

**Consequence: PROCEED to Phase 1 as specced**, with these degraded modes
designed-in (per PRD 5.4, they must be visible, not hidden):

1. Muted groups / DND / unbound-listener windows → zero capture. Dashboard
   shows per-group "last observed notification" + health warnings; never a
   "all captured" green state.
2. Summary-only deliveries (merge case): date resolution falls back to
   postTime with lower confidence (store which assumption was made).
3. EMUI battery kill: onboarding must instruct the app-launch exemption
   (Paramètres → Batterie → Lancement d'application → manual + auto-launch)
   and diagnostics detect process-death gaps.
4. Post-reboot: app must self-recover (requestRebind on disconnect; periodic
   health self-test; queue already proven durable).
5. Hidden APIs on EMUI: all exotic members via reflection with null-safe
   fallbacks (spike pattern proven: Bundle decoding, extras template).

**Phase 0 GATE: CLOSED — PASS.**
