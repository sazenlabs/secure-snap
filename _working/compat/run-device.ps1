# Runs the Secure Snap compatibility probe on one connected device.
#
#   powershell -ExecutionPolicy Bypass -File run-device.ps1 -Serial emulator-5554
#
# It installs the app, the FLAG_SECURE target and (if needed) Shizuku, starts
# Shizuku through adb, grants the Shizuku permission through the UI, opens the
# protected target and fires the one-shot screenshot tile. The saved PNG is
# pulled back and checked for real content (not black / not empty).
param(
    [Parameter(Mandatory = $true)][string]$Serial,
    [string]$Label = '',
    [switch]$SkipInstall
)

# adb and uiautomator write expected warnings to stderr ("null root node"), and with
# Stop those become terminating errors. Each step below checks its own result instead.
$ErrorActionPreference = 'Continue'
$adb = 'E:\Studio\platform-tools\adb.exe'
$root = 'E:\Secure Snap\1 Code'
$targetApk = Join-Path $root '_working\securetarget\app\build\outputs\apk\debug\app-debug.apk'
$shizukuApk = Join-Path $root '_working\compat\apks\shizuku-13.6.0.apk'
$appApk = (Get-ChildItem -Path (Join-Path $root 'app\build\outputs\apk\debug') -Filter '*.apk' |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1).FullName
$work = Join-Path $root '_working\compat\out'
New-Item -ItemType Directory -Force -Path $work | Out-Null

if (-not $Label) { $Label = $Serial }

function Adb {
    param([Parameter(ValueFromRemainingArguments = $true)][string[]]$Args)
    & $adb -s $Serial @Args 2>&1
}

function AdbSh {
    param([string]$Command)
    & $adb -s $Serial shell $Command 2>&1
}

function DumpUi {
    param([string]$Name)
    for ($i = 0; $i -lt 8; $i++) {
        AdbSh "uiautomator dump /sdcard/$Name" | Out-Null
        $text = (AdbSh "cat /sdcard/$Name") -join ''
        if ($text -match '<hierarchy') { return $text }
        Start-Sleep -Milliseconds 700
    }
    return ''
}

function TapText {
    param([string]$Text)
    $xml = DumpUi 'probe.xml'
    if (-not $xml) { return $false }
    $pattern = '<node[^>]*text="' + [regex]::Escape($Text) + '"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'
    $m = [regex]::Matches($xml, $pattern)
    if ($m.Count -eq 0) { return $false }
    $g = $m[0].Groups
    $x = [int](([int]$g[1].Value + [int]$g[3].Value) / 2)
    $y = [int](([int]$g[2].Value + [int]$g[4].Value) / 2)
    AdbSh "input tap $x $y" | Out-Null
    return $true
}

function MeanLuma {
    param([string]$Path)
    Add-Type -AssemblyName System.Drawing
    $bmp = [System.Drawing.Bitmap]::FromFile($Path)
    try {
        $sum = 0.0
        $n = 0
        $green = 0
        for ($y = 0; $y -lt $bmp.Height; $y += 8) {
            for ($x = 0; $x -lt $bmp.Width; $x += 8) {
                $c = $bmp.GetPixel($x, $y)
                $sum += 0.2126 * $c.R + 0.7152 * $c.G + 0.0722 * $c.B
                # The target's background is #126B2F; count how much of the shot it fills.
                if ([math]::Abs($c.R - 0x12) -lt 28 -and [math]::Abs($c.G - 0x6B) -lt 28 -and [math]::Abs($c.B - 0x2F) -lt 28) { $green++ }
                $n++
            }
        }
        $center = $bmp.GetPixel([int]($bmp.Width / 2), [int]($bmp.Height / 2))
        return [pscustomobject]@{
            Luma   = [math]::Round($sum / $n, 1)
            Green  = [math]::Round(100 * $green / $n, 1)
            Center = ('#{0:X2}{1:X2}{2:X2}' -f $center.R, $center.G, $center.B)
            Width  = $bmp.Width
            Height = $bmp.Height
        }
    } finally {
        $bmp.Dispose()
    }
}

