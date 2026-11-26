# Voice Compressor (Android)

Compresses **one voice recording at a time** to **MP3, 32 kbps CBR, mono, 22.05 kHz**, the same output as the desktop app (kept on branch `claude/laughing-faraday-tvqi7e`). Expect about **14 MB per hour** of audio.

1. Tap **Pick audio file**, or use **Share → Voice Compressor** from a recorder, WhatsApp, Files and so on.
2. Tap **Compress**. A notification shows progress, so you can leave the app while it works. **Cancel** is available on screen and in the notification.
3. The result screen shows the original size, compressed size and % saved, plus a **Play** button.

## Behaviour

- **Output:** `Music/VoiceCompressor/<name>.mp3`. Existing files are never overwritten; a name clash becomes `name (1).mp3`.
- **No broken files:** encoding goes to a temp file in the app cache. It is only copied into Music once it is complete (as an `IS_PENDING` MediaStore entry on Android 10+, or as `.part` then renamed on 8–9). Cancelling or failing leaves nothing behind.
- **Skip rule:** if the MP3 would not be smaller than the original (a phone AMR/Opus voice note is often already under 32 kbps), nothing is saved and the app says *Already small. Keep the original*.
- **Tags:** title, artist, album, album artist, year, genre and track are copied as ID3v2.3. Cover art is dropped.
- **Inputs:** anything Android's built-in decoders handle: MP3, AAC/M4A, FLAC, OGG/Opus, AMR, WAV, 3GP, WebM, and the first audio track of MP4/MKV. **Not supported:** WMA, AIFF and CAF. Android has no decoders for these; the desktop app handled them via ffmpeg.
- **Requires** Android 8.0 (API 26) or later. On Android 8–9 the app asks for storage permission to write to Music. On 13+ it asks for notification permission, and compression still works if you deny it.

## How it works

```
content:// URI ─► MediaExtractor ─► MediaCodec (platform decoder) ─► PCM (16-bit or float, any channels)
                                                                        │
                       lame_jni.c: downmix to mono float  ◄─────────────┘
                                        │
                       LAME 3.100: resample to 22.05 kHz, 32 kbps CBR ─► cache/encode.mp3.part
                                                                        │
                                skip rule ─► MediaStore Music/VoiceCompressor/
```

Android has no built-in MP3 encoder, so LAME 3.100 is vendored unmodified in `app/src/main/cpp/lame/`. It is built by CMake into `libvoicecompressor.so`, about 230 KB per ABI. `lame/android/config.h` replaces the autoconf-generated `config.h`. ABIs: `arm64-v8a`, `armeabi-v7a`, `x86_64` (emulators).

| Path | What |
|---|---|
| `core/` | Pure Kotlin, unit-tested: settings, naming, sizes/skip rule, ID3 writer, MP3 header parser |
| `encoder/` | `Compressor` (decode→encode loop), `LameEncoder` (JNI), `SourceFile` (name/size/duration/tags) |
| `storage/OutputStore` | Publishing to Music (MediaStore on API 29+, file + media scan on 26–28) |
| `service/` | Foreground service running the job; `CompressionRepository` is the state shared with the UI |
| `ui/` | Single Compose screen |

## Download a build

Every push runs `.github/workflows/android.yml`:

- **build:** runs the unit tests, lint and the release build. Download `VoiceCompressor-apk` from the run's **Artifacts**, copy it to the phone and install it (allow "install unknown apps" for your browser or file manager).
- **device-test:** boots API 26 and API 34 emulators and runs `PipelineTest`. That test encodes WAV (44.1k stereo, 8k mono) and AAC/M4A through the real MediaCodec → LAME path. It checks that the frames are MPEG-2 Layer III, 32 kbps, 22.05 kHz, mono at the expected size, and that tags survive. It also checks that cancellation stops encoding, that non-audio input is rejected, and that saving twice produces `name (1).mp3`.

## Release signing (do this once)

Without a fixed key, each CI build gets a different debug signature, and Android refuses to install one over another. You'd have to uninstall first every time. Create a keystore once:

```bash
keytool -genkeypair -v -keystore voicecompressor.jks -alias voicecompressor -keyalg RSA -keysize 4096 -validity 10000
```

```bash
base64 -w0 voicecompressor.jks
```

Then add these four repository secrets under GitHub → Settings → Secrets and variables → Actions:

| Secret | Value |
|---|---|
| `SIGNING_KEYSTORE_BASE64` | output of the `base64` command |
| `SIGNING_STORE_PASSWORD` | keystore password |
| `SIGNING_KEY_ALIAS` | `voicecompressor` |
| `SIGNING_KEY_PASSWORD` | key password |

**Back up the `.jks` and its passwords.** If you lose them, phones that installed the app can't take updates; users have to uninstall and lose nothing but the app (compressed files stay in Music). Never commit the keystore (`.gitignore` excludes `*.jks`).

To sign locally, set `SIGNING_KEYSTORE_FILE` (path to the `.jks`) plus the three password/alias variables before running Gradle.

## Build locally

Requires JDK 17+ and the Android SDK. Gradle downloads NDK 27.2 and CMake 3.22.1 on first build if they're missing.

```bash
./gradlew testDebugUnitTest assembleRelease
```

```bash
./gradlew connectedDebugAndroidTest
```

The second command needs a connected device or a running emulator. The APK ends up at `app/build/outputs/apk/release/app-release.apk`.

## Licensing

LAME is **LGPL 2**. It is linked statically into `libvoicecompressor.so`. If you give the APK to anyone outside your own use, the LGPL requires you to let them get the LAME source and relink against a modified LAME. Providing this repository's source (which contains LAME and the build scripts) satisfies that. If the repo stays private, distribute the source on request. See `app/src/main/cpp/lame/COPYING`.
