param(
    [string]$DeviceSerial = "",
    [string]$AdbPath = "adb",
    [string]$PackageName = "org.itantra.app",
    [string]$CacheRoot = (Join-Path (Split-Path -Parent $PSScriptRoot) ".voice-model-packs"),
    [switch]$CacheOnly
)

$ErrorActionPreference = "Stop"
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$CacheRoot = [System.IO.Path]::GetFullPath($CacheRoot)
New-Item -ItemType Directory -Path $CacheRoot -Force | Out-Null

function Invoke-Adb {
    param([string[]]$AdbArguments)
    $deviceArguments = if ($script:SelectedSerial) { @("-s", $script:SelectedSerial) } else { @() }
    # Windows PowerShell 5 promotes adb's normal stderr progress output (notably
    # `adb push`) to a terminating NativeCommandError when the script uses Stop.
    $previousErrorActionPreference = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $output = & $AdbPath @deviceArguments @AdbArguments 2>&1
    } finally {
        $ErrorActionPreference = $previousErrorActionPreference
    }
    if ($LASTEXITCODE -ne 0) {
        throw "adb failed: $($AdbArguments -join ' ')`n$($output -join "`n")"
    }
    return $output
}

function Get-CachedAsset {
    param(
        [hashtable]$Asset
    )
    $target = Join-Path $CacheRoot $Asset.Name
    if (-not (Test-Path -LiteralPath $target)) {
        if ($CacheOnly) {
            throw "Offline cache is missing $($Asset.Name). Run once without -CacheOnly on a connected PC."
        }
        $partial = "$target.partial"
        if (Test-Path -LiteralPath $partial) { Remove-Item -LiteralPath $partial -Force }
        Write-Host "Downloading $($Asset.Name) from its pinned open-source revision..."
        Invoke-WebRequest -Uri $Asset.Url -OutFile $partial -UseBasicParsing
        Move-Item -LiteralPath $partial -Destination $target -Force
    }
    $actual = (Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($actual -ne $Asset.Sha256) {
        throw "SHA-256 mismatch for $($Asset.Name). Expected $($Asset.Sha256), got $actual."
    }
    return $target
}

function Install-VerifiedAsset {
    param(
        [string]$LocalPath,
        [string]$RemotePath,
        [string]$Sha256
    )
    $incoming = "$RemotePath.incoming"
    Invoke-Adb -AdbArguments @("push", $LocalPath, $incoming) | Write-Host
    $result = Invoke-Adb -AdbArguments @("shell", "sha256sum", $incoming)
    $actual = (($result -join " ") -split "\s+")[0].ToLowerInvariant()
    if ($actual -ne $Sha256) {
        throw "Device verification failed for $RemotePath."
    }
    Invoke-Adb -AdbArguments @("shell", "mv", $incoming, $RemotePath) | Out-Null
}

$assets = @(
    @{
        Name = "en_US-lessac-medium.onnx"
        Sha256 = "ea793a648ce0370665f99fbf891eae3b3a973565c72b08534bb5b2c04e8f2332"
        Url = "https://huggingface.co/csukuangfj/vits-piper-en_US-lessac-medium/resolve/83f7470750b36549037551ef7007fa3b4b8697e0/en_US-lessac-medium.onnx"
    },
    @{
        Name = "en_tokens.txt"
        Sha256 = "87c8ef66eae5473ed0cc0366b3964c736ca6c5f676c979522ea31234e47430b9"
        Url = "https://huggingface.co/csukuangfj/vits-piper-en_US-lessac-medium/resolve/83f7470750b36549037551ef7007fa3b4b8697e0/tokens.txt"
    },
    @{
        Name = "hi_IN-priyamvada-medium.onnx"
        Sha256 = "8871f3e07adb6ca490f8dbcd3956a8647c53c35b5d0a1c2a8d097b3bf721a31b"
        Url = "https://huggingface.co/csukuangfj/vits-piper-hi_IN-priyamvada-medium/resolve/ec05e05b3eae80817ea62258d13f4d42e46cd1c2/hi_IN-priyamvada-medium.onnx"
    },
    @{
        Name = "hi_tokens.txt"
        Sha256 = "ef3a7e4a8d1af0c9d4dc45aaae1a6242ebe24a7ed6f3d025a49eb29682784c6d"
        Url = "https://huggingface.co/csukuangfj/vits-piper-hi_IN-priyamvada-medium/resolve/ec05e05b3eae80817ea62258d13f4d42e46cd1c2/tokens.txt"
    },
    @{
        Name = "vits-rasa-13.onnx"
        Sha256 = "4473f8d0b6f738196c1626bbf337cda99b34749b638bb7234c4cb8e1992bf804"
        Url = "https://huggingface.co/MatiasLin/sherpa-onnx-vits-rasa-13/resolve/b5afd4e991e3bdd6195528de650e2ed219d47506/model.onnx"
    },
    @{
        Name = "rasa_tokens.txt"
        Sha256 = "32ad56b2533484ccd61f8c783cc32b1f90ae06e65469476548c2f832eb6d3a9c"
        Url = "https://huggingface.co/MatiasLin/sherpa-onnx-vits-rasa-13/resolve/b5afd4e991e3bdd6195528de650e2ed219d47506/tokens.txt"
    }
)

$cached = @{}
foreach ($asset in $assets) {
    $cached[$asset.Name] = Get-CachedAsset -Asset $asset
}

$manifestRoot = Join-Path $CacheRoot "manifests"
New-Item -ItemType Directory -Path $manifestRoot -Force | Out-Null

$piperCommon = [ordered]@{
    formatVersion = 1
    engine = "sherpa-vits"
    useBundledEspeak = $true
    speakerId = 0
    emotionId = 0
    noiseScale = 0.667
    noiseScaleW = 0.8
    lengthScale = 1.0
    threads = 2
}

$manifests = @{
    en = [ordered]@{} + $piperCommon + [ordered]@{
        language = "en"
        name = "Piper Lessac · English"
        model = "model.onnx"
        tokens = "tokens.txt"
        modelSha256 = "ea793a648ce0370665f99fbf891eae3b3a973565c72b08534bb5b2c04e8f2332"
        tokensSha256 = "87c8ef66eae5473ed0cc0366b3964c736ca6c5f676c979522ea31234e47430b9"
        license = "MIT"
        sourceRevision = "csukuangfj/vits-piper-en_US-lessac-medium@83f7470"
    }
    hi = [ordered]@{} + $piperCommon + [ordered]@{
        language = "hi"
        name = "Piper Priyamvada · Hindi"
        model = "model.onnx"
        tokens = "tokens.txt"
        modelSha256 = "8871f3e07adb6ca490f8dbcd3956a8647c53c35b5d0a1c2a8d097b3bf721a31b"
        tokensSha256 = "ef3a7e4a8d1af0c9d4dc45aaae1a6242ebe24a7ed6f3d025a49eb29682784c6d"
        license = "MIT"
        sourceRevision = "csukuangfj/vits-piper-hi_IN-priyamvada-medium@ec05e05"
    }
}

$indicVoices = [ordered]@{
    bn = @{ Name = "AI4Bharat Rasa · Bengali"; SpeakerId = 2 }
    kn = @{ Name = "AI4Bharat Rasa · Kannada"; SpeakerId = 8 }
    ml = @{ Name = "AI4Bharat Rasa · Malayalam"; SpeakerId = 11 }
    mr = @{ Name = "AI4Bharat Rasa · Marathi"; SpeakerId = 12 }
    pa = @{ Name = "AI4Bharat Rasa · Punjabi"; SpeakerId = 15 }
    ta = @{ Name = "AI4Bharat Rasa · Tamil"; SpeakerId = 18 }
    te = @{ Name = "AI4Bharat Rasa · Telugu"; SpeakerId = 19 }
}
foreach ($entry in $indicVoices.GetEnumerator()) {
    $manifests[$entry.Key] = [ordered]@{
        formatVersion = 1
        language = $entry.Key
        engine = "sherpa-vits"
        name = $entry.Value.Name
        model = "../../shared/vits-rasa-13/model.onnx"
        tokens = "../../shared/vits-rasa-13/tokens.txt"
        modelSha256 = "4473f8d0b6f738196c1626bbf337cda99b34749b638bb7234c4cb8e1992bf804"
        tokensSha256 = "32ad56b2533484ccd61f8c783cc32b1f90ae06e65469476548c2f832eb6d3a9c"
        speakerId = $entry.Value.SpeakerId
        emotionId = 4
        noiseScale = 0.667
        noiseScaleW = 0.8
        lengthScale = 1.0
        threads = 2
        stripTrailingPunctuation = $true
        license = "CC-BY-4.0"
        sourceRevision = "MatiasLin/sherpa-onnx-vits-rasa-13@b5afd4e"
    }
}

$manifestFiles = @{}
foreach ($language in @("en", "hi", "bn", "kn", "ml", "mr", "pa", "ta", "te")) {
    $manifestFile = Join-Path $manifestRoot "$language-pack.json"
    $manifestJson = $manifests[$language] | ConvertTo-Json -Depth 6
    [System.IO.File]::WriteAllText($manifestFile, $manifestJson, [System.Text.UTF8Encoding]::new($false))
    $manifestFiles[$language] = $manifestFile
}

if (-not $DeviceSerial) {
    $deviceLines = & $AdbPath devices
    if ($LASTEXITCODE -ne 0) { throw "Unable to list adb devices." }
    $connected = @($deviceLines | Select-Object -Skip 1 | ForEach-Object {
        $parts = ($_ -split "\s+")
        if ($parts.Count -ge 2 -and $parts[1] -eq "device") { $parts[0] }
    })
    if ($connected.Count -ne 1) {
        throw "Expected exactly one connected adb device, found $($connected.Count). Pass -DeviceSerial explicitly."
    }
    $DeviceSerial = $connected[0]
}
$script:SelectedSerial = $DeviceSerial

$packagePath = Invoke-Adb -AdbArguments @("shell", "pm", "path", $PackageName)
if (-not (($packagePath -join "`n") -match "package:")) {
    throw "$PackageName must be installed before its offline voice packs can be copied."
}

