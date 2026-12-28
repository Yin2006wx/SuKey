# SPDX-FileCopyrightText: 2026 SuKey contributors
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Downloads the official offline Mandarin Vosk ASR model (vosk-model-small-cn-0.22)
# into app/src/main/assets/voice-model/cn/ so SuKey builds with bundled offline voice input.

[CmdletBinding()]
param(
    [string]$ModelUrl = "https://alphacephei.com/vosk/models/vosk-model-small-cn-0.22.zip",
    [string]$ModelDirName = "vosk-model-small-cn-0.22",
    [switch]$Force
)

$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent $PSScriptRoot
$targetDir = Join-Path $repoRoot "app\src\main\assets\voice-model\cn"
$markerFile = Join-Path $targetDir "am\final.mdl"

if ((Test-Path $markerFile) -and -not $Force) {
    Write-Host "Offline voice model already present at $targetDir (use -Force to re-download)."
    exit 0
}

$tempRoot = Join-Path ([System.IO.Path]::GetTempPath()) ("sukey-vosk-" + [System.Guid]::NewGuid().ToString("N"))
$zipPath = Join-Path $tempRoot "$ModelDirName.zip"
$extractDir = Join-Path $tempRoot "extracted"

try {
    New-Item -ItemType Directory -Path $tempRoot -Force | Out-Null
    Write-Host "Downloading $ModelUrl ..."
    Invoke-WebRequest -Uri $ModelUrl -OutFile $zipPath -UseBasicParsing

    Write-Host "Extracting archive ..."
    Expand-Archive -Path $zipPath -DestinationPath $extractDir -Force

    $sourceModelDir = Join-Path $extractDir $ModelDirName
    if (-not (Test-Path $sourceModelDir)) {
        throw "Expected directory '$ModelDirName' not found inside downloaded zip."
    }

    if (Test-Path $targetDir) {
        Remove-Item -Path $targetDir -Recurse -Force
    }
    New-Item -ItemType Directory -Path $targetDir -Force | Out-Null
    Copy-Item -Path (Join-Path $sourceModelDir "*") -Destination $targetDir -Recurse -Force

    if (-not (Test-Path $markerFile)) {
        throw "Verification failed: missing $markerFile after extraction."
    }

    Write-Host "Successfully installed offline voice model to $targetDir"
} finally {
    if (Test-Path $tempRoot) {
        Remove-Item -Path $tempRoot -Recurse -Force -ErrorAction SilentlyContinue
    }
}
