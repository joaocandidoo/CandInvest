# Sobe o CandInvest no terminal usando JDK 17 e Gradle disponiveis na maquina.
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

$localJdk17 = Join-Path $env:USERPROFILE ".gemini\antigravity\scratch\.android-toolchain\jdk17"
$localGradle = Join-Path $env:USERPROFILE ".gemini\antigravity\scratch\.android-toolchain\gradle-8.11.1\bin\gradle.bat"

if (-not $env:JAVA_HOME -and (Test-Path $localJdk17)) {
    $env:JAVA_HOME = $localJdk17
}
if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin"))) {
    $env:Path = "$(Join-Path $env:JAVA_HOME 'bin');$env:Path"
}

$gradleWrapper = Join-Path $PSScriptRoot "gradlew.bat"
$gradleCmd = if (Test-Path $gradleWrapper) {
    $gradleWrapper
} elseif (Get-Command gradle -ErrorAction SilentlyContinue) {
    "gradle"
} elseif ($env:GRADLE_HOME -and (Test-Path (Join-Path $env:GRADLE_HOME "bin\gradle.bat"))) {
    Join-Path $env:GRADLE_HOME "bin\gradle.bat"
} elseif (Test-Path $localGradle) {
    $localGradle
} else {
    throw "Gradle nao encontrado. Instale o Gradle 8+ ou defina GRADLE_HOME."
}

Write-Host "Iniciando CandInvest em http://localhost:8080 ..." -ForegroundColor Cyan
& $gradleCmd bootRun
