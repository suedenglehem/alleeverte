# Phase 0 — Notification capture feasibility report

**Target device:** ____________________  **Android version:** ____________
**WhatsApp version:** ____________________  **Date(s):** ________________
**Report file from export:** `capture_report_*.jsonl`

Fill one row per observed scenario. "Absent" must stay absent — do not guess.

## 1. Group identification

| Question | Attendance group | Announcements group |
|---|---|---|
| Group title visible in notification (`conversationTitle` / title)? | | |
| Title stable across messages? Identical strings? | | |
| Distinct from 1:1 chats of same-named people? | | |
| Channel id/name visible? Useful for matching? | | |
| `messages[].timestampMs` present (real message time)? | | |

## 2. Sender identification

| Question | Attendance group | Announcements group |
|---|---|---|
| Sender name in `messages[].senderName`? | | |
| Sender in `text` ("Pierre: …" prefix)? | | |
| Sender present on every payload shape (summary/bundled/preview)? | | |
| Phone-number vs saved-contact name shown? | | |

## 3. Message content

| Question | Attendance group | Announcements group |
|---|---|---|
| Full text in `text` / `bigText` for a normal message? | | |
| Long message (>200 chars): full big-text delivered? | | |
| Multi-message notification: `textLines` / `messages` complete? | | |
| Bundle summary: child contents accessible? Summary only? | | |
| Ellipsis-truncated content rate (observed %): | | |
| Emoji / sticker / image / voice notes: what is visible? | | |
| French accents, WhatsApp reply-quote formatting preserved? | | |

## 4. Behavior matrix

Scenarios to run per group (each: send 3+ test messages):

| Scenario | Content observed? | Completeness label seen | Notes |
|---|---|---|---|
| WhatsApp in background, screen on | | | |
| Screen off (lock screen, previews hidden) | | | |
| WhatsApp in foreground (chat open) | | | |
| Group muted (WhatsApp setting) | | | |
| Notifications bundled (several messages quickly) | | | |
| Do Not Disturb on | | | |
| App killed / reboot, then messages arrive | | | |
| Device idle >1 h, then messages arrive | | | |

## 5. Dedup / lifecycle

- Notification updates (same key re-posted) → deduped? ______
- `onNotificationRemoved` seen with usable key? ______
- Listener reconnect after reboot: connected record seen? ______
- Messages arriving while the spike app is closed: captured on relaunch? ______
  (Active-notification snapshot at connect shows backlog.)

## 6. Gate decision (PRD §14 Phase 0 gate)

Mark the actual state of the target device:

- Group identification reliable: **yes / partial / no**
- Sender identification reliable: **yes / partial / no**
- Message text reliable for the PRD §13.2 test phrases: **yes / partial / no**

**Consequence:**
- All three *yes* → proceed to Phase 1 as specced.
- Any *partial* → design Phase 1 around the degraded modes (PRD 5.4) and label
  board confidence accordingly; document which §13.2 fixtures are unreachable.
- Any *no* → STOP. Revise product scope (PRD gate). Do not proceed to build the
  full feature set on an unavailable signal.
