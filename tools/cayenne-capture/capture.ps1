# Cayenne Durametric capture (READ-ONLY). Records the USB traffic between the laptop and the Durametric cable.
# It never talks to the car and never writes to it; it only listens to the laptop's own USB port.
$ErrorActionPreference = 'Continue'
$ts   = Get-Date -Format 'yyyyMMdd-HHmm'
$out  = Join-Path ([Environment]::GetFolderPath('Desktop')) "Cayenne-capture-$ts"
New-Item -ItemType Directory -Force -Path $out | Out-Null
$cmd  = Join-Path $env:ProgramFiles 'USBPcap\USBPcapCMD.exe'
$justInstalled = $false

function Say($t, $c = 'White') { Write-Host $t -ForegroundColor $c }
Clear-Host
Say '=== Cayenne Durametric capture (read-only) ===' Cyan
Say ''

# 1. Install the free USB recorder (USBPcap) if it is not there yet.
if (-not (Test-Path $cmd)) {
    Say 'Step 1/3: installing the USB recorder (USBPcap, free, open source)...' Yellow
    $setup = Join-Path $env:TEMP 'USBPcapSetup-1.5.4.0.exe'
    [IO.File]::WriteAllBytes($setup, [Convert]::FromBase64String($b64))
    Start-Process -FilePath $setup -ArgumentList '/S' -Wait
    $justInstalled = $true
}
if (-not (Test-Path $cmd)) {
    Say 'The USB recorder did not install. Send Dan a photo of this screen.' Red
    Read-Host 'Press Enter to close'; return
}

# 2. Start one recorder per USB controller (the cable can be on any of them).
function Start-Rec($n, $extra) {
    $f = Join-Path $out "usb-hub$n.pcap"
    $a = "-d \\.\USBPcap$n -b 10485760 -o `"$f`" --capture-from-all-devices $extra"
    $p = Start-Process -FilePath $cmd -ArgumentList $a -WindowStyle Minimized -PassThru
    Start-Sleep -Milliseconds 1500
    return $p
}
$procs = @()
foreach ($n in 1..8) {
    $p = Start-Rec $n '--inject-descriptors'
    if ($p.HasExited) { $p = Start-Rec $n '' }
    if ($p.HasExited) { Remove-Item (Join-Path $out "usb-hub$n.pcap") -ErrorAction SilentlyContinue }
    else { $procs += [pscustomobject]@{ N = $n; P = $p; F = (Join-Path $out "usb-hub$n.pcap") } }
}
if ($procs.Count -eq 0) {
    Remove-Item $out -Recurse -Force -ErrorAction SilentlyContinue
    if ($justInstalled) {
        Say 'The USB recorder is installed, but Windows needs ONE RESTART before it works.' Yellow
        Say 'Restart the laptop, then double-click Cayenne-Capture.bat again.' Yellow
    } else {
        Say 'Could not start the USB recorder. Restart the laptop and try once more.' Red
        Say 'If it still fails, send Dan a photo of this screen.' Red
    }
    Read-Host 'Press Enter to close'; return
}

# 3. The part that needs a human.
Say 'RECORDING. Do these now, in order:' Green
Say ''
Say '  1. Car: key ON, engine running at idle (leave it idling).'
Say '  2. NOW plug the Durametric cable into the laptop and the car.'
Say '  3. Open Durametric and connect to the car.'
Say '  4. Run the full scan of ALL modules (Auto Scan / scan all control units).'
Say '  5. Open the fault codes of each module. READ only.'
Say '  6. Live Data, ENGINE first (about 1 minute): show ALL values, especially camshaft timing left/right bank and boost. Scroll every page/tab so each value is on screen a few seconds.'
Say '     Then Live Data for each other module (Tiptronic, ABS/PSM, air suspension, etc.), ~15 seconds each.'
Say '  7. Come back here and press ENTER.'
Say ''
Say '  NEVER press: Clear, Erase, Reset, Adaptation, Coding, Actuator test.' Red
Say ''
$t0 = Get-Date
while (-not [Console]::KeyAvailable) {
    $mb = 0; foreach ($x in $procs) { if (Test-Path $x.F) { $mb += (Get-Item $x.F).Length } }
    Write-Host -NoNewline ("`r  recording {0:mm\:ss}   captured {1:N1} MB   (press ENTER when finished)   " -f ((Get-Date) - $t0), ($mb / 1MB))
    Start-Sleep -Milliseconds 700
}
[void][Console]::ReadKey($true)
Write-Host ''

# 4. Stop, collect, zip.
foreach ($x in $procs) { Stop-Process -Id $x.P.Id -Force -ErrorAction SilentlyContinue }
Start-Sleep -Seconds 1
Say 'Packing the result...' Yellow
try {
    "Windows: $((Get-CimInstance Win32_OperatingSystem).Caption) $((Get-CimInstance Win32_OperatingSystem).Version)" | Out-File "$out\laptop.txt"
    '--- USB devices present ---' | Out-File "$out\laptop.txt" -Append
    Get-PnpDevice -PresentOnly -ErrorAction SilentlyContinue | Where-Object { $_.InstanceId -like 'USB*' -or $_.InstanceId -like 'FTDIBUS*' } |
        ForEach-Object { "$($_.InstanceId)  |  $($_.FriendlyName)  |  $($_.Status)" } | Out-File "$out\laptop.txt" -Append
    '--- COM ports ---' | Out-File "$out\laptop.txt" -Append
    Get-CimInstance Win32_SerialPort -ErrorAction SilentlyContinue | ForEach-Object { "$($_.DeviceID)  $($_.Name)" } | Out-File "$out\laptop.txt" -Append
    '--- Durametric install (names and versions only) ---' | Out-File "$out\laptop.txt" -Append
    foreach ($root in @($env:ProgramFiles, ${env:ProgramFiles(x86)}, 'C:\')) {
        Get-ChildItem -Path $root -Directory -Filter '*Durametric*' -ErrorAction SilentlyContinue | ForEach-Object {
            $_.FullName | Out-File "$out\laptop.txt" -Append
            Get-ChildItem $_.FullName -File -Filter *.exe -ErrorAction SilentlyContinue | ForEach-Object { "  $($_.Name)  $($_.VersionInfo.FileVersion)" } | Out-File "$out\laptop.txt" -Append
        }
    }
} catch { }
$total = (Get-ChildItem $out -Filter *.pcap | Measure-Object Length -Sum).Sum
$zip = "$out.zip"
Compress-Archive -Path "$out\*" -DestinationPath $zip -Force
Say ''
if ($total -lt 300KB) {
    Say ("Only {0:N0} KB captured. That is too little: the cable was probably not used while recording." -f ($total / 1KB)) Red
    Say 'Run this file again and repeat steps 1-7. Plug the cable in AFTER the recording starts.' Red
} else {
    Say ("DONE. Captured {0:N1} MB." -f ($total / 1MB)) Green
}
Say ''
Say "Send this ONE file to Dan:" Cyan
Say "  $zip" White
Start-Process explorer.exe -ArgumentList "/select,`"$zip`""
Read-Host 'Press Enter to close'
