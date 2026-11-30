# JARVIS V1

Flutter + Kotlin Android assistant starter project.

## Features
- Voice input and Android TTS
- Dark JARVIS UI
- Accessibility Service
- Open supported apps
- Back/Home
- Type text into focused fields
- Tap visible text
- Scroll
- JSON action engine
- Optional configurable AI endpoint
- Accessibility status

## Build
Install Flutter stable and Android Studio/SDK, then:
```bash
flutter pub get
flutter build apk --release
```
APK:
`build/app/outputs/flutter-apk/app-release.apk`

## Setup
1. Install APK.
2. Open JARVIS.
3. Settings -> Accessibility.
4. Enable JARVIS Accessibility Service.
5. Allow microphone permission.
6. Tap microphone and speak.

## GitHub Actions
The workflow in `.github/workflows/android.yml` builds a release APK on push.
