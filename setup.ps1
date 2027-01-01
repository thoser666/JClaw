param(
    [string]$Version = "0.1.0-rc.1",
    [int]$Port = 8080,
    [string]$Name = "jclaw",
    [string]$Volume = "jclaw-data",
    [int]$TimeoutSeconds = 90,
    [string]$OllamaUrl = "http://127.0.0.1:11434",
    [string]$Model = "qwen3:8b",
    [switch]$Doctor,
    [switch]$Help
)

function Show-Usage {
    Write-Host @"
Startet JClaw aus dem Release-Image.

Verwendung: .\setup.ps1 [Optionen]

Optionen:
  -Version VERSION       Image-Tag (Standard: 0.1.0-rc.1)
  -Port PORT             Lokaler HTTP-Port (Standard: 8080)
  -Name NAME             Container-Name (Standard: jclaw)
  -Volume NAME           Docker-Volume fuer /app/data (Standard: jclaw-data)
  -TimeoutSeconds N      Wartezeit auf den Health-Endpunkt (Standard: 90)
  -Doctor                Umgebung pruefen: Docker, Port, Ollama, Modell und Auth
  -OllamaUrl URL         Ollama-URL fuer -Doctor und Container (Standard: http://127.0.0.1:11434)
  -Model MODEL           Modellname fuer -Doctor (Standard: qwen3:8b)
  -Help                  Diese Hilfe anzeigen

Hinweis: Ollama-URLs mit localhost, 127.0.0.1 oder [::1] werden fuer den Container
als http://host.docker.internal:<Port> gesetzt (mit --add-host host.docker.internal:host-gateway).
"@
}

function Write-ErrorLine([string]$Message) {
    [Console]::Error.WriteLine("Fehler: $Message")
}

function Exit-WithError([string]$Message, [int]$Code = 1) {
    Write-ErrorLine $Message
    exit $Code
}

function Get-HttpBody([string]$Url) {
    try {
        return (Invoke-WebRequest -Uri $Url -TimeoutSec 3 -UseBasicParsing -ErrorAction Stop).Content
    } catch {
        return $null
    }
}

function Get-HttpBodyAny([string]$Url) {
    try {
        return (Invoke-WebRequest -Uri $Url -TimeoutSec 3 -UseBasicParsing -ErrorAction Stop).Content
    } catch {
        if ($null -ne $_.ErrorDetails -and -not [string]::IsNullOrEmpty($_.ErrorDetails.Message)) {
            return $_.ErrorDetails.Message
        }
        $response = $_.Exception.Response
        if ($response -is [System.Net.HttpWebResponse]) {
            try {
                $reader = New-Object System.IO.StreamReader($response.GetResponseStream())
                $body = $reader.ReadToEnd()
                $reader.Close()
                return $body
            } catch {
                return $null
            }
        }
        return $null
    }
}

function Get-HttpStatus([string]$Url) {
    try {
        return [int](Invoke-WebRequest -Uri $Url -TimeoutSec 3 -UseBasicParsing -ErrorAction Stop).StatusCode
    } catch {
        if ($null -ne $_.Exception.Response) {
            return [int]$_.Exception.Response.StatusCode
        }
        return 0
    }
}

function Test-PortInUse([int]$Port) {
    $client = New-Object System.Net.Sockets.TcpClient
    try {
        $task = $client.ConnectAsync("127.0.0.1", $Port)
        $null = $task.Wait(500)
        return $client.Connected
    } catch {
        return $false
    } finally {
        $client.Close()
    }
}

function Write-Check([string]$Level, [string]$Message) {
    Write-Host ("[{0}]{1}{2}" -f $Level, (" " * (5 - $Level.Length)), $Message)
}

function Write-Hint([string]$Message) {
    Write-Host "       Hinweis: $Message"
}

# Der Container erreicht Host-Loopback nicht; dort gilt host.docker.internal.
function Convert-ToContainerOllamaUrl([string]$Url) {
    return ($Url -replace '^http://(localhost|127\.0\.0\.1|\[::1\])(?=[:/]|$)', 'http://host.docker.internal')
}

function Show-Doctor {
    $failures = 0
    $baseUrl = "http://127.0.0.1:$Port"
    $jclawRunning = $false

    Write-Host "JClaw Doctor (Port $Port, Ollama $OllamaUrl, Container-Ollama $containerOllamaUrl, Modell $Model)"
    Write-Host ""

    if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
        Write-Check "FAIL" "Docker: nicht installiert oder nicht im PATH."
        Write-Hint "Docker installieren und den Daemon starten."
        $failures++
    } else {
        & docker info *> $null
        if ($LASTEXITCODE -eq 0) {
            Write-Check "OK" "Docker: Daemon erreichbar."
        } else {
            Write-Check "FAIL" "Docker: Daemon nicht erreichbar."
            Write-Hint "Docker Desktop oder den Docker-Dienst starten."
            $failures++
        }
    }

    $healthBody = Get-HttpBody "$baseUrl/api/v1/gateway/health"
    if ($null -ne $healthBody -and $healthBody -match '"status"\s*:\s*"UP"') {
        $jclawRunning = $true
        Write-Check "OK" "Port ${Port}: JClaw antwortet (Health UP)."
    } elseif (Test-PortInUse $Port) {
        Write-Check "FAIL" "Port ${Port}: belegt, dort antwortet kein bereites JClaw."
        Write-Hint "Anderen Port waehlen, z. B. -Port 8081."
        $failures++
    } else {
        Write-Check "OK" "Port ${Port}: frei."
    }

    $tags = Get-HttpBody "$OllamaUrl/api/tags"
    if ($null -ne $tags) {
        Write-Check "OK" "Ollama: erreichbar unter $OllamaUrl."
        if ($tags.Contains('"' + $Model + '"') -or $tags.Contains('"' + $Model + ':latest"')) {
            Write-Check "OK" "Modell ${Model}: in Ollama vorhanden."
        } else {
            Write-Check "FAIL" "Modell ${Model}: fehlt in Ollama."
            Write-Hint "Laden mit: ollama pull $Model"
            $failures++
        }
    } else {
        Write-Check "FAIL" "Ollama: nicht erreichbar unter $OllamaUrl."
        Write-Hint "Ollama starten oder andere URL setzen: -OllamaUrl URL."
        Write-Check "WARN" "Modell ${Model}: nicht pruefbar, weil Ollama nicht erreichbar ist."
        $failures++
    }

    if ($jclawRunning) {
        $authCode = Get-HttpStatus "$baseUrl/api/v1/auth/tokens"
        if ($authCode -eq 401 -or $authCode -eq 403) {
            Write-Check "OK" "Auth: aktiv (ohne Token HTTP $authCode)."
        } elseif ($authCode -eq 200) {
            Write-Check "WARN" "Auth: aus (API ohne Token erreichbar)."
            Write-Hint "Fuer Produktion jclaw.auth.enabled=true setzen, z. B. Container-Variable JCLAW_AUTH_ENABLED=true."
        } else {
            Write-Check "WARN" "Auth: nicht erkannt (HTTP $authCode auf /api/v1/auth/tokens)."
        }
    } else {
        Write-Check "WARN" "Auth: nicht pruefbar, weil JClaw auf Port $Port nicht antwortet."
        Write-Hint "Standard ist aus (jclaw.auth.enabled=false); fuer Produktion jclaw.auth.enabled=true setzen."
    }

    if ($jclawRunning) {
        $readyCode = Get-HttpStatus "$baseUrl/api/v1/gateway/ready"
        if ($readyCode -eq 200) {
            Write-Check "OK" "JClaw Readiness: UP (Datenbank und Modell erreichbar)."
        } else {
            Write-Check "FAIL" "JClaw Readiness: DOWN (HTTP $readyCode; Datenbank oder Modell nicht erreichbar)."
            $readyBody = Get-HttpBodyAny "$baseUrl/api/v1/gateway/ready"
            if ($null -ne $readyBody -and $readyBody -match '"model"\s*:\s*\{[^}]*"status"\s*:\s*"DOWN"') {
                Write-Hint "Der Container erreicht Ollama oder das Modell nicht. Der Container nutzt $containerOllamaUrl; der Doctor prueft den Host unter $OllamaUrl."
                if ($containerOllamaUrl -match '^http://host\.docker\.internal([:/]|$)') {
                    Write-Hint "Auf Linux muss Ollama aus dem Container erreichbar sein: OLLAMA_HOST=0.0.0.0:11434 setzen und Ollama neu starten. Unter Docker Desktop reicht die Standardbindung."
                }
                Write-Hint "Laeuft der Container noch ohne SPRING_AI_OLLAMA_BASE_URL, mit .\setup.ps1 neu starten. Angaben unter $baseUrl/api/v1/gateway/ready."
            } elseif ($null -ne $readyBody -and $readyBody -match '"database"\s*:\s*\{[^}]*"status"\s*:\s*"DOWN"') {
                Write-Hint "Der Container erreicht die Datenbank nicht; Angaben unter $baseUrl/api/v1/gateway/ready."
            } else {
                Write-Hint "Details unter $baseUrl/api/v1/gateway/ready."
            }
            $failures++
        }
    }

    Write-Host ""
    if ($failures -gt 0) {
        Write-Host "Ergebnis: $failures Pruefung(en) fehlgeschlagen."
        exit 1
    }
    Write-Host "Ergebnis: alle Pruefungen bestanden."
    exit 0
}

