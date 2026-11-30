# JARVIS V2

Fresh Android/Flutter rebuild of JARVIS.

## Included
- New Flutter Material 3 dark JARVIS dashboard
- Native Android microphone foreground service
- Wake phrases: Hey Jarvis, Hi Jarvis, Hii Jarvis, Hello Jarvis, Jarvis
- Native Android speech recognizer wake loop (no Vosk dependency)
- TTS acknowledgement
- Manual command mode
- Accessibility-service foundation
- Android 14+ microphone foreground-service declarations
- GitHub Actions release APK build

## Note
This V2 uses Android SpeechRecognizer as the first wake provider. It is deliberately provider-based so a dedicated wake-word engine can be swapped in later without redesigning the UI/service layer. Android SpeechRecognizer is not the same as a DSP wake-word engine.

## Build
```bash
flutter pub get
flutter build apk --release
```
