# Pulse Live: build plan for the coding agent

Read this whole file before you write any code. Work in phases. After each phase, stop, run the checks, and report back to Deb.

## 1. What we're building

Long-press the Ask Pulse button and a full-screen **Live** session opens. The camera and mic stream in real time, and the coach answers out loud (like Gemini Live). It also knows today's Recovery, Strain, Sleep and macros.

Example: Deb points the camera at a plate and says "should I have this?" Pulse answers out loud in a second or two: "Go for it. You're 40 g short on protein today, so it fits. Want me to log it?" If he says yes, the meal goes into the log.

- Tap still opens the normal Ask Pulse chat. Nothing about tap changes.
- Long-press opens Live.

## 2. Ground rules (don't break these)

- Pull from GitHub `main` before starting. Deb commits too, so never overwrite his work. Use small commits, one per phase.
- Stay local-first. No backend and no server proxy. The phone talks straight to Google using the user's own key (BYOK).
- **Live requires a Gemini key**, while chat keeps working with any provider. If no Gemini key is saved, long-press opens a short sheet: "Live needs a free Google AI Studio key", with a button that goes to the existing Ask setup (`ui/screens/AskSetup.kt`) preselected to `CoachProvider.GEMINI`. Reuse the existing key storage (`coach/CoachAndroid.kt` → `KeyVault`). Do not create a second key store.
- Never log the API key or raw audio and video. Strip the key from any URL that goes into `CoachLog` (there's already a `Redact` helper in `coach/Coach.kt`).
- Follow the current theme tokens. Live must look right in all 6 themes, with EVA first.
- Existing tests must stay green. Add tests for every pure-Kotlin piece (protocol encoding/decoding, context builder, state machine).

## 3. The API (verified against Google's docs on 2026-11-14)

Docs: https://ai.google.dev/gemini-api/docs/live and https://aistudio.google.com/docs/live-api/get-started-websocket. Also read **Session management**, **Capabilities** (voice activity detection, barge-in), **Tool use** and **Best practices** before Phase 2.

- **Endpoint:** `wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=API_KEY`
- **Model:** `gemini-3.8-live`, the docs' current example. Put it in one constant and check the docs' model list before shipping.
- **First message must be `setup`:** `{ setup: { model: "models/<id>", responseModalities: ["AUDIO"], systemInstruction: { parts: [{ text }] }, tools: [...] } }`. Also turn on input and output transcription so we can show captions.
- **Mic in:** raw 16-bit PCM, 16 kHz, mono, little-endian, base64. Send as `{ realtimeInput: { audio: { data, mimeType: "audio/pcm;rate=16000" } } }`.
- **Camera in:** JPEG frames, **at most 1 FPS**. Send as `{ realtimeInput: { video: { data, mimeType: "image/jpeg" } } }`.
- **Text in (optional):** `{ realtimeInput: { text } }`.
  - Plan note (accepted, Phase 1): the devtools screen sends a bare `realtimeInput.text "hello"`. If a text turn doesn't reliably produce a spoken `AUDIO` reply, the fallback is `clientContent` with `turns` + `turnComplete: true` (the guides' `send_client_content(..., turn_complete=True)`). Keep this in the Phase 2 voice loop; don't add a second text path.
- **Audio out:** raw 16-bit PCM, **24 kHz**, in `serverContent.modelTurn.parts[].inlineData.data` (base64).
- **Captions:** `serverContent.inputTranscription.text` and `serverContent.outputTranscription.text`.
- **Tool calls:** `toolCall.functionCalls[]`. Reply with `{ toolResponse: { functionResponses: [{ id, name, response }] } }`.
- **Barge-in:** the user can interrupt. When the server signals an interruption, flush the playback buffer at once so Pulse stops talking mid-sentence.
- **Sessions are time-limited.** Implement the session-resumption and context-compression options from the Session management doc, and handle the server's go-away notice by reconnecting quietly.

Google recommends ephemeral tokens for production apps. We're BYOK and sideloaded, so sending the user's own key directly is acceptable. Note this in code comments.

## 4. Architecture

New package: `com.deb.pulse.live`

| File | Job |
| --- | --- |
| `LiveProtocol.kt` | Pure Kotlin. Builds the JSON for setup, audio, video, text and tool responses, and parses server messages into a sealed class (`Audio`, `InputCaption`, `OutputCaption`, `ToolCall`, `Interrupted`, `TurnComplete`, `GoAway`, `Error`). Unit-test it heavily. Plan note (accepted, Phase 1): it also emits `SetupComplete`, `SessionResumption` and `ToolCallsCancelled` — the socket/state machine need these beyond the eight listed. |
| `LiveSocket.kt` | WebSocket connection. Use OkHttp's `WebSocket` (add `com.squareup.okhttp3:okhttp`). Exposes a `Flow<ServerEvent>` and `send()`. Handles reconnect and resumption. |
| `MicStream.kt` | `AudioRecord` at 16 kHz mono PCM16, about 40 ms chunks, plus `AcousticEchoCanceler` and `NoiseSuppressor` when available. Echo cancelling matters a lot because the speaker is playing at the same time. |
| `SpeakerStream.kt` | `AudioTrack` at 24 kHz PCM16 in streaming mode, with a small jitter buffer and `flush()` for barge-in. Use voice-communication audio attributes. |
| `CameraFrames.kt` | CameraX `ImageAnalysis` (add `camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-view`). Downscale to about 768 px on the long side, JPEG quality around 70, and throttle to 1 frame per second. Only send while the camera is on. |
| `LiveContext.kt` | Builds the system instruction from the same data the chat uses (reuse the context JSON that `Coach.chatRequest` already receives, built in `CoachViewModel`): today's Recovery/Strain/Sleep with bands, sleep need, macros eaten vs target, the last workout, and the user's units (kg). Keep it short. |
| `LiveTools.kt` | Function declarations plus local handlers (see section 6). |
| `LiveViewModel.kt` | State machine: `Idle → NeedsKey / NeedsPermission → Connecting → Listening ⇄ Speaking → Ending`, plus `Error(reason)`. Owns the four streams above. Cancels everything in `onCleared`. |
| `ui/live/LiveScreen.kt` | Full-screen Compose UI (section 5). |

