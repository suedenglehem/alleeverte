# Phase 2 plan — LLM presence extraction, two runtimes

*Drafted 2026-12-08. Facts marked ✅ verified against google-ai-edge/LiteRT-LM README + ai.google.dev/edge/litert-lm/android + huggingface.co/litert-community on 2026-12-08; facts marked ⚠️ are assumptions to test on the P30.*

## Goal

Turn captured French WhatsApp messages ("je viens ce soir", "pas là demain, 19h count on me") into structured events:
`{person, status: YES|NO|MAYBE, time?, date_ref?, confidence}` → attendance ledger (PRD §13).

Two interchangeable runtimes behind one interface. **PRIMARY = on-device LiteRT-LM** (decided 2026-12-08); the paid API is secondary (escalation/audit):

1. **`LiteRtLmExtractor` (PRIMARY)** — ~1B model running on the phone via **Google AI Edge LiteRT-LM** (the user's explicit ask).
2. **`ApiExtractor` (secondary)** — **paid hosted backend** (user decision 2026-12-08), OpenAI-compatible chat-completions (base URL + key in Settings). Used for: low-confidence escalations from the on-device pass, and as the quality bar in the eval harness. Not the default path.

## Shared design

```
domain/extraction/
  PresenceExtractor.kt      interface: suspend fun extract(batch: List<MessageEntity>): List<PresenceEvent>
  ExtractionPrompt.kt       few-shot French prompt, JSON-only output contract
  ExtractionResult.kt       PresenceEvent + parse/validate (kotlinx.serialization, reject non-JSON)
data/extract/
  ApiExtractor.kt           OkHttp → POST {base}/chat/completions, messages=[system+few-shot+batch]
  LiteRtLmExtractor.kt      LiteRT-LM Engine + Conversation
ui/ExtractionScreen.kt      run over corpus window, preview per-message verdicts, approve→ledger
```

- Batch 8–12 messages per call (formulaic club messages; JSON array out). Low temperature (SamplerConfig temperature ≈ 0.1).
- Same few-shot prompt for both backends → the eval harness compares runtimes apples-to-apples.
- Confidence + "need_human" verdict allowed — the honest-capture ethos: a missing presence never silently becomes an absence.

### Privacy gate (non-negotiable, PRD §11)

The app today has **zero network permission**. Since the API is a PAID EXTERNAL service, the gate is stricter:
- `INTERNET` permission added; API mode **off by default, per-run opt-in** — escalation sends only the specific low-confidence messages, not the whole corpus.
- Explicit disclosure: "messages go to <host> (paid API); club members' names and text are personal data — you (admin) are responsible."
- Primary path (on-device) keeps the no-network property: normal operation leaks nothing.
- Body sent: sender display name + message text + capture date only. No notification metadata, no non-club content (already not stored).

## LiteRT-LM (verified facts)

- Apache-2.0; powers on-device GenAI in Chrome / Chromebook Plus / Pixel Watch. Kotlin marked **Stable**.
- Gradle (Google Maven): `com.google.ai.edge.litertlm:litertlm-android:latest.release` (pin a concrete version once resolved).
- Models: `.litertlm` bundles on HuggingFace `litert-community` org. Relevant small models ✅ (org page):
  - `litert-community/Qwen2.5-1.5B-Instruct` (closest to "1B" ask, multilingual incl. French)
  - `litert-community/Qwen3-0.6B` (fallback if 1.5B too slow)
  - `litert-community/gemma-4-E2B-it-litert-lm` (2B-equiv; needs size check vs RAM)
  - ⚠️ exact file sizes/quantizations (int4) not shown on org page — must check each repo page.
- API sketch (matches doc tables verbatim-ish):

```kotlin
val config = EngineConfig(
    modelPath = modelFile.absolutePath,
    backend = Backend.CPU(),            // Backend.GPU() / Backend.NPU(nativeLibraryDir=…)
    cacheDir = context.cacheDir.path,   // speeds up second init
)
val engine = Engine(config)
engine.initialize()                     // can take ~10 s → off main thread
val convo = engine.createConversation(
    ConversationConfig(systemInstruction = EXTRACTION_SYSTEM, samplerConfig = SamplerConfig(temperature = 0.1f))
)
convo.sendMessageAsync(prompt).collect { msg -> /* Flow<Message> streaming */ }
```

- GPU needs `<uses-native-library android:name="libOpenCL.so" android:required="false"/>` (+ `libvndksupport.so`) in manifest.
- Errors: `LiteRtLmJniException` (native), `IllegalStateException` (lifecycle misuse).
- ⚠️ minSdk not stated in docs — project is minSdk 26; verify AAR's minSdk (likely 24+ OK).
- ⚠️ Kirin 980: **no Qualcomm NPU** → `Backend.NPU` dead here; CPU vs OpenCL-GPU to measure (MTP speculative decoding flag "recommended on GPU" — try `ExperimentalFlags.enableSpeculativeDecoding`).

## P30 constraints (from capture field experience)

- 8 GB RAM, Kirin 980 (Mali-G76) — int4 1B ≈ ~1 GB RSS comfortable; 1.5B int4 ~2–3 GB workable; EMUI kills background processes → engine init + batch run under the same keep-alive service or a visible foreground run. ⚠️ measure tok/s; expectation: 1B CPU ≈ 8–15 tok/s (llama.cpp-class numbers, LiteRT-LM may differ).
- Thermal: batches of 10 messages ≈ 1–2k tokens — fine; don't run continuous loops.
- Model file (≥1 GB) shipped via manual copy to `Android/data/dev.rallypulse.capture/files/models/` first (Settings shows detected models), in-app HF download later (needs the INTERNET permission anyway, so bundle with the API-mode decision).

## Evaluation harness (the actual go/no-go)

1. From the harvested corpus, pick 30 real messages with known intent (user labels YES/NO/MAYBE + time by hand — user is the ground truth, they know the club).
2. Run all three configs on the same 30: `api(gpt-class)`, `on-device(1.5B)`, `on-device(0.6B)` — record: verdict accuracy, JSON-parse failures, tok/s, peak memory, battery delta, init time.
3. Decision table: on-device ≥85% and parses cleanly → API becomes only the "audit" path. Below → API primary, on-device best-effort preview.

Cheap first spike (no code in repo): the **AI Edge Gallery** app (ready-made LiteRT-LM demo ✅) on the P30 with `Qwen2.5-1.5B-Instruct` — paste 10 real messages, see if it extracts correctly and how fast. That single afternoon de-risks the whole phase.

## Build order

1. `PresenceExtractor` + prompt + JSON schema + parser, golden-file tests on French fixtures (PRD §13.2 phrases + corpus samples). Pure JVM, no device.
2. `ApiExtractor` (add OkHttp; config screen for URL/key/model name; test against any OpenAI-compatible endpoint).
3. Spike: AI Edge Gallery eval (user-driven, device).
4. `LiteRtLmExtractor` + engine lifecycle bound to settings + run UI. ⚠️ resolve real artifact version, minSdk, model file names first.
5. ExtractionScreen preview → approved events to ledger (Room v3 migration, out of scope here).

## Open questions (user)

- ~~Which API backend?~~ DECIDED 2026-12-08: paid hosted backend, LiteRT-LM is PRIMARY; API = escalation/audit only. Which exact provider still TBD at integration (base URL is user-configured anyway).
- ~~OK to send members' names/messages to it?~~ DECIDED: yes (admin responsibility), but per-run opt-in + disclosure, and only the escalated subset leaves the phone.
