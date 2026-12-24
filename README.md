# Cut

An Android app that turns long recordings, such as podcasts and interviews, into vertical clips with captions.

1. **Add a video** from your phone and choose its language and a clip length.
2. **Cut finds the moments.** It transcribes the speech on the phone, then ranks every possible passage.
3. **Tweak and export.** Trim, reframe, correct captions, edit the headline, then save a 1080×1920 MP4 to `Movies/Cut` or share it.

## How it works

| Step | What happens | Where |
| --- | --- | --- |
| Transcribe | Vosk speech recognition with word timings, in parallel two-minute chunks that survive a restart | `app/media/Transcriber.kt` |
| Pick clips | Scores opening line, emotional language, vocal energy, story, focus, pace and a clean ending | `core/ClipFinder.kt` |
| Pick clips, optional | A small language model on the phone reads the best-ranked passages and keeps those that work on their own | `core/LocalPicker.kt`, `app/media/LocalLlms.kt` |
| Pick clips, optional | Claude reads the transcript and chooses instead, using your own API key | `core/ClaudePicker.kt` |
| Reframe | ML Kit finds faces; the crop holds on whoever's mouth is moving and cuts when the speaker changes | `core/CropPath.kt`, `app/media/Framer.kt` |
| Render | Media3 Transformer burns in the crop, captions and headline | `app/media/Exporter.kt` |

`core` is plain Kotlin with unit tests; `app` holds everything that needs Android. The preview and the export draw text
with the same `OverlayRenderer`.

## Build

Needs JDK 17 or newer and the Android SDK. Runs on Android 10 and up.

```sh
./gradlew :core:test              # unit tests
./gradlew :app:assembleRelease    # app/build/outputs/apk/release/app-release.apk
```

Release builds are signed with the debug key so they install right away. Set up your own key before publishing.

`PipelineTest` runs the whole chain on a device; its comment explains how to start it.

## Good to know

- **The score is a ranking, not a prediction.** It compares passages by signals that tend to hold attention. The built-in
  picker's keyword lists are English; for other languages it goes by delivery and structure only, so the AI pickers help most there.
- **Speech models** (about 40 MB per language) are downloaded from alphacephei.com on first use. They are small, so expect
  some misheard words.
- **On-device AI** is a one-time download from Hugging Face, and then works offline. It needs a 64-bit phone.

  | Choice | Model | Download | Phone memory | Writes headlines |
  | --- | --- | --- | --- | --- |
  | Small AI | Qwen3.5 0.8B | 0.8 GB | 4 GB | No, it sometimes reverses what was said |
  | Large AI | Gemma 4 E2B | 2.5 GB | 6 GB | Yes |

  Both are Apache 2.0 licensed and run on the processor through LiteRT-LM. If a model can't run, Cut uses the quick
  ranking and says so.
- **Privacy.** Audio and video stay on the phone, and the on-device AI sends nothing. With Claude chosen, the transcript
  text goes to Anthropic, billed to your key. The model, Claude Opus 5.6, requires 30-day data retention. ML Kit may send
  Google usage statistics, not images.
- **Use recordings you have the rights to.** Cut opens files on your phone and does not download from YouTube or elsewhere.
