@echo off
REM Builds dist\VoiceCompressor\VoiceCompressor.exe (Windows).
REM Run from a venv with: pip install -r requirements-dev.txt
pyinstaller --noconfirm --clean --windowed --name VoiceCompressor ^
  --collect-data imageio_ffmpeg ^
  run.py
if errorlevel 1 exit /b 1
echo.
echo Built: dist\VoiceCompressor\VoiceCompressor.exe
