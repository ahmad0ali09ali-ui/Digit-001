# Digit-001
AllAiInOneWin

## Digit AI Chat Android app

The Android app is in `app/`. It supports Groq's GPT OSS 120B, GPT OSS 20B, Qwen3 32B, and Llama 4 Scout models, plus Gemini 2.5 Flash and 2.5 Pro. A custom model ID can be set with the key icon. Provider API keys, chat history, and model settings are stored in the app's private preferences on-device.

Use the paperclip button to attach text, code, RTF, DOCX, or PDF files. Up to 15,000 characters of extracted text are included in the prompt. Previous conversations are available from the folder button, and chats can be exported to `.doc` files in Downloads.

Build a debug APK with:

```sh
./gradlew assembleDebug
```

GitHub Actions also builds the debug APK on pushes and pull requests and publishes it as the `digit-ai-chat-debug` workflow artifact.