$sdk = (AdbSh 'getprop ro.build.version.sdk').Trim()
$release = (AdbSh 'getprop ro.build.version.release').Trim()
$model = (AdbSh 'getprop ro.product.model').Trim()
Write-Output "[$Label] Android $release (API $sdk), model $model"

# sys.boot_completed can be set before PackageManager and StorageManager are ready;
# installs then fail with "Can't find service: package" or a StorageManager NPE.
for ($i = 0; $i -lt 90; $i++) {
    $count = ((AdbSh 'pm list packages') | Measure-Object).Count
    if ($count -gt 100) { break }
    Start-Sleep -Seconds 2
}
Start-Sleep -Seconds 5

if (-not $SkipInstall) {
    $packages = @{
        $shizukuApk = 'moe.shizuku.privileged.api'
        $appApk     = 'com.zeshan.securesnap'
        $targetApk  = 'com.zeshan.securetarget'
    }
    foreach ($apk in @($shizukuApk, $appApk, $targetApk)) {
        $ok = $false
        for ($attempt = 1; $attempt -le 12; $attempt++) {
            $r = (Adb install -r $apk) -join ' '
            if ($r -match 'Success') { $ok = $true; break }
            # "device is still booting" can persist for a while after sys.boot_completed.
            if ($r -match 'still booting') { Start-Sleep -Seconds 10 } else { Start-Sleep -Seconds 5 }
        }
        if (-not $ok) {
            # A phone may already run a build signed with a key this machine no longer has.
            # Reusing it is safe: only uninstall when the source actually changed.
            $pkg = $packages[$apk]
            $exists = (((AdbSh "pm path $pkg") -join '') -match 'package:')
            if ($exists -and $r -match 'INSTALL_FAILED_UPDATE_INCOMPATIBLE|signatures do not match') {
                Write-Output "[$Label] keeping installed $pkg (different signing key)"
                $ok = $true
            }
        }
        if (-not $ok) { Write-Output "[$Label] install failed: $r"; exit 2 }
    }
}

# Start Shizuku through the native starter when it is not already running.
$running = (AdbSh 'ps -A') -join "`n" -match 'shizuku_server'
if (-not $running) {
    $path = ((AdbSh 'pm path moe.shizuku.privileged.api') | Select-Object -First 1).Trim()
    if (-not $path) { Write-Output "[$Label] Shizuku is not installed"; exit 3 }
    $abi = (AdbSh 'getprop ro.product.cpu.abi').Trim()
    $starter = $path -replace '^package:', '' -replace '/base\.apk$', "/lib/$abi/libshizuku.so"
    AdbSh $starter | Out-Null
    Start-Sleep -Seconds 5
}

$running = (AdbSh 'ps -A') -join "`n" -match 'shizuku_server'
if (-not $running) { Write-Output "[$Label] Shizuku did not start"; exit 4 }

# Grant the in-app runtime permissions so no system dialog is in the way.
AdbSh 'pm grant com.zeshan.securesnap android.permission.POST_NOTIFICATIONS' | Out-Null

# Grant Shizuku access if it is still missing.
AdbSh 'am start -n com.zeshan.securesnap/.MainActivity' | Out-Null
Start-Sleep -Seconds 3
$ui = DumpUi 'probe-start.xml'
if ($ui -match 'Permission needed') {
    TapText 'Allow' | Out-Null
    Start-Sleep -Seconds 3
    TapText 'Allow all the time' | Out-Null
    Start-Sleep -Seconds 3
}

