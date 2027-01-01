# Launcher de 1 clique do CandInvest: sobe o servidor se precisar e abre o painel no navegador.
$ErrorActionPreference = "SilentlyContinue"

$projectDir = Split-Path -Parent $PSScriptRoot
$jarPath = Join-Path $projectDir "build\libs\candivest-1.0.0.jar"
$javaHomeJava = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME "bin\java.exe" } else { "" }

function Find-Jdk21Exe {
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
            if ($match) { return (Join-Path $match.FullName "bin\java.exe") }
        }
    }
    return $null
}

$detectedJdk21Java = Find-Jdk21Exe
$javaExe = if ($javaHomeJava -and (Test-Path $javaHomeJava)) {
    $javaHomeJava
} elseif ($detectedJdk21Java) {
    $detectedJdk21Java
} else {
    "java"
}
$url = "http://localhost:8080"

function Test-CandivestUp {
    try {
        $resp = Invoke-WebRequest -Uri "$url/api/auth/me" -UseBasicParsing -TimeoutSec 2
        return ($resp.StatusCode -eq 200)
    } catch {
        return $false
    }
}

if (-not (Test-CandivestUp)) {
    if (Test-Path $jarPath) {
        Start-Process -FilePath $javaExe -ArgumentList "-jar", "`"$jarPath`"" -WorkingDirectory $projectDir -WindowStyle Hidden
    } else {
        $gradleWrapper = Join-Path $projectDir "gradlew.bat"
        Start-Process -FilePath $gradleWrapper -ArgumentList "bootRun" -WorkingDirectory $projectDir -WindowStyle Hidden
    }
    for ($i = 0; $i -lt 30; $i++) {
        Start-Sleep -Milliseconds 500
        if (Test-CandivestUp) { break }
    }
}

Start-Process $url
