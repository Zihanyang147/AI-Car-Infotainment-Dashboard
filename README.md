# AI Car Infotainment Dashboard

An Android-based car infotainment prototype for adding a large-screen dashboard experience to vehicles that do not have a built-in smart display.

The app combines a fullscreen driving dashboard, voice-triggered AI assistant, navigation handoff, weather, speed, and media controls. It uses a native Android shell for device APIs and a WebView dashboard for the in-car UI.

## Features

- Fullscreen landscape dashboard designed for an external car display
- Native Android to JavaScript bridge for speed, weather, media, and voice controls
- Voice input through Android `SpeechRecognizer`
- AI intent parsing for chat, navigation, calls, and music commands
- Text-to-speech replies through Android `TextToSpeech`
- Google Maps navigation handoff for driving directions
- GPS-based speed tracking
- Weather lookup through Open-Meteo
- Media playback controls through Android media key events
- Foreground overlay voice control pill with recording, processing, and success states
- Web-based dashboard assets with custom UI, animations, map panels, and 3D car visuals

## Tech Stack

- Java
- Android SDK
- Gradle
- AndroidX
- OkHttp
- WebView
- HTML, CSS, JavaScript
- Android `SpeechRecognizer`
- Android `TextToSpeech`
- Android location and media APIs
- Open-Meteo API
- Google Maps handoff / web map assets

## Architecture

```text
VoiceNavApp
├── DashboardActivity.java
│   ├── Hosts the fullscreen WebView dashboard
│   ├── Exposes native APIs through @JavascriptInterface
│   ├── Tracks GPS speed and location
│   ├── Polls weather and media state
│   └── Pushes native updates into dashboard.html
├── FloatingWindowService.java
│   ├── Runs as a foreground overlay service
│   ├── Shows the voice-control pill
│   └── Sends voice start/stop events to DashboardActivity
├── AiHelper.java
│   ├── Sends voice text to an OpenAI-compatible chat API
│   ├── Parses structured intents
│   ├── Dispatches navigation, call, music, and chat actions
│   └── Speaks responses with TextToSpeech
├── SpeechHelper.java
│   └── Wraps Android SpeechRecognizer
├── WeatherHelper.java
│   └── Fetches current weather from Open-Meteo
└── app/src/main/assets/dashboard.html
    └── Custom in-car dashboard UI
```

## Local Setup

1. Open the project in Android Studio.
2. Copy `local.properties.example` to `local.properties`.
3. Add your local Android SDK path:

```properties
sdk.dir=C\:\\Users\\YOUR_NAME\\AppData\\Local\\Android\\Sdk
```

4. Optional: add an OpenAI-compatible API key for AI assistant features:

```properties
AI_API_KEY=your_api_key_here
AI_API_URL=https://api.openai.com/v1/chat/completions
AI_MODEL=gpt-4o-mini
```

5. Build the debug APK:

```powershell
.\gradlew.bat assembleDebug
```

If your system default Java is too new for Gradle, run the build with Android Studio's bundled JBR or another supported JDK instead of JDK 24.

## Security Notes

This repository is prepared for public GitHub use:

- Real API keys are not committed.
- `local.properties` is ignored by Git.
- Android Studio files and build outputs are ignored.

If a real key was ever committed or shared before this cleanup, rotate it in the provider dashboard before publishing the repository.

## Current Status

The project builds successfully in an ASCII-only Windows path. Android Gradle may reject project paths containing non-ASCII characters on Windows, so use a path such as:

```text
C:\Users\YOUR_NAME\Documents\VoiceNavApp
```

## Future Improvements

- Move web dashboard map keys into a safer runtime configuration flow
- Add a demo mode that works without external API keys
- Add screenshots and a short demo video
- Improve README with architecture diagrams after the demo flow is finalized
- Add tests for AI intent parsing and command dispatch
