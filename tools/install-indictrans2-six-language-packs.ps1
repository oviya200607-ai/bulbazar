[CmdletBinding()]
param(
    [string]$Serial,
    [string]$CacheDirectory
)

$ErrorActionPreference = "Stop"
$packageName = "org.itantra.app"
if ([string]::IsNullOrWhiteSpace($CacheDirectory)) {
    $CacheDirectory = Join-Path $PSScriptRoot "..\.model-packs"
}
$resolvedCache = [IO.Path]::GetFullPath($CacheDirectory)
$requiredFiles = @(
    "encoder_model.onnx",
    "encoder_model.onnx.data",
    "decoder_model.onnx",
    "decoder_shared.onnx.data",
    "decoder_with_past_model.onnx",
    "tokenizer_src.json",
    "tokenizer_tgt.json"
)
$packs = [ordered]@{
    "indictrans2-en-indic-int8" = "hari31416/indictrans2-en-indic-dist-200M-ONNX-int8"
    "indictrans2-indic-en-int8" = "hari31416/indictrans2-indic-en-dist-200M-ONNX-int8"
}

function Invoke-Adb {
    param([Parameter(Mandatory = $true)][string[]]$AdbArgs)
    $allArguments = @()
    if ($Serial) { $allArguments += @("-s", $Serial) }
    $allArguments += $AdbArgs
    $previousErrorActionPreference = $ErrorActionPreference
    $exitCode = 0
    try {
        # PowerShell 5 can promote adb's progress stream to NativeCommandError.
        # Capture it explicitly and rely on adb's process exit code instead.
        $ErrorActionPreference = "Continue"
        $output = & adb @allArguments 2>&1
        $exitCode = $LASTEXITCODE
    }
    finally {
        $ErrorActionPreference = $previousErrorActionPreference
    }
    if ($exitCode -ne 0) { throw "adb failed: $($AdbArgs -join ' ')`n$($output -join [Environment]::NewLine)" }
    return $output
}

if (-not (Get-Command adb -ErrorAction SilentlyContinue)) {
    throw "adb was not found. Install Android platform-tools or add adb to PATH."
}
if (-not (Get-Command curl.exe -ErrorAction SilentlyContinue)) {
    throw "curl.exe was not found."
}

if (-not $Serial) {
    $devices = @(& adb devices | Select-String "\sdevice$" | ForEach-Object { ($_.Line -split "\s+")[0] })
    if ($devices.Count -ne 1) {
        throw "Connect exactly one Android phone, or pass -Serial. Connected devices: $($devices -join ', ')"
    }
    $Serial = $devices[0]
}

$installedPath = Invoke-Adb -AdbArgs @("shell", "pm", "path", $packageName)
if (-not ($installedPath -match "package:")) {
    throw "Install iTantra on the phone before installing its translation packs."
}

New-Item -ItemType Directory -Force -Path $resolvedCache | Out-Null

foreach ($entry in $packs.GetEnumerator()) {
    $packName = $entry.Key
    $repository = $entry.Value
    $localPack = Join-Path $resolvedCache $packName
    $remotePack = "/sdcard/Android/data/$packageName/files/model-packs/$packName"
    New-Item -ItemType Directory -Force -Path $localPack | Out-Null
    Invoke-Adb -AdbArgs @("shell", "mkdir", "-p", $remotePack) | Out-Null

    foreach ($fileName in $requiredFiles) {
        $destination = Join-Path $localPack $fileName
        if (-not (Test-Path -LiteralPath $destination)) {
            $partial = "$destination.partial"
            $url = "https://huggingface.co/$repository/resolve/main/${fileName}?download=true"
            Write-Host "Downloading $packName/$fileName"
            & curl.exe --location --fail --retry 5 --continue-at - --output $partial $url
            if ($LASTEXITCODE -ne 0) { throw "Download failed: $url" }
            Move-Item -LiteralPath $partial -Destination $destination
        }
        Write-Host "Installing $packName/$fileName on $Serial"
        $remoteIncoming = "$remotePack/$fileName.incoming"
        Invoke-Adb -AdbArgs @("push", $destination, $remoteIncoming) | Out-Null

        $localHash = (Get-FileHash -LiteralPath $destination -Algorithm SHA256).Hash.ToLowerInvariant()
        $remoteHashOutput = (Invoke-Adb -AdbArgs @("shell", "sha256sum", $remoteIncoming) | Out-String).Trim()
        if ($remoteHashOutput -notmatch "^([0-9a-fA-F]{64})\s") {
            throw "Could not verify the on-device hash for $packName/$fileName. Output: $remoteHashOutput"
        }
        $remoteHash = $Matches[1].ToLowerInvariant()
        if ($remoteHash -ne $localHash) {
            throw "Hash mismatch after copying $packName/$fileName. The existing installed file was left unchanged."
        }

        Invoke-Adb -AdbArgs @("shell", "mv", "-f", $remoteIncoming, "$remotePack/$fileName") | Out-Null
    }
}

Invoke-Adb -AdbArgs @("shell", "am", "force-stop", $packageName) | Out-Null
Write-Host "Six-language IndicTrans2 packs installed. Reopen iTantra; translation remains fully offline."
