# Pulse AI coach (v0.8)

Pulse's scores (Recovery, Strain, Sleep, Body scan, Pulse Age) are always computed on the phone. The optional AI coach only **writes text** about them: the **Coach card** on Today, the **"What this means"** paragraph on every detail page, and the **Ask Pulse** chat. It uses your own API key from the provider you pick in **Settings → AI coach → Provider** (v0.8.0): **OpenCode** (the default, and what existing installs keep; Go subscription or pay-as-you-go Zen credits), **OpenRouter**, **OpenAI**, **Google AI Studio (Gemini)**, **Experiential Labs**, **Command Code**, or any **Custom** OpenAI-compatible endpoint. Without a key, or when the network or the model fails, Pulse shows a **rule-based note** with the same layout, so nothing depends on the network.

## 0. Providers (v0.8.0)
Every provider is called the same way: `POST {base}/chat/completions` with `Authorization: Bearer <key>`, `Content-Type: application/json`, `User-Agent: Pulse/<version> (Android)` and SSE streaming for Ask Pulse. After a successful **Test key** Pulse calls `GET {base}/models` and offers that key's chat models as chips (free, batch, embedding, image and audio models are left out; Command Code's Anthropic-only models too).

| Provider | Base URL | Default model | Chip suggestions | Key |
|---|---|---|---|---|
| **OpenCode** (default) | Go `https://opencode.ai/inference/go/openai/v1` · Zen `https://opencode.ai/inference/openai/v1` (Plan selector) | `glm-5.3-flash` | `deepseek-v4.1-flash` | opencode.ai/console |
| **OpenRouter** | `https://openrouter.ai/api/v1` | `z-ai/glm-5.3-flash` | `deepseek/deepseek-v4.1-flash`, `openai/gpt-6-luna`, `google/gemini-3.8-flash` | openrouter.ai/settings/keys |
| **OpenAI** | `https://api.openai.com/v1` | `gpt-6-luna` | `gpt-6.1-terra`, `gpt-6-sol` | platform.openai.com/api-keys |
| **Google AI Studio (Gemini)** | `https://generativelanguage.googleapis.com/v1beta/openai` | `gemini-3.8-flash` | `gemini-3.5-flash-lite`, `gemini-flash-latest` | aistudio.google.com/apikey |
| **Experiential Labs** | `https://api.experientiallabs.ai/v1` | `gpt-6-luna` | `glm-5.3-flash`, `gemini-3.8-flash` (no per-token charge on `gpt-6-luna` within the shared free limits) | keys start `xpl_` · platform.experientiallabs.ai |
| **Command Code** | `https://api.commandcode.ai/provider/v1` | `deepseek/deepseek-v4.1-flash` | `z-ai/glm-5.3-flash`, `gpt-6-luna`, `google/gemini-3.8-flash` | **Pro plan or higher**: the Go plan has no API access (it answers 401/403 and Pulse says so) |
| **Custom** | the URL you type (`https://host/v1`; a pasted `/chat/completions` or `/models` is trimmed) | — (type one) | from `/models` after Test key | your provider's |

