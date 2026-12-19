# Cayenne Durametric capture (READ-ONLY). Records the USB traffic between the laptop and the Durametric cable.
# It never talks to the car and never writes to it; it only listens to the laptop's own USB port.
$ErrorActionPreference = 'Continue'
$ts   = Get-Date -Format 'yyyyMMdd-HHmm'
$out  = Join-Path ([Environment]::GetFolderPath('Desktop')) "Cayenne-capture-$ts"
New-Item -ItemType Directory -Force -Path $out | Out-Null
try { Start-Transcript -Path (Join-Path $out 'debug-log.txt') -Force | Out-Null } catch { }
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
    Get-ChildItem (Join-Path $env:ProgramFiles 'USBPcap') -ErrorAction SilentlyContinue | ForEach-Object { "$($_.Name) $($_.Length)" } | Out-File "$out\install-files.txt"
    Get-PnpDevice -ErrorAction SilentlyContinue | Where-Object { $_.FriendlyName -like '*USBPcap*' -or $_.InstanceId -like 'USB*' } | ForEach-Object { "$($_.InstanceId) | $($_.FriendlyName) | $($_.Status)" } | Out-File "$out\devices.txt"
    try { Stop-Transcript | Out-Null } catch { }
    $dz = "$out-DEBUG.zip"; Compress-Archive -Path "$out\*" -DestinationPath $dz -Force
    if ($justInstalled) {
        Say 'The USB recorder is installed, but Windows needs ONE RESTART before it works.' Yellow
        Say 'Save your work, then type Y to restart now. This file will start again by itself after the restart.' Yellow
        $a = Read-Host 'Restart now? (Y/N)'
        if ($a -match '^[Yy]') {
            New-ItemProperty -Path 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\RunOnce' -Name 'CayenneCapture' -Value ('"' + $env:CC_SELF + '"') -Force | Out-Null
            Restart-Computer -Force
        }
    } else {
        Say 'Could not start the USB recorder. Restart the laptop and double-click this file again.' Red
        Say "If it still fails, send Dan this file: $dz" Red
        Start-Process explorer.exe -ArgumentList "/select,`"$dz`""
    }
    Read-Host 'Press Enter to close'; return
}

# 3. The part that needs a human.
Say 'RECORDING. This is the ONLY run, so take your time and do ALL of it. Do these in order:' Green
Say ''
Say '  1. Car: key ON, engine running at idle (leave it idling the whole time).'
Say '  2. NOW plug the Durametric cable into the laptop and the car.'
Say '  3. Open Durametric and connect to the car. If it fails, unplug/replug and retry. That is fine, it is all recorded.'
Say '  4. Open the vehicle / identification / control-unit info screens.'
Say '  5. Run the full scan of ALL modules (Auto Scan / scan all control units). Wait until it finishes.'
Say '  6. Open the fault codes of EVERY module. READ only.'
Say '  7. Live Data, ENGINE (about 3 minutes): open EVERY page/tab/list and show ALL values.'
Say '     Most important: camshaft timing left/right bank, and boost. Keep each page on screen 20+ seconds.'
Say '     If the engine can take it: with the Engine page showing cam timing and boost, blip the throttle gently 3 times (to about 3000 rpm, 2 seconds each), 10 seconds apart.'
Say '  8. Live Data for EVERY other module (Tiptronic, ABS/PSM, air suspension, transfer case, airbag,'
Say '     cluster, climate, etc.), every page, about 45 seconds each.'
Say '  9. If Durametric shows module info or coding/adaptation screens, you may OPEN them to look. Do not change anything.'
Say ' 10. Come back here and press ENTER.'
Say ''
Say '  If something does not work (cable will not connect, a module will not open, the engine cannot be revved):'
Say '  skip it, do everything else, and still press ENTER. Even a failed attempt is recorded and tells Dan what to fix.'
Say '  No blips / no revving at all is fine: just idle through every screen.'
Say ''
Say '  NEVER press: Clear, Erase, Reset, Adaptation Save/Write, Coding Save/Write, Actuator test.' Red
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
    '--- connected devices (pnputil) ---' | Out-File "$out\laptop.txt" -Append
    try { pnputil /enum-devices /connected 2>&1 | Out-File "$out\laptop.txt" -Append } catch { }
    '--- recent USB / driver errors ---' | Out-File "$out\laptop.txt" -Append
    try { Get-WinEvent -FilterHashtable @{LogName='System'; Level=1,2,3; StartTime=(Get-Date).AddHours(-1)} -MaxEvents 40 -ErrorAction SilentlyContinue | ForEach-Object { "$($_.TimeCreated) $($_.ProviderName): $($_.Message -replace '\s+',' ')" } | Out-File "$out\laptop.txt" -Append } catch { }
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
try { Stop-Transcript | Out-Null } catch { }
$total = (Get-ChildItem $out -Filter *.pcap | Measure-Object Length -Sum).Sum
$zip = "$out.zip"
Compress-Archive -Path "$out\*" -DestinationPath $zip -Force
Say ''
if ($total -lt 1MB) {
    Say ("Only {0:N0} KB captured. That is too little: the cable was probably not used while recording." -f ($total / 1KB)) Red
    Say 'Run this file again and repeat all the steps. Plug the cable in AFTER the recording starts.' Red
} else {
    Say ("DONE. Captured {0:N1} MB." -f ($total / 1MB)) Green
}
Say ''
Say "Send this ONE file to Dan:" Cyan
Say "  $zip" White
Start-Process explorer.exe -ArgumentList "/select,`"$zip`""
Read-Host 'Press Enter to close'
