"""Entry point for PyInstaller and `python run.py`."""
import sys

from audiocompressor.__main__ import main

if __name__ == "__main__":
    sys.exit(main())
