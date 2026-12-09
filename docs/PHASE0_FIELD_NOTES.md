# Phase 0 field notes (live device findings)

Running log of what the capture spike has verified on real hardware.
The formal gate worksheet is `FEASIBILITY_REPORT_TEMPLATE.md` — it is filled
from the exported logs in `captures/` once real WhatsApp messages are captured.

## Target device

- **Huawei P30 (VOG-L29), Android 10 (API 29), EMUI**
- WhatsApp **2.26.47.82** (versionCode 264708200)
- Spike: `dev.rallypulse.capture` debug build, notification access granted

## Verified on synthetic payloads (spike's own test notifications)

| Payload shape | Result | Evidence |
|---|---|---|
| Plain title+text | ✅ captured, `FULL_SUSPECTED` | `captures/test_round3.jsonl` rec 11 |
| MessagingStyle (multi-sender) | ✅ `conversationTitle` + per-message `senderName`, `text`, `timestampMs` | `captures/test_round5.jsonl` (rec with template `android.app.Notification$MessagingStyle`) |
| Bundled group (3 children + summary) | ✅ children captured individually; summary flagged `GROUP_SUMMARY` | `test_round3.jsonl` recs 16–19 |
| Long bigText (1200 chars) | ⚠️ `EXTRA_BIG_TEXT` delivered **truncated to 1024 chars** | `test_round3.jsonl` rec 20 |
| Notification removals | ✅ `REMOVED` records with key/groupKey | recs 13–15 |

## Device/platform quirks found (these belong in the feasibility report)

1. **Hidden-API restrictions on EMUI**: `Notification.getTemplate()`,
   `isGroupSummary()`, `getActiveNotifications()` and
   `Message.getMessagesFromBundleArray()` are not callable from a non-debuggable
   app on this device. Workaround used: `android.template` extras entry,
   flags bit, raw Bundle decoding.
2. **`android.messages` arrives as `android.os.Bundle[]`**, not `Message`
   objects. Senders decode from the Bundle's `sender` (CharSequence) — works.
3. **bigText truncates at 1024 chars** on delivery to the listener (synthetic
   1200-char probe). Expect WhatsApp long messages to truncate similarly.
4. **Reinstall unbinds the listener** silently (grant survives, binding does
   not). Recovery: `adb shell cmd notification allow_listener <component>`,
   or toggle in settings. On production phones: document for admins.
5. **EMUI DND defaults block `messages`** category (`mConfig messages=false`,
   `messagesFrom=contacts`). When DND is on, group messages from non-contacts
   are suppressed → capture gap. Phase 1 diagnostics must detect DND state.
6. EMUI battery management kills background listeners (not yet tested;
   app-launch/battery exemption must be set before long runs).

## Synthetic test automation

`adb shell am start -n dev.rallypulse.capture/.MainActivity --es trigger plain|messaging|bundle|long`
fires the built-in probes; `adb exec-out run-as dev.rallypulse.capture cat files/capture_records.jsonl`
pulls the log.

## Real WhatsApp capture — FIRST SIGNAL (gate answers forming)

Source: `captures/live.jsonl` records 42–43 (`captures/wa_analysis.txt`),
group **"ping"**, contact **АК Other** sending *"je viens ce soir à 19h"*.

| Gate question | Answer on this device |
|---|---|
| Group title exposed? | ✅ `conversationTitle = "ping"` (clean, no sender) |
| Sender exposed? | ✅ `messages[0].senderName = "АК Other"`; also inside summary text `"АК Other: …"` |
| Full message text? | ✅ `text = "je viens ce soir à 19h"` (short message, complete) |
| Real message timestamp? | ✅ `messages[0].timestampMs` (1796526435000) ≠ `postTime` (1796526436721) — 1.7 s gap proves msgTs is the send time → use for date resolution (PRD 7.3) |

WhatsApp posts **TWO notifications per message**:
1. MessagingStyle payload — `conversationTitle`, `android.messages` (sender +
   text + real ts), `android.hiddenConversationTitle`, `isGroupConversation`;
   title formatted `"<group> : <sender>"` (non-breaking space!).
2. Summary payload — `GROUP_SUMMARY` flag, title = group name only,
   text = `"sender: message"`, no `android.messages`.

→ Phase 1 dedup must treat the pair as ONE logical message: prefer the
MessagingStyle record; never double-count the summary. `conversationTitle` is
the group-matching key of record; `title` needs whitespace normalization.

## Scenario #1 — WhatsApp in foreground (records 44–51)

Contact sent messages with WhatsApp open. **Notifications fired and were
captured with full content** (no foreground suppression on this device):

- `ping` group: *"et je viens demain à 12h pour 2h"* — full MessagingStyle
  payload: `conversationTitle="ping"`, sender, text, real msgTs.
- `ping administratif` group (the announcements group): group-add system
  message captured — parser must classify such system messages
  as GENERAL_ANNOUNCEMENT/IRRELEVANT, never attendance.
- Android cross-conversation summary: InboxStyle, text
  `"2 messages de 2 discussions"`, title `"WhatsApp"` — metadata-only, no
  `android.messages`. Summaries are never a message source.
- `REMOVED` events recorded when chats get opened (healthy monitoring signal).

