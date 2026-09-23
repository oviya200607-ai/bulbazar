[CmdletBinding()]
param(
    [string]$DeviceSerial = "",
    [string]$AdbPath = "adb",
    [string]$PackageName = "org.itantra.app",
    [string]$CacheRoot = (Join-Path (Split-Path -Parent $PSScriptRoot) ".asr-model-packs"),
    [switch]$CacheOnly
)

$ErrorActionPreference = "Stop"
$RepositoryRoot = Split-Path -Parent $PSScriptRoot
$CacheRoot = [IO.Path]::GetFullPath($CacheRoot)
New-Item -ItemType Directory -Path $CacheRoot -Force | Out-Null

$assets = @(
    @{
        RelativePath = "ggml-large-v3-turbo-q5_0.bin"
        Size = 574041195L
        Sha256 = "394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2"
        Url = "https://huggingface.co/ggerganov/whisper.cpp/resolve/98aa99a0a9db05ae2342309f5096248665f7cba3/ggml-large-v3-turbo-q5_0.bin"
    },
    @{
        RelativePath = "indicconformer-600m-int8/nemo128.onnx"
        Size = 1151666L
        Sha256 = "8cce9f018b2594d3c8073156f819257415c843880cce1b4242eb7b06f7d947bf"
        Url = "https://huggingface.co/christopherthompson81/indicconformer-600m-onnx/resolve/aa6c4d4c407518573d58b52fc3f2ad5b73931508/nemo128.onnx"
    },
    @{
        RelativePath = "indicconformer-600m-int8/encoder.onnx"
        Size = 652623111L
        Sha256 = "2c6804fa6bc7c8b7326f0aefa78fd26699412032d882a898542f95a51b52dfa0"
        Url = "https://huggingface.co/yashwork-byte/indic-conformer-600m-int8-onnx/resolve/9c590ef62f537c30de47df62e525539938549f13/assets/encoder.onnx"
    },
    @{
        RelativePath = "indicconformer-600m-int8/Constant_1970_attr__value"
        Size = 36503552L
        Sha256 = "b4c3ea59eaadb8952605be45b1b92a7f547c423640ff7ab5a9682bc03c1d1d46"
        Url = "https://huggingface.co/yashwork-byte/indic-conformer-600m-int8-onnx/resolve/9c590ef62f537c30de47df62e525539938549f13/assets/Constant_1970_attr__value"
    },
    @{
        RelativePath = "indicconformer-600m-int8/ctc_decoder.onnx"
        Size = 23095918L
        Sha256 = "9b79abea81daf271e77fcc0e24c9fb76f79e50323d771e1bb6049c972c18f6ea"
        Url = "https://huggingface.co/yashwork-byte/indic-conformer-600m-int8-onnx/resolve/9c590ef62f537c30de47df62e525539938549f13/assets/ctc_decoder.onnx"
    },
    @{
        RelativePath = "indicconformer-600m-int8/vocab.json"
        Size = 96743L
        Sha256 = "eda380b3ba4507cb0850b6d0666298babe07eaf3f299b2d08f91db4b491a59bf"
        Url = "https://huggingface.co/yashwork-byte/indic-conformer-600m-int8-onnx/resolve/9c590ef62f537c30de47df62e525539938549f13/assets/vocab.json"
    }
)

