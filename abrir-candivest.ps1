# Launcher de 1 clique do CandInvest: sobe o servidor se precisar e abre o painel no navegador.
$ErrorActionPreference = "SilentlyContinue"

$projectDir = $PSScriptRoot
$jarPath = Join-Path $projectDir "build\libs\candivest-1.0.0.jar"
$localToolchainJava = Join-Path $env:USERPROFILE ".gemini\antigravity\scratch\.android-toolchain\jdk17\bin\java.exe"
$javaHomeJava = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME "bin\java.exe" } else { "" }

$javaExe = if ($javaHomeJava -and (Test-Path $javaHomeJava)) {
    $javaHomeJava
} elseif (Test-Path $localToolchainJava) {
    $localToolchainJava
} else {
    "java"
}
$url = "http://localhost:8080"

function Test-CandivestUp {
    try {
        $resp = Invoke-WebRequest -Uri "$url/api/portfolio" -UseBasicParsing -TimeoutSec 2
        return ($resp.StatusCode -eq 200)
    } catch {
        return $false
    }
}

if (-not (Test-CandivestUp)) {
    Start-Process -FilePath $javaExe -ArgumentList "-jar", "`"$jarPath`"" -WorkingDirectory $projectDir -WindowStyle Hidden
    for ($i = 0; $i -lt 30; $i++) {
        Start-Sleep -Milliseconds 500
        if (Test-CandivestUp) { break }
    }
}

Start-Process $url
