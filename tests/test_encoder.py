import re
import subprocess
from pathlib import Path

import pytest

from audiocompressor import encoder

FFMPEG = encoder.find_ffmpeg()


def test_parse_duration():
    assert encoder.parse_duration("  Duration: 01:02:03.50, start: 0") == pytest.approx(3723.5)
    assert encoder.parse_duration("Duration: N/A, bitrate: N/A") is None


def test_parse_progress_takes_latest_and_ignores_garbage():
    text = "out_time_us=1000000\nout_time_ms=2500000\nout_time_us=N/A\nprogress=continue\n"
    assert encoder.parse_progress(text) == pytest.approx(2.5)
    assert encoder.parse_progress("progress=end\n") is None


def test_unique_output_path_avoids_collisions(tmp_path: Path):
    (tmp_path / "talk.mp3").write_bytes(b"x")
    reserved: set[Path] = set()
    a = encoder.unique_output_path(tmp_path, Path("/in/talk.wav"), reserved)
    b = encoder.unique_output_path(tmp_path, Path("/other/talk.m4a"), reserved)
    assert a.name == "talk (1).mp3"
    assert b.name == "talk (2).mp3"


def test_collect_files_recurses_filters_and_dedupes(tmp_path: Path):
    (tmp_path / "sub").mkdir()
    (tmp_path / "a.wav").write_bytes(b"")
    (tmp_path / "sub" / "b.M4A").write_bytes(b"")
    (tmp_path / "notes.txt").write_bytes(b"")
    found = encoder.collect_files([tmp_path, tmp_path / "a.wav"])
    assert sorted(p.name for p in found) == ["a.wav", "b.M4A"]


@pytest.mark.skipif(FFMPEG is None, reason="ffmpeg not available")
def test_real_encode_is_32k_mono_mp3(tmp_path: Path):
    src = tmp_path / "voice.wav"
    # 10 s stereo 48 kHz test tone as a stand-in for a recording.
    subprocess.run(
        [FFMPEG, "-hide_banner", "-loglevel", "error", "-f", "lavfi",
         "-i", "sine=frequency=220:sample_rate=48000:duration=10", "-ac", "2", str(src)],
        check=True,
    )
    dst = tmp_path / "voice.mp3.part"
    proc = subprocess.run(encoder.build_command(FFMPEG, src, dst), capture_output=True, text=True)
    assert proc.returncode == 0, proc.stderr
    assert "progress=end" in proc.stdout

    info = subprocess.run([FFMPEG, "-hide_banner", "-i", str(dst)], capture_output=True, text=True).stderr
    assert re.search(r"Audio: mp3.*22050 Hz, mono.*32 kb/s", info), info
    # 10 s at 32 kbps ~= 40 KB.
    assert 30_000 < dst.stat().st_size < 50_000
