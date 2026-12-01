# Writes the two files a GitHub release needs so installed apps can update themselves.
# Run after building. Nothing is uploaded: attach both files in dist/ to a new release.
param(
    [ValidateSet('debug', 'release')][string]$Variant = 'debug',
    [string]$Apk
)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$output = Join-Path $root "app\build\outputs\apk\$Variant"

# The version comes from the build's own record, so it always matches the APK.
$metadata = Get-Content -Raw (Join-Path $output 'output-metadata.json') | ConvertFrom-Json
$element = $metadata.elements[0]
if (-not $Apk) { $Apk = Join-Path $output $element.outputFile }
if ($Apk -like '*unsigned*') { throw 'Sign the release APK first, then pass it with -Apk.' }

$dist = Join-Path $root 'dist'
New-Item -ItemType Directory -Force $dist | Out-Null
$name = "veil-$($element.versionName)-$Variant.apk"
$copy = Join-Path $dist $name
Copy-Item $Apk $copy -Force

$manifest = [ordered]@{
    versionCode = $element.versionCode
    versionName = $element.versionName
    apk         = $name
    size        = (Get-Item $copy).Length
    sha256      = (Get-FileHash $copy -Algorithm SHA256).Hash.ToLowerInvariant()
}
$json = Join-Path $dist "update-$Variant.json"
[IO.File]::WriteAllText($json, ($manifest | ConvertTo-Json), [Text.UTF8Encoding]::new($false))
"Attach these to a new GitHub release marked as latest:"
$copy
$json