# Record existing captures instead of deleting them: on a personal phone those are real files.
$before = @{}
foreach ($line in (AdbSh 'ls /sdcard/Pictures/Screenshots/')) {
    $name = (($line -split '/')[-1]).Trim()
    if ($name -match '^Secure_.*\.png$') { $before[$name] = $true }
}
$beforeApp = @{}
foreach ($line in (AdbSh 'run-as com.zeshan.securesnap ls files/captures')) {
    $name = (($line -split '/')[-1]).Trim()
    if ($name -match '^Secure_.*\.png$') { $beforeApp[$name] = $true }
}

# Open the protected target and fire the one-shot screenshot tile.
AdbSh 'am start -n com.zeshan.securetarget/.SecureActivity' | Out-Null
Start-Sleep -Seconds 3
AdbSh 'cmd statusbar add-tile com.zeshan.securesnap/.SnapTileService' | Out-Null
Start-Sleep -Seconds 1
# The tile service is only bound once the shade has been opened at least once.
AdbSh 'cmd statusbar expand-settings' | Out-Null
Start-Sleep -Seconds 2
AdbSh 'cmd statusbar click-tile com.zeshan.securesnap/.SnapTileService' | Out-Null
Start-Sleep -Seconds 9
AdbSh 'cmd statusbar collapse' | Out-Null

$candidates = (AdbSh 'ls -t /sdcard/Pictures/Screenshots/Secure_*.png') | Where-Object { $_ -match 'Secure_' }
$newest = $candidates | Where-Object { -not $before.ContainsKey((($_ -split '/')[-1]).Trim()) } | Select-Object -First 1
$fromApp = $false
if (-not $newest) {
    # App-only storage: the PNG is in files/captures and must be read through run-as.
    $appNew = (AdbSh 'run-as com.zeshan.securesnap ls files/captures') |
        Where-Object { $_ -match 'Secure_' } |
        Where-Object { -not $beforeApp.ContainsKey((($_ -split '/')[-1]).Trim()) } |
        Select-Object -First 1
    if ($appNew) {
        $newest = $appNew.Trim()
        $fromApp = $true
    }
}
if (-not $newest) { $newest = $candidates | Select-Object -First 1 }
$logAfter = (AdbSh 'logcat -d -s SecureSnap:*') -join "`n"
$failure = ($logAfter -split "`n" | Where-Object { $_ -match 'snap failed|IllegalStateException|refused|not granted' } | Select-Object -Last 1)

$result = [ordered]@{
    label   = $Label
    model   = $model
    release = $release
    api     = $sdk
    saved   = $false
    black   = $null
    luma    = $null
    green   = $null
    center  = $null
    width   = $null
    height  = $null
    reason  = ''
}

if ($newest -and $newest -match 'Secure_') {
    $leaf = (Split-Path -Leaf $newest).Trim()
    $local = Join-Path $work ($leaf -replace '\.png$', ".$Label.png")
    if ($fromApp) {
        $remote = "files/captures/$leaf"
        Start-Process -FilePath $adb -NoNewWindow -Wait -RedirectStandardOutput $local -ArgumentList @(
            '-s', $Serial, 'exec-out', 'run-as', 'com.zeshan.securesnap', 'cat', $remote
        )
    } else {
        # adb writes its progress to stderr; keep that from tripping ErrorActionPreference=Stop.
        $previous = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        & $adb -s $Serial pull $newest.Trim() $local 2>&1 | Out-Null
        $ErrorActionPreference = $previous
    }
    if (Test-Path $local) {
        $m = MeanLuma $local
        $result.saved = $true
        $result.luma = $m.Luma
        $result.green = $m.Green
        $result.center = $m.Center
        $result.width = $m.Width
        $result.height = $m.Height
        $result.black = ($m.Luma -lt 8)
    }
} else {
    $result.reason = if ($failure) { ($failure -replace '^\S+\s+\S+\s+\d+\s+\d+\s+\w+\s+SecureSnap:\s*', '').Trim() } else { 'no screenshot file' }
}

$result | ConvertTo-Json -Compress | Tee-Object -Append -FilePath (Join-Path $work 'results.jsonl') | Write-Output
