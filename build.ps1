# Windows. Needs JDK 25 (JAVA_HOME) and Maven. Makes build\PageVerso\PageVerso.exe
# build.ps1 msi    also makes the installer, needs WiX
param([string]$what = "")
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot
[xml]$pom = Get-Content pom.xml
$version = $pom.project.version
mvn -q -B clean package
if ($LASTEXITCODE -ne 0) { exit 1 }
if (Test-Path build) { Remove-Item -Recurse -Force build }
New-Item -ItemType Directory build\in | Out-Null
Copy-Item target\pageverso.jar, target\app\*.jar, THIRD-PARTY.txt, LICENSE build\in
& "$env:JAVA_HOME\bin\jpackage" --type app-image --name PageVerso --app-version $version --vendor OguzCayir `
  --icon scripts\icon.ico --input build\in --main-jar pageverso.jar --main-class pageverso.Main `
  --add-modules "java.desktop,java.logging,java.xml,jdk.unsupported,java.management" `
  --java-options "-Xmx2g --enable-native-access=ALL-UNNAMED" --dest build
if ($LASTEXITCODE -ne 0) { exit 1 }
Remove-Item -Recurse -Force build\in
Write-Output "made build\PageVerso\PageVerso.exe"
if ($what -eq "msi") {
  & "$env:JAVA_HOME\bin\jpackage" --type msi --app-image build\PageVerso --name PageVerso --app-version $version --vendor OguzCayir `
    --win-per-user-install --win-menu --win-shortcut --win-dir-chooser --win-upgrade-uuid 6f0c5a0e-6f5e-4d0e-9d3c-0b7a5f0c9b51 --dest build
  if ($LASTEXITCODE -ne 0) { exit 1 }
  Move-Item build\PageVerso-$version.msi build\PageVerso-windows.msi
  Write-Output "made build\PageVerso-windows.msi"
}