**Dedupe lesson:** WhatsApp re-posted the "ping administratif" summary 51 s
later (rec 51 = rec 47 content, new postTime). The spike's dedupe key includes
postTime, so the re-post was NOT deduped. Phase 1 dedupe must be
**content-based** (pkg + conversationTitle + sender + text + msgTs), with
postTime excluded — otherwise re-posted summaries/updates double-count.

## Scenario #2 — screen off, lock-screen previews hidden (records 54–55)

PASSED. *"at je viens à 21h après demain"* captured with full content while
the screen was off: `conversationTitle`, sender, full text, real msgTs.
Lock-screen preview settings do NOT restrict what the notification listener
receives (visibility=PRIVATE, content complete). The "hide previews" risk
(PRD 5.4) is **not a capture risk** on this device — the listener reads the
payload, not the screen.

## Scenario #3 — burst of rapid messages (records 65–75) — MOST INSTRUCTIVE

Contact sent 6 messages in ~40 s (*"Michel vient aussi", "et Pascal", "Marie ne vient pas",
"📷 Photo", "hope it works", "Done", "Bye"*), WhatsApp closed, screen on.
All captured. Structural facts proven:

1. **One evolving notification per group.** WhatsApp re-posts the same
   notification (same key) per new message; each re-post carries the **whole
   accumulated message list** in `android.messages` (sender + text + real
   msgTs per message). Records 65→68→70→72→74 are successive updates.
2. **Window slide:** the accumulated list caps at ~7 messages — record 74 lost
   the oldest entry (the old "à 21h après demain" message). Title carries a
   counter: `"ping (7 messages)"`.
3. **Dedup design — settled:** dedupe per message by
   `pkg + sender + msgTs + text` (msgTs is stable across re-posts; postTime
   is not). Content-hash+postTime dedupe (spike) intentionally keeps every
   update; Phase 1 uses msgTs-based dedupe per message, not per notification.
4. **Group title normalization — settled:** `conversationTitle` can arrive as
   `"ping"`, `"ping (5 messages)"`, with leading `​`/`‎` and ` `
   separators. Normalizer must strip zero-width/control chars and the
   ` (N messages)` suffix before group matching.
5. **Cross-chat InboxStyle summaries DO carry content** in `textLines`,
   formatted `"sender @ group: text"` — usable as a fallback message source
   when `android.messages` is absent (e.g. summary-only posts).
6. **Photos/media are placeholders:** `"📷 Photo"` — no image content, expected.
7. **System messages re-post with their ORIGINAL msgTs** (record 67, the
   group-add notice, 33 min after first appearance) — parser must classify
   them GENERAL_ANNOUNCEMENT/system, never attendance, and msgTs-dedupe
   suppresses the re-post.
8. **Battery exemption works:** process survived the full test sequence
   (no kill since exemption set).

## Scenario #4 — muted group

Muting "ping" (WhatsApp "Désactiver les notifications") produced **zero
notifications** — muted groups are invisible to the listener. This is the
PRD §5.4 capture gap, confirmed on EMUI. Phase 1 monitoring must show
"last observed notification per group" and never claim completeness.

## Scenario #5 — closure message in announcements group (records 83–88) — PASSED

*"demain ma salle est fermée"* captured in **full**:
`conversationTitle="ping administratif"`, `senderName="АК Other"`, full text,
real `msgTs`, plus its GROUP_SUMMARY twin.

The swipe experiment (clear bar → send) proved a **critical ingestion fact**:
when a message arrives while an existing notification is on the bar, WhatsApp
**merges it by re-posting the summary** (rec 83: InboxStyle, `"2 nouveaux
messages"`, content only in `textLines` as `"sender: text"` pairs — the
message's own MessagingStyle payload was never posted). The listener only sees
POSTS, not silent content changes.

**Consequences for Phase 1:**
- The summary's `textLines` (`"sender: text"` / `"sender @ group: text"`) is
  an **essential ingestion source**, not a fallback: some messages arrive ONLY
  there. Parse both payload shapes; dedupe by sender+text(+msgTs when present).
- `textLines` carry NO timestamps → date resolution for summary-only messages
  must use postTime, flagged with lower confidence (PRD 7.3: store source of
  the date assumption).

## Open items (the actual gate) — ALL CLOSED, see FEASIBILITY_REPORT.md

- [x] Real WhatsApp message in attendance group: group title ✅, sender ✅, full text ✅
- [x] Foreground / screen off: ✅ full capture both
- [x] Real bundling: ✅ evolved notification + summary textLines; merge case documented
- [x] Muted group: ❌ zero notifications — gap documented
- [x] Closure-style message in announcements group: ✅ captured full
- [x] Reboot: queue survives, listener needs rebind, capture resumes (rec 94)
- [x] Battery exemption: process stable through full test sequence

- [ ] Real WhatsApp message in **attendance group** by a *member* (not self):
      is group title exposed? sender name exposed? full text? preview vs full?
- [ ] Real message while WhatsApp is in foreground / screen off / group muted.
- [ ] Real bundling (several rapid messages) and what it exposes.
- [ ] Reboot resilience with battery exemption set.

**Self-sent messages never notify your own account** (same account on phone +
WhatsApp Web). Test messages must come from another account/member.
