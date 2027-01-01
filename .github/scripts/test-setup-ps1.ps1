# Tests fuer setup.ps1 auf Linux, macOS und Windows.
# Prueft Syntax, Hilfe, Parameterpruefung und den Doctor-Check.
# Continue, damit stderr nativer Befehle (z. B. docker, setup.ps1) in Windows PowerShell 5.1
# keine NativeCommandError-Ausnahme ausloest.
$ErrorActionPreference = "Continue"

$rootDir = (Resolve-Path (Join-Path $PSScriptRoot "../..")).Path
$setup = Join-Path $rootDir "setup.ps1"
$mockScript = Join-Path $rootDir ".github/scripts/mock-jclaw.py"
$pwshPath = (Get-Process -Id $PID).Path

$script:failures = 0
$script:mockProc = $null
$script:mockReadyFile = $null
$script:python = $null

function Stop-Mock {
    if ($null -ne $script:mockProc) {
        try {
            if (-not $script:mockProc.HasExited) {
                $script:mockProc.Kill()
                $script:mockProc.WaitForExit(3000) | Out-Null
            }
        } catch {
            Write-Verbose "Mock-Prozess konnte nicht beendet werden; Fehler ignoriert."
        }
        $script:mockProc = $null
    }
    if ($null -ne $script:mockReadyFile) {
        Remove-Item -LiteralPath $script:mockReadyFile -Force -ErrorAction SilentlyContinue
        $script:mockReadyFile = $null
    }
}

function Invoke-Setup {
    param([string[]]$Arguments)
    $lines = & $pwshPath -NoProfile -File $setup @Arguments 2>&1
    $code = $LASTEXITCODE
    return @{ Output = ($lines | Out-String); Code = $code }
}

function Assert-Code {
    param([int]$Expected, [hashtable]$Result, [string]$Name)
    if ($Result.Code -eq $Expected) {
        Write-Host "PASS: $Name"
    } else {
        Write-Host "FAIL: $Name (Exit-Code $($Result.Code), erwartet $Expected)" -ForegroundColor Red
        Write-Host $Result.Output
        $script:failures++
    }
}

function Assert-Contains {
    param([string]$Needle, [hashtable]$Result, [string]$Name)
    if ($Result.Output.Contains($Needle)) {
        Write-Host "PASS: $Name"
    } else {
        Write-Host "FAIL: $Name (Ausgabe enthaelt nicht '$Needle')" -ForegroundColor Red
        Write-Host $Result.Output
        $script:failures++
    }
}

function Get-FreePort {
    $listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)
    $listener.Start()
    $port = $listener.LocalEndpoint.Port
    $listener.Stop()
    return $port
}

function Test-DockerReady {
    if ($null -eq (Get-Command docker -ErrorAction SilentlyContinue)) {
        return $false
    }
    & docker info *> $null
    return ($LASTEXITCODE -eq 0)
}

function Find-Python {
    foreach ($candidate in @("python3", "python")) {
        $cmd = Get-Command $candidate -ErrorAction SilentlyContinue
        if ($null -ne $cmd) {
            & $cmd.Source --version *> $null
            if ($LASTEXITCODE -eq 0) {
                return $cmd.Source
            }
        }
    }
    return $null
}

function Start-Mock {
    param([string[]]$MockArgs)
    Stop-Mock
    $readyFile = Join-Path ([System.IO.Path]::GetTempPath()) ("jclaw-mock-ready-" + [Guid]::NewGuid().ToString("N"))
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $script:python
    $psi.UseShellExecute = $false
    $allArgs = @($mockScript, "--port", "0", "--ready-file", $readyFile) + $MockArgs
    $psi.Arguments = (($allArgs | ForEach-Object { '"' + $_ + '"' }) -join " ")
    $script:mockProc = [System.Diagnostics.Process]::Start($psi)
    $script:mockReadyFile = $readyFile
    $deadline = (Get-Date).AddSeconds(10)
    while ((Get-Date) -lt $deadline) {
        if (Test-Path -LiteralPath $readyFile) {
            $portText = (Get-Content -Raw -Path $readyFile).Trim()
            if ($portText -match '^\d+$') {
                return [int]$portText
            }
        }
        if ($script:mockProc.HasExited) {
            break
        }
        Start-Sleep -Milliseconds 50
    }
    throw "Mock-Server ist nicht erreichbar."
}

# --- Syntax und Hilfe
$tokens = $null
$errors = $null
[System.Management.Automation.Language.Parser]::ParseFile($setup, [ref]$tokens, [ref]$errors) | Out-Null
if ($errors.Count -eq 0) {
    Write-Host "PASS: Syntax: setup.ps1 ohne Parserfehler"
} else {
    Write-Host "FAIL: Syntax: setup.ps1 hat Parserfehler" -ForegroundColor Red
    $errors | ForEach-Object { Write-Host $_ }
    $script:failures++
}

