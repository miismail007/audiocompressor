import re
import subprocess
import sys
from pathlib import Path

from . import encoder


def selftest(out_dir: str) -> int:
    """Headless check used by CI against the frozen .exe.

    Finds ffmpeg, encodes a generated 5 s stereo tone, and verifies the result is
    a 22.05 kHz mono 32 kb/s MP3. Writes `selftest.log` (a --windowed exe has no
    stdout) and returns 0 on success.
    """
    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    log = out / "selftest.log"
    flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
    try:
        ffmpeg = encoder.find_ffmpeg()
        if not ffmpeg:
            raise RuntimeError("ffmpeg not found")
        src, dst = out / "tone.wav", out / "tone.mp3"
        subprocess.run(
            [ffmpeg, "-hide_banner", "-loglevel", "error", "-y", "-f", "lavfi",
             "-i", "sine=frequency=220:sample_rate=48000:duration=5", "-ac", "2", str(src)],
            check=True, capture_output=True, creationflags=flags,
        )
        subprocess.run(encoder.build_command(ffmpeg, src, dst),
                       check=True, capture_output=True, creationflags=flags)
        info = subprocess.run([ffmpeg, "-hide_banner", "-i", str(dst)],
                              capture_output=True, text=True, creationflags=flags).stderr
        if not re.search(r"Audio: mp3.*22050 Hz, mono.*32 kb/s", info):
            raise RuntimeError(f"unexpected output format:\n{info}")
        log.write_text(f"OK\nffmpeg: {ffmpeg}\n{info}", encoding="utf-8")
        return 0
    except Exception as exc:  # noqa: BLE001
        detail = getattr(exc, "stderr", b"") or b""
        if isinstance(detail, bytes):
            detail = detail.decode("utf-8", "replace")
        log.write_text(f"FAIL: {exc!r}\n{detail}", encoding="utf-8")
        return 1


def main() -> int:
    if len(sys.argv) == 3 and sys.argv[1] == "--selftest":
        return selftest(sys.argv[2])

    from PySide6.QtWidgets import QApplication, QMessageBox

    from .ui import MainWindow

    app = QApplication(sys.argv)
    app.setApplicationName("Voice Compressor")

    ffmpeg = encoder.find_ffmpeg()
    if not ffmpeg:
        QMessageBox.critical(
            None, "ffmpeg not found",
            "ffmpeg could not be found. Reinstall the app, or install ffmpeg and add it to PATH.",
        )
        return 1

    win = MainWindow(ffmpeg)
    win.show()
    # Files passed on the command line (e.g. dropped onto the .exe icon).
    if len(sys.argv) > 1:
        win.add_paths(sys.argv[1:])
    return app.exec()


if __name__ == "__main__":
    sys.exit(main())
