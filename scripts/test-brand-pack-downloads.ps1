# Run after build.ps1 -IncludeInstaller. Verifies mirror bundle excludes brand packs.
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$manifest = Get-Content -LiteralPath "$root/band/src/manifest.json" -Raw | ConvertFrom-Json
$tag = 'v' + $manifest.versionName
$installer = Get-Content -LiteralPath "$root/android/installer/build/outputs/apk/debug/output-metadata.json" -Raw | ConvertFrom-Json
$installerTag = 'installer-v' + $installer.elements[0].versionName
$output = Join-Path $root 'artifacts/brand-pack-preview'
if (Test-Path -LiteralPath $output) {
    Remove-Item -LiteralPath $output -Recurse -Force
}
& "$PSScriptRoot/publish-cf-pages.ps1" -CompanionTag $tag -InstallerTag $installerTag -OutputDir $output
$html = Get-Content -LiteralPath "$output/index.html" -Raw
foreach ($pkg in 'wrist-car-control-installer.apk', 'pocket-car-control.apk', 'wrist-car-control-watch.apk', 'wrist-car-control.rpk', 'wrist-car-control-lite.rpk') {
    if (!$html.Contains($pkg)) {
        throw "Mirror index.html is missing core package link: $pkg"
    }
}
if ($html.Contains('.brandpack')) {
    throw 'Mirror index.html must not expose .brandpack download links (managed via in-app Brand Resource Center).'
}
if (@(Get-ChildItem -Path $output -Filter '*.brandpack' -Recurse -File).Count -gt 0) {
    throw 'Mirror output directory must not bundle .brandpack files.'
}
foreach ($file in 'latest.json', 'updates/latest.json', 'installer/latest.json') {
    if ((Get-Content -LiteralPath "$output/$file" -Raw).Contains('.brandpack')) {
        throw "Brand pack leaked into application updates: $file"
    }
}
foreach ($copy in '车控安装助手', '口袋车控手机端', '普通版 RPK', 'Lite RPK', '穿戴版 APK', '品牌资源中心') {
    if (!$html.Contains($copy)) {
        throw "Mirror index.html is missing expected copy: $copy"
    }
}
foreach ($file in 'latest.json', 'updates/latest.json', 'installer/latest.json') {
    $manifestText = Get-Content -LiteralPath "$output/$file" -Raw
    if ($manifestText.Contains('wrist-car-control-vivo-')) {
        throw "Experimental vivo package leaked into application updates: $file"
    }
}

$activePacks = @(& "$PSScriptRoot/Get-ActiveBrandPacks.ps1")
if ($activePacks.Count -lt 18) {
    throw "Expected at least 18 active brand packs from active-brands.json, got $($activePacks.Count)."
}
if ((@($activePacks | ForEach-Object { $_.Slug })) -contains 'leapmotor') {
    throw 'Delisted brand leapmotor must not appear in active brand packs.'
}
$previewCenter = Join-Path $root 'artifacts/brand-center-preview-check'
if (Test-Path -LiteralPath $previewCenter) {
    Remove-Item -LiteralPath $previewCenter -Recurse -Force
}
& "$PSScriptRoot/build-brand-center.ps1" -Mode preview -OutputDir $previewCenter
$previewCatalog = Get-Content -LiteralPath "$previewCenter/brands/catalog.json" -Raw -Encoding UTF8 | ConvertFrom-Json
if (@($previewCatalog.brands).Count -ne $activePacks.Count) {
    throw "Preview catalog brand count ($(@($previewCatalog.brands).Count)) does not match active packs ($($activePacks.Count))."
}
