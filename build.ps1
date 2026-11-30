# Windows. Needs JDK 25 (JAVA_HOME) and Maven. Makes build\LurkText\LurkText.exe
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot
mvn -q -B clean package
if ($LASTEXITCODE -ne 0) { exit 1 }
if (Test-Path build) { Remove-Item -Recurse -Force build }
New-Item -ItemType Directory build\in | Out-Null
Copy-Item target\lurktext.jar, target\app\*.jar build\in
& "$env:JAVA_HOME\bin\jpackage" --type app-image --name LurkText --app-version 1.0.0 --vendor OguzCayir `
  --input build\in --main-jar lurktext.jar --main-class lurktext.Main `
  --add-modules "java.desktop,java.logging,java.xml,jdk.unsupported,java.management" `
  --java-options "-Xmx2g --enable-native-access=ALL-UNNAMED" --dest build
if ($LASTEXITCODE -ne 0) { exit 1 }
Remove-Item -Recurse -Force build\in
Write-Output "made build\LurkText\LurkText.exe"
