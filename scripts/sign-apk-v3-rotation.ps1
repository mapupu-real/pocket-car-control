param(
    [Parameter(Mandatory = $true)]
    [string[]]$ApkPaths,
    [switch]$RequireV3Rotation,
    [string]$OldKeystorePath,
    [string]$OldPropertiesPath,
    [string]$OldKeyAlias = 'bandcontrol',
    [string]$NewKeystorePath,
    [string]$NewPropertiesPath,
    [string]$LineagePath,
    [string]$ExpectedOldFingerprint = '51:21:9F:2D:15:84:9D:11:9B:C5:3B:10:46:CF:7E:58:61:FA:80:69:19:50:48:50:D6:78:EB:54:38:DB:D3:D7',
    [string]$ExpectedNewFingerprint = 'CC:0C:3A:4B:B1:EF:07:45:25:3D:9C:AF:C6:A0:A1:41:D6:92:D8:FB:8D:F8:14:1B:E8:9A:DE:E3:CE:05:E8:C8'
)

$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot

if (-not $OldKeystorePath) { $OldKeystorePath = Join-Path $project '.local\companion.p12' }
if (-not $OldPropertiesPath) { $OldPropertiesPath = Join-Path $project '.local\signing.properties' }
if (-not $NewKeystorePath) { $NewKeystorePath = Join-Path $project '.local\companion-v3.p12' }
if (-not $NewPropertiesPath) { $NewPropertiesPath = Join-Path $project '.local\companion-v3-signing.properties' }
if (-not $LineagePath) { $LineagePath = Join-Path $project '.local\companion.lineage' }

function Read-SimpleProperties([string]$Path) {
    $map = @{}
    foreach ($line in [IO.File]::ReadAllLines($Path, [Text.Encoding]::UTF8)) {
        $trimmed = $line.Trim()
        if (-not $trimmed -or $trimmed.StartsWith('#')) { continue }
        $idx = $trimmed.IndexOf('=')
        if ($idx -lt 1) { continue }
        $k = $trimmed.Substring(0, $idx).Trim()
        $v = $trimmed.Substring($idx + 1).Trim()
        $map[$k] = $v
    }
    return $map
}

function Normalize-Fingerprint([string]$Hex) {
    $clean = ($Hex -replace '[:\s]', '').ToUpperInvariant()
    if ($clean.Length -ne 64) { return $clean }
    $parts = @()
    for ($i = 0; $i -lt 64; $i += 2) {
        $parts += $clean.Substring($i, 2)
    }
    return ($parts -join ':')
}

function Resolve-BuildTool([string]$ToolName, [string[]]$Candidates) {
    $sdkRoots = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT) | Where-Object { $_ -and (Test-Path -LiteralPath $_) }
    foreach ($sdk in $sdkRoots) {
        $btDir = Join-Path $sdk 'build-tools'
        if (Test-Path -LiteralPath $btDir) {
            $versions = Get-ChildItem -LiteralPath $btDir -Directory | Sort-Object Name -Descending
            foreach ($ver in $versions) {
                foreach ($cand in $Candidates) {
                    $p = Join-Path $ver.FullName $cand
                    if (Test-Path -LiteralPath $p -PathType Leaf) { return $p }
                }
            }
        }
    }
    $cmd = Get-Command $ToolName -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    return $null
}

$v3Missing = @()
if (-not (Test-Path -LiteralPath $NewKeystorePath -PathType Leaf)) { $v3Missing += 'companion-v3.p12' }
if (-not (Test-Path -LiteralPath $NewPropertiesPath -PathType Leaf)) { $v3Missing += 'companion-v3-signing.properties' }
if (-not (Test-Path -LiteralPath $LineagePath -PathType Leaf)) { $v3Missing += 'companion.lineage' }

if ($v3Missing.Count -gt 0) {
    $msg = 'APK v3 rotation materials not present (' + ($v3Missing -join ', ') + ').'
    if ($RequireV3Rotation) {
        throw "Missing required $msg"
    }
    Write-Host "$msg Skipping v3 key rotation (keeping existing single-key signature)."
    return
}

if (-not (Test-Path -LiteralPath $OldKeystorePath -PathType Leaf)) {
    throw "Missing legacy companion keystore: $OldKeystorePath"
}
if (-not (Test-Path -LiteralPath $OldPropertiesPath -PathType Leaf)) {
    throw "Missing legacy companion signing properties: $OldPropertiesPath"
}

$apksigner = Resolve-BuildTool 'apksigner' @('apksigner.bat', 'apksigner')
if (-not $apksigner) {
    throw 'apksigner not found; set ANDROID_HOME or ANDROID_SDK_ROOT with Android build-tools installed.'
}

$oldProps = Read-SimpleProperties $OldPropertiesPath
$newProps = Read-SimpleProperties $NewPropertiesPath

$oldPass = $oldProps['password']
$newPass = $newProps['password']
$newKeyPass = if ($newProps.ContainsKey('keyPassword') -and $newProps['keyPassword']) { $newProps['keyPassword'] } else { $newPass }
$newAlias = $newProps['alias']
$newStoreType = if ($newProps.ContainsKey('storeType') -and $newProps['storeType']) { $newProps['storeType'] } else { 'PKCS12' }

