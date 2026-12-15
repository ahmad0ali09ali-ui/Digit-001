# Digit-001
AllAiInOneWin

## Digit AI Chat Android app

The Android app is in `app/`. It supports the listed Groq models and Gemini 2.5 Flash. Add provider API keys with the **Keys** button; keys are stored in the app's private preferences on-device.

Build a debug APK with:

```sh
./gradlew assembleDebug
```

GitHub Actions also builds the debug APK on pushes and pull requests and publishes it as the `digit-ai-chat-debug` workflow artifact.