function Get-VerifiedAsset {
    param([hashtable]$Asset)
    $target = Join-Path $CacheRoot $Asset.RelativePath
    $parent = Split-Path -Parent $target
    New-Item -ItemType Directory -Path $parent -Force | Out-Null
    if (Test-Path -LiteralPath $target) {
        $item = Get-Item -LiteralPath $target
        if ($item.Length -lt $Asset.Size) {
            Move-Item -LiteralPath $target -Destination "$target.partial" -Force
        } elseif ($item.Length -gt $Asset.Size) {
            throw "Unexpected size for $($Asset.RelativePath): $($item.Length) bytes."
        }
    }
    if (-not (Test-Path -LiteralPath $target)) {
        if ($CacheOnly) { throw "Offline cache is missing $($Asset.RelativePath)." }
        $partial = "$target.partial"
        Write-Host "Downloading $($Asset.RelativePath) from its pinned open-source revision..."
        & curl.exe --location --fail --retry 8 --retry-delay 3 --continue-at - --output $partial $Asset.Url
        if ($LASTEXITCODE -ne 0) { throw "Download failed: $($Asset.Url)" }
        Move-Item -LiteralPath $partial -Destination $target -Force
    }
    $actual = (Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($actual -ne $Asset.Sha256) {
        throw "SHA-256 mismatch for $($Asset.RelativePath). Expected $($Asset.Sha256), got $actual."
    }
    return $target
}

function Get-AndroidCompatibleEncoder {
    param([string]$UpstreamPath)
    $target = Join-Path $CacheRoot "indicconformer-600m-int8/encoder.android.onnx"
    $expectedSize = 652629376L
    $expectedHash = "048997874bbad466336f622eeff7822ba7e1d110c3d32536a967a2f81e46e71b"
    if (Test-Path -LiteralPath $target) {
        $item = Get-Item -LiteralPath $target
        $actualHash = if ($item.Length -eq $expectedSize) {
            (Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash.ToLowerInvariant()
        } else { "" }
        if ($actualHash -eq $expectedHash) { return $target }
        Remove-Item -LiteralPath $target -Force
    }

    $venvRoot = Join-Path $RepositoryRoot ".tools/onnx-venv"
    $venvPython = Join-Path $venvRoot "Scripts/python.exe"
    if (-not (Test-Path -LiteralPath $venvPython)) {
        $python = Get-Command py.exe -ErrorAction SilentlyContinue
        $pythonArguments = @("-3")
        if (-not $python) {
            $python = Get-Command python.exe -ErrorAction SilentlyContinue
            $pythonArguments = @()
        }
        if (-not $python) {
            throw "Python 3 is required once to make the published AI4Bharat encoder Android-compatible."
        }
        New-Item -ItemType Directory -Path (Split-Path -Parent $venvRoot) -Force | Out-Null
        & $python.Source @pythonArguments -m venv $venvRoot
        if ($LASTEXITCODE -ne 0) { throw "Could not create the local ONNX conversion environment." }
    }
    & $venvPython -c "import onnx; assert onnx.__version__ == '1.22.0'" 2>$null
    if ($LASTEXITCODE -ne 0) {
        if ($CacheOnly) { throw "The verified cache needs ONNX 1.22.0 to generate encoder.android.onnx." }
        Write-Host "Installing the pinned ONNX graph converter into the project-local environment..."
        & $venvPython -m pip install --disable-pip-version-check "onnx==1.22.0"
        if ($LASTEXITCODE -ne 0) { throw "Could not install the pinned ONNX graph converter." }
    }

    $converter = Join-Path $PSScriptRoot "patch-ai4bharat-android-onnx.py"
    Write-Host "Converting the AI4Bharat encoder for Android ONNX Runtime..."
    & $venvPython $converter $UpstreamPath $target
    if ($LASTEXITCODE -ne 0) { throw "AI4Bharat Android compatibility conversion failed." }
    $item = Get-Item -LiteralPath $target
    $actualHash = (Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($item.Length -ne $expectedSize -or $actualHash -ne $expectedHash) {
        throw "The generated Android encoder does not match the reviewed graph ($($item.Length) bytes, $actualHash)."
    }
    return $target
}

function Invoke-Adb {
    param([string[]]$Arguments)
    $serialArguments = if ($script:SelectedSerial) { @("-s", $script:SelectedSerial) } else { @() }
    $oldPreference = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try { $output = & $AdbPath @serialArguments @Arguments 2>&1; $exitCode = $LASTEXITCODE }
    finally { $ErrorActionPreference = $oldPreference }
    if ($exitCode -ne 0) { throw "adb failed: $($Arguments -join ' ')`n$($output -join [Environment]::NewLine)" }
    return $output
}

function Install-VerifiedAsset {
    param([string]$LocalPath, [string]$RemotePath, [string]$Sha256)
    $incoming = "$RemotePath.incoming"
    Invoke-Adb -Arguments @("push", $LocalPath, $incoming) | Write-Host
    $result = (Invoke-Adb -Arguments @("shell", "sha256sum", $incoming) | Out-String).Trim()
    if ($result -notmatch "^([0-9a-fA-F]{64})\s") { throw "The phone could not verify $RemotePath." }
    if ($Matches[1].ToLowerInvariant() -ne $Sha256) { throw "On-device hash mismatch for $RemotePath." }
    Invoke-Adb -Arguments @("shell", "mv", "-f", $incoming, $RemotePath) | Out-Null
}

$cached = @{}
foreach ($asset in $assets) { $cached[$asset.RelativePath] = Get-VerifiedAsset -Asset $asset }
$androidEncoder = Get-AndroidCompatibleEncoder -UpstreamPath $cached["indicconformer-600m-int8/encoder.onnx"]
if ($CacheOnly) {
    Write-Host "Premium offline ASR cache is complete and verified."
    return
}

if (-not (Get-Command $AdbPath -ErrorAction SilentlyContinue)) { throw "adb was not found. Pass -AdbPath or add platform-tools to PATH." }
if (-not $DeviceSerial) {
    $devices = @(& $AdbPath devices | Select-String "\sdevice$" | ForEach-Object { ($_.Line -split "\s+")[0] })
    if ($devices.Count -ne 1) { throw "Connect exactly one Android phone, or pass -DeviceSerial. Found: $($devices -join ', ')" }
    $DeviceSerial = $devices[0]
}
$script:SelectedSerial = $DeviceSerial

$installed = Invoke-Adb -Arguments @("shell", "pm", "path", $PackageName)
if (-not (($installed -join "`n") -match "package:")) { throw "Install iTantra before copying its offline ASR packs." }

$remoteRoot = "/sdcard/Android/data/$PackageName/files/speech-model-packs"
$englishRemote = "$remoteRoot/en/stt"
$indicRemote = "$remoteRoot/shared/indicconformer-600m-int8"
Invoke-Adb -Arguments @("shell", "mkdir", "-p", $englishRemote, $indicRemote) | Out-Null

Write-Host "Installing Whisper Large-v3-Turbo Q5 on $DeviceSerial..."
Install-VerifiedAsset $cached["ggml-large-v3-turbo-q5_0.bin"] "$englishRemote/ggml-large-v3-turbo-q5_0.bin" $assets[0].Sha256

Write-Host "Installing the shared AI4Bharat IndicConformer INT8 pack..."
foreach ($asset in $assets | Select-Object -Skip 1 | Where-Object { $_.RelativePath -notlike "*/encoder.onnx" }) {
    $fileName = Split-Path -Leaf $asset.RelativePath
    Install-VerifiedAsset $cached[$asset.RelativePath] "$indicRemote/$fileName" $asset.Sha256
}
Install-VerifiedAsset $androidEncoder "$indicRemote/encoder.android.onnx" "048997874bbad466336f622eeff7822ba7e1d110c3d32536a967a2f81e46e71b"

$englishManifest = '{"formatVersion":1,"engine":"whisper.cpp","model":"ggml-large-v3-turbo-q5_0.bin","language":"en","quantization":"Q5_0","source":"ggerganov/whisper.cpp@5359861"}'
$indicManifest = '{"formatVersion":1,"engine":"onnxruntime","model":"AI4Bharat IndicConformer 600M multilingual","quantization":"INT8 with Android-compatible convolution rewrite","languages":["hi","kn","ml","ta","te"],"source":"ai4bharat/indic-conformer-600m-multilingual"}'
$englishManifestFile = Join-Path $CacheRoot "en-stt-pack.json"
$indicManifestFile = Join-Path $CacheRoot "indicconformer-600m-int8-pack.json"
[IO.File]::WriteAllText($englishManifestFile, $englishManifest, [Text.UTF8Encoding]::new($false))
[IO.File]::WriteAllText($indicManifestFile, $indicManifest, [Text.UTF8Encoding]::new($false))
Invoke-Adb -Arguments @("push", $englishManifestFile, "$englishRemote/pack.json") | Out-Null
Invoke-Adb -Arguments @("push", $indicManifestFile, "$indicRemote/pack.json") | Out-Null
Invoke-Adb -Arguments @("shell", "am", "force-stop", $PackageName) | Out-Null

Write-Host "Premium English + five-language Indic ASR installed and verified. Reopen iTantra; recognition remains fully offline."