$remoteRoot = "/sdcard/Android/data/$PackageName/files/speech-model-packs"
$remoteDirectories = @(
    "$remoteRoot/en/tts",
    "$remoteRoot/hi/tts",
    "$remoteRoot/bn/tts",
    "$remoteRoot/kn/tts",
    "$remoteRoot/ml/tts",
    "$remoteRoot/mr/tts",
    "$remoteRoot/pa/tts",
    "$remoteRoot/ta/tts",
    "$remoteRoot/te/tts",
    "$remoteRoot/shared/vits-rasa-13"
)
foreach ($directory in $remoteDirectories) {
    Invoke-Adb -AdbArguments @("shell", "mkdir", "-p", $directory) | Out-Null
}

Write-Host "Copying the three neural models to $DeviceSerial (no phone internet is used)..."
Install-VerifiedAsset -LocalPath $cached["en_US-lessac-medium.onnx"] -RemotePath "$remoteRoot/en/tts/model.onnx" -Sha256 $assets[0].Sha256
Install-VerifiedAsset -LocalPath $cached["en_tokens.txt"] -RemotePath "$remoteRoot/en/tts/tokens.txt" -Sha256 $assets[1].Sha256
Install-VerifiedAsset -LocalPath $cached["hi_IN-priyamvada-medium.onnx"] -RemotePath "$remoteRoot/hi/tts/model.onnx" -Sha256 $assets[2].Sha256
Install-VerifiedAsset -LocalPath $cached["hi_tokens.txt"] -RemotePath "$remoteRoot/hi/tts/tokens.txt" -Sha256 $assets[3].Sha256
Install-VerifiedAsset -LocalPath $cached["vits-rasa-13.onnx"] -RemotePath "$remoteRoot/shared/vits-rasa-13/model.onnx" -Sha256 $assets[4].Sha256
Install-VerifiedAsset -LocalPath $cached["rasa_tokens.txt"] -RemotePath "$remoteRoot/shared/vits-rasa-13/tokens.txt" -Sha256 $assets[5].Sha256

foreach ($language in @("en", "hi", "bn", "kn", "ml", "mr", "pa", "ta", "te")) {
    $incoming = "$remoteRoot/$language/tts/pack.json.incoming"
    Invoke-Adb -AdbArguments @("push", $manifestFiles[$language], $incoming) | Write-Host
    Invoke-Adb -AdbArguments @("shell", "mv", $incoming, "$remoteRoot/$language/tts/pack.json") | Out-Null
}

Write-Host "Installed and verified nine fully offline neural voices on $DeviceSerial."
Write-Host "English and Hindi use separate Piper models; Bengali, Kannada, Malayalam, Marathi, Punjabi, Tamil and Telugu share the Rasa model."
