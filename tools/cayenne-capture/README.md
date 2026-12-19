# Cayenne Durametric capture kit
`Cayenne-Capture.bat` records the laptop's USB traffic while Durametric talks to the 2003 Cayenne Turbo (read-only: it only listens on the laptop, sends nothing to the car). It embeds the open-source USBPcap 1.5.4.0 installer (GPLv2, https://desowin.github.io/usbpcap/, sha256 87a7edf9...) and zips the .pcap files plus a device list. Durametric itself is not included.
Rebuild: `python3 build.py USBPcapSetup-1.5.4.0.exe`. Steps for the person at the car: `CLICKS.txt`.
