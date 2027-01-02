@echo off
setlocal
title Harmony Online Mix
python -B "%~dp0server.py" --setup
if errorlevel 1 (
    echo.
    echo Verifica daca Python 3.11 sau mai nou, FFmpeg, FFprobe si OpenSSL sunt in PATH.
    echo Vezi README.md pentru pasii de conectare.
    pause
)
endlocal
