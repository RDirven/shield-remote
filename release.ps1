<#
Publiceert een nieuwe versie; de app op de telefoon biedt die daarna zelf aan.
Gebruik:  .\release.ps1 1.0.1 "Wat er nieuw is"
#>
param(
    [Parameter(Mandatory)][ValidatePattern('^\d+\.\d+\.\d+$')][string]$Version,
    [string]$Notes = "Verbeteringen"
)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
function Assert-Ok($what) { if ($LASTEXITCODE -ne 0) { throw "$what is mislukt" } }

if (git status --porcelain) { throw "Er staan nog wijzigingen open; commit die eerst." }

# Java struikelt op sommige pc's over de verkorte tijdelijke map; dit omzeilt dat.
$env:JAVA_TOOL_OPTIONS = "-Djdk.net.unixdomain.tmpdir=$($env:USERPROFILE -replace '\\','/')/.gradle"

$file = Join-Path $PSScriptRoot 'gradle.properties'
$text = [IO.File]::ReadAllText($file) -replace '(?m)^appVersion=.*?(\r?)$', "appVersion=$Version`$1"
[IO.File]::WriteAllText($file, $text)

.\gradlew.bat :protocol:test :app:testDebugUnitTest :app:assembleRelease --console=plain
Assert-Ok "Bouwen of testen"

New-Item -ItemType Directory -Force apk | Out-Null
$apk = "apk\ShieldRemote-$Version.apk"
Copy-Item app\build\outputs\apk\release\app-release.apk $apk -Force

git add gradle.properties
git diff --cached --quiet
if ($LASTEXITCODE -ne 0) { git commit -m "Versie $Version"; Assert-Ok "Committen" }
git push; Assert-Ok "Pushen"
# Grote uploads van gh bleven hier via HTTP/2 hangen; HTTP/1.1 werkt wel.
$env:GODEBUG = 'http2client=0'
gh release create "v$Version" $apk --title "Versie $Version" --notes $Notes --target (git rev-parse HEAD)
Assert-Ok "Publiceren"