$result = Invoke-Setup -Arguments @("-Help")
Assert-Code 0 $result "Hilfe: Exit-Code 0"
Assert-Contains "-Doctor" $result "Hilfe nennt -Doctor"

# --- Parameterpruefung
$result = Invoke-Setup -Arguments @("-Port", "0")
Assert-Code 2 $result "Port 0 wird abgelehnt"
Assert-Contains "-Port muss eine Zahl zwischen 1 und 65535 sein." $result "Meldung fuer Port 0"

$result = Invoke-Setup -Arguments @("-Port", "70000")
Assert-Code 2 $result "Port 70000 wird abgelehnt"

$result = Invoke-Setup -Arguments @("-TimeoutSeconds", "0")
Assert-Code 2 $result "Timeout 0 wird abgelehnt"

$result = Invoke-Setup -Arguments @("-Name", "-x")
Assert-Code 2 $result "Ungueltiger Container-Name wird abgelehnt"

$result = Invoke-Setup -Arguments @("-Model", " ")
Assert-Code 2 $result "Leeres Modell wird abgelehnt"

# --- Doctor ohne Ollama: Port frei, Ollama nicht erreichbar
$freePort = Get-FreePort
$closedPort = Get-FreePort
while ($closedPort -eq $freePort) {
    $closedPort = Get-FreePort
}
$result = Invoke-Setup -Arguments @("-Doctor", "-Port", "$freePort", "-OllamaUrl", "http://127.0.0.1:$closedPort")
Assert-Code 1 $result "Doctor ohne Ollama: Exit-Code 1"
Assert-Contains "Port ${freePort}: frei." $result "Doctor meldet freien Port"
Assert-Contains "[FAIL] Ollama: nicht erreichbar unter http://127.0.0.1:$closedPort." $result "Doctor meldet fehlendes Ollama"
Assert-Contains "[WARN] Modell qwen3:8b: nicht pruefbar" $result "Doctor meldet nicht pruefbares Modell"
Assert-Contains "[WARN] Auth: nicht pruefbar" $result "Doctor meldet nicht pruefbare Auth"

# --- Doctor mit Mock-Server
$script:python = Find-Python
if ($null -eq $script:python) {
    Write-Host "SKIP: Python nicht gefunden; Doctor-Tests mit Mock-Server uebersprungen."
} else {
    try {
        $mockPort = Start-Mock -MockArgs @("--auth", "off", "--ready", "down")
        $result = Invoke-Setup -Arguments @("-Doctor", "-Port", "$mockPort", "-OllamaUrl", "http://127.0.0.1:$mockPort")
        Assert-Code 1 $result "Doctor mit Mock (Auth aus, Readiness DOWN): Exit-Code 1"
        Assert-Contains "Port ${mockPort}: JClaw antwortet (Health UP)." $result "Doctor erkennt laufendes JClaw"
        Assert-Contains "[OK]   Modell qwen3:8b: in Ollama vorhanden." $result "Doctor findet Modell"
        Assert-Contains "[WARN] Auth: aus (API ohne Token erreichbar)." $result "Doctor meldet Auth aus"
        Assert-Contains "[FAIL] JClaw Readiness: DOWN" $result "Doctor meldet Readiness DOWN"
        Assert-Contains "Der Container erreicht Ollama oder das Modell nicht." $result "Doctor nennt Readiness-Ursache"
        Assert-Contains "http://host.docker.internal:$mockPort" $result "Doctor nennt Container-Ollama-URL"
        Assert-Contains "OLLAMA_HOST=0.0.0.0:11434" $result "Doctor nennt Linux-Bindung"
    } finally {
        Stop-Mock
    }

    try {
        $mockPort = Start-Mock -MockArgs @("--auth", "on", "--ready", "up")
        $result = Invoke-Setup -Arguments @("-Doctor", "-Port", "$mockPort", "-OllamaUrl", "http://127.0.0.1:$mockPort")
        if (Test-DockerReady) {
            Assert-Code 0 $result "Doctor mit Mock (alles OK): Exit-Code 0"
            Assert-Contains "Ergebnis: alle Pruefungen bestanden." $result "Doctor meldet alle Pruefungen bestanden"
        } else {
            Assert-Code 1 $result "Doctor mit Mock ohne Docker: Exit-Code 1"
        }
        Assert-Contains "[OK]   Auth: aktiv (ohne Token HTTP 401)." $result "Doctor meldet Auth aktiv"
        Assert-Contains "[OK]   JClaw Readiness: UP (Datenbank und Modell erreichbar)." $result "Doctor meldet Readiness UP"
    } finally {
        Stop-Mock
    }

    try {
        $mockPort = Start-Mock -MockArgs @("--auth", "on", "--ready", "up", "--models", "llama3.1")
        $result = Invoke-Setup -Arguments @("-Doctor", "-Port", "$mockPort", "-OllamaUrl", "http://127.0.0.1:$mockPort", "-Model", "doesnotexist")
        Assert-Code 1 $result "Doctor mit fehlendem Modell: Exit-Code 1"
        Assert-Contains "[FAIL] Modell doesnotexist: fehlt in Ollama." $result "Doctor meldet fehlendes Modell"
        Assert-Contains "ollama pull doesnotexist" $result "Doctor nennt ollama pull"
    } finally {
        Stop-Mock
    }
}