if ($Help) {
    Show-Usage
    exit 0
}

if ($Port -lt 1 -or $Port -gt 65535) {
    Exit-WithError "-Port muss eine Zahl zwischen 1 und 65535 sein." 2
}
if ($TimeoutSeconds -lt 1) {
    Exit-WithError "-TimeoutSeconds muss eine positive Zahl sein." 2
}
if ([string]::IsNullOrWhiteSpace($Version) -or
    [string]::IsNullOrWhiteSpace($Name) -or
    [string]::IsNullOrWhiteSpace($Volume)) {
    Exit-WithError "Version, Container-Name und Volume duerfen nicht leer sein." 2
}
if ([string]::IsNullOrWhiteSpace($OllamaUrl) -or [string]::IsNullOrWhiteSpace($Model)) {
    Exit-WithError "Ollama-URL und Modell duerfen nicht leer sein." 2
}
if ($Name -notmatch '^[a-zA-Z0-9][a-zA-Z0-9_.-]*$') {
    Exit-WithError "-Name enthaelt ungueltige Zeichen." 2
}
if ($Volume -notmatch '^[a-zA-Z0-9][a-zA-Z0-9_.-]*$') {
    Exit-WithError "-Volume enthaelt ungueltige Zeichen." 2
}

$containerOllamaUrl = Convert-ToContainerOllamaUrl $OllamaUrl

