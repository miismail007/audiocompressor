import sys

from PySide6.QtWidgets import QApplication, QMessageBox

from . import encoder
from .ui import MainWindow


def main() -> int:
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
