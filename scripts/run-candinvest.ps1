# Sobe o CandInvest no terminal usando JDK 21 e Gradle Wrapper (gradlew.bat).
$ErrorActionPreference = "Stop"

$projectDir = Split-Path -Parent $PSScriptRoot
Set-Location $projectDir

$localGradle = Join-Path $env:USERPROFILE ".gemini\antigravity\scratch\.android-toolchain\gradle-8.11.1\bin\gradle.bat"

function Find-Jdk21 {
    $searchDirs = @(
        @{ Path = "C:\Program Files\Java"; Filter = "jdk-21*" },
        @{ Path = "C:\Program Files\Eclipse Adoptium"; Filter = "jdk-21*" },
        @{ Path = (Join-Path $env:USERPROFILE ".jdks"); Filter = "*21*" }
    )
    foreach ($dir in $searchDirs) {
        if (Test-Path $dir.Path) {
            $match = Get-ChildItem $dir.Path -Directory -Filter $dir.Filter -ErrorAction SilentlyContinue |
                Sort-Object Name -Descending |
                Where-Object { Test-Path (Join-Path $_.FullName "bin\java.exe") } |
                Select-Object -First 1
            if ($match) { return $match.FullName }
        }
    }
    return $null
}

if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME "bin\java.exe"))) {
    $detectedJdk21 = Find-Jdk21
    if ($detectedJdk21) {
        $env:JAVA_HOME = $detectedJdk21
    }
}
if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin"))) {
    $env:Path = "$(Join-Path $env:JAVA_HOME 'bin');$env:Path"
}

$gradleWrapper = Join-Path $projectDir "gradlew.bat"
$gradleCmd = if (Test-Path $gradleWrapper) {
    $gradleWrapper
} elseif (Get-Command gradle -ErrorAction SilentlyContinue) {
    "gradle"
} elseif ($env:GRADLE_HOME -and (Test-Path (Join-Path $env:GRADLE_HOME "bin\gradle.bat"))) {
    Join-Path $env:GRADLE_HOME "bin\gradle.bat"
} elseif (Test-Path $localGradle) {
    $localGradle
} else {
    throw "Gradle Wrapper (gradlew.bat) e Gradle nao encontrados."
}

Write-Host "Iniciando CandInvest em http://localhost:8080 ..." -ForegroundColor Cyan
& $gradleCmd bootRun
