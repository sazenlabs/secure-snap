# Downloads one large file over several HTTP ranges at once. The connection here is
# capped near 100-150 KB/s per stream, but the aggregate scales, so this is the only
# practical way to fetch a 2 GB emulator image.
param(
    [Parameter(Mandatory = $true)][string]$Url,
    [Parameter(Mandatory = $true)][string]$OutFile,
    [Parameter(Mandatory = $true)][int64]$Size,
    [int]$Connections = 8,
    [int]$ChunkMB = 100
)

$chunk = [int64]$ChunkMB * 1MB
$count = [int][math]::Ceiling($Size / $chunk)
$partsDir = "$OutFile.parts"
New-Item -ItemType Directory -Force -Path $partsDir | Out-Null

function Get-Part([int]$i) { Join-Path $partsDir ('part_{0:D3}' -f $i) }
function Get-Length([int]$i) {
    $start = [int64]$i * $chunk
    return [math]::Min($chunk, $Size - $start)
}

for ($round = 1; $round -le 20; $round++) {
    $missing = @()
    for ($i = 0; $i -lt $count; $i++) {
        $p = Get-Part $i
        $have = 0
        if (Test-Path $p) { $have = (Get-Item $p).Length }
        if ($have -ne (Get-Length $i)) { $missing += $i }
    }
    if ($missing.Count -eq 0) { break }
    Write-Output "[round $round] $($missing.Count) chunk(s) left"

    for ($b = 0; $b -lt $missing.Count; $b += $Connections) {
        $last = [math]::Min($b + $Connections - 1, $missing.Count - 1)
        $batch = $missing[$b..$last]
        $jobs = @()
        foreach ($i in $batch) {
            $p = Get-Part $i
            Remove-Item $p -Force -ErrorAction SilentlyContinue
            $start = [int64]$i * $chunk
            $end = $start + (Get-Length $i) - 1
            # Start-Process inherits the parent's handles and stalls here; a job works.
            $jobs += Start-Job -ScriptBlock {
                param($url, $out, $from, $to)
                curl.exe -4 -s -L --max-time 900 -r "$from-$to" -o $out $url
            } -ArgumentList $Url, $p, $start, $end
        }
        $jobs | Wait-Job | Out-Null
        $jobs | Remove-Job -Force
    }
}

$bad = 0
for ($i = 0; $i -lt $count; $i++) {
    $p = Get-Part $i
    $have = 0
    if (Test-Path $p) { $have = (Get-Item $p).Length }
    if ($have -ne (Get-Length $i)) { $bad++; Write-Output "incomplete part $i ($have / $(Get-Length $i))" }
}
if ($bad -gt 0) { Write-Output "FAILED: $bad incomplete part(s)"; exit 1 }

$out = [System.IO.File]::Create($OutFile)
try {
    for ($i = 0; $i -lt $count; $i++) {
        $in = [System.IO.File]::OpenRead((Get-Part $i))
        try { $in.CopyTo($out) } finally { $in.Dispose() }
    }
} finally {
    $out.Dispose()
}

if ((Get-Item $OutFile).Length -ne $Size) {
    Write-Output "FAILED: assembled size $((Get-Item $OutFile).Length) != $Size"
    exit 1
}
Remove-Item $partsDir -Recurse -Force
Write-Output "DONE $OutFile"
