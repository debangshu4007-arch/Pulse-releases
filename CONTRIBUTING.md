# Contributing to Pulse

Thanks for your interest in contributing to Pulse!

## Prerequisites

- **JDK 17**
- **Android SDK** with platform **36** and build-tools **36.0.0** (Android Studio installs these automatically, or use `sdkmanager`)

## Build & Test

```bash
git clone https://github.com/debangshu4007-arch/Pulse-releases.git
cd Pulse-releases
echo "sdk.dir=$HOME/Android/Sdk" > local.properties   # or set ANDROID_HOME
./gradlew testDebugUnitTest
./gradlew assembleDebug
```

## Guidelines

- **Keep it local-first:** Core scoring, workout logging, and health metrics must work offline without requiring cloud accounts or AI keys.
- **Preserve unit tests:** Run `./gradlew testDebugUnitTest` before opening a PR, and add unit tests for any new math, parsing, or state logic.
- **No secrets:** Never commit keystores, API keys, or `google-services.json`.
- **Translations / Localization:** Multi-language support is welcome! If you're helping extract strings or add a locale, keep PRs focused and easy to review.
