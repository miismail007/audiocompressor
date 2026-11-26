# Voice Compressor

A Windows desktop app that batch-compresses **voice recordings** to **MP3, 32 kbps CBR, mono, 22.05 kHz**.

Drop files or folders onto the window, choose an output folder, click **Compress**. It shows each file's original size, compressed size and % saved.

- Inputs: WAV, MP3, M4A/AAC, FLAC, OGG/Opus, WMA, AMR, AIFF, CAF, 3GP, WebM, plus the first audio track of MP4/MOV/MKV/AVI.
- Folders are scanned recursively. Outputs are written flat into the output folder, and a name clash becomes `name (1).mp3`. Nothing is ever overwritten.
- Encoding goes to `*.part` and is renamed when finished, so a cancelled or failed run leaves no broken files.
- Up to 4 files are encoded in parallel.
- Tags (title, artist, …) are copied. Cover art, video and subtitles are dropped.

## Why these settings

At 32 kbps, LAME low-passes to roughly 7–8 kHz. That's plenty for speech intelligibility, but resampling to 22.05 kHz first avoids wasting bits on a 44.1/48 kHz signal. Expect about **14 MB per hour** of audio.

If a source is already below 32 kbps (e.g. a phone AMR/Opus recording), re-encoding would make it *bigger and worse*. Such files are **skipped**: nothing is written to the output folder and the row shows "Already small". Keep the original in that case.

## Run from source

```bat
python -m venv .venv
.venv\Scripts\activate
pip install -r requirements-dev.txt
python run.py
```

ffmpeg comes from the `imageio-ffmpeg` wheel, so there's nothing to install separately. To use a different ffmpeg, set `AUDIOCOMPRESSOR_FFMPEG=C:\path\to\ffmpeg.exe`.

## Build the .exe

```bat
build.bat
```

Output: `dist\VoiceCompressor\VoiceCompressor.exe` (one folder, ~100 MB including ffmpeg). Zip the whole `dist\VoiceCompressor` folder to distribute it.

The exe is unsigned, so Windows SmartScreen will warn on first run ("More info → Run anyway"). Removing that warning requires a code-signing certificate.

## CI / downloadable build

`.github/workflows/build-windows.yml` runs on every push on `windows-latest`. It runs the tests, builds the exe, then runs `VoiceCompressor.exe --selftest <dir>`. That headless check makes the frozen exe find its bundled ffmpeg, encode a tone and verify the output is 22.05 kHz mono 32 kb/s. Download the build from the run's **Artifacts** section (`VoiceCompressor-windows`).

## Tests

```bat
pytest
```

## Licensing note

The bundled ffmpeg build is GPL (it includes libmp3lame/x264). That's fine for internal use. If you *distribute* the exe, you must comply with the GPL, which in practice means offering the ffmpeg source.
