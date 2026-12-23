param(
    [string]$SourcesPath = "src\main\resources\sources.yaml",
    [string]$AuthorsPath = "src\main\resources\authors.yaml"
)

$ErrorActionPreference = "Stop"

if (-not (Test-Path $SourcesPath)) {
    Write-Error "Sources file not found: $SourcesPath"
    exit 1
}
if (-not (Test-Path $AuthorsPath)) {
    Write-Error "Authors file not found: $AuthorsPath"
    exit 1
}

$srcNames = @(Select-String -Path $SourcesPath -Pattern '^\s*-\s+name:\s+"(.+)"' | ForEach-Object { $_.Matches[0].Groups[1].Value })
$srcUrls  = @(Select-String -Path $SourcesPath -Pattern '^\s*base_url:\s+"(.+)"' | ForEach-Object { $_.Matches[0].Groups[1].Value.ToLowerInvariant().TrimEnd('/') })
$authSlugs = @(Select-String -Path $AuthorsPath -Pattern '^\s*slug:\s+"(.+)"' | ForEach-Object { $_.Matches[0].Groups[1].Value })

$dupNames = @($srcNames | Group-Object | Where-Object { $_.Count -gt 1 } | Select-Object -ExpandProperty Name)
$dupUrls  = @($srcUrls  | Group-Object | Where-Object { $_.Count -gt 1 } | Select-Object -ExpandProperty Name)
$dupSlugs = @($authSlugs | Group-Object | Where-Object { $_.Count -gt 1 } | Select-Object -ExpandProperty Name)

Write-Host "sources=$($srcNames.Count) uniqueNames=$(($srcNames | Select-Object -Unique).Count) uniqueUrls=$(($srcUrls | Select-Object -Unique).Count)"
Write-Host "authors=$($authSlugs.Count) uniqueSlugs=$(($authSlugs | Select-Object -Unique).Count)"

$hasError = $false
if ($dupNames.Count -gt 0) {
    Write-Error "Duplicate source names: $($dupNames -join ', ')"
    $hasError = $true
}
if ($dupUrls.Count -gt 0) {
    Write-Error "Duplicate source base_urls: $($dupUrls -join ', ')"
    $hasError = $true
}
if ($dupSlugs.Count -gt 0) {
    Write-Error "Duplicate author slugs: $($dupSlugs -join ', ')"
    $hasError = $true
}

if ($hasError) {
    exit 1
}

Write-Host "OK: Zero duplicates found in sources.yaml and authors.yaml."
