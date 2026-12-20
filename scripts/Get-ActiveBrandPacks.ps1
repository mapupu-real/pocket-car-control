param(
    [switch]$IncludeUnsigned,
    [string]$ManifestPath
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$brandDir = Join-Path $root 'brand-packs'
if (!$ManifestPath) {
    $ManifestPath = Join-Path $brandDir 'active-brands.json'
}
if (!(Test-Path -LiteralPath $ManifestPath -PathType Leaf)) {
    throw "Missing active brand manifest: $ManifestPath"
}

$manifest = Get-Content -LiteralPath $ManifestPath -Raw -Encoding UTF8 | ConvertFrom-Json
if ([int]$manifest.schema -ne 1) {
    throw "Unsupported active-brands.json schema: $($manifest.schema)"
}

$requiredSlugs = @($manifest.brands | Where-Object { $_ } | ForEach-Object { ([string]$_).Trim() })
$optionalSlugs = @()
if ($manifest.PSObject.Properties.Name -contains 'optionalBrands' -and $null -ne $manifest.optionalBrands) {
    $optionalSlugs = @($manifest.optionalBrands | Where-Object { $_ } | ForEach-Object { ([string]$_).Trim() })
}

$seen = @{}
$entries = @()

function Resolve-BrandEntry([string]$Slug, [bool]$Optional) {
    if ($Slug -notmatch '^[a-z0-9][a-z0-9-]{0,23}$') {
        throw "Invalid brand slug in active-brands.json: $Slug"
    }
    if ($seen.ContainsKey($Slug)) {
        throw "Duplicate brand slug in active-brands.json: $Slug"
    }
    $seen[$Slug] = $true

    $rulesPath = Join-Path $brandDir "$Slug.json"
    if (!(Test-Path -LiteralPath $rulesPath -PathType Leaf)) {
        throw "Missing brand rules file for active slug '$Slug': $rulesPath"
    }
    $rules = Get-Content -LiteralPath $rulesPath -Raw -Encoding UTF8 | ConvertFrom-Json
    $version = [int]$rules.version
    if ($version -le 0) {
        throw "Invalid version ($version) in $rulesPath"
    }
    $packName = "$Slug-v$version.brandpack"
    $packPath = Join-Path $brandDir $packName
    $isSigned = Test-Path -LiteralPath $packPath -PathType Leaf

    if (!$isSigned -and !$IncludeUnsigned) {
        if ($Optional) {
            return $null
        }
        throw "Missing signed brand pack for active brand '$Slug' (version $version): $packPath"
    }

    return [pscustomobject]@{
        Slug       = $Slug
        BrandId    = [string]$rules.id
        Version    = $version
        Optional   = $Optional
        RulesPath  = $rulesPath
        PackName   = $packName
        PackPath   = $packPath
        IsSigned   = $isSigned
    }
}

foreach ($slug in $requiredSlugs) {
    $item = Resolve-BrandEntry -Slug $slug -Optional $false
    if ($null -ne $item) { $entries += $item }
}
foreach ($slug in $optionalSlugs) {
    $item = Resolve-BrandEntry -Slug $slug -Optional $true
    if ($null -ne $item) { $entries += $item }
}

return $entries