if ($Doctor) {
    Show-Doctor
}

if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    Exit-WithError "Docker ist nicht installiert oder nicht im PATH."
}

& docker info *> $null
if ($LASTEXITCODE -ne 0) {
    Exit-WithError "Der Docker-Daemon ist nicht erreichbar. Docker Desktop oder den Docker-Dienst starten."
}

$image = "ghcr.io/thoser666/jclaw:$Version"
$healthUrl = "http://127.0.0.1:$Port/api/v1/gateway/health"

Write-Host "Lade Image $image ..."
& docker pull $image
if ($LASTEXITCODE -ne 0) {
    Exit-WithError "Image $image konnte nicht geladen werden."
}

& docker container inspect $Name *> $null
if ($LASTEXITCODE -eq 0) {
    Write-Host "Entferne vorhandenen Container $Name ..."
    & docker rm -f $Name *> $null
    if ($LASTEXITCODE -ne 0) {
        Exit-WithError "Vorhandener Container $Name konnte nicht entfernt werden."
    }
}

Write-Host "Starte Container $Name auf http://127.0.0.1:$Port (Ollama im Container: $containerOllamaUrl) ..."
$runArgs = @(
    "run", "-d",
    "--name", $Name,
    "--restart", "unless-stopped"
)
if ($containerOllamaUrl -match '^http://host\.docker\.internal([:/]|$)') {
    $runArgs += @("--add-host", "host.docker.internal:host-gateway")
}
$runArgs += @(
    "-e", "SPRING_AI_OLLAMA_BASE_URL=$containerOllamaUrl",
    "-p", "127.0.0.1:${Port}:8080",
    "-v", "${Volume}:/app/data",
    $image
)
& docker @runArgs | Out-Null
if ($LASTEXITCODE -ne 0) {
    Exit-WithError "Container $Name konnte nicht gestartet werden."
}

function Remove-FailedContainer {
    & docker rm -f $Name *> $null
    [Console]::Error.WriteLine("Container $Name wurde entfernt; das Daten-Volume $Volume bleibt erhalten.")
}

Write-Host "Warte auf $healthUrl ..."
$deadline = (Get-Date).AddSeconds($TimeoutSeconds)
$health = $null
while ((Get-Date) -lt $deadline) {
    $running = (& docker container inspect -f "{{.State.Running}}" $Name 2>$null | Out-String).Trim()
    if ($LASTEXITCODE -ne 0 -or $running -ne "true") {
        Write-ErrorLine "Container $Name ist beendet."
        Write-Host "--- Container-Logs ---"
        & docker logs --tail 80 $Name
        Remove-FailedContainer
        exit 1
    }

    $response = Get-HttpBody $healthUrl
    if ($null -ne $response -and $response -match '"status"\s*:\s*"UP"') {
        $health = $response
        break
    }

    Start-Sleep -Seconds 1
}

if ($null -ne $health) {
    Write-Host "JClaw ist bereit: http://127.0.0.1:$Port"
    Write-Host "Health: $($health.Trim())"
    Write-Host "Container: $Name (Image: $image)"
    Write-Host "Ollama (Container): $containerOllamaUrl"
    Write-Host "Daten-Volume: $Volume (/app/data)"
    Write-Host "Stoppen: docker stop $Name; docker rm $Name"
    exit 0
}

Write-ErrorLine "Der Health-Endpunkt hat nicht innerhalb von $TimeoutSeconds Sekunden geantwortet."
Write-Host "--- Container-Logs ---"
& docker logs --tail 80 $Name
Remove-FailedContainer
exit 1
