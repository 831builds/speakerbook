# SpeakerBook

A free Android app that reads your EPUB and text files aloud, on your phone, with 27 natural voices.

**[Website, voice samples and download](https://831builds.github.io/speakerbook/)**

## What it does

- Opens EPUB and TXT files, and text you paste or share to it.
- Reads aloud with the [Kokoro-82M](https://huggingface.co/hexgrad/Kokoro-82M) voices, running on the phone.
- Keeps your place, voice and speed for each book.

## How it gets the voices

The voices are 354 MB, so they aren't in this repository or in the app. The first time, the app asks, then downloads two files from [one fixed version](https://huggingface.co/csukuangfj/kokoro-multi-lang-v1_0/tree/8da34122463e59320677a45b8b86ff182ba07c82) of the official sherpa-onnx release of Kokoro. It checks each file's SHA-256 and throws it away if it doesn't match. That is the only time the app goes online. See [`VoiceFiles.kt`](app/src/main/java/com/kokororeader/app/tts/VoiceFiles.kt).

## Build it

You need the Android SDK (platform 35) and Java 17 or newer.

```
./gradlew assembleRelease
```

The build downloads the exact official voice engine and checks it. Release builds are signed with the debug key of the PC that builds them, so a version you build can't install over the one from the website.

To try it on a virtual phone, add `-PtestAbi=x86_64`.

## License

Copyright 2026 831Builds. SpeakerBook is free software under the [GNU GPL version 3](LICENSE), and comes with no warranty.

It uses these projects:

| Part | License |
|---|---|
| [sherpa-onnx 1.13.8](https://github.com/k2-fsa/sherpa-onnx/tree/v1.13.8) | Apache-2.0 |
| [eSpeak NG](https://github.com/espeak-ng/espeak-ng), built into sherpa-onnx ([the version it uses](https://github.com/csukuangfj/espeak-ng)) | GPL-3.0-or-later |
| [ONNX Runtime](https://github.com/microsoft/onnxruntime) | MIT |
| [Kokoro-82M](https://huggingface.co/hexgrad/Kokoro-82M) voices | Apache-2.0 |
| [jsoup](https://jsoup.org/) | MIT |
| AndroidX, Jetpack Compose, Kotlin | Apache-2.0 |