Entry point: in `ui/shell/AskPulseFab.kt`, swap `.clickable` for `.combinedClickable(onClick = …, onLongClick = …)` and add an `onLongPress` parameter. Do a heavy haptic on long-press using the existing haptics helper (HyperOS needs Vibrator, not view haptics). Wire it up in `MainActivity.kt` next to the existing `AskFab` usage.

Manifest: add `RECORD_AUDIO` (Phase 2) and `CAMERA` (Phase 3). Plan note (accepted, Phase 1): tag each permission with its phase — `RECORD_AUDIO` is requested at runtime the first time Live opens in Phase 2; `CAMERA` belongs to Phase 3, and Phase 2 is mic-only so voice works with the camera denied. Ask for them at runtime, only when Live first opens, with a one-line reason for each. Live works mic-only if the camera is denied. Keep the screen on during a session. Whether to use a foreground service is open: start without one, and end the session when the app goes to the background.

## 5. Screen (EVA-first)

- Camera preview fills the screen (or a dark field when the camera is off).
- An audio-reactive ring or waveform shows who's talking: the theme accent when Pulse speaks, white when the user speaks.
- A caption strip shows the last line from each side. It fades and doesn't stack.
- A small context chip at the top: "Recovery 82 · Strain 9.4 · 1,130 kcal left", using today's live numbers.
- Bottom controls: camera on/off, flip camera, mute mic, and a red end button.
- When a tool fires (for example, the meal is logged), show a small confirmation card for 2 seconds.
- First run only: a tooltip on the Ask button saying "Hold for Live". Show it once, store a flag, and don't show it again.
- Respect `animator scale 0` the way the rest of the app does (the app drives its own animations).

## 6. Tools the model can call

1. `get_today()` returns the current scores, macros and remaining targets. It's cheap and local.
2. `log_meal(name, kcal, protein_g, carbs_g, fat_g, items[])` **must never log silently.** The model asks "Want me to log it?" and calls the tool only after the user says yes. On the app side, show the confirmation card with an Undo button for 5 seconds. Save through the same path as the existing meal flow (`ui/LogViewModel.kt` → `saveMeal` / the Health Connect nutrition write) so the meal shows up everywhere.
3. `get_recent_workouts(days)` is optional. Phase 4 only.

The system instruction should say: speak in short replies (1 to 3 sentences), use the user's own numbers, never claim medical certainty, say plainly when unsure what's on the plate, and give portion estimates as ranges.

## 7. Phases (stop and report after each)

1. **Protocol + socket, no UI.** Build `LiveProtocol` with unit tests. Add a debug-only screen (behind `-Ppulse.devtools`) that connects, sends a text "hello", and plays the audio reply. Done when Deb hears Pulse speak. Plan note (accepted, Phase 1): Phase 1 used a throwaway minimal `AudioTrack` playback stub in that devtools screen; Phase 2 replaces it with `SpeakerStream` (jitter buffer + `flush()`) — don't keep both playback implementations.
2. **Voice loop.** Mic in, speaker out, barge-in, captions. The long-press entry and the key check work. Done when a 2-minute voice chat runs with no echo loop and interrupting works.
3. **Camera.** Add frames at 1 FPS with flip and on/off controls. Done when "what am I holding?" gets a correct answer.
4. **Pulse brain.** Add `LiveContext` and the tools, with `log_meal` going through confirmation and Undo. Done when the meal example in section 1 works end to end and the meal appears in the log and in Health Connect.
5. **Polish.** EVA visuals, then the other 5 themes, the first-run tip, session resumption, error states (no network, key refused, rate limit, reusing the existing Gemini error messages in `Coach.kt`), and battery checks. Plan note (accepted, Phase 1): reconnect-after-network-error (test checklist "airplane mode mid-session → a clear error, then it reconnects when the network returns") is Phase 5; Phase 1/2 only reconnect quietly on the server's `goAway` notice using the session-resumption handle.

## 8. Test checklist (Deb, on the Xiaomi phone)

- Tap still opens chat. Long-press opens Live with a heavy haptic.
- No Gemini key → the setup sheet appears instead of a crash.
- Denying the camera → voice-only still works.
- Interrupting Pulse mid-sentence stops it within about 300 ms.
- No echo: Pulse doesn't hear itself and reply to itself.
- The meal is logged only after you say yes, and Undo removes it.
- Locking the phone ends the session cleanly with no hot mic.
- 10 minutes of use: note the battery drop and phone heat.
- Airplane mode mid-session → a clear error, then it reconnects when the network returns.

## 9. Out of scope for now

Other providers' realtime APIs (OpenAI Realtime), background sessions, saving recordings, and wake word.
