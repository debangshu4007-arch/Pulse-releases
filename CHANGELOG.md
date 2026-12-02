# Changelog

## 1.0.6 (Open Source / MIT)
- **Open source under the MIT License:** Full source code published with `LICENSE` and `CONTRIBUTING.md`.
- **Health Connect & Google Health clarity:** Renamed onboarding button to **Connect Health Connect** and updated Data source / empty-state copy so users aren't sent into the optional Google Health Cloud OAuth flow (which requires your own Google Cloud OAuth setup).
- **Gemini AI Studio helper note:** Clarified in AI Coach settings and Ask Pulse setup that Gemini requires an API key from `aistudio.google.com/apikey` (consumer Gemini AI Pro / Google One plans do not include API access).
- **Full Imperial (`lb`) support:** Wired `UnitSystem` (`Settings → Logs → Units`) into the live workout logger, liquid ruler, keypad, routine editor, workout history/PRs, dashboard Weight/BMI cards, and Profile bodyweight.
- **Date of Birth (DOB) in Profile & Onboarding:** Replaced the static Age number with a Date of Birth picker so age stays accurate automatically over time.
- **Blood Pressure trends & Health Connect read:** Added a `BpTrendsCard` (7D / 30D / 90D dual-series Systolic & Diastolic chart with 120/80 reference lines, averages, and ranges) on the BP history screen, plus `BloodPressureRecord` reading from Health Connect with automatic deduplication.

## 1.0.5
- **Pulse Live:** Long-press **Ask Pulse** to start a real-time voice and camera session powered by your own Google AI Studio (Gemini) API key.

## 1.0.1
- **Ask Pulse markdown formatting:** Replies render bold, italics, inline code, bullet lists, and numbered steps.
- **Coach & Recovery calibration:** Coach card stays in sync with Recovery hero; calibration progress and baseline days shown clearly.
- **Settings › About › Copy tester report:** Plain-text diagnostic summary (no name, email, or health values).