# --- Setup mit Docker-Attrappe: Container-Argumente pruefen
function New-FakeDocker {
    param([string]$Dir, [string]$LogPath)
    if ($env:OS -eq "Windows_NT") {
        $content = @"
@echo off
echo %* >>"$LogPath"
if "%1"=="info" exit /b 0
if "%1"=="pull" exit /b 0
if "%1"=="run" exit /b 0
if "%1"=="rm" exit /b 0
if "%1"=="logs" exit /b 0
if "%1"=="container" if "%2"=="inspect" if "%3"=="-f" echo true
if "%1"=="container" if "%2"=="inspect" if "%3"=="-f" exit /b 0
exit /b 1
"@
        Set-Content -Path (Join-Path $Dir "docker.cmd") -Value $content -Encoding ASCII
    } else {
        $content = @'
#!/usr/bin/env bash
echo "$*" >> "@LOG@"
case "$1" in
    info|pull|run|rm|logs) exit 0 ;;
    container)
        if [ "$2" = "inspect" ] && [ "$3" = "-f" ]; then
            echo true
            exit 0
        fi
        exit 1 ;;
    *) exit 1 ;;
esac
'@
        $file = Join-Path $Dir "docker"
        Set-Content -Path $file -Value ($content.Replace("@LOG@", $LogPath)) -Encoding UTF8
        & chmod +x $file
    }
}

$fakeDir = Join-Path ([System.IO.Path]::GetTempPath()) ("jclaw-fake-docker-" + [Guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Path $fakeDir | Out-Null
$dummyLog = Join-Path $fakeDir "docker.log"
New-FakeDocker -Dir $fakeDir -LogPath $dummyLog
$oldPath = $env:PATH
$oldLog = $env:DOCKER_LOG
try {
    $env:PATH = $fakeDir + [System.IO.Path]::PathSeparator + $oldPath
    $env:DOCKER_LOG = $dummyLog
    $fakePort = Get-FreePort
    $result = Invoke-Setup -Arguments @("-Port", "$fakePort", "-Name", "jclaw-fake-test", "-Volume", "jclaw-fake-vol", "-TimeoutSeconds", "1")
    $log = if (Test-Path $dummyLog) { Get-Content -Raw -Path $dummyLog } else { "" }
    if ($log.Contains("-e SPRING_AI_OLLAMA_BASE_URL=http://host.docker.internal:11434")) {
        Write-Host "PASS: Setup setzt Container-Ollama-URL fuer Loopback"
    } else {
        Write-Host "FAIL: Setup setzt Container-Ollama-URL fuer Loopback" -ForegroundColor Red
        Write-Host $log
        $script:failures++
    }
    if ($log.Contains("--add-host host.docker.internal:host-gateway")) {
        Write-Host "PASS: Setup setzt host-gateway fuer Loopback"
    } else {
        Write-Host "FAIL: Setup setzt host-gateway fuer Loopback" -ForegroundColor Red
        Write-Host $log
        $script:failures++
    }
    Set-Content -Path $dummyLog -Value "" -Encoding ASCII
    $result = Invoke-Setup -Arguments @("-Port", "$fakePort", "-Name", "jclaw-fake-test", "-Volume", "jclaw-fake-vol", "-TimeoutSeconds", "1", "-OllamaUrl", "http://10.1.2.3:11434")
    $log = Get-Content -Raw -Path $dummyLog
    if ($log.Contains("-e SPRING_AI_OLLAMA_BASE_URL=http://10.1.2.3:11434")) {
        Write-Host "PASS: Setup reicht andere Ollama-URL unveraendert durch"
    } else {
        Write-Host "FAIL: Setup reicht andere Ollama-URL unveraendert durch" -ForegroundColor Red
        Write-Host $log
        $script:failures++
    }
    if (-not $log.Contains("--add-host")) {
        Write-Host "PASS: Setup setzt kein --add-host fuer andere Ollama-URL"
    } else {
        Write-Host "FAIL: Setup setzt kein --add-host fuer andere Ollama-URL" -ForegroundColor Red
        Write-Host $log
        $script:failures++
    }
} finally {
    $env:PATH = $oldPath
    if ($null -eq $oldLog) {
        Remove-Item Env:DOCKER_LOG -ErrorAction SilentlyContinue
    } else {
        $env:DOCKER_LOG = $oldLog
    }
    Remove-Item -Recurse -Force $fakeDir -ErrorAction SilentlyContinue
}

Write-Host ""
if ($script:failures -gt 0) {
    Write-Host "$($script:failures) Test(s) fehlgeschlagen."
    exit 1
}
Write-Host "Alle Tests bestanden."
exit 0
