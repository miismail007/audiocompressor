"""FFmpeg plumbing: locating the binary, building commands, parsing output.

Kept free of Qt so it can be unit-tested on its own.
"""
from __future__ import annotations

import os
import re
import shutil
import sys
from pathlib import Path
from typing import Iterable

# Voice-tuned MP3 settings.
# 32 kbps CBR mono. 22.05 kHz sample rate: at 32 kbps LAME low-passes to ~7-8 kHz
# anyway, which keeps speech intelligible; feeding it 44.1/48 kHz just wastes bits.
BITRATE = "32k"
SAMPLE_RATE = "22050"
CHANNELS = "1"
OUTPUT_EXT = ".mp3"

SUPPORTED_EXTS = {
    ".mp3", ".wav", ".m4a", ".aac", ".flac", ".ogg", ".oga", ".opus",
    ".wma", ".amr", ".aiff", ".aif", ".caf", ".3gp", ".webm",
    # Video containers: the first audio track is extracted.
    ".mp4", ".mov", ".mkv", ".avi",
}

_DURATION_RE = re.compile(r"Duration:\s*(\d+):(\d{2}):(\d{2}(?:\.\d+)?)")


def find_ffmpeg() -> str | None:
    """Return the path to an ffmpeg executable, or None if none is found.

    Order: AUDIOCOMPRESSOR_FFMPEG env var, ffmpeg next to the frozen exe,
    the binary shipped in the imageio-ffmpeg wheel, then PATH.
    """
    override = os.environ.get("AUDIOCOMPRESSOR_FFMPEG")
    if override and Path(override).is_file():
        return override

    exe_name = "ffmpeg.exe" if sys.platform == "win32" else "ffmpeg"
    if getattr(sys, "frozen", False):
        for base in (Path(sys.executable).parent, Path(getattr(sys, "_MEIPASS", ""))):
            candidate = base / exe_name
            if candidate.is_file():
                return str(candidate)

    try:
        import imageio_ffmpeg

        path = imageio_ffmpeg.get_ffmpeg_exe()
        if path and Path(path).is_file():
            return path
    except Exception:  # noqa: BLE001 - any failure here just means "not available"
        pass

    return shutil.which("ffmpeg")


def build_command(ffmpeg: str, src: Path, dst: Path) -> list[str]:
    """Build the ffmpeg argv that converts `src` into a voice-tuned MP3 at `dst`.

    `dst` may have a temporary suffix (e.g. `.part`), so the format is forced
    with `-f mp3` instead of being guessed from the extension.
    """
    return [
        ffmpeg,
        "-hide_banner",
        "-nostdin",
        "-y",
        "-i", str(src),
        "-map", "0:a:0",          # first audio stream only (works for video files too)
        "-vn", "-sn", "-dn",      # drop cover art / subtitles / data
        "-map_metadata", "0",     # keep title/artist/etc. tags
        "-c:a", "libmp3lame",
        "-b:a", BITRATE,
        "-ac", CHANNELS,
        "-ar", SAMPLE_RATE,
        "-id3v2_version", "3",    # ID3v2.3: what Windows Explorer reads reliably
        "-progress", "pipe:1",
        "-nostats",
        "-f", "mp3",
        str(dst),
    ]


def parse_duration(text: str) -> float | None:
    """Extract the input duration (seconds) from ffmpeg's stderr banner."""
    m = _DURATION_RE.search(text)
    if not m:
        return None
    h, mnt, s = m.groups()
    return int(h) * 3600 + int(mnt) * 60 + float(s)


def parse_progress(text: str) -> float | None:
    """Return the latest encoded position (seconds) from `-progress` output.

    Note: ffmpeg's `out_time_ms` is actually in microseconds, same as `out_time_us`.
    """
    latest = None
    for line in text.splitlines():
        key, _, value = line.strip().partition("=")
        if key in ("out_time_us", "out_time_ms"):
            try:
                v = int(value)
            except ValueError:
                continue
            if v >= 0:
                latest = v / 1_000_000
    return latest


def collect_files(paths: Iterable[str | Path]) -> list[Path]:
    """Expand files and folders (recursively) into supported audio/video files.

    Preserves order, removes duplicates.
    """
    seen: set[Path] = set()
    out: list[Path] = []

    def add(p: Path) -> None:
        rp = p.resolve()
        if rp not in seen and p.suffix.lower() in SUPPORTED_EXTS:
            seen.add(rp)
            out.append(p)

    for raw in paths:
        p = Path(raw)
        if p.is_dir():
            for child in sorted(p.rglob("*")):
                if child.is_file():
                    add(child)
        elif p.is_file():
            add(p)
    return out


def unique_output_path(out_dir: Path, src: Path, reserved: set[Path]) -> Path:
    """Pick `<out_dir>/<stem>.mp3`, appending ` (n)` if taken on disk or reserved.

    Never returns the source file itself, so nothing is ever overwritten.
    """
    stem = src.stem
    n = 0
    while True:
        name = f"{stem}{OUTPUT_EXT}" if n == 0 else f"{stem} ({n}){OUTPUT_EXT}"
        candidate = out_dir / name
        key = candidate.resolve()
        if (
            key not in reserved
            and not candidate.exists()
            and not Path(str(candidate) + ".part").exists()
        ):
            reserved.add(key)
            return candidate
        n += 1


def human_size(num_bytes: int | float) -> str:
    size = float(num_bytes)
    for unit in ("B", "KB", "MB", "GB"):
        if size < 1024 or unit == "GB":
            return f"{size:.0f} {unit}" if unit == "B" else f"{size:.1f} {unit}"
        size /= 1024
    return f"{size:.1f} GB"  # unreachable, keeps type checkers happy
