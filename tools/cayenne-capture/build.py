#!/usr/bin/env python3
"""Builds Cayenne-Capture.bat: batch launcher + capture.ps1 + the USBPcap 1.5.4.0 installer embedded as base64.
Usage: build.py path/to/USBPcapSetup-1.5.4.0.exe  (sha256 87a7edf9bbbcf07b5f4373d9a192a6770d2ff3add7aa1e276e82e38582ccb622)"""
import base64, hashlib, sys, pathlib
here = pathlib.Path(__file__).parent
exe = pathlib.Path(sys.argv[1]).read_bytes()
assert hashlib.sha256(exe).hexdigest() == "87a7edf9bbbcf07b5f4373d9a192a6770d2ff3add7aa1e276e82e38582ccb622", "wrong installer"
ps = (here / "capture.ps1").read_text()
head = (
    "@echo off\r\n"
    'set "CC_SELF=%~f0"\r\n'
    "net session >nul 2>&1\r\n"
    "if errorlevel 1 (\r\n"
    '  powershell -NoProfile -Command "Start-Process -FilePath $env:CC_SELF -Verb RunAs"\r\n'
    "  exit /b\r\n"
    ")\r\n"
    'powershell -NoProfile -ExecutionPolicy Bypass -Command "$t=[IO.File]::ReadAllText($env:CC_SELF); iex $t.Substring($t.IndexOf(\'#PS-\'+\'START\'))"\r\n'
    "exit /b\r\n"
    "#PS-START\r\n"
)
b64 = base64.b64encode(exe).decode()
body = "$b64 = '" + b64 + "'\r\n" + ps.replace("\n", "\r\n")
(here / "Cayenne-Capture.bat").write_bytes((head + body).encode("utf-8"))
print("ok", len(head + body))
