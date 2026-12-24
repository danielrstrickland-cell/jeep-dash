#!/usr/bin/env python3
"""CI guard for old Android (the Cayenne head unit is API 28). Fails the build when:
 - a LocationListener is made from a lambda or method reference (before API 30 it has four abstract methods, a lambda
   implements one, and Android throws AbstractMethodError when the provider is reported off), or
 - a class that implements or creates a LocationListener does not define all of onLocationChanged, onProviderEnabled,
   onProviderDisabled and onStatusChanged."""
import pathlib, re, sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
METHODS = ("onLocationChanged", "onProviderEnabled", "onProviderDisabled", "onStatusChanged")
bad = []
for f in sorted((ROOT / "app" / "src").rglob("*.java")):
    text = f.read_text(encoding="utf-8", errors="replace")
    if "LocationListener" not in text:
        continue
    for n, line in enumerate(text.splitlines(), 1):
        code = line.split("//")[0]
        if "import " in code:
            continue
        # a variable of the type assigned a lambda or a method reference
        if re.search(r"LocationListener\s+\w+\s*=\s*(\([^)]*\)|\w+)\s*->", code) or re.search(r"LocationListener\s+\w+\s*=\s*[\w.]+::", code):
            bad.append(f"{f.relative_to(ROOT)}:{n}: LocationListener from a lambda or method reference: {line.strip()}")
        if re.search(r"\b(rough|listener|locationListener)\w*\s*=\s*\w+\s*->", code):
            bad.append(f"{f.relative_to(ROOT)}:{n}: lambda assigned to a location listener variable: {line.strip()}")
    if re.search(r"implements[^{]*LocationListener|new\s+LocationListener\s*\(", text):
        for m in METHODS:
            if m not in text:
                bad.append(f"{f.relative_to(ROOT)}: uses LocationListener but never defines {m} (needed before API 30)")
if bad:
    print("Old-Android check failed:\n" + "\n".join(bad))
    sys.exit(1)
print("Old-Android check passed")