if ([string]::IsNullOrWhiteSpace($oldPass)) { throw 'Missing password in legacy signing.properties.' }
if ([string]::IsNullOrWhiteSpace($newPass)) { throw 'Missing password in companion-v3-signing.properties.' }
if ([string]::IsNullOrWhiteSpace($newAlias)) { throw 'Missing alias in companion-v3-signing.properties.' }

$oldKeyPass = if ($oldProps.ContainsKey('keyPassword') -and $oldProps['keyPassword']) { $oldProps['keyPassword'] } else { $oldPass }
$expOld = Normalize-Fingerprint $ExpectedOldFingerprint
$expNew = Normalize-Fingerprint $ExpectedNewFingerprint

$env:COMPANION_OLD_KS_PASS = $oldPass
$env:COMPANION_OLD_KEY_PASS = $oldKeyPass
$env:COMPANION_V3_KS_PASS = $newPass
$env:COMPANION_V3_KEY_PASS = $newKeyPass

try {
    foreach ($apkPath in $ApkPaths) {
        if (-not (Test-Path -LiteralPath $apkPath -PathType Leaf)) {
            throw "APK not found for v3 rotation signing: $apkPath"
        }
        $resolvedApk = (Resolve-Path -LiteralPath $apkPath).Path
        $tmpApk = "$resolvedApk.v3tmp"
        if (Test-Path -LiteralPath $tmpApk) {
            Remove-Item -LiteralPath $tmpApk -Force
        }

        Write-Host "Signing APK with v3 key rotation (alias=$newAlias, storeType=$newStoreType): $resolvedApk"
        $signArgs = @(
            'sign',
            '--v1-signing-enabled', 'true',
            '--v2-signing-enabled', 'true',
            '--v3-signing-enabled', 'true',
            '--v4-signing-enabled', 'false',
            '--ks', $OldKeystorePath,
            '--ks-type', 'PKCS12',
            '--ks-key-alias', $OldKeyAlias,
            '--ks-pass', 'env:COMPANION_OLD_KS_PASS',
            '--key-pass', 'env:COMPANION_OLD_KEY_PASS',
            '--next-signer',
            '--ks', $NewKeystorePath,
            '--ks-type', $newStoreType,
            '--ks-key-alias', $newAlias,
            '--ks-pass', 'env:COMPANION_V3_KS_PASS',
            '--key-pass', 'env:COMPANION_V3_KEY_PASS',
            '--lineage', $LineagePath,
            '--in', $resolvedApk,
            '--out', $tmpApk
        )
        & $apksigner @signArgs
        if ($LASTEXITCODE -ne 0) {
            throw "apksigner sign (v3 rotation) failed for $resolvedApk (exit code $LASTEXITCODE)."
        }

        Move-Item -LiteralPath $tmpApk -Destination $resolvedApk -Force

        # Verify v1/v2/v3 schemes using --min-sdk-version 21 so v1/v2 compatibility is also validated.
        $verifyOut = (& $apksigner verify --verbose --print-certs --min-sdk-version 21 $resolvedApk 2>&1 | Out-String)
        $verifyExit = $LASTEXITCODE
        Write-Host "=== apksigner verify (--verbose --print-certs --min-sdk-version 21) : $(Split-Path -Leaf $resolvedApk) ==="
        Write-Host $verifyOut.Trim()
        if ($verifyExit -ne 0) {
            throw "apksigner verify failed for $resolvedApk (exit code $verifyExit)."
        }

        if ($verifyOut -notmatch 'Verified using v1 scheme \(JAR signing\): true') {
            throw "Expected v1 JAR signing verification to be true for $resolvedApk."
        }
        if ($verifyOut -notmatch 'Verified using v2 scheme \(APK Signature Scheme v2\): true') {
            throw "Expected v2 signing verification to be true for $resolvedApk."
        }
        if ($verifyOut -notmatch 'Verified using v3 scheme \(APK Signature Scheme v3\): true') {
            throw "Expected v3 signing verification to be true for $resolvedApk."
        }

        $foundDigests = @([regex]::Matches($verifyOut, 'SHA-256 digest:\s*([0-9a-fA-F]{64})') | ForEach-Object {
            Normalize-Fingerprint $_.Groups[1].Value
        } | Select-Object -Unique)

        if ($expOld -and ($foundDigests -notcontains $expOld)) {
            throw "Legacy certificate fingerprint ($expOld) not found in verified output for $resolvedApk. Found: $($foundDigests -join ', ')"
        }
        if ($expNew -and ($foundDigests -notcontains $expNew)) {
            throw "Rotated v3 certificate fingerprint ($expNew) not found in verified output for $resolvedApk. Found: $($foundDigests -join ', ')"
        }

        Write-Host "Verified dual-signed APK v3 rotation OK: $(Split-Path -Leaf $resolvedApk) (old=$expOld, new=$expNew)"
    }
} finally {
    Remove-Item Env:COMPANION_OLD_KS_PASS -ErrorAction SilentlyContinue
    Remove-Item Env:COMPANION_OLD_KEY_PASS -ErrorAction SilentlyContinue
    Remove-Item Env:COMPANION_V3_KS_PASS -ErrorAction SilentlyContinue
    Remove-Item Env:COMPANION_V3_KEY_PASS -ErrorAction SilentlyContinue
}
