# Downloads Android system images from the Tencent mirror (Google's own host is
# often throttled here) and unpacks them into the SDK. Each image is ~1.5 GB
# compressed and ~8 GB extracted. The connection here drops often, so every
# attempt resumes with -C - until the byte count reaches Content-Length.
param(
    [string[]]$Versions = @('android-34', 'android-35', 'android-36')
)

$sdk = 'E:\Studio'
# IPv6 connections to both hosts stall on this machine, so every curl call forces IPv4.
$base = 'https://dl.google.com/android/repository/sys-img/google_apis'
$map = @{
    'android-34' = 'x86_64-34_r14.zip'
    'android-35' = 'x86_64-35_r09.zip'
    'android-36' = 'x86_64-36_r07.zip'
}

$zips = Join-Path $PSScriptRoot 'zips'
New-Item -ItemType Directory -Force -Path $zips | Out-Null

function Get-RemoteSize([string]$Url) {
    $headers = curl.exe -4 -sIL $Url
    $line = $headers | Select-String -Pattern '^content-length:' -CaseSensitive:$false | Select-Object -Last 1
    if (-not $line) { return 0 }
    return [int64](($line.Line -split ':')[1].Trim())
}

foreach ($ver in $Versions) {
    $file = $map[$ver]
    if (-not $file) {
        Write-Output "unknown version $ver"
        continue
    }
    $url = "$base/$file"
    $zip = Join-Path $zips $file
    $dest = Join-Path $sdk "system-images\$ver\google_apis"

    $expected = Get-RemoteSize $url
    if ($expected -le 0) {
        Write-Output "[$(Get-Date -Format HH:mm:ss)] cannot read size for $file"
        continue
    }
    Write-Output "[$(Get-Date -Format HH:mm:ss)] download $file ($([math]::Round($expected / 1MB)) MB)"

    for ($attempt = 1; $attempt -le 60; $attempt++) {
        $have = 0
        if (Test-Path $zip) { $have = (Get-Item $zip).Length }
        if ($have -ge $expected) { break }
        curl.exe -4 -L --connect-timeout 20 --max-time 180 --speed-limit 20000 --speed-time 30 -C - -o $zip $url 2>&1 | Out-Null
        $now = 0
        if (Test-Path $zip) { $now = (Get-Item $zip).Length }
        Write-Output "[$(Get-Date -Format HH:mm:ss)] attempt $attempt`: $([math]::Round($now / 1MB)) / $([math]::Round($expected / 1MB)) MB"
    }

    if (-not (Test-Path $zip) -or (Get-Item $zip).Length -lt $expected) {
        Write-Output "[$(Get-Date -Format HH:mm:ss)] INCOMPLETE $file"
        continue
    }

    Write-Output "[$(Get-Date -Format HH:mm:ss)] extract $file"
    New-Item -ItemType Directory -Force -Path $dest | Out-Null
    tar.exe -xf $zip -C $dest
    if ($LASTEXITCODE -eq 0) {
        Remove-Item -LiteralPath $zip -Force
        Write-Output "[$(Get-Date -Format HH:mm:ss)] DONE $ver"
    } else {
        Write-Output "[$(Get-Date -Format HH:mm:ss)] EXTRACT FAILED $ver"
    }
}

Write-Output 'ALL DONE'