- **Per-provider headers:** only OpenCode gets `x-opencode-session`. OpenRouter gets its attribution headers `HTTP-Referer: android-app://com.deb.pulse` and `X-Title: Pulse`. OpenAI requests use `max_completion_tokens` and the model's default temperature (current OpenAI models reject `max_tokens` / a custom temperature); everyone else gets `max_tokens` and `temperature` 0.4.
- **OpenCode only:** the Go / Zen plan selector and the automatic 402 fallback to the other plan. Other providers have one endpoint, so a 402 is reported, not retried.
- **Keys:** one Keystore-encrypted key per provider. Switching provider never deletes a key; each provider's own key, model and fetched model list come back when you switch to it. The provider list marks the ones with a saved key.
- **Test key:** "OK · OpenRouter · z-ai/glm-5.3-flash" (OpenCode keeps "OK · OpenCode Go · glm-5.3-flash"). Custom without a base URL, or any provider without a model id, is stopped before any network call.
- **Errors (per provider, no "try again in a moment"):** `401` "<Provider> didn't accept this key" with where to get one (Exp Labs: keys start `xpl_`; Command Code: the Pro-plan line) · `402` where to add credits (OpenRouter credits, OpenAI billing, Gemini project billing, Exp Labs billing, Command Code plan credits) · `403` model/key not allowed (Command Code: "Command Code's API needs the Pro plan or higher; the Go plan has no API access.") · `429` rate limit with the reset time when the response gives one (OpenAI `insufficient_quota` → "quota is used up"). `404` points at the model id (and for Custom the base URL).
- **Privacy note on free tiers:** free model ids (`*-free`, `*:free`) are never used for health data, on any provider. Google AI Studio's free tier may use prompts to improve Google's products; use a paid-tier key for the AI coach if that matters to you.
- **Migration:** installs from before v0.8.0 keep working unchanged: the old OpenCode key's ciphertext moves to the OpenCode slot (same Keystore key, never decrypted on the way), the old model (or custom id) becomes OpenCode's model, the plan stays as it was and the provider is OpenCode.
- Ids and endpoints checked on 2026-10-27: openrouter.ai/api/v1/models, platform.experientiallabs.ai/docs, api.experientiallabs.ai/api/models, commandcode.ai/docs/provider, ai.google.dev/gemini-api/docs/openai and /models.

## 1. OpenCode: get a key and pick the plan
**OpenCode Go (subscription, default).**
1. Open **https://opencode.ai/console**, sign in, subscribe to **Go** (or Go Plus) and copy your API key.
2. In Pulse: **Settings → AI coach → Plan: OpenCode Go (subscription)**, paste the key, **Save key**, **Test key**. "OK · OpenCode Go · glm-5.3-flash" means the plan, key and model work.
3. **DeepSeek V4.1 Flash on Go** also needs **Console → Settings › Privacy › Regions › Global** (Go's default allowed regions are Europe & United States). Without it the model answers `403` and Pulse says exactly that.
4. Usage counts toward Go's included allowance (5-hour 20 %, weekly 50 %, monthly 100 % of the plan's limit per model). When it is used up the API answers `429`; Pulse says "OpenCode Go usage limit reached" and, when the response carries a `Retry-After` / reset time, when it resets.

**Pay-as-you-go (Zen balance).** Console → Billing → add credits, then **Plan: Pay-as-you-go (Zen balance)**. A `402` here means the Console balance is empty.

**Automatic fallback.** If a call gets `402` on one plan, Pulse retries it once on the other plan's endpoint. If that works it remembers that plan and shows a quiet line ("Switched to OpenCode Go: Pay-as-you-go returned 402 (no balance).") in Settings and Ask Pulse. That is what fixed Deb's v0.7.0 error: Pulse called the Zen endpoint with a Go key.

Errors: `401` key not accepted (re-paste it) · `402` "Your OpenCode plan has no balance for this. If you use Go, pick Plan: OpenCode Go in Settings → AI coach." · `403` model not allowed on this plan / region (DeepSeek → Regions › Global) · `404` model id not found · `429` Go usage limit (with reset time when given). None of 401/402/403/429 says "try again in a moment"; other failures (network, 5xx) do.

## 2. Models
| Model | Id | Endpoint | Price per 1M tokens (in / out) |
|---|---|---|---|
| **GLM 5.3 Flash** (default) | `glm-5.3-flash` | Go: `POST https://opencode.ai/inference/go/openai/v1/chat/completions` · Zen: `POST https://opencode.ai/inference/openai/v1/chat/completions` | $0.15 / $0.50 |
| DeepSeek V4.1 Flash | `deepseek-v4.1-flash` | same two endpoints (Go needs Regions › Global) | Go $0.15–0.30 / $0.60–1.20 (off-peak / peak) · Zen $0.30 / $1.20 |
| Custom | any id you type | same (chat/completions); Anthropic-format ids use `/inference/go/anthropic/v1/messages` or `/inference/anthropic/v1/messages` | see the console |

