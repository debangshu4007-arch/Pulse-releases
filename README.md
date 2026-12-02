<p align="center">
  <img src="images/icon.png" width="96" alt="Pulse icon">
</p>

<h1 align="center">Pulse</h1>

<p align="center">Recovery, strain, sleep and workouts in one Android app.<br>
Free. Open source (MIT). No account. Your data stays on your phone.</p>

<p align="center"><a href="../../releases/latest"><b>Download latest Pulse (APK)</b></a></p>

<p align="center">
  <img src="images/01-welcome.png" width="24%" alt="Welcome screen">
  <img src="images/02-today.png" width="24%" alt="Today: recovery, strain and sleep">
  <img src="images/03-activities.png" width="24%" alt="Activities">
  <img src="images/04-workout.png" width="24%" alt="Live workout logging">
</p>

## What you get

- **Recovery, Strain and Sleep** every day from your wearable, with the maths shown.
- **Workout log** with routines, rest timer, history and PRs (kg or lb).
- **Meals, weight, blood pressure trends and meditation** in the same place.
- **Ask Pulse & Pulse Live**, an optional AI coach and real-time voice + camera assistant on your own API key (Google AI Studio, OpenAI, OpenRouter and more).

Works with anything that writes to Health Connect: Fitbit and Google Health, Samsung Health, Garmin and others.

## New

### Pulse Live

Long-press **Ask Pulse** to start a real-time voice and camera session powered by your own Google AI Studio (Gemini) API key. Talk through how you're feeling for on-the-spot suggestions, or point your camera at a meal to log calories hands-free with one-tap undo.

<p align="center">
  <img src="images/05-live-suggestions.jpg" width="38%" alt="Pulse Live: get suggestions in realtime">
  <img src="images/06-live-meals.jpg" width="38%" alt="Pulse Live: log meals in realtime">
</p>

## Install

1. Download the latest APK from [Releases](../../releases/latest) and open it.
2. Allow installs from your browser if Android asks.
3. Open Pulse and connect **Health Connect**.

Android only for now. See [CHANGELOG.md](CHANGELOG.md) for release notes.

## Build from source

Requirements:
- **JDK 17**
- **Android SDK** with platform **36** and build-tools **36.0.0**

```bash
git clone https://github.com/debangshu4007-arch/Pulse-releases.git
cd Pulse-releases
echo "sdk.dir=$HOME/Android/Sdk" > local.properties   # or set ANDROID_HOME
./gradlew assembleDebug        # -> app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest    # JVM unit tests
```

- Cloud backup/sync is optional. The Google-services plugin is applied only if `app/google-services.json` exists (not committed). Without it, the app builds and runs local-only.
- Official release APKs are signed with a private key kept outside the repository. Source builds use your local Android debug key, so uninstall an official APK before installing a self-built one (or export your data first under **Settings → Backup**).

## Privacy

No ads, no analytics, no Pulse servers. Nothing leaves your phone unless you turn on optional Google Drive backup, optional Google Health Cloud ([docs/SETUP-GOOGLE-HEALTH.md](docs/SETUP-GOOGLE-HEALTH.md)), or Ask Pulse with your own API key.

## Contributing & License

Pull requests, bug reports, and translations are welcome — see [CONTRIBUTING.md](CONTRIBUTING.md).

Pulse is open-source software licensed under the [MIT License](LICENSE).

<sub>Scores are estimates for general fitness, not medical advice. Found a bug? Open an issue.</sub>