Go models list: `GET https://opencode.ai/inference/go/v1/models`. On Go the prices only measure how fast the included allowance is used.

Free models (`big-pickle`, any id ending in `-free`) are **never used**: they need the OpenCode client, and some providers may train on prompts during the free period. If you type one as a custom id, Pulse uses GLM 5.3 Flash instead and says so. Prices and ids were checked on https://opencode.ai/docs/zen/ and https://opencode.ai/docs/go/ on 2026-10-27.

Requests: `Authorization: Bearer <key>`, `Content-Type: application/json`, `User-Agent: Pulse/<version> (Android)` (Go asks clients to identify themselves) and `x-opencode-session`: one stable id per Ask Pulse thread (a new one after **Clear**), `pulse-note-<date>-<install>` for the day's coach note, a fresh one per Test key. The daily note uses `max_tokens` 400, `temperature` 0.4 and `response_format` `json_schema` (strict); if a provider rejects that with HTTP 400, Pulse steps down to `json_object`, then to plain text, and validates the reply the same way. Ask Pulse uses `stream: true` (server-sent events, `data: {choices:[{delta:{content}}]}` … `data: [DONE]`) with `max_tokens` 600, and falls back to one non-streaming call if the stream fails before any text arrives. Timeout 20 s.

## 3. What is sent (privacy)
Only a **compact numeric summary**, never raw heart-rate streams, names, email, account or device ids:
- today: recovery % and its state (Optimal ≥ 67 / Fair 34–66 / Low < 34, the words the app shows; the coach is told to use them) and its drivers (z-scores for HRV, resting HR, sleep, breathing), HRV and resting HR vs baseline, sleep (asleep / need / in bed, stages in minutes, efficiency, consistency, bed and wake clock times, debt), strain and minutes per HR zone, SpO2, breathing rate, steps, exercise minutes;
- 7-day trends of those numbers, workouts of the last 7 days (type, minutes, sets, volume kg, strain);
- Body scan statuses per region and Pulse Age (years ± per factor);
- Ask Pulse adds up to 30 days of daily aggregates (one line per day), your chat history (last 16 turns) and the metric you opened the chat from.
The system prompt tells the model: the numbers are **approximations** from a consumer wearable, **not medical advice**, never diagnose, **use only the numbers in the summary and never invent data**, and suggest a doctor calmly if something looks unusual for several days.

## 4. Caching and when it calls
- **One note per day**, keyed by the date and a hash of the summary, stored in Room (`coach.db`). An AI note is kept all day; the ↻ button on the card forces a new one.
- It is generated only after a refresh has **finished** (no notes from partial data), at most once per 30 minutes after a failure.
- The note must pass validation (required fields, sane lengths, a clock-time bedtime, known metric keys only); anything else falls back to the rule-based note.
- Chat history lives in Room on the phone; **Clear** in Ask Pulse deletes it.

## 5. Key storage
Each provider's key is encrypted with an **AES-256-GCM key in the Android Keystore** (it never leaves secure hardware where the phone has it); only the ciphertext and IV are stored, in private app preferences. Settings shows `•••• last4`. The key is set as an HTTP header only; every log line and error passes through a redactor that removes the key and anything that looks like a bearer token, `sk-…`, `xpl_…`, `AIza…` or a `?key=` parameter. **Remove** deletes only the current provider's key.

## 6. Cost estimate
Typical sizes: daily note ≈ 1,500 input + 300 output tokens; an Ask Pulse message ≈ 4,000 input (30-day context) + 350 output.

| | GLM 5.3 Flash | DeepSeek V4.1 Flash |
|---|---|---|
| One daily note | ≈ $0.0004 (0.04 ¢) | ≈ $0.0008 |
| One chat message | ≈ $0.0008 | ≈ $0.0016 |
| A month: 30 notes + 100 messages | **≈ $0.09** | ≈ $0.19 |

So $5 of credits is several years of daily notes and regular questions on the default model.
