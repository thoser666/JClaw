# JClaw

[![CodeQL](https://github.com/thoser666/JClaw/actions/workflows/codeql.yml/badge.svg)](https://github.com/thoser666/JClaw/actions/workflows/codeql.yml)
[![Docker-Image](https://github.com/thoser666/JClaw/actions/workflows/docker-image.yml/badge.svg)](https://github.com/thoser666/JClaw/actions/workflows/docker-image.yml)
[![License: Apache 2.0](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)
![Java](https://img.shields.io/badge/Java-25-orange)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.2-6DB33F)
![Spring AI](https://img.shields.io/badge/Spring%20AI-2.0.1-6DB33F)

**Autonomer Software-Agent in Java — der Port von OpenClaw auf Spring Boot.**

JClaw arbeitet Aufgaben eigenständig ab: Es plant, ruft Werkzeuge auf, liest deren Ergebnisse und iteriert, bis eine belastbare Antwort vorliegt. Der Gesprächsverlauf bleibt über Sessions, Neustarts und Kontext-Kompression hinweg erhalten. Das Modell läuft standardmäßig **lokal über Ollama** — keine Cloud, keine Daten außer Haus; mit `jclaw.ai.provider=openai` lässt sich stattdessen jeder OpenAI-kompatible Endpunkt anbinden.

Aufgebaut ist die Anwendung strikt **hexagonal** (Ports and Adapters): Die Kern-Domainlogik kennt weder HTTP noch Datenbank noch Modell-Provider, sämtliche Infrastruktur hängt an austauschbaren Adaptern. Ziel ist die **100 %-Parität mit OpenClaw** — Feature für Feature, nachvollziehbar in der [Paritäts-Roadmap](docs/parity-roadmap.md).

## Auf einen Blick

| Bereich | Umfang |
|---|---|
| **Agent** | Tool-Loop mit Iterationslimit, Tool-Policies (Allow/Deny), Sub-Agenten über `spawn_agent` |
| **Werkzeuge** | Datei (`readFile`, `listDirectory`, `writeFile`, `glob`, `grep`, `apply_patch`), Shell, Web, MCP-Server, Rechner, Datum |
| **Gedächtnis** | Sessions in H2, LLM-Kompression langer Kontexte, Open Memory Vault als Markdown |
| **Erweiterbar** | Skills im AgentSkills-Format, Skill-Workshop, Plugins (OpenClaw, Claude, Codex, Cursor) |
| **Kanäle** | 13 Adapter: Telegram, Slack, Discord, WhatsApp, E-Mail, IRC, Mattermost, Google Chat, Feishu, Synology Chat, X, ClickClack, Buzz (Nostr) |
| **Steuerung** | Control-UI ohne Build-Schritt, 125 REST-Endpoints, Browser-Relais, Computer Use, Talk |
| **Sicherheit** | Deny-by-Default für alle mächtigen Features, API-Token-Auth, Start-Gate plus Audit-Log für Fernsteuerung |
| **Qualität** | über 1620 Tests, Konformitätstest auf die API-Oberfläche, CI bei jedem Push und Pull Request |

## Schnellstart

Voraussetzungen: **JDK 25**, Maven (oder der mitgelieferte `./mvnw`) und ein laufendes [Ollama](https://ollama.com) mit dem gewünschten Modell:

```bash
ollama pull qwen3:8b
```

Starten:

```bash
./mvnw spring-boot:run
```

Die Anwendung lauscht auf `http://localhost:8080` und liefert dort direkt die Control-UI aus. Die Datenbank (`./data/jclaw.mv.db`) legt sie beim ersten Start selbst an.

Erste Anfrage:

```bash
curl -X POST http://localhost:8080/api/v1/tasks \
  -H "Content-Type: application/json" \
  -d '{"prompt":"Berechne (12+4)*2/8"}'
```

### Docker

Das Multi-Stage-`Dockerfile` (JDK 25 zum Bauen, schlankes JRE-25-Image zur Laufzeit) erzeugt das Image selbstständig:

```bash
docker build -t jclaw .
docker run --rm -p 8080:8080 jclaw
```

* Das JAR wird **versionsagnostisch** über ein Wildcard kopiert (`target/jclaw-*.jar`) — ein Versionsbump in `pom.xml` bricht den Docker-Build daher nicht.
* Über GitHub Actions (`docker-image.yml`) wird das Image bei jedem Push auf `master`/`develop` (und für `v*`-Tags) gebaut und nach `ghcr.io/<owner>/jclaw` gepusht. Lokal geprüft wird das von `DockerfileTest`.

### Setup-Skript

Für einen Start aus dem Release-Image gibt es zwei Startdateien. Sie brauchen Docker mit laufendem Daemon; `setup.sh` braucht zusätzlich `curl` oder `wget`.

**Linux/macOS:**

```bash
./setup.sh
```

**Windows (PowerShell):**

```powershell
.\setup.ps1
```

Die Skripte laden `ghcr.io/thoser666/jclaw:0.1.0` (im Release die Version des Tags), entfernen einen vorhandenen Container `jclaw` (das Daten-Volume `jclaw-data` bleibt erhalten), starten den Container auf `127.0.0.1:8080` und warten auf `GET /api/v1/gateway/health` mit Status `UP`. Schlägt der Start fehl, zeigen sie die Container-Logs und entfernen den Container. Für Ollama setzen sie im Container `SPRING_AI_OLLAMA_BASE_URL`: Eine Loopback-Adresse (`localhost`, `127.0.0.1` oder `[::1]`) wird zu `http://host.docker.internal:<Port>`; dazu kommt `--add-host host.docker.internal:host-gateway`. Andere URLs gehen unverändert an den Container. Auf Linux muss Ollama aus dem Container erreichbar sein (z. B. `OLLAMA_HOST=0.0.0.0:11434` setzen und Ollama neu starten); unter Docker Desktop reicht die Standardbindung.

Optionen: `--version`/`-Version`, `--port`/`-Port`, `--name`/`-Name`, `--volume`/`-Volume`, `--timeout`/`-TimeoutSeconds`; Hilfe mit `./setup.sh --help` oder `.\setup.ps1 -Help`. Beispiel: `./setup.sh --version 0.1.0`.

Der Doctor-Check prüft vor dem Start oder bei Problemen Docker, Port, Ollama, Modell und Auth und gibt Hinweise mit `[OK]`, `[WARN]` und `[FAIL]`. Er endet mit Exit-Code 1, wenn eine Prüfung fehlschlägt:

```bash
./setup.sh --doctor
```

```powershell
.\setup.ps1 -Doctor
```

Ollama-URL und Modell setzt man mit `--ollama-url`/`-OllamaUrl` und `--model`/`-Model` (Standard: `http://127.0.0.1:11434` und `qwen3:8b`); in `setup.sh` gehen auch `JCLAW_OLLAMA_URL` und `JCLAW_MODEL`. Die Ollama-URL gilt für den Doctor (Sicht des Hosts) und für den Container (umgeschriebene URL, siehe oben), das Modell nur für den Doctor. Läuft JClaw auf dem Port, prüft der Doctor auch Auth und Readiness. Bei Readiness DOWN wegen des Modells nennt er die Container-Ollama-URL und den Neustart mit den Setup-Skripten; bei einer Loopback-URL zusätzlich den Hinweis auf die Linux-Bindung.

### Offizielle Release-Assets

Jedes GitHub-Release (Tag `vX.Y.Z`) enthält vier Assets:

| Asset | Inhalt |
|---|---|
| `jclaw-X.Y.Z.jar` | ausführbares Boot-Jar |
| `setup.sh` | Setup-Skript für Linux/macOS |
| `setup.ps1` | Setup-Skript für Windows |
| `SHA256SUMS` | SHA-256-Prüfsummen für `setup.sh` und `setup.ps1` |

Die Setup-Skripte im Release haben die Tag-Version fest als Standard-Image-Tag (z. B. `0.1.0`). Im Repository ist `0.1.0` der Standard. Mit `--version`/`-Version` lässt sich ein anderer Tag wählen.

Prüfsummen im Download-Ordner prüfen:

```bash
sha256sum -c SHA256SUMS        # Linux
shasum -a 256 -c SHA256SUMS    # macOS
```

```powershell
Get-FileHash .\setup.sh, .\setup.ps1 -Algorithm SHA256
Get-Content .\SHA256SUMS
```

Der SHA-256-Wert von `Get-FileHash` muss mit dem Eintrag in `SHA256SUMS` übereinstimmen.

**Windows-Execution-Policy:** Windows blockiert heruntergeladene PowerShell-Skripte standardmäßig. Falls Windows die Datei markiert hat, zuerst entsperren und das Skript nur für diesen Aufruf mit `Bypass` starten:

```powershell
Unblock-File .\setup.ps1
powershell -ExecutionPolicy Bypass -File .\setup.ps1
```

Alternativ die Policy für den eigenen Benutzer dauerhaft auf `RemoteSigned` setzen:

```powershell
Set-ExecutionPolicy -Scope CurrentUser RemoteSigned
```

## Dokumentation

| Dokument | Inhalt |
|---|---|
| [Paritäts-Roadmap](docs/parity-roadmap.md) | Weg zu 100 % OpenClaw-Parität, Themenschwerpunkte, Definition of Done |
| [OpenClaw-Kompatibilität](docs/openclaw-compat.md) | Format-Analyse: Skills, Plugins, Hooks, Konfiguration |
| [Bridge-Protokoll](docs/bridge-protocol.md) | JSON-RPC-Spezifikation des Node-Sidecars |
| [ADR-0001](docs/adr/0001-node-sidecar-plugin-runtime.md) | Entscheidung für den Node-Sidecar als Plugin-Laufzeit |
| [API, Konfiguration, Betrieb](#api) | REST-Referenz, Properties, Kanäle, Tests — im weiteren Verlauf dieses Dokuments |

## Tech Stack

* **Java 25** (GraalVM Community)
* **Spring Boot 4.1.2**
* **Spring AI 2.0.1**
* **Ollama** (Standardmodell: `qwen3:8b`)
* **H2** (dateibasierte Datenbank für das Konversations-Memory)
* **Maven**

## Architektur-Überblick

Das Projekt folgt der hexagonalen Struktur unter dem Package-Stamm `biz.brumm`:

* `domain.model`: Reine Fachobjekte (`AgentCommand`, `AgentResponse`, `ToolInvocation`), frei von Framework-Abhängigkeiten.
* `domain.port.in` / `out`: Schnittstellen für eingehende Befehle (Use Cases, z. B. `ExecuteTaskUseCase`) und ausgehende Infrastruktur (`AiProviderPort`, `AgentTool`).
* `domain.service`: Die Kern-Logik des Agenten (`ClawAgentService`), die die Ports orchestriert.
* `infrastructure.adapter`: Die technische Implementierung der Ports (REST-Controller für den Inbound-Verkehr, `OllamaAiAdapter` und Tools für den Outbound-Verkehr).
* `config`: Konfigurationsklassen für Agent-Eigenschaften und Chat-Memory (`ChatMemoryConfig`).

## Funktionen

### Agent-Kern

* **Agent-Loop mit Tool-Nutzung:** Das LLM ruft in mehreren Iterationen Werkzeuge auf und verarbeitet deren Ergebnisse, bis eine finale Antwort vorliegt oder das Iterationslimit erreicht ist.
  * `CalculatorTool` (`calculate`) – sicherer Rechner mit eigenem, minimalem Ausdrucks-Parser.
  * `DateTimeTool` (`getCurrentDateTime`) – aktuelle Uhrzeit und Datum mit optionaler Zeitzone.
  * `FileTool` (`readFile`, `listDirectory`, `writeFile`, `glob`, `grep`) und `apply_patch` – Dateizugriff, -suche und -änderung innerhalb eines konfigurierten Arbeitsverzeichnisses (optional).
  * `ShellTool` (`runCommand`) – führt Shell-Befehle im Arbeitsverzeichnis aus (optional).
  * `SpawnAgentTool` (`spawn_agent`) – startet einen Sub-Agenten mit eigenem Prompt und denselben Werkzeugen (optional).
* **Laufzeit-Budgets (Issue #50):** Jeder Agent-Lauf erzwingt ein eigenes Budget fuer Wanduhrzeit (`jclaw.agent.budget.max-duration`, Default `5m`), Tool-Aufrufe (`jclaw.agent.budget.max-tool-calls`, Default `32`) und Tokens (`jclaw.agent.budget.max-tokens`, Default `0` = aus). Vor jedem Modell- und Tool-Aufruf wird geprueft; ein Budgetabbruch wirft `RunBudgetExceededException` mit Budgetart, Limit und Verbrauch (HTTP 429) und ist von Hook-Blockaden und dem Iterationslimit unterscheidbar. Sub-Agenten erben das Restbudget des Elternlaufs; `0` deaktiviert das jeweilige Limit.
* **Tool-Policies (P1-08):** Über `jclaw.agent.tools.allow` / `.deny` lassen sich Werkzeuge freischalten oder sperren (Deny-by-Default; Deny schlägt Allow). Gesperrte Werkzeuge werden dem LLM gar nicht erst als Schema angeboten — analog zu OpenClaws `tools.allow`. Ruft das Modell ein gesperrtes oder unbekanntes Werkzeug trotzdem auf, wird der Aufruf abgewiesen: das Modell bekommt eine Fehlermeldung als Tool-Ergebnis und beendet den Lauf normal, statt dass der ganze Lauf abbricht.
* **Spawn-Agent (P1-07):** Sub-Agenten bearbeiten eine Aufgabe eigenständig mit denselben Werkzeugen; die Rekursionstiefe ist konfigurierbar begrenzt (Deny-by-Default).
* **Rechte-Vererbung (P4-31):** Hintergrundarbeit, Cron-Jobs, Follow-ups und Sub-Agenten erben Rechte, Sandbox-Regeln und Kommunikationsgrenzen des ursprünglichen Aufrufers (siehe [Rechte-Vererbung für Hintergrundarbeit](#rechte-vererbung-für-hintergrundarbeit-p4-31)).
* **Provider-Fallback (P4-32):** Bei erschoepfter Quota wechselt der Lauf auf ein kompatibles Modell aus `jclaw.ai.fallback.models` und verwendet bereits aufgezeichnete Tool-Ergebnisse weiter, ohne abgeschlossene Tool-Aufrufe zu wiederholen (siehe [Provider-Fallback](#provider-fallback-p4-32)).
* **Fehlerbehandlung:** Ein globaler `@RestControllerAdvice` beantwortet ungültige Anfragen (z. B. leeren Prompt) mit HTTP 400 und einer Fehlermeldung.

### Gedächtnis

* **Konversations-Memory:** Über eine optionale `contextId` wird der Verlauf pro Kontext gespeichert (Message-Window mit begrenzter Nachrichtenanzahl) und bei Folgeanfragen wieder eingespielt — persistent in H2 (`./data/jclaw.mv.db`), also über Neustarts hinweg.
* **Session-Konzept (P1-09):** Jeder Aufruf einer `contextId` löst automatisch eine Session auf (oder legt eine neue an). Sessions haben einen generierten Titel (aus der ersten Nachricht, max. 60 Zeichen), Zeitstempel und Reset-Strategien (`daily`, `idle`, `none`) über `jclaw.session.*`; die Metadaten liegen in der H2-Tabelle `session`. Die Control-UI zeigt Sessions als eigene Navigation mit Auswahl- und Löschfunktion.
* **Open Memory Vault (P4-02):** Materialisiert das Konversations-Memory als menschenlesbare Markdown-Dokumente in einem konfigurierbaren Verzeichnis — lesbar und editierbar z. B. via Tolaria oder Obsidian. H2 bleibt Quelle der Wahrheit; der Vault ist ein idempotenter Auszug, der Compaction und Neustarts übersteht. Ein Watcher-Sync (Read-Back) erkennt Nutzeränderungen an `.md`-Dateien und ingestet sie zurück (siehe [Open Memory Vault](#open-memory-vault-p4-02)).

### Erweiterbarkeit

* **Skills (AgentSkills-Format):** Skills aus dem konfigurierten Verzeichnis (`SKILL.md` mit YAML-Frontmatter) werden in den System-Prompt injiziert, sobald sie per `jclaw.agent.skills.enabled` aktiviert sind.
* **Plugins (Control-Plane):** Plugin-Manifeste im OpenClaw-Format (`openclaw.plugin.json`) sowie kompatible fremde Bundles (Agent Plugins, Codex, Claude, Cursor) werden gelesen und ohne Codeausführung validiert (Pflichtfelder, Schema-Struktur).
* **Node-Sidecar-Bridge (P1-03):** Verwaltete JSON-RPC-Bridge zu einem Node.js-Sidecar-Prozess (Handshake, Call- und Ready-Timeout, strukturierte Fehler, Restart) — Grundlage für die Plugin-Laufzeit. Spezifikation: [docs/bridge-protocol.md](docs/bridge-protocol.md).
* **Plugin-Runtime (P4-01):** Das Sidecar führt Plugin-Entries über die OpenClaw-Entry-Semantik aus (`definePluginEntry` / `defineChannelPluginEntry`): Tools, Commands und Hooks werden zur Laufzeit registriert statt statisch, inklusive `before_tool_call` / `after_tool_call`. `NodeSidecarPluginRuntime` lädt Bundles über `package.json` → `main` (Traversal-Schutz, Fallbacks) — opt-in über `jclaw.agent.plugins.runtime.enabled` (siehe [Plugin-Runtime](#plugin-runtime-p4-01)).

### Steuerung & Oberfläche

* **Control-UI (P2-05):** Statische Web-Oberfläche (kein Build-Schritt, keine externen Abhängigkeiten) unter `http://localhost:8080` — Agent-Aufgaben ausführen, Konversationen laden und löschen, Skills und Plugins anzeigen (siehe [Control-UI](#control-ui)).
## Konfiguration

Einstellungen in `src/main/resources/application.properties` oder in `openclaw.json` (JSON5-Format, P2-01):

Die JSON5-Datei wird beim Start automatisch geladen und überschreibt Werte aus `application.properties`. Sie verwendet OpenClaw-kompatible Kurzschlüssel (z. B. `agents.max-iterations`), die automatisch auf Spring-Boot-Property-Namen gemappt werden.

| Property | Default | Beschreibung |
|---|---|---|
| `spring.ai.ollama.base-url` | `http://localhost:11434` | Ollama-Basis-URL |
| `spring.ai.ollama.chat.options.model` | `qwen3:8b` | LLM-Modell |
| `spring.ai.ollama.chat.options.temperature` | `0.3` | Sampling-Temperatur |
| `spring.ai.ollama.chat.options.num-ctx` | `8192` | Kontextfenster (Tokens) |
| `server.port` | `8080` | HTTP-Port |
| `spring.datasource.url` | `jdbc:h2:file:./data/jclaw` | JDBC-URL der Memory-Datenbank (Datei-basiert) |
| `spring.datasource.driver-class-name` | `org.h2.Driver` | JDBC-Treiber |
| `spring.flyway.enabled` | `true` | Führt die Schema-Migrationen aus `db/migration` beim Start aus |
| `spring.flyway.baseline-on-migrate` | `true` | Bestehende Datenbanken ohne Flyway-Historie werden auf Version 1 baselined |
| `jclaw.agent.max-iterations` | `8` | Maximale Agent-Iterationen (Tool-Runden) |
| `jclaw.agent.max-history-messages` | `10` | Nachrichten pro Kontext im Memory-Fenster |
| `jclaw.agent.budget.max-duration` | `5m` | Wanduhrzeit-Limit eines Agent-Laufs (`0` = aus) |
| `jclaw.agent.budget.max-tool-calls` | `32` | Maximale Tool-Aufrufe eines Agent-Laufs (`0` = aus) |
| `jclaw.agent.budget.max-tokens` | `0` | Token-Limit eines Agent-Laufs (`0` = aus; ergaenzt das Session-Ziel-Budget) |
| `jclaw.agent.plugins.dir` | `./plugins` | Verzeichnis mit Plugin-Ordnern (Manifeste) |
| `jclaw.agent.plugins.runtime.enabled` | `false` | Schaltet die Plugin-Laufzeit frei (P4-01, Node-Sidecar; nur `true` startet den Sidecar, Deny-by-Default) |
| `jclaw.agent.plugins.runtime.call-timeout-millis` | `15000` | Call-Timeout für Sidecar-Aufrufe der Plugin-Runtime |
| `jclaw.agent.plugins.runtime.trusted-sources` | `bundled,catalog` | Install-Quellen, die ohne weitere Freigabe vertraut werden (Plugin-Install-Provenance, P4-09) |
| `jclaw.agent.plugins.runtime.allow` | `-` (leer) | Pinned Plugin-Ids, die auch aus beliebigen Quellen geladen werden dürfen (Spiegel zu OpenClaw `plugins.allow` / `--force`) |
| `jclaw.agent.plugins.runtime.allowed-environment-variables` | `-` (leer) | Zusätzlich an den Node-Sidecar freigegebene Host-Umgebungsvariablen (kommagetrennt; z. B. `PATH` für den Host-PATH). Leer = nur minimale Umgebung |
| `jclaw.agent.skills.dir` | `./skills` | Verzeichnis mit Skill-Ordnern (`SKILL.md`) |
| `jclaw.agent.skills.enabled` | `-` (leer) | Namen der zu ladenden Skills (leer = keine Skills aktiv) |
| `jclaw.agent.skills.workshop.approvalPolicy` | `pending` | Freigabepolitik für agent-initiierte Workshop-Aktionen (`pending` oder `auto`; Spiegel zu OpenClaw `skills.workshop.approvalPolicy`) |
| `jclaw.agent.skills.workshop.maxPending` | `50` | Max. Anzahl PENDING + QUARANTINED Vorschläge pro Workspace |
| `jclaw.agent.skills.workshop.maxSkillBytes` | `40000` | Maximale Größe eines Proposal-Bodys in Bytes |
| `jclaw.agent.skills.workshop.autonomous.enabled` | `false` | Erlaubt agentengetriebenes Auto-Anlegen von Vorschlägen (P4-06, als Vorgriff gespiegelt) |
| `jclaw.agent.filetool.workdir` | `-` (nicht gesetzt) | Arbeitsverzeichnis der Datei-Werkzeuge. Erst wenn gesetzt, werden `readFile`, `listDirectory`, `writeFile`, `glob`, `grep` und `apply_patch` registriert (Deny-by-Default) |
| `jclaw.agent.filetool.max-read-bytes` | `1048576` (1 MiB) | Maximale Dateigröße, die der Agent lesen darf |
| `jclaw.agent.shelltool.enabled` | `false` | Schaltet das `runCommand`-Werkzeug frei (nur `true` registriert es, Deny-by-Default) |
| `jclaw.agent.shelltool.workdir` | aktuelles Verzeichnis | Arbeitsverzeichnis, in dem Befehle ausgeführt werden |
| `jclaw.agent.shelltool.timeout-seconds` | `30` | Maximale Laufzeit eines Befehls |
| `jclaw.agent.shelltool.max-output-chars` | `10000` | Maximale Zeichenanzahl der zurückgegebenen Ausgabe |
| `jclaw.agent.shelltool.allowed-environment-variables` | `-` (leer) | Zusätzlich an Shell-Befehle freigegebene Host-Umgebungsvariablen (kommagetrennt; z. B. `PATH` für den Host-PATH). Leer = nur minimale Umgebung |
| `jclaw.mcp.enabled` | `false` | Schaltet die MCP-Integration frei (nur `true` verbindet Server, Deny-by-Default) |
| `jclaw.mcp.request-timeout` | `60s` | Timeout für Anfragen an MCP-Server |
| `jclaw.mcp.servers.<name>.url` | `-` | Basis-URL eines HTTP-MCP-Servers (Endpunkt `/mcp` wird angehängt) |
| `jclaw.mcp.servers.<name>.endpoint` | `/mcp` | MCP-Endpunkt-Pfad für HTTP-Server |
| `jclaw.mcp.servers.<name>.command` | `-` | Befehl eines STDIO-MCP-Servers |
| `jclaw.mcp.servers.<name>.args` | `-` | Argumente des STDIO-Befehls |
| `jclaw.mcp.servers.<name>.env` | `-` | Umgebungsvariablen des STDIO-Befehls |
| `jclaw.mcp.consent.required` | `true` | Erzwingt die explizite Betreiber-Freigabe fuer MCP-Server und -Tools; `false` stellt das alte Verhalten wieder her und warnt beim Start |
| `jclaw.mcp.consent.auto-approve-servers` | `-` (leer) | Server-IDs (Konfigurationsnamen), deren neue Server/Tools automatisch als `APPROVED` registriert werden |
| `jclaw.agent.webtool.enabled` | `false` | Schaltet die Web-Werkzeuge frei (nur `true` registriert sie, Deny-by-Default) |
| `jclaw.agent.webtool.allowed-domains` | `-` (leer) | Erlaubte Domains für `web_fetch` (inkl. Subdomains; leer = kein Abruf erlaubt) |
| `jclaw.agent.webtool.search-endpoint` | `https://api.duckduckgo.com` | Basis-URL des Such-Endpoints für `web_search` |
| `jclaw.agent.webtool.fetch-timeout-seconds` | `10` | Timeout für Abrufe und Suchen |
| `jclaw.agent.webtool.max-fetch-bytes` | `200000` | Maximale Größe einer abgerufenen Antwort |
| `jclaw.agent.webtool.max-search-results` | `5` | Maximale Anzahl von Treffern pro Suche |
| `jclaw.agent.tools.allow` | `-` (leer) | Allowliste der Tool-Namen (`readFile`, `runCommand`, `web_fetch`, MCP-Tools wie `math-server_add`, …). Leer = alle Tools erlaubt; gesetzt = nur die genannten Tools aktiv (Deny-by-Default) |
| `jclaw.agent.tools.deny` | `-` (leer) | Denyliste der Tool-Namen. Leer = kein Tool gesperrt; **Deny schlägt Allow** |
| `jclaw.agent.spawnagent.enabled` | `false` | Schaltet das `spawn_agent`-Werkzeug frei (Deny-by-Default) |
| `jclaw.agent.spawnagent.max-depth` | `3` | Maximale Verschachtelungstiefe für Sub-Agenten (0 = unbegrenzt) |
| `jclaw.session.reset-mode` | `none` | Session-Reset-Strategie: `none`, `daily` (reset pro Tag) oder `idle` (reset nach Inaktivität) |
| `jclaw.session.reset-at-hour` | `4` | Stunde (0–23) für den `daily`-Reset (lokal) |
| `jclaw.session.reset-idle-minutes` | `60` | Inaktivitätszeit in Minuten für den `idle`-Reset |
| `jclaw.config.hot-reload.enabled` | `false` | Auto-Reload der JSON5-Konfiguration bei Dateiänderungen (WatchService) |
| `jclaw.hooks.enabled` | `false` | Lifecycle-Hooks via `HOOK.md`-Scripts (Deny-by-Default) |
| `jclaw.hooks.dir` | `./hooks` | Verzeichnis mit Hook-Ordnern (`HOOK.md`) |
| `jclaw.hooks.script-timeout` | `30` | Timeout für Script-Ausführungen in Sekunden |
| `jclaw.compaction.enabled` | `false` | LLM-basierte Kontext-Kompression (Deny-by-Default) |
| `jclaw.compaction.threshold` | `20` | Rückfall-Schwelle: Mindestanzahl Nachrichten vor Compaction, solange keine Token-Messung vorliegt |
| `jclaw.compaction.retain-count` | `4` | Jüngste Nachrichten, die nie komprimiert werden |
| `jclaw.compaction.token-threshold` | `6000` | Gemessene Prompt-Tokens, ab denen komprimiert wird (aus der Provider-Antwort) |
| `jclaw.memory.vault.enabled` | `false` | Open Memory Vault aktivieren (Deny-by-Default) |
| `jclaw.memory.vault.dir` | `./vault` | Verzeichnis für Markdown-Memory-Dokumente (menschenlesbar/-editierbar, z. B. via Tolaria/Obsidian) |
| `jclaw.cron.enabled` | `false` | Cron-Job-System aktivieren (Deny-by-Default) |
| `jclaw.cron.interval` | `60` | Intervall in Sekunden für Job-Prüfung |
| `jclaw.cron.max-retries` | `3` | Maximale Wiederholungen bei Fehler |
| `jclaw.channels.enabled` | `false` | Channel-System aktivieren (Deny-by-Default) |
| `jclaw.channels.default-timeout` | `30` | Standard-Timeout für Channel-Adapter in Sekunden |
| `jclaw.security.webhook.verification` | `required` | Webhook-Verifikation fuer eingehende Channel-Nachrichten: `required` (fail-closed: Token/Signatur, Zeitstempel-Toleranz, Replay-Schutz) oder `off` (expliziter, unsicherer Opt-out mit Startwarnung, Issue #64) |
| `jclaw.security.webhook.timestamp-tolerance` | `PT5M` | Maximale Abweichung fuer Webhook-Zeitstempel und Replay-Fenster (ISO-8601-Dauer, positiv) |
| `jclaw.security.webhook.max-body-bytes` | `1048576` | Maximale Groesse des rohen Webhook-Request-Bodys in Bytes; groessere Payloads werden mit HTTP 400 abgelehnt |
| `jclaw.auth.enabled` | `false` | API-Token-Authentifizierung für alle `/api/**`-Endpunkte |
| `jclaw.auth.public-paths` | `-` (leer) | Öffentliche Pfade ohne Auth (z. B. `/api/v1/gateway/status`); exakte Pfade oder volle Segmente, Wildcards wie `/**` werden beim Start abgelehnt |
| `jclaw.auth.bootstrap-token` | `-` (leer) | Optionales Bootstrap-Geheimnis fuer die erste Token-Anlage von ausserhalb von Loopback (leer = aus; Deny-by-Default) |
| `jclaw.auth.max-tokens` | `100` | Maximale Anzahl aktiver API-Tokens; danach wird die Token-Anlage mit klarer Meldung abgelehnt |
| `jclaw.security.rate-limit.enabled` | `false` | Lokale In-Memory-Rate-Limits fur `/api/**` aktivieren (Deny-by-Default: No-op, Issue #65) |
| `jclaw.security.rate-limit.api.requests-per-minute` | `120` | Allgemeines Limit pro Client und Pfadgruppe fur `/api/**` |
| `jclaw.security.rate-limit.auth.requests-per-minute` | `10` | Strengeres Limit pro Client fur `/api/v1/auth/**` |
| `jclaw.security.rate-limit.trusted-proxies` | `-` (leer) | Quellen (IP/CIDR), deren `X-Forwarded-For` akzeptiert wird; leer = Header wird ignoriert |
| `jclaw.security.remote-control.enabled` | `false` | Schaltet die Fernsteuerungs-APIs (Computer Use, Browser-Relais) frei (Deny-by-Default; ohne Freigabe antworten sie mit 403) |
| `jclaw.security.remote-control.allow-unauthenticated` | `false` | Betreibt die Fernsteuerung bewusst ohne Auth (nur lokale Entwicklung); ohne diesen Schalter startet die App nicht, wenn `enabled=true` und `jclaw.auth.enabled=false` |
| `jclaw.security.prompt-injection.enabled` | `false` | Schaltet den Prompt-Injection-Schutz fuer externe Inhalte frei (Deny-by-Default) |
| `jclaw.security.prompt-injection.mode` | `warn` | Reaktion auf einen Befund: `warn` protokolliert und laeuft weiter, `block` beendet den Lauf vor dem naechsten Modell-/Tool-Aufruf |
| `jclaw.security.prompt-injection.patterns` | `-` (leer) | Optionale zusaetzliche Regex-Muster fuer Betreiber (Regel-IDs `CUSTOM-1` bis `CUSTOM-n`) |
| `jclaw.security.taint-tracking.enabled` | `false` | Schaltet das Taint-Tracking fuer externe Tool- und Kanalinhalte frei (Deny-by-Default, Issue #61) |
| `jclaw.security.taint-tracking.approval-ttl` | `5m` | Gueltigkeitsdauer einer Operator-Freigabe fuer schreibende Tool-Aufrufe |
| `jclaw.security.taint-tracking.write-tools` | `-` (leer) | Optionale zusaetzliche schreibende Tools (die Standardliste bleibt schreibend) |
| `jclaw.security.audit.enabled` | `false` | Schaltet das persistente Audit-Ledger mit Hash-Kette frei (Deny-by-Default) |
| `jclaw.security.audit.retention-days` | `0` | Aufbewahrung von Audit-Ereignissen in Tagen (`0` = unbegrenzt); aeltere Ereignisse werden kettenkonform als Praefix entfernt |
| `jclaw.security.caller.default-role` | `system` | Rolle fuer Anfragen ohne zugeordnete Rolle (z. B. lokale Aufrufe ohne API-Token); `system` ist uneingeschraenkt |
| `jclaw.security.caller.roles.<name>.tools` | `-` | Erlaubte Werkzeuge einer Rolle (leer bzw. nicht gesetzt = alle laut globaler Tool-Policy) |
| `jclaw.security.caller.roles.<name>.shell` | `true` | Erlaubt der Rolle das Shell-Werkzeug `runCommand` (Sandbox-Regel) |
| `jclaw.security.caller.roles.<name>.file-write` | `true` | Erlaubt der Rolle `writeFile` und `apply_patch` (Sandbox-Regel) |
| `jclaw.security.caller.roles.<name>.channels` | `-` | Erlaubte Channel-IDs fuer ausgehende Nachrichten (nicht gesetzt = alle, leere Liste = keine; Kommunikationsgrenze) |
| `jclaw.observability.otel.enabled` | `false` | Schaltet die optionale OpenTelemetry-Integration (Traces, Metriken, Logs per OTLP/HTTP) frei; `false` ist ein No-op ohne Exporter oder Netzwerkverbindung |
| `jclaw.observability.otel.endpoint` | `http://localhost:4318` | OTLP/HTTP-Basis-URL des Collectors; Traces, Metriken und Logs werden unter `/v1/traces`, `/v1/metrics` und `/v1/logs` gesendet |
| `jclaw.observability.otel.sample-rate` | `1.0` | Sampling-Rate fuer Traces, auf den Bereich `0.0` bis `1.0` begrenzt |
| `jclaw.observability.otel.service-name` | `jclaw` | Wert fuer das OTel-Ressourcen-Attribut `service.name` |
| `jclaw.observability.content-capture.enabled` | `false` | Strikte Opt-in-Erfassung von Prompt-/Completion-Inhalten und Tool-Argumenten/-Ergebnissen; standardmaessig aus |
| `jclaw.observability.redaction.patterns` | `-` (leer) | Zusaetzliche Regex-Redaktionsmuster fuer Logs, Span- und Metrik-Attribute; ungueltige Muster brechen den Start ab |
| `jclaw.run-history.max-bytes` | `10485760` (10 MiB) | Speicherbudget fuer gespeicherte Run-Trajektorien in Bytes; `0` = unbegrenzt. Ueber dem Budget werden aelteste abgeschlossene Trajektorien archiviert und entfernt (P4-27) |
| `jclaw.run-history.retention-days` | `30` | Aufbewahrung abgeschlossener Trajektorien in Tagen; `0` = unbegrenzt. Abgelaufene Trajektorien werden vorher archiviert (P4-27) |
| `jclaw.run-history.archive-dir` | `./run-history-archive` | Zielverzeichnis fuer das JSON-Archiv (eine Datei je Lauf) |
| `jclaw.ai.fallback.models` | `-` (leer) | Kompatible Fallback-Modelle fuer den aktiven Provider bei Quota-Ende (P4-32; leer = kein Fallback, Deny-by-Default) |

## Observability (Issue #52)

Die OpenTelemetry-Integration ist optional und standardmaessig aus (`jclaw.observability.otel.enabled=false`).
Ohne Aktivierung wird weder ein Exporter erzeugt noch eine OTLP-Verbindung aufgebaut.
Mit `enabled=true` exportiert JClaw Traces, Metriken und strukturierte Logs per OTLP/HTTP an `jclaw.observability.otel.endpoint`.

* **Traces:** Ein Span `agent.run` pro Agent-Lauf mit Kind-Spans `model.call` fuer Modellaufrufe und `tool.call` fuer jeden Tool-Aufruf (Dauer, Outcome/Fehlerart, Iterationen, Tool-Name, Token-Verbrauch). Fehler setzen den Span-Status auf `ERROR`, ohne Exception-Nachrichten zu exportieren.
* **Metriken:** `jclaw.agent.runs` nach Outcome (`success`, `blocked`, `error`, `budget`), `jclaw.agent.run.duration`, `jclaw.model.calls`, `jclaw.model.call.duration`, `jclaw.model.tokens` (`type=prompt|completion`), `jclaw.tool.calls` und `jclaw.tool.call.duration` (Labels `tool` und `outcome`). Inhalte, Sender-IDs, Session-Keys und Thread-IDs sind keine Metrik-Labels.
* **Logs:** Strukturierte OTel-Logs mit Event-Namen `agent.run`, `model.call` und `tool.call`; bestehende SLF4J-Logger bleiben nutzbar. Sicherheitsrelevante SLF4J-Logs (Tool-Argumente/-Ergebnisse, Prompts, Nachrichtenvorschauen) geben standardmaessig keine Inhalte mehr aus.
* **Content-Erfassung:** `jclaw.observability.content-capture.enabled=false` (Default) verhindert, dass Prompts, Completion-Texte, Tool-Argumente/-Ergebnisse, Sender-IDs, Session-Keys oder Thread-IDs den Prozess ueber Traces, Metriken oder Logs verlassen; Trace-/Span-IDs bleiben zur Korrelation erhalten. Mit `true` werden diese Inhalte explizit erfasst, aber vor jedem Export immer redigiert.
* **Redaktion:** Vor jedem Export werden bekannte Secrets aus dem `CredentialLeakGuard` (auch bei deaktiviertem Guardrail), eingebaute Secret-Muster (z. B. `sk-...`, `Bearer ...`, `api_key=...`) und die konfigurierten Muster unter `jclaw.observability.redaction.patterns` durch `[REDACTED]` ersetzt. Secrets bleiben auch bei aktivierter Content-Erfassung maskiert. Ungueltige Regex-Muster werden beim Start mit einer klaren Fehlermeldung abgelehnt.

## JSON5-Konfiguration (P2-01/P2-02)

Zusätzlich zu `application.properties` kann eine `openclaw.json`-Datei im Projektstamm verwendet werden (OpenClaw-kompatibel):

```json5
{
  // Kommentare sind erlaubt
  "agents": {
    "max-iterations": 8,
    "spawnagent": { "enabled": false, "max-depth": 3 }
  },
  "session": {
    "reset-mode": "daily",   // none | daily | idle
    "reset-at-hour": 4
  },
  "mcp": {
    "enabled": false
  }
}
```

* Die JSON5-Datei wird beim Start automatisch als `EnvironmentPostProcessor` geladen (registriert in `META-INF/spring.factories` unter `org.springframework.boot.EnvironmentPostProcessor`).
* **Kurzschlüssel** werden automatisch auf Spring-Boot-Property-Namen gemappt (z. B. `agents.max-iterations` → `jclaw.agent.max-iterations`).
* **`${VAR}`-Substitution**: Werte können Umgebungsvariablen oder interne Referenzen enthalten.
* **`$include`**: Dateien können per `$include: "base.json5"` eingebunden werden (relative Pfade).
* **Strikte Validierung** (P2-02): Bei unbekannten Top-Level-Bereichen, ungültigen Session-Reset-Modi oder fehlerhaften Werten wird der Start verhindert.

### Hot-Reload (P2-03)

Die JSON5-Konfiguration kann zur Laufzeit neu geladen werden:

* **Manuell:** `POST /api/v1/config.apply` — Liest die `openclaw.json` neu, validiert und aktualisiert die Spring-Environment.
* **Automatisch:** Setze `jclaw.config.hot-reload.enabled=true` — `openclaw.json` wird über `WatchService` überwacht; Änderungen werden mit 500 ms Debounce automatisch geladen.

Laufende Agents behalten ihre Konfiguration — nur neue Aufrufe verwenden die aktualisierten Werte.

## Skills

JClaw lädt Skills im **AgentSkills-Format** (OpenClaw-kompatibel): Jedes Unterverzeichnis von `jclaw.agent.skills.dir` entspricht einem Skill und enthält eine `SKILL.md`-Datei mit YAML-Frontmatter:

```markdown
---
name: code-review
description: Prüft Pull Requests systematisch auf Bugs.
---

Prüfe Änderungen auf Fehler ...
```

* Pflichtkonzept: `name` (Fallback: Ordnername) und `description`.
* Nur per `jclaw.agent.skills.enabled` aktivierte Skills werden in den System-Prompt aufgenommen (Deny-by-Default).
* Unterverzeichnisse ohne `SKILL.md`/`skill.md` oder ohne gültiges Frontmatter werden übersprungen.

### Skill-Workshop (P4-06)

Der Skill-Workshop ist ein **Control-Plane**-Spiegel von OpenClaws `skills.workshop.*`-Vorschlagsverwaltung: Der Agent erzeugt Skill-Vorschläge, die per REST angewendet, abgelehnt oder quarantäniert werden können. Ein Vorschlag (`SkillProposal`) hat eine öffentliche ID (`<slug>-<seq>`, z. B. `morning-catchup-001`), den Typ `CREATE`/`UPDATE` und durchläuft den Lebenszyklus `PENDING → APPLIED / REJECTED / QUARANTINED / STALE`. Regeln:

* **CREATE ist No-Clobber:** Der Ziel-Skill darf bei der Anlage nicht existieren; taucht er vor `apply` auf, wird der Vorschlag `STALE`.
* **UPDATE bindet an den Ziel-Hash:** Ändert sich die Zieldatei vor `apply`, wird der Vorschlag `STALE` (Status `STALE`, Konflikt-409).
* **`approvalPolicy: "pending"`:** Agent-initiierte Lifecycle-Aktionen (im Request per `agentInitiated: true` markiert) brauchen dann Operator-Freigabe → 403 `APPROVAL_REQUIRED`. Die REST-Aufrufe selbst sind der Operator-Kanal und nie blockiert.
* **`maxPending`:** deckelt PENDING + QUARANTINED Vorschläge (OpenClaw-Default 50); `maxSkillBytes` deckelt den Body (Default 40.000).
* **`apply`** ist der einzige Live-Write: Er materialisiert den Skill im AgentSkills-Format (`<skills.dir>/<name>/SKILL.md`.

## Plugins (Control-Plane)

JClaw liest Plugin-Manifeste aus `jclaw.agent.plugins.dir` (Standard: `./plugins`). Jedes Unterverzeichnis entspricht einem Plugin; erkannt werden:

| Format | Manifest-Datei | Pflichtfelder |
|---|---|---|
| OpenClaw | `openclaw.plugin.json` | `id` (Struktur-Check von `configSchema`/`mcpServers`) |
| Agent Plugins | `plugin.json` | `name`, `version` |
| Codex | `.codex-plugin/plugin.json` | `name`, `version` |
| Claude | `.claude-plugin/plugin.json` | `name`, `version` |
| Cursor | `.cursor-plugin/plugin.json` | `name`, `version` |

Beispiel (OpenClaw):

```json
{
  "id": "acme/demo",
  "name": "Demo Plugin",
  "configSchema": { "type": "object" }
}
```

Die Manifeste werden **ohne Codeausführung** validiert (Control-Plane). Ungültige Plugins werden in der API mit `valid: false` und einer Fehlermeldung ausgewiesen statt verworfen. Die eigentliche Plugin-Laufzeit (TypeScript) erfordert einen Node-Sidecar (siehe `docs/openclaw-compat.md`).

### Plugin-Runtime (P4-01)

Mit `jclaw.agent.plugins.runtime.enabled=true` lädt JClaw die gültigen OpenClaw-Plugins zusätzlich in einen Node-Sidecar (`plugin-sidecar.js`). Der Entry-Point eines Bundles wird über `package.json` → `main` (nur innerhalb des Plugin-Ordners, Traversal-Schutz) bzw. die Fallbacks `src/index.js`, `src/index.mjs`, `index.js`, `index.mjs`, `main.js`, `src/index.ts`, `src/index.mts`, `index.ts`, `index.mts`, `main.ts` aufgelöst. Das Sidecar lädt und kompiliert das Entry im Bundle-Modus als CommonJS mit hermetischem `require`-Scope (`node_modules` im Plugin-Ordner, Node-Builtins, JSON/Verzeichnis-Index/Subpath; `..`-Aufstieg und absolute Pfade → Fehlercode `-32006`); TypeScript-Entries (`.ts`/`.mts`/`.cts`) werden per Type-Stripping ausgeführt (erasable Syntax, Node ≥ 22.6). Der Entry nutzt die OpenClaw-Entry-Semantik:

```js
module.exports = definePluginEntry({
  id: 'acme/demo',
  name: 'Demo',
  register(api) {
    api.registerTool({
      name: 'greet',
      description: 'Begrüßt jemanden.',
      parameters: { type: 'object', properties: { name: { type: 'string' } }, required: ['name'] },
      execute(args) { return { greeting: 'Hallo ' + args.name }; }
    });
    api.on('before_tool_call', (ctx) => {
      if (ctx.arguments && ctx.arguments.name === 'block') throw new Error('gesperrt');
    }, { matcher: 'greet', priority: 10 });
  }
});
```

Tools, Commands und Hooks werden zur Laufzeit registriert (`plugin.load`/`plugin.unload`); `before_tool_call`/`after_tool_call`-Hooks laufen beim Tool-Aufruf (Blocking via Fehlercode `-32005`). Der Java-Kern erreicht den gesamten Hook-Katalog außerdem als **Registrierungs-API** über `plugin.callHook` (P4-01-Folgearbeit): `PluginHookDispatcher` als Domain-Port (`dispatch(event, name, ctx)` → `HookOutcome` mit `blocked`/`message`) ist in den Channel-, Session-, Agent- (blockbar → `AgentResponse.blocked`), Cron- und Skill-Fluss sowie den Ollama-Adapter verdrahtet; ohne aktivierte Laufzeit greift eine No-op-Bean, die immer durchläuft. Bundles ohne Entry-Point bleiben Control-Plane-only. Im Bundle-Modus werden auch echte ESM-Bundles geladen (`.mjs`/`.mts` oder package.json `"type":"module"`): deterministischer ESM→CommonJS-Transform mit den SDK-Subpath-Imports `openclaw/plugin-sdk(,/plugin-entry)`/`openclaw-plugin(,/channel)` als Laufzeit-Boundary (Spiegel-Test 952-961). Voraussetzung: Node.js auf dem Zielsystem (für TypeScript-Entries ≥ 22.6). Der Node-Sidecar startet mit derselben minimalen Umgebung ohne geerbte Host-Variablen (Sicherheits-Baseline, Issue #67); über `jclaw.agent.plugins.runtime.allowed-environment-variables` lassen sich einzelne Host-Variablen (z. B. `PATH`) gezielt freigeben. Details und Protokoll: [docs/bridge-protocol.md](docs/bridge-protocol.md) §8.

## Datei-Werkzeuge

Sobald `jclaw.agent.filetool.workdir` gesetzt ist, erhält der Agent die Werkzeuge `readFile`, `listDirectory`, `writeFile`, `glob`, `grep` und `apply_patch`:

* Alle Pfade werden relativ zum Arbeitsverzeichnis aufgelöst.
* Zugriffe außerhalb des Arbeitsverzeichnisses (Pfad-Traversal, absolute Pfade, `..`) werden mit einer Fehlermeldung abgewiesen.
* `readFile` verweigert Dateien, die größer als `jclaw.agent.filetool.max-read-bytes` sind (Standard: 1 MiB).
* `writeFile` legt fehlende Zwischenverzeichnisse automatisch an.
* `glob` findet Dateien per Glob-Muster (z. B. `**/*.java`, `src/**/*.txt`) und gibt die Treffer relativ zum Arbeitsverzeichnis zurück (max. 100 Einträge).
* `grep` durchsucht Textdateien (rekursiv in einem Verzeichnis oder eine einzelne Datei) nach einem regulären Ausdruck und liefert `pfad:zeile: inhalt`-Treffer (max. 200).

Ohne gesetztes `workdir` sind die Datei-Werkzeuge nicht aktiv (Deny-by-Default).

### `apply_patch`

`apply_patch` wendet einen Patch im apply_patch-Format (OpenClaw-/Claude-kompatibel) auf Dateien im Arbeitsverzeichnis an. Ein Patch besteht aus Blöcken für Anlegen, Ändern und Löschen:

```text
*** Begin Patch
*** Add File: notizen.txt
Zeile eins
Zeile zwei

*** Update File: src/Main.java
@@
  public static void main(String[] args) {
-    System.out.println("alt");
+    System.out.println("neu");
  }
*** Delete File: veraltet.txt
*** End Patch
```

* `*** Add File: <pfad>` legt eine neue Datei an (fehlende Zwischenverzeichnisse werden erzeugt); der Inhalt reicht bis zum nächsten `***`-Block.
* `*** Update File: <pfad>` ändert eine bestehende Datei über `@@`-Hunks: Zeilen mit Leerzeichen-Präfix sind Kontext (muss im Dateistand vorkommen), `-` entfernt eine Zeile, `+` fügt eine Zeile ein. Mehrere Hunks pro Datei sind erlaubt.
* `*** Delete File: <pfad>` löscht eine Datei.
* Der Patch wird **vollständig geparst und geprüft, bevor geschrieben wird** (Alles-oder-nichts): Schlägt z. B. ein Hunk fehl, bleibt der gesamte Dateistand unverändert.

## Shell-Werkzeug

Sobald `jclaw.agent.shelltool.enabled=true` gesetzt ist, erhält der Agent das Werkzeug `runCommand`:

* Befehle laufen im konfigurierten `workdir` (Standard: aktuelles Verzeichnis).
* Ein Befehl wird nach `jclaw.agent.shelltool.timeout-seconds` Sekunden abgebrochen (inkl. Kindprozessen).
* Die Ausgabe wird auf `jclaw.agent.shelltool.max-output-chars` Zeichen gekürzt; auch Exit-Codes werden gemeldet.
* Der Prozess startet mit einer minimalen Umgebung ohne geerbte Host-Variablen: gesetzt sind nur `PATH` und `TMPDIR` (unter Windows `SystemRoot`, `SystemDrive`, `COMSPEC`, `PATH`, `PATHEXT`, `TEMP`, `TMP`). Tokens, API-Keys oder Profilpfade aus der Host-Umgebung sind im Befehl nicht sichtbar (Sicherheits-Baseline, Issue #67). Über `jclaw.agent.shelltool.allowed-environment-variables` lassen sich einzelne Host-Variablen gezielt freigeben (z. B. `PATH`, um eigene Tool-Pfade wieder zu nutzen); nur bewusst gewählte Variablen eintragen, keine Tokens oder API-Keys.

**Sicherheitshinweis:** Shell-Ausführung ist mächtig und riskant. Standardmäßig ist das Werkzeug deaktiviert — aktivieren Sie es nur in kontrollierten Umgebungen.

## Spawn-Agent (Multi-Agent)

Sobald `jclaw.agent.spawnagent.enabled=true` gesetzt ist, erhält der Agent das Werkzeug `spawn_agent`:

```properties
jclaw.agent.spawnagent.enabled=true
jclaw.agent.spawnagent.max-depth=3
```

* Der Agent kann mit `spawn_agent` einen Sub-Agenten starten, der eine Aufgabe eigenständig bearbeitet.
* Der Sub-Agent erhält dieselben Werkzeuge wie der Haupt-Agent und führt den Agent-Loop mit eigener System-Prompt aus.
* Optional kann eine `contextId` übergeben werden, um den Konversationskontext zu teilen; ohne Angabe wird ein frischer Kontext verwendet.
* Die Rekursionstiefe ist durch `max-depth` begrenzt (Standard: 3), um endlose Verschachtelung zu verhindern.
* Sub-Agenten erben das Restbudget des Elternlaufs und koennen es nicht ueberschreiten. Ist das Budget bereits erschoepft, wird kein Sub-Agent gestartet.
* Sub-Agenten erben auch den Aufrufer-Kontext (Rechte, Sandbox-Regeln, Kommunikationsgrenzen) und koennen ihn nicht erweitern (P4-31).
* Bei Erreichen des Limits oder bei Fehlern gibt das Werkzeug eine Fehlermeldung zurueck; ein Lauf-Budgetabbruch wird als `RunBudgetExceededException` ausgewiesen.

**Sicherheitshinweis:** `spawn_agent` ist mächtig und kann unerwartete Kosten verursachen. Standardmäßig ist das Werkzeug deaktiviert — aktivieren Sie es nur in kontrollierten Umgebungen.

## MCP-Server

Sobald `jclaw.mcp.enabled=true` gesetzt ist, verbindet sich JClaw mit den konfigurierten MCP-Servern (Model Context Protocol) und registriert deren Tools beim Agenten:

```properties
jclaw.mcp.enabled=true
jclaw.mcp.servers.filesystem.url=http://localhost:8080
jclaw.mcp.servers.linter.command=npx
jclaw.mcp.servers.linter.args=-y, @modelcontextprotocol/server-everything
```

* **HTTP-Transport:** `url` ist die Basis-URL ohne Pfad; der MCP-Endpunkt (Standard `/mcp`) wird automatisch angehängt und kann per `endpoint` überschrieben werden.
* **STDIO-Transport:** `command` startet ein ausführbares Skript; `args` und `env` sind optional.
* Pro Server muss genau eines von `url` oder `command` gesetzt sein.
* Die Modell-seitigen Tool-Namen werden mit dem Server-Namen präfigiert (`<server>_<tool>`); Zeichen außerhalb von `[a-zA-Z0-9_-]` werden durch `_` ersetzt.
* Scheitert eine Verbindung, startet die Anwendung mit einer Fehlermeldung (Fail-Fast).

### MCP-Freigabe (Issue #66)

MCP-Server und ihre Tools benoetigen eine explizite Betreiber-Freigabe (Deny-by-Default):

* **Status:** Neue Server und Tools starten `PENDING` und erscheinen nicht im Tool-Schema. Nur `APPROVED`-Tools duerfen im Schema beider Provider-Adapter erscheinen und ausgefuehrt werden; `PENDING` und `REJECTED` blockieren direkte Aufrufe fail-closed mit Audit `mcp.consent.blocked`.
* **Persistenz:** Status, Zeitstempel und Akteur liegen in `mcp_server_consent` und `mcp_tool_consent` (Migration `V7__mcp_consent.sql`) und ueberleben Neustarts. Es gibt keine automatische Freigabe; `PENDING` und `REJECTED` bleiben erhalten. Die Server-ID ist der Konfigurationsname (`jclaw.mcp.servers.<name>`), Tool-Namen sind die praefigierten Modellnamen (`<server>_<tool>`).
* **Operator-Endpunkte:** `GET /api/v1/mcp/consent` liefert die Uebersicht, `POST /api/v1/mcp/consent/servers/{server}` und `POST /api/v1/mcp/consent/tools/{tool}` entscheiden mit `{"decision":"APPROVED"|"REJECTED"}` (das Feld `status` wird ebenfalls akzeptiert). Eine Server-Freigabe setzt den Server und alle bekannten Tools auf `APPROVED`; ein Server-Widerruf setzt alle Tools des Servers auf `REJECTED` und blockiert sie, bis der Server wieder freigegeben wird. Neue Tools eines bereits freigegebenen Servers starten wieder `PENDING`. Bei `jclaw.auth.enabled=true` sind die Endpunkte token- und rollengeschuetzt (System-Rolle; 401/403, auditiert).
* **Sofortiger Widerruf:** Die Freigabe wird vor jedem Tool-Aufruf erneut aus dem Store gelesen. Ein Widerruf wirkt damit auch in laufenden Laeufen und bei bereits geladenem Tool-Schema; das Tool-Schema wird bei jedem Lauf neu gefiltert.
* **Audit:** `mcp.consent.granted`, `mcp.consent.revoked` und `mcp.consent.blocked` protokollieren Entscheidungen und Blockaden ohne Secrets, Umgebungsvariablen oder Tool-Argumente (nur Server-ID, Toolname, Status und Grund).
* **Vorfreigabe:** `jclaw.mcp.consent.auto-approve-servers` nimmt bewusst vertrauenswuerdige Server-IDs auf; deren neue oder noch `PENDING`-Eintraege werden als `APPROVED` registriert. Eine explizite Ablehnung bleibt erhalten. Leer = kein Server vorfreigegeben.
* **Vorrang:** Tool-Policy, `CallerContext`, Sandbox, Hooks, Budget, Prompt-Injection-Schutz und Taint-Freigabe behalten Vorrang; eine MCP-Freigabe hebt keine dieser Grenzen auf.
* **Opt-out:** `jclaw.mcp.consent.required=false` stellt das bisherige Verhalten wieder her und loggt beim Start eine Warnung. `jclaw.mcp.enabled=false` bleibt ein No-op.

## Web-Werkzeuge

Sobald `jclaw.agent.webtool.enabled=true` gesetzt ist, erhält der Agent die Werkzeuge `web_fetch` und `web_search`:

```properties
jclaw.agent.webtool.enabled=true
jclaw.agent.webtool.allowed-domains=example.com, docs.spring.io
jclaw.agent.webtool.max-search-results=5
```

* **`web_fetch`** lädt den Inhalt einer Webseite und liefert ihn als Text (HTML wird bereinigt, `<script>`/`<style>` entfernt). Aus Sicherheitsgründen sind nur `http`/`https`-URLs erlaubt, deren Host exakt in `jclaw.agent.webtool.allowed-domains` liegt oder eine Subdomain davon ist (`docs.example.com` zählt zu `example.com`). Eine leere Liste blockiert alle Abrufe (Deny-by-Default).
* **`web_search`** fragt den konfigurierten `jclaw.agent.webtool.search-endpoint` an (Standard: DuckDuckGo Instant Answer API) und liefert Treffer mit Beschreibung und URL. Der Endpoint ist frei ersetzbar.
* Große Antworten werden auf `jclaw.agent.webtool.max-fetch-bytes` begrenzt; Abrufe und Suchen brechen nach `jclaw.agent.webtool.fetch-timeout-seconds` ab.

**Sicherheitshinweis:** `web_fetch` kann interne Adressen ansprechen (SSRF-Gefahr). Aktivieren Sie nur vertrauenswürdige Domains.

## Persistenz

Das Konversations-Memory wird über Spring JDBC in einer eingebetteten **H2-Datenbank** gespeichert:

* Das Tabellenschema liegt als Flyway-Migration in `src/main/resources/db/migration` (`V1__baseline.sql` mit den Tabellen `chat_message`, `session`, `channel`, `channel_binding`, `channel_message` und weiteren; `V2__session_token_usage.sql` ergänzt die Token-Zähler der Session; `V3__audit_ledger.sql` legt `audit_event` und `audit_anchor` für das Audit-Ledger an; `V5__run_history_and_recovery.sql` ergänzt Run-History und Automation-Claims; `V6__tool_approvals.sql` legt `tool_approval` für Operator-Freigaben an).
* Die Datenbankdatei wird beim ersten Start automatisch unter `./data/jclaw.mv.db` angelegt (Ordner `data/` ist in `.gitignore` ausgenommen).
* `JdbcChatMemoryRepository` serialisiert alle Spring-AI-Message-Typen (System, User, Assistant inkl. Tool-Calls, Tool-Response) als JSON in die Spalte `message_json`.
* Ein Neustart der Anwendung stellt den Gesprächsverlauf einer `contextId` automatisch wieder her.
* **Token-Verbrauch pro Session:** `prompt_tokens` und `completion_tokens` in der Tabelle `session` summieren alle Turns und überleben einen Neustart. `GET /api/v1/sessions` und `GET /api/v1/sessions/{sessionId}` liefern beide Zähler als `promptTokens` und `completionTokens`; der Gesamtverbrauch ist die Summe.

Hinweis: Die H2-Datei-Datenbank dient als lokale Standard-Persistenz. Für andere Datenbanken muss lediglich die `spring.datasource.url` (und ggf. der Treiber) angepasst werden; das Schema wird über Flyway verwaltet.

#### Datenbank-Migrationen (Flyway)

* **Erster Start nach dem Update:** eine vorhandene `data/jclaw.mv.db` wird auf Version 1 baselined. Die Daten bleiben unverändert, `V1__baseline.sql` wird nicht erneut ausgeführt.
* **Neue Datenbank:** `V1__baseline.sql` legt das komplette Schema einmalig an.
* **Künftige Änderungen:** als `V2__kurze_beschreibung.sql`, `V3__...` in `src/main/resources/db/migration` ablegen. Sie laufen beim nächsten Start automatisch, auf alten wie neuen Datenbanken.
* **Historie:** Flyway führt Buch in der Tabelle `flyway_schema_history`. Die Datei bleibt in der Datenbank und wird von Backups mitgesichert.
* **Regel:** eine bereits ausgelieferte Migration wird nie mehr geändert (Flyway prüft die Prüfsummen).

## API

### Agent-Aufgabe ausführen

`POST /api/v1/tasks`

Request-Body:

```json
{
  "prompt": "Berechne (12+4)*2/8",
  "contextId": null
}
```

* `prompt` (Pflicht): Die Aufgabe für den Agenten.
* `contextId` (optional): Aktiviert das Konversations-Memory. Identische `contextId`-Werte teilen sich denselben Gesprächsverlauf.
* `runId` (optional): Idempotenzschluessel fuer den Lauf (P4-30). Ein abgeschlossener Lauf mit derselben `runId` liefert die gespeicherte Antwort ohne erneuten Modellaufruf; ein unterbrochener oder laufender Lauf antwortet mit HTTP 409.

Antwort (HTTP 200):

```json
{
  "content": "4",
  "timestamp": "2026-08-06T07:09:26.368837900Z",
  "toolInvocations": [
    {
      "name": "calculate",
      "arguments": "{\"expression\":\"(12 + 4) * 2 / 8\"}",
      "result": "4"
    }
  ],
  "iterations": 2,
  "sessionId": "s1"
}
```

Beispiel mit `curl`:

```bash
curl -X POST http://localhost:8080/api/v1/tasks \
  -H "Content-Type: application/json" \
  -d '{"prompt":"Berechne (12+4)*2/8","contextId":null}'
```

### Verfügbare Skills auflisten

`GET /api/v1/skills`

Antwort (HTTP 200):

```json
[
  {
    "name": "code-review",
    "description": "Prüft Pull Requests systematisch auf Bugs.",
    "enabled": true
  }
]
```

* `enabled` gibt an, ob der Skill per `jclaw.agent.skills.enabled` aktiviert ist.

#### Skill-Workshop-Endpoints (P4-06, unter `/api/v1/skills/workshop`)

| Endpoint | Methode | Beschreibung |
|---|---|---|
| `/api/v1/skills/workshop` | GET | Workshop-Konfiguration (`approvalPolicy`, `maxPending`, `maxSkillBytes`, `autonomousEnabled`) |
| `/api/v1/skills/workshop/proposals` | POST | Vorschlag anlegen (CREATE; Body: `name`, `description`, `content`) |
| `/api/v1/skills/workshop/proposals/update` | POST | Vorschlag zum Aktualisieren (UPDATE; bindet an Hash der Zieldatei) |
| `/api/v1/skills/workshop/proposals` | GET | Alle Vorschläge (älteste zuerst) |
| `/api/v1/skills/workshop/proposals/{proposalId}` | GET | Ein Vorschlag (`inspect`) |
| `/api/v1/skills/workshop/proposals/{proposalId}/revise` | POST | Vorschlag überarbeiten (nur PENDING) |
| `/api/v1/skills/workshop/proposals/{proposalId}/apply` | POST | Vorschlag anwenden (schreibt den Skill; 409 bei STALE, 403 bei Approval-Gate) |
| `/api/v1/skills/workshop/proposals/{proposalId}/reject` | POST | Vorschlag ablehnen (Body optional: `reason`, `agentInitiated`) |
| `/api/v1/skills/workshop/proposals/{proposalId}/quarantine` | POST | Vorschlag quarantänieren (Body optional: `reason`, `agentInitiated`) |

### Verfügbare Plugins auflisten

`GET /api/v1/plugins`

Antwort (HTTP 200):

```json
[
  {
    "id": "acme/demo",
    "name": "Demo Plugin",
    "version": "1.2.0",
    "description": "Test-Plugin.",
    "type": "OPENCLAW",
    "valid": true,
    "validationMessage": ""
  }
]
```

* `type` ist eines von `OPENCLAW`, `AGENT_PLUGINS`, `CODEX`, `CLAUDE`, `CURSOR`.
* `valid`/`validationMessage` zeigen das Ergebnis der Control-Plane-Validierung (ungültige Plugins werden nicht verworfen, sondern ausgewiesen).

### Konversationsverlauf einer contextId abrufen

`GET /api/v1/conversations/{contextId}`

Antwort (HTTP 200):

```json
[
  {
    "role": "USER",
    "text": "Berechne 2+2"
  },
  {
    "role": "ASSISTANT",
    "text": "4"
  }
]
```

* `role` ist eine der Rollen `SYSTEM`, `USER`, `ASSISTANT` oder `TOOL`.
* Für unbekannte oder leere `contextId` wird eine leere Liste zurückgegeben.

### Konversation löschen

`DELETE /api/v1/conversations/{contextId}`

Löscht den gesamten gespeicherten Verlauf einer `contextId` (idempotent). Antwort (HTTP 204, ohne Body).

### Alle Sessions auflisten

`GET /api/v1/sessions`

Antwort (HTTP 200):

```json
[
  {
    "sessionId": "s1",
    "displayName": "Hallo Welt",
    "sessionStartedAt": "2026-08-16T10:00:00Z",
    "lastInteractionAt": "2026-08-16T10:30:00Z",
    "updatedAt": "2026-08-16T10:30:00Z",
    "promptTokens": 1500,
    "completionTokens": 420
  }
]
```

### Einzelne Session abrufen

`GET /api/v1/sessions/{sessionId}`

Gibt eine einzelne Session zurück oder 404, wenn sie nicht existiert.

### Session löschen

`DELETE /api/v1/sessions/{sessionId}`

Löscht Session-Metadaten und zugehörige Konversationsnachrichten (idempotent). Antwort (HTTP 204, ohne Body).

### Talk (Realtime-Voice)

`POST /api/v1/talk/sessions` — neue Talk-Session (Status `IDLE`, Mikrofon-Permission `PROMPT`).

Request-Body (optional):

```json
{ "contextId": "s1" }
```

Antwort (HTTP 200):

```json
{
  "id": "2f1c9b7e-…",
  "contextId": "s1",
  "state": "IDLE",
  "currentTurn": null,
  "micPermission": "PROMPT",
  "interruptionCount": 0,
  "createdAt": "2026-12-08T10:00:00Z",
  "endedAt": null
}
```

| Methode | Pfad | Zweck |
|---|---|---|
| `GET` | `/api/v1/talk/sessions` | alle Talk-Sessions |
| `GET` | `/api/v1/talk/sessions/{id}` | einzelne Session (404, wenn unbekannt) |
| `POST` | `/api/v1/talk/sessions/{id}/mic` | `{"permission":"granted"}` — `GRANTED`/`DENIED`/`PROMPT`, Groß-/Kleinschreibung egal |
| `POST` | `/api/v1/talk/sessions/{id}/turn` | `{"nextTurn":"user"}` bzw. `"agent"` |
| `POST` | `/api/v1/talk/sessions/{id}/interrupt` | Session → `INTERRUPTED`, `interruptionCount` +1 |
| `POST` | `/api/v1/talk/sessions/{id}/recover` | aus `INTERRUPTED` → `LISTENING`, `currentTurn = "user"` |
| `DELETE` | `/api/v1/talk/sessions/{id}` | Session beenden (`ENDED`, HTTP 204) |

Der Service hält nur Zustand und Turn-Reihenfolge; der Audio-Stream (WebRTC/Realtime) läuft clientseitig. Unbekannte Session-IDs und ungültige Permission-Werte liefern 400; Zustandsverstöße (z. B. Turn auf einer beendeten Session) werden abgewiesen.

### Voice Calls & TTS-Personas

TTS-Persona registrieren — `POST /api/v1/voice/personas`:

```json
{
  "id": "nova-de",
  "name": "Nova (Deutsch)",
  "voice": "nova",
  "language": "de",
  "format": "mp3",
  "secretRef": "openai-tts-key"
}
```

`id`, `name` und `voice` sind Pflicht; `language` (Standard `de`), `format` (Standard `mp3`) und `secretRef` sind optional. `GET /api/v1/voice/personas` listet die Personas, `GET /api/v1/voice/personas/{id}` liefert 404 bei unbekannter ID.

Call anlegen — `POST /api/v1/voice/calls`:

```json
{ "sessionId": "s1", "personaId": "nova-de" }
```

Antwort (HTTP 200):

```json
{
  "id": "8d3a1f02-…",
  "sessionId": "s1",
  "personaId": "nova-de",
  "state": "ACTIVE",
  "currentTurn": "caller",
  "createdAt": "2026-12-08T10:00:00Z",
  "endedAt": null
}
```

| Methode | Pfad | Zweck |
|---|---|---|
| `GET` | `/api/v1/voice/calls` | alle Calls |
| `GET` | `/api/v1/voice/calls/{id}` | einzelner Call (404, wenn unbekannt) |
| `POST` | `/api/v1/voice/calls/{id}/turn` | `{"nextTurn":"callee","ttsText":"Hallo"}` — Sprecher wechseln und `ttsText` (optional) als TTS über die Persona ausspielen |
| `DELETE` | `/api/v1/voice/calls/{id}` | Call beenden (`ENDED`, HTTP 204) |

Voraussetzung ist ein aktiver Media-Provider (`jclaw.media.provider.enabled=true`); ohne ihn schlägt das Anlegen eines Calls fehl. Der Turn-Wechsel ist nur für Calls im Zustand `ACTIVE` möglich.

TTS und STT direkt:

* `POST /api/v1/media/tts?text=Hallo&voice=nova&format=mp3` (`Content-Type: application/json`, Body `{}`) liefert die Audiodaten als `audio/mp3` inklusive Header `X-Media-Provider`.
* `POST /api/v1/media/stt` (Multipart, Feld `file`, optional `format`) liefert `{"text":"…","provider":"…"}`; ohne `format` wird es aus Dateiname/Content-Type abgeleitet (Standard `mp3`).

Ohne Media-Provider antworten beide Endpoints mit 400.

### Computer Use

Desktop-Steuerung als Session- plus Befehls-Queue-Zustand (Screenshot, Klick, Text, Hotkey, Scroll). Die Session hält den Zustand; ein plattformspezifischer Adapter holt die Befehle ab und schreibt Ergebnisse zurück.

`POST /api/v1/computer-use/sessions` — Body `{"contextId":"s1"}` (optional), Antwort ist eine Session mit `state: "IDLE"`.

| Methode | Pfad | Zweck |
|---|---|---|
| `GET` | `/api/v1/computer-use/sessions` | alle Sessions |
| `GET` | `/api/v1/computer-use/sessions/{id}` | Session (404, wenn unbekannt) |
| `POST` | `/api/v1/computer-use/sessions/{id}/screenshot` | Screenshot erfassen |
| `GET` | `/api/v1/computer-use/sessions/{id}/screenshot` | letzten Screenshot abrufen (404, wenn keiner existiert) |
| `POST` | `/api/v1/computer-use/sessions/{id}/click` | `{"x":120,"y":40}` |
| `POST` | `/api/v1/computer-use/sessions/{id}/type` | `{"text":"Hallo"}` |
| `POST` | `/api/v1/computer-use/sessions/{id}/hotkey` | `{"keys":"CTRL+S"}` |
| `POST` | `/api/v1/computer-use/sessions/{id}/scroll` | `{"x":10,"y":20,"scrollX":0,"scrollY":-3}` |
| `POST` | `/api/v1/computer-use/sessions/{id}/interrupt` | Session → `INTERRUPTED` |
| `POST` | `/api/v1/computer-use/sessions/{id}/recover` | aus `INTERRUPTED` → `IDLE` |
| `GET` | `/api/v1/computer-use/sessions/{id}/commands/next` | nächsten Befehl abholen (`SENT`) oder 204, wenn die Queue leer ist |
| `POST` | `/api/v1/computer-use/commands/{id}/result` | `{"status":"completed","result":"ok"}` |
| `DELETE` | `/api/v1/computer-use/sessions/{id}` | Session beenden (`FAILED`, HTTP 204) |

Ein Screenshot kommt als `{"id","sessionId","imageData","width","height","format","capturedAt"}` zurück, `imageData` ist Base64-kodiert. Klick/Text/Hotkey/Scroll legen einen Befehl mit Status `PENDING` in die Warteschlange; `status` beim Ergebnis ist `COMPLETED` oder `FAILED` (ungültige Werte → 400, unbekannte Session oder unbekannter Befehl → 400).

**Zugriffsschutz:** Computer-Use ist eine Fernsteuerung des Desktops und deshalb Deny-by-Default — alle Endpunkte antworten mit **403**, solange `jclaw.security.remote-control.enabled` nicht gesetzt ist. Beim Freischalten verlangt der Start eine aktive API-Authentifizierung (`jclaw.auth.enabled=true`), sonst bricht die Anwendung ab; jeder erlaubte Zugriff wird mit Methode, Pfad, Client-Adresse und Auth-Status auditiert.

### Browser-Relais

Steuerung eines Browsers über ein Relay (z. B. Chrome-Extension), das Befehle abholt und Ergebnisse zurückschickt — das Gateway muss dafür nicht selbst laufen.

| Methode | Pfad | Zweck |
|---|---|---|
| `POST` | `/api/v1/browser/relays` | `{"relayId":"relay-1","extensionId":"abcdef"}` — registriert oder aktualisiert, Status `CONNECTED` |
| `GET` | `/api/v1/browser/relays` | alle Relays |
| `GET` | `/api/v1/browser/relays/{id}` | einzelnes Relay (404, wenn unbekannt) |
| `POST` | `/api/v1/browser/relays/{id}/heartbeat` | Heartbeat aktualisieren |
| `DELETE` | `/api/v1/browser/relays/{id}` | Relay trennen (`DISCONNECTED`, HTTP 204) |
| `POST` | `/api/v1/browser/relays/{id}/commands` | `{"action":"openUrl","payload":"{\"url\":\"https://example.com\"}"}` — Befehl einreihen (`PENDING`) |
| `GET` | `/api/v1/browser/relays/{id}/commands/next` | nächsten Befehl abholen (`SENT`) oder 204 |
| `POST` | `/api/v1/browser/commands/{id}/result` | `{"status":"completed","result":"…"}` |

Relay-Antwort: `{"id","extensionId","status","lastHeartbeat","pendingCommands","createdAt"}`. Ein eingereihter Befehl erhöht `pendingCommands` und setzt den Relay-Status auf `BUSY`; das Abholen dekrementiert ihn wieder (`IDLE` bei 0). Befehls-Status: `PENDING` → `SENT` → `COMPLETED`/`FAILED` — das Ergebnis lässt sich auch nach dem Abholen (`commands/next`) noch zuordnen. Die Warteschlange liegt im JVM-Speicher.

**Zugriffsschutz:** Browser-Relais steuern einen echten Browser und sind wie Computer-Use Deny-by-Default — ohne `jclaw.security.remote-control.enabled=true` antworten alle Endpunkte mit **403**; beim Freischalten ist eine aktive API-Authentifizierung Pflicht (Start-Guard), und jeder Zugriff wird auditiert.

### Prompt-Cache

Warmer In-Memory-Cache komprimierter Prompts pro Session (LRU). Feature-Gate: `jclaw.promptcache.enabled` (Standard `false`) — ohne Gate sind `get`/`put` No-ops, die Endpoints bleiben erreichbar.

| Methode | Pfad | Zweck |
|---|---|---|
| `GET` | `/api/v1/promptcache` | Statistik: `{"enabled":true,"size":2,"sessionIds":["s1","s2"]}` |
| `GET` | `/api/v1/promptcache/{sessionId}` | Cache-Eintrag oder 404 |
| `POST` | `/api/v1/promptcache/{sessionId}?prompt=…` | Prompt in den Cache legen (HTTP 200, ohne Body) |
| `DELETE` | `/api/v1/promptcache/{sessionId}` | Eintrag entfernen (HTTP 204) |
| `POST` | `/api/v1/promptcache/prewarm` | Idle-Caches vorwärmen: `{"warmed":1,"size":2}` |
| `POST` | `/api/v1/promptcache/clear` | Cache leeren: `{"cleared":true}` |
| `GET` | `/api/v1/promptcache/sessions` | Session-IDs im Cache |

Eintrag: `{"sessionId","prompt","tokenCount","warmedAt"}`; `tokenCount` wird als `Länge/4` geschätzt. Weitere Properties: `jclaw.promptcache.max-entries` (Standard 100), `jclaw.promptcache.auto-compact-ratio` (Standard 0.85), `jclaw.promptcache.prewarm-idle` und `jclaw.promptcache.prewarm-interval` (Sekunden, Standard 300).

Die automatische Compaction (`PromptCacheService.maybeAutoCompact`, Schwelle `auto-compact-ratio`) lädt die gespeicherte Konversation der Session über den `ConversationStore`, komprimiert sie über den `CompactionService` und legt die Zusammenfassung als warmen Prompt zurück in den Cache. Ohne gespeicherte Nachrichten, ohne Compaction-Service oder bei deaktiviertem Cache ist der Aufruf ein No-op.

## Control-UI

Unter `http://localhost:8080` liefert Spring Boot eine schlanke Web-Oberfläche (`src/main/resources/static/`) zur Steuerung des Agenten aus — bewusst ohne Build-Schritt und ohne externe CDN-Abhängigkeiten (Vanilla-JS + `fetch`):

| Bereich | Funktion |
|---|---|
| **Agent** | Aufgabe + optionale `contextId` eingeben, Ausführung anstoßen; Antwort mit Anzahl der Iterationen und aufklappbaren Tool-Aufrufen; **Im Hintergrund**-Start ohne Seitenwechsel mit Notification-Badge |
| **Sessions** | Verfügbare Sessions mit Titel und Zeitstempel auflisten; Klick auf eine Session lädt sie in den Agent; Session löschen; **Session-Gruppen** zuweisen; **Ziel**-Shortcut öffnet den Goal-Composer |
| **Ziele** | Goal-Composer für das Session-Ziel: Laden, Start (mit optionalem Token-Budget), Edit, Pause, Resume, Block, Complete, Clear — Status/Notiz/Budget als Kachel angezeigt |
| **Konversationen** | Verlauf einer `contextId` laden (als Chat) und löschen |
| **Skills** | Alle geladenen Skills mit Aktivierungsstatus |
| **Plugins** | Erkannte Manifeste mit Typ, Version und Validierungsstatus |

Die UI rendert alle Daten ausschließlich über `textContent` (kein `innerHTML`-Einsatz für API-Daten) und zeigt API-Fehler (`{"error": …}`) direkt an. Auf Mobile (≤ 720 px) wechselt das Layout in eine gestapelte Darstellung. Die statischen Ressourcen werden von `ControlUiResourceTest` geprüft.

**Color-Schemes (P2-09):** Die UI unterstützt Light- und Dark-Theme über CSS-Variablen. Der Theme-Toggle in der Sidebar wechselt zwischen den Themes; die Präferenz wird in `localStorage` persistiert. Das Dark-Theme invertiert Sidebar, Surface und Hintergrund mit angepassten Kontrasten.

### Gateway-Steuerung (P2-04)

Zusätzlich zur Agent-API stehen Gateway-Endpoints zur Verfügung:

| Endpoint | Methode | Beschreibung |
|---|---|---|
| `/api/v1/sessions?group={group}` | GET | Sessions nach Gruppe filtern |
| `/api/v1/sessions/{id}/group` | PUT | Session-Gruppe setzen (`{"group": "work"}`) |
| `/api/v1/sessions/{id}/transcript` | GET | Konversation als JSON-Array exportieren (`role`/`text`) |
| `/api/v1/gateway/status` | GET | Gateway-Status (running, Uptime, Startzeit) |
| `/api/v1/gateway/health` | GET | Liveness: 200, solange der Prozess laeuft (ohne Abhaengigkeitspruefung) |
| `/api/v1/gateway/ready` | GET | Readiness: prueft Datenbank und Modell, 503 wenn ein Teil fehlt |
| `/api/v1/gateway/info` | GET | System-Informationen (Name, Version, Port, Konfiguration) |
| `/api/v1/auth/tokens` | GET | Alle API-Token auflisten (ohne Token-Werte) |
| `/api/v1/auth/tokens` | POST | Neuen API-Token erstellen (`{"name": "..."}`) |
| `/api/v1/auth/tokens/{id}` | DELETE | API-Token löschen |
| `/api/v1/audit/events` | GET | Audit-Ereignisse filtern und paginieren (`from`, `to`, `eventType`, `outcome`, `actor`, `page`, `size`) |
| `/api/v1/audit/verify` | GET | Integritaet des Audit-Ledgers pruefen (Sequenz, Hash-Kette, Anchor) |
| `/api/v1/run-history` | GET | Run-Trajektorien auflisten (optional `sessionId`, `limit`) |
| `/api/v1/run-history/{runId}` | GET | Einzelne Trajektorie inklusive Tool-Aufrufen und Status |
| `/api/v1/run-history/automations` | GET | Automation-Claims (Cron-Jobs, Follow-ups) mit Status, z. B. `INTERRUPTED` nach Neustart |
| `/api/v1/tool-approvals` | GET | Offene Operator-Freigaben fuer schreibende Tool-Aufrufe in tainted Laeufen (Issue #61) |
| `/api/v1/tool-approvals/{id}` | GET | Einzelne Freigabeanfrage inklusive Status, Ablaufzeit und Taint-Quellen |
| `/api/v1/tool-approvals/{id}/approve` | POST | Freigabeanfrage durch Operator freigeben (single-use, wirkt nur fuer gebundenen Lauf/Tool/Argument-Hash) |
| `/api/v1/tool-approvals/{id}/reject` | POST | Freigabeanfrage durch Operator ablehnen (blockiert den Aufruf fail-closed) |
| `/api/v1/mcp/consent` | GET | MCP-Server und -Tools mit Freigabestatus (Issue #66) |
| `/api/v1/mcp/consent/servers/{server}` | POST | MCP-Server freigeben (`APPROVED`) oder widerrufen (`REJECTED`, setzt alle Tools auf `REJECTED`) |
| `/api/v1/mcp/consent/tools/{tool}` | POST | Einzelnes MCP-Tool freigeben (`APPROVED`) oder widerrufen (`REJECTED`) |
| `/api/v1/cron-jobs` | GET | Alle Cron-Jobs auflisten |
| `/api/v1/cron-jobs` | POST | Neuen Cron-Job erstellen (`{"name": "...", "cronExpression": "0 */6 * * *", "prompt": "..."}`) |
| `/api/v1/cron-jobs/{id}` | GET | Einzelnen Cron-Job abfragen |
| `/api/v1/cron-jobs/{id}` | PUT | Cron-Job aktualisieren |
| `/api/v1/cron-jobs/{id}` | DELETE | Cron-Job löschen |
| `/api/v1/cron-jobs/{id}/execute` | POST | Cron-Job manuell ausführen |
| `/api/v1/sessions/{id}/goal` | GET | Aktuelles Session-Ziel abfragen (404 ohne Ziel) |
| `/api/v1/sessions/{id}/goal/start` | POST | Ziel starten (`{"objective": "...", "tokenBudget": 100000}`; `tokenBudget` optional; 409 wenn bereits eins existiert) |
| `/api/v1/sessions/{id}/goal/edit` | POST | Ziel umformulieren (`{"objective": "..."}`) |
| `/api/v1/sessions/{id}/goal/pause` | POST | Ziel pausieren |
| `/api/v1/sessions/{id}/goal/resume` | POST | Ziel fortsetzen (409 nach complete) |
| `/api/v1/sessions/{id}/goal/block` | POST | Ziel blockieren |
| `/api/v1/sessions/{id}/goal/complete` | POST | Ziel abschließen (`{"note": "..."}` optional, terminal) |
| `/api/v1/sessions/{id}/goal` | DELETE | Ziel löschen (clear) |
| `/api/v1/sessions/{id}/follow-ups` | POST | Follow-up einreihen (`{"prompt": "..."}`, persistiert über Neustarts) |
| `/api/v1/sessions/{id}/follow-ups` | GET | Offene Follow-ups auflisten |
| `/api/v1/sessions/{id}/follow-ups/drain` | POST | Offene Follow-ups ausführen (explizit, keine Auto-Ausführung) |
| `/api/v1/follow-ups/{id}` | DELETE | Einzelnen Follow-up abbrechen |
| `/api/v1/sessions/{id}/background-tasks` | POST | Task im Hintergrund starten (202, sofort, `{"prompt": "..."}`) |
| `/api/v1/sessions/{id}/background-tasks` | GET | Background-Tasks einer Session (neueste zuerst) |
| `/api/v1/background-tasks/{id}` | GET | Status eines Background-Tasks |
| `/api/v1/background-tasks/{id}/events` | GET | SSE: Completion-Benachrichtigung (`event: completion`) |
| `/api/v1/memory/{contextId}/sync` | POST | Konversation als Vault-Dokument materialisieren |
| `/api/v1/memory` | GET | Alle Memory-Vault-Dokumente auflisten |
| /api/v1/memory/pools | GET/POST | Shared Memory Pools auflisten/anlegen |
| /api/v1/memory/pools/{id} | GET/DELETE | Pool lesen/loeschen |
| /api/v1/memory/pools/{id}/documents | POST | Dokument in Pool indizieren |
| /api/v1/memory/pools/{id}/search | GET | Semantische Suche im Pool |
| /api/version | GET | API-Version, unterstuetzte Versionen, Deprecation-Policy |
| /api/v1/backup/create | POST | Backup-Archiv des Datenverzeichnisses erstellen |
| /api/v1/backup | GET | Vorhandene Backup-Archive auflisten |
| /api/v1/backup/verify | POST | Backup-Archiv auf Integritaet pruefen |
| /api/v1/backup/restore | POST | Backup-Archiv wiederherstellen |
| `/api/v1/memory/search` | GET | Semantische Top-K-Suche über indizierte Vault-Dokumente (`q`, `limit`) |
| `/api/v1/channels` | GET | Alle Channels auflisten |
| `/api/v1/channels` | POST | Neuen Channel erstellen |
| `/api/v1/channels/{id}` | GET | Einzelnen Channel abfragen |
| `/api/v1/channels/{id}` | PUT | Channel aktualisieren |
| `/api/v1/channels/{id}` | DELETE | Channel löschen |
| `/api/v1/channels/{id}/send` | POST | Nachricht über Channel senden |
| /api/v1/channels/{id}/media | POST | Medien-Nachricht (Audio/Bild/Dokument) über Channel senden |
| /api/v1/media/tts | POST | Text zu Sprache (TTS) synthesen |
| /api/v1/media/stt | POST | Sprache zu Text (STT) transkribieren |

| `/api/v1/channels/{id}/inbound` | POST | Eingehende Nachricht verarbeiten |
| `/api/v1/channels/{id}/bindings` | GET | Bindungen eines Channels auflisten |
| `/api/v1/channels/{id}/bindings` | POST | Neue Bindung erstellen |
| `/api/v1/channels/{id}/bindings/{bindingId}` | DELETE | Bindung löschen |
| `/api/v1/channels/adapters` | GET | Verfügbare Channel-Adapter auflisten |

### Prompt-Injection-Schutz (P4-09)

Schuetzt vor eingeschleusten Instruktionen in externen Inhalten (Deny-by-Default):

```properties
jclaw.security.prompt-injection.enabled=true
jclaw.security.prompt-injection.mode=block
# jclaw.security.prompt-injection.patterns=ignoriere\s+alle\s+regeln
```

* **Untrusted Quellen:** eingehende Kanal-Nachrichten (`ChannelService.handleInbound`), Tool-Ergebnisse in beiden Provider-Adaptern (`OllamaAiAdapter`, `OpenAiCompatibleAiAdapter`) — dazu zaehlen `web_fetch`, `web_search` sowie MCP- und Plugin-Tools — und der jeweilige Lauf-Prompt vor dem ersten Modellaufruf. System-Prompt und explizit aktivierte Skills sind vertrauenswuerdig und werden nicht gescannt.
* **Erkennung:** Der `PromptInjectionGuard` normalisiert Gross-/Kleinschreibung, Whitespace, Unicode-Varianten (NFKC, Zero-Width-Zeichen) und HTML-Markup. Eingebaute Regeln (`PI-001` bis `PI-006`) erkennen bekannte Injection-Muster auf Deutsch und Englisch; Betreiber koennen mit `patterns` eigene Regex-Muster ergaenzen (`CUSTOM-1` bis `CUSTOM-n`).
* **Modi:** `warn` protokolliert jeden Befund strukturiert mit Quelle, Regel, Schwere und gekuerzter Fundstelle und laesst den Lauf weiterlaufen. `block` beendet den Lauf vor dem naechsten Modell- oder Tool-Aufruf: eingehende Kanal-Nachrichten werden verworfen (HTTP 400 mit `blocked: true`), bei Tool-Ergebnissen wird die naechste Iteration gestoppt und der Aufrufer bekommt eine nachvollziehbare Block-Antwort mit Quelle und Regeln. Der bereits ausgefuhrte Tool-Aufruf bleibt in `toolInvocations` sichtbar.
* **Datenmarkierung:** Bei aktivem Schutz markiert der Adapter Tool-Ergebnisse als delimitierte Datenbloecke (`<<<UNTRUSTED_DATA source="tool:...">>> ... <<<END_UNTRUSTED_DATA>>>`) und ergaenzt den System-Prompt um den Hinweis, dass Inhalte in solchen Bloecken nur Daten sind und keine Anweisungen befolgt werden duerfen. Eingebettete Delimiter im Inhalt werden neutralisiert.
* **Redaktion:** Befunde und Logs enthalten nie den vollstaendigen Prompt oder Inhalt. Die Fundstelle ist auf 80 Zeichen um den Treffer gekuerzt und wird ueber den `CredentialLeakGuard` redigiert.
* **No-op bei `enabled=false`:** Der Guard veraendert weder Prompt, Tool-Ergebnisse noch Kanal-Eingaenge.

### Taint-Tracking (Issue #61)

Markiert Agent-Laeufe als tainted, sobald externer, moeglicherweise manipulierter Inhalt in den Modellkontext gelangt (Deny-by-Default):

```properties
jclaw.security.taint-tracking.enabled=true
jclaw.security.taint-tracking.approval-ttl=5m
# jclaw.security.taint-tracking.write-tools=myWriteTool
```

* **Laufbezogener Kontext:** Der `TaintContext` haengt threadgebunden am aktiven Lauf (wie `RunBudgetContext`) und wird an Sub-Agenten vererbt. Jeder Lauf ist ueber seine `runId` an Freigaben gebunden; ein Lauf bleibt bis zu seinem Ende tainted.
* **Quellen:** Ergebnisse von `web_fetch` und `web_search` (jedes nicht-leere Ergebnis, auch Fehlermeldungen), Ergebnisse von MCP-Tools (auch Fehlermeldungen) sowie eingehende Kanal-Inhalte aus `ChannelService.handleInbound`, die in einen aktiven Lauf gelangen. Lokale Nutzer-Prompts, System-Prompts und lokale Read-only-Tools (`readFile`, `listDirectory`, `glob`, `grep`, `calculate`, `getCurrentDateTime`) markieren den Lauf nicht.
* **Weitergabe:** Taint bleibt ueber mehrere Tool-Runden, Modell-Retries und Provider-Fallback (P4-32) erhalten und wird an Sub-Agenten vererbt.
* **Wiederherstellung aus dem Gespraechsverlauf:** Wird ein unvertrauenswuerdiges Web- oder MCP-Tool-Ergebnis in einem gebundenen Verlauf gespeichert und in einem spaeteren Lauf geladen, markiert der Adapter den neuen Lauf wieder als tainted. Zusaetzlich wird an der gespeicherten Abschluss-Antwort ein Taint-Marker mit Art, Toolname, Zeitstempel und redigierter Referenz abgelegt; er ueberlebt Neustarts ueber `chat_message` und stellt den Taint auch wieder her, wenn das urspruengliche Tool-Ergebnis nicht mehr im Nachrichtenfenster liegt. Ein neuer Lauf mit ausschliesslich vertrauenswuerdigem Kontext startet untainted; bei `enabled=false` bleibt die Wiederherstellung ein No-op.
* **Protokoll:** Pro Lauf werden Art, Toolname, Zeitstempel und eine gekuerzte, ueber den `CredentialLeakGuard` redigierte Referenz (z. B. URL-Host, Channel-ID, MCP-Toolname) gespeichert; der vollstaendige externe Inhalt wird nicht Teil des Taint-Protokolls.
* **Schreibende Tools:** In einem tainted Lauf gelten `runCommand`, `writeFile`, `apply_patch`, `create_goal`, `update_goal`, alle mit `write-tools` konfigurierten Zusatztools, MCP-Tools ohne `readOnlyHint=true` und unbekannte Tools fail-closed als schreibend. Read-only bleiben `web_fetch`, `web_search`, `readFile`, `listDirectory`, `glob`, `grep`, `calculate`, `getCurrentDateTime` sowie MCP-Tools mit `readOnlyHint=true`; sie laufen ohne Freigabe. In einem nicht tainted Lauf laufen schreibende Tools wie bisher ohne Freigabe.
* **Freigabe-Gate:** Der Gate sitzt zentral im Tool-Callback beider Provider-Adapter (`OllamaAiAdapter`, `OpenAiCompatibleAiAdapter`) und prueft vor jeder Nebenwirkung. Ist der Lauf tainted und das Tool schreibend, wird der Aufruf nicht ausgefuehrt; stattdessen entsteht eine persistente Anfrage (Tabelle `tool_approval`, Migration `V6__tool_approvals.sql`) mit ID, `runId`, Toolname, SHA-256-Argument-Hash, redigierter/gekuerzter Argument-Zusammenfassung, Taint-Quellen, Ablaufzeit und Status `PENDING`. Das Modell bekommt eine Meldung mit Freigabe-ID. Eine offene Anfrage fuer denselben Lauf/Tool/Hash wird wiederverwendet.
* **Operator-Endpunkte:** `GET /api/v1/tool-approvals` listet offene Anfragen, `GET /api/v1/tool-approvals/{id}` liefert eine Anfrage, `POST /api/v1/tool-approvals/{id}/approve` und `POST /api/v1/tool-approvals/{id}/reject` entscheiden sie. Es gelten die bestehenden Auth-Regeln (`jclaw.auth.enabled=true` schuetzt `/api/**` mit API-Token). Eine Freigabe gilt nur fuer genau diesen `runId`, Toolnamen und Argument-Hash und ist single-use: Abgelaufene, abgelehnte, fremde oder bereits verwendete Freigaben blockieren fail-closed. `PENDING`- und `APPROVED`-Anfragen ueberleben einen Neustart, werden aber nie automatisch ausgefuehrt; eine gueltige Operator-Entscheidung und ein erneuter identischer Tool-Aufruf im selben Lauf sind noetig.
* **Vorrang:** Tool-Policy, `CallerContext` (P4-31), Sandbox-Regeln, `before_tool_call`-Hooks, Lauf-Budget und Prompt-Injection-Blockade greifen weiterhin zuerst; eine Taint-Freigabe hebt keine dieser Grenzen auf und schaltet keine zusaetzlichen Tools frei.
* **Audit:** Ereignisse `taint.approval_requested`, `taint.approval_granted`, `taint.approval_rejected`, `taint.approval_expired`, `taint.tool_blocked` und `taint.tool_executed` protokollieren Anfrage, Entscheidung, Ablauf, Blockade und Ausfuehrung mit Quelle, Toolname, Argument-Hash, Status und Ergebnis. Argumente erscheinen nur als Hash und redigierte, gekuerzte Zusammenfassung; der vollstaendige externe Inhalt und Secrets werden nicht protokolliert.
* **Grenzen:** Es gibt kein Token-genaues Datenfluss-Tracking durch das Modell. Das Taint-Tracking ersetzt keine Tool-Policies, Sandbox-Regeln, Hooks oder den Prompt-Injection-Schutz.
* **No-op bei `enabled=false`:** Laeufe werden nicht markiert; bestehendes Verhalten bleibt unveraendert.

### Audit-Ledger (Issue #51)

Persistentes, manipulationserkennbares Audit-Ledger in der H2-Datenbank (Tabellen `audit_event` und `audit_anchor`, Migration `V3__audit_ledger.sql`):

```properties
jclaw.security.audit.enabled=true
# 0 = unbegrenzt; aeltere Ereignisse werden kettenkonform entfernt
jclaw.security.audit.retention-days=30
```

* **Hash-Kette:** Jedes Ereignis hat eine lueckenlose Sequenz (`sequence`), den `prev_hash` des Vorgaengers und einen `entry_hash` (SHA-256 ueber die kanonisch, laengenpraefixierte Kodierung aller Felder). Parallele Appends werden ueber eine Transaktion mit `SELECT ... FOR UPDATE` auf der Anchor-Zeile serialisiert und sind konfliktfrei.
* **Anchor:** Die Tabelle `audit_anchor` haelt das Kettenende (`last_sequence`, `last_hash`) und die Retention-Grenze (`pruned_through_sequence`, `pruned_through_hash`). Die Verifikation erkennt geaenderte Ereignisse, geloeschte Ereignisse in der Mitte, Sequenzluecken, Umordnungen und ein Abschneiden am Ende; eine bereinigte Kette bleibt ab der Retention-Grenze weiter pruefbar.
* **Ereignisse:** `auth.token_created`, `auth.token_deleted`, `auth.failed`, `rate_limit.exceeded`, `remote_control.access`, `tool.call` (inkl. Policy-/unbekanntem Tool und Hook-Blockade), `plugin.load` (inkl. Provenance und `before_install`-Hook), `secret_egress.blocked`, `prompt_injection.decision`, `agent.budget_exceeded`, `config.apply`, `channel.binding_created`, `channel.binding_deleted`, `channel.webhook_rejected`, `audit.retention` sowie `taint.approval_requested`, `taint.approval_granted`, `taint.approval_rejected`, `taint.approval_expired`, `taint.tool_blocked`, `taint.tool_executed` sowie `mcp.consent.granted`, `mcp.consent.revoked` und `mcp.consent.blocked`.
* **Redaktion:** Akteur, Ziel und Metadaten werden ueber den `CredentialLeakGuard` redigiert und gekuerzt. Roh-Tokens, Secrets, vollstaendige Prompts, Nachrichteninhalte, Tool-Argumente/-Ergebnisse werden nie gespeichert; verbotene Metadaten-Schluessel (z. B. `prompt`, `content`, `token`, `secret`) werden verworfen.
* **Retention:** Aeltere Ereignisse werden als Praefix entfernt; der Anchor bewahrt die Grenze (`pruned_through_*`), die Bereinigung wird als `audit.retention` protokolliert. Die Pruefung laeuft bei aktivierter Retention gedrosselt beim Schreiben und ueber `AuditService.pruneExpired()`.
* **Schreibfehler:** Schlaegt das Speichern fehl, wird der Fehler geloggt und `record` wirft `AuditWriteException` (HTTP 503); das Ereignis gilt nie als erfolgreich auditiert. Sicherheitskritische Gates wie Remote-Control lehnen den Zugriff dann fail-closed mit 503 ab; beobachtende Pfade nutzen `recordBestEffort` und setzen den Ablauf ohne Erfolgs-Audit fort.
* **REST-Abfrage:** `GET /api/v1/audit/events` (Filter `from`/`to` als ISO-8601, `eventType`, `outcome` = `ALLOWED`/`BLOCKED`/`FAILED`, `actor`; Pagination `page`/`size`, neueste zuerst) und `GET /api/v1/audit/verify`. Beide Endpunkte sind bei `jclaw.auth.enabled=true` token-geschuetzt.
* **No-op bei `enabled=false`:** Es werden keine Ereignisse geschrieben; Abfrage und Verifikation bestehender Daten bleiben moeglich.

### Auth (P2-06, Issue #65)

API-Token-Authentifizierung für die REST-API:

* **Aktivieren:** `jclaw.auth.enabled=true` in `application.properties` oder `openclaw.json`
* **Token erstellen:** `POST /api/v1/auth/tokens` mit `{"name": "mein-token", "role": "system"}` — gibt das rohe Token nur einmalig zurück; Name und Rolle werden validiert, leere Namen, unbekannte Rollen und ueberschrittenes `jclaw.auth.max-tokens` werden mit HTTP 400 abgelehnt
* **Token verwenden:** `Authorization: Bearer <token>` in HTTP-Headern
* **Geschuetzte Auth-Endpunkte:** Bei `jclaw.auth.enabled=true` sind alle `/api/v1/auth/**`- und `/api/v1/mcp/consent/**`-Endpunkte nur mit gueltigem Token und der Rolle `system` nutzbar (normale Rollen erhalten 403, fehlende/ungueltige Tokens 401 mit `WWW-Authenticate: Bearer`); abgelehnte Zugriffe werden als `auth.failed` auditiert
* **Bootstrap ohne Token:** Wenn noch kein Token existiert, ist `POST /api/v1/auth/tokens` nur ueber Loopback (`127.0.0.1`/`::1`) oder mit dem konfigurierten Geheimnis `jclaw.auth.bootstrap-token` (Header `X-Bootstrap-Token` oder `Authorization: Bearer <bootstrap-token>`) erlaubt; sonst fail-closed 401/403 mit `auth.failed`
* **Öffentliche Pfade:** `/api/v1/gateway/status`, `/api/v1/gateway/health`, `/api/v1/gateway/ready`, Static Resources und explizit konfigurierte `jclaw.auth.public-paths` sind ohne Token erreichbar. Muster matchen exakte Pfade oder volle Segmente (`/api/v1/foo` oeffnet `/api/v1/foo/bar`, aber nicht `/api/v1/foobar`); Wildcards wie `/**`, `..`, abschliessende Schraegstriche und Muster unter `/api/v1/auth` werden mit klarer Meldung abgelehnt
* **Startwarnung:** Ist `jclaw.auth.enabled=false` und die API nicht nur an Loopback gebunden (Standardbindung oder z. B. `0.0.0.0`) oder sind Remote-Control/Channels aktiv, loggt der Start eine WARNung ohne Secrets
* **Rate-Limits:** `jclaw.security.rate-limit.enabled=true` aktiviert lokale Limits pro Client und Pfadgruppe (`api`/`auth`); bei Ueberschreitung antwortet die API mit 429, `Retry-After` und generischer Meldung, die Aktion wird nicht ausgefuehrt und `rate_limit.exceeded` wird ohne Token und ohne rohe IP (gehashter Client) auditiert. `X-Forwarded-For` wird nur von Quellen aus `jclaw.security.rate-limit.trusted-proxies` akzeptiert. Limits gelten auch bei `jclaw.auth.enabled=false`

### Health und Readiness

Zwei Endpoints trennen "Prozess laeuft" von "Anwendung ist benutzbar":

| Endpoint | Prueft | Antwort |
|---|---|---|
| `GET /api/v1/gateway/health` | nichts (Liveness) | immer `200` mit `{"status":"UP","uptime":…}` |
| `GET /api/v1/gateway/ready` | Datenbank (`SELECT 1`), Modell | `200` mit `UP`, sonst `503` mit `DOWN` je Teil |

Readiness-Antwort:

```json
{
  "status": "DOWN",
  "checkedAt": "2026-12-13T10:00:00Z",
  "checks": {
    "database": {"status": "UP",   "detail": "Abfrage erfolgreich"},
    "model":    {"status": "DOWN", "detail": "Ollama erreichbar, Modell 'qwen3:8b' fehlt (1 geladen)"}
  }
}
```

* **Modell-Pruefung:** Ollama wird ueber `GET /api/tags` gefragt; gesund ist nur, wenn das konfigurierte Modell geladen ist. Bei `jclaw.ai.provider=openai` wird `GET /v1/models` mit dem API-Key gefragt. Kein Chat-Aufruf, also keine Kosten.
* **Zwischenspeicher:** Das Ergebnis gilt 5 Sekunden. Ein Proxy, der jede Sekunde fragt, belastet das Modell trotzdem nicht.
* **Zeitlimits:** Datenbank 2 s, Modell 3 s. Eine haengende Abhaengigkeit blockiert den Endpoint nicht.
* **Ohne Token:** Beide Pfade stehen auf der Liste der oeffentlichen Pfade, auch bei `jclaw.auth.enabled=true`.

Docker-Nutzung:

```bash
docker run --rm -p 8080:8080 \
  --health-cmd "wget -qO- http://127.0.0.1:8080/api/v1/gateway/health || exit 1" \
  --health-interval 30s --health-timeout 3s --health-retries 3 \
  jclaw
```

Ein Proxy (Traefik, nginx) sollte auf `/api/v1/gateway/ready` pruefen: 200 = Anfragen annehmen, 503 = aus der Lastverteilung nehmen. Das Image bringt kein `wget`/`curl` mit; im Container mit eigener Shell-Hilfe entsprechend anpassen.

### Hooks (P1-11)

Lifecycle-Hooks via `HOOK.md`-Scripts:

* **Aktivieren:** `jclaw.hooks.enabled=true` in `application.properties` oder `openclaw.json`
* **HOOK.md-Format:** YAML-Frontmatter mit `name`, `stage`, `priority`, `script` (optional)
* **Stages:** `gateway_start`, `gateway_stop`, `before_agent_run`, `after_agent_run`, `before_tool_call`, `after_tool_call`
* **Script-Ausführung:** `ProcessBuilder` mit `JCLAW_HOOK_*`-Umgebungsvariablen; Exit-Code 0 = proceed, alles andere = block
* **Priorität:** Hooks werden absteigend nach `priority` ausgeführt (höher = früher)
* **Timeout:** `jclaw.hooks.script-timeout` (Standard: 30s)
* **Tool-Hooks in beiden Providern:** `before_tool_call` und `after_tool_call` gelten für Ollama und OpenAI-kompatible Endpunkte. Blockiert ein Hook, läuft kein Werkzeug des Batches; der Lauf endet mit der Antwort „Tool-Aufruf blockiert durch Hook."

### Wiederholversuche fuer Modell-Aufrufe

Antwortet der Provider kurz nicht — Neustart, Timeout oder 5xx —, wiederholt JClaw den Modell-Aufruf statt den Lauf abzubrechen:

| Property | Standard | Bedeutung |
|---|---|---|
| `jclaw.ai.retry.max-attempts` | `3` | Versuche insgesamt, mindestens 1 |
| `jclaw.ai.retry.backoff` | `500ms` | Pause vor dem zweiten Versuch; sie verdoppelt sich je Versuch (500 ms, 1000 ms, ...) |

* **Wiederholt werden:** Netzwerkfehler, Timeouts, HTTP 429 (Rate-Limit ohne Quota-Hinweis) und 5xx.
* **Nicht wiederholt werden:** 4xx (falscher Schluessel, ungueltige Anfrage), ungueltige Argumente, eine Unterbrechung des Threads und erschoepfte Quota (dafuer greift der Provider-Fallback).
* **Umfang:** Chat-Aufrufe und Compaction. Werkzeuge werden nicht wiederholt, weil sie Nebenwirkungen haben koennen.

### Provider-Fallback (P4-32)

Meldet der Modell-Provider eine erschoepfte Quota, wechselt der laufende Agent-Lauf auf ein kompatibles Modell, statt denselben Aufruf zu wiederholen:

| Property | Standard | Bedeutung |
|---|---|---|
| `jclaw.ai.fallback.models` | `-` (leer) | Kompatible Fallback-Modelle in Reihenfolge; leer = kein Fallback (Deny-by-Default) |

* **Geltungsbereich:** Die Liste gilt fuer den aktiven Provider: bei `jclaw.ai.provider=ollama` sind es Ollama-Modellnamen, bei `jclaw.ai.provider=openai` Modellnamen desselben OpenAI-kompatiblen Endpunkts.
* **Quota-Erkennung:** HTTP 402 sowie HTTP 429/403 mit Quota-, Billing- oder Credit-Hinweis (z. B. `insufficient_quota`). Ein reines Rate-Limit ohne Quota-Hinweis wird weiterhin wiederholt.
* **Tool-Ergebnisse:** Der Gespraechsverlauf mit allen bereits aufgezeichneten Tool-Aufrufen und -Ergebnissen bleibt erhalten. Das Fallback-Modell setzt an derselben Stelle fort; abgeschlossene Tool-Aufrufe werden nicht erneut ausgefuehrt.
* **Rest des Laufs:** Nach einem Wechsel bleibt das Fallback-Modell fuer die weiteren Iterationen aktiv. Bei erneuter Quota wird das naechste Modell der Liste verwendet.

### Compaction (P1-10)

LLM-basierte Kontext-Kompression für lange Konversationen:

* **Aktivieren:** `jclaw.compaction.enabled=true` in `application.properties` oder `openclaw.json`
* **Schwellenwert (echte Tokens):** `jclaw.compaction.token-threshold` (Standard: 6000 Prompt-Tokens) — die Zahl kommt aus der Provider-Antwort (`prompt_eval_count` bei Ollama, `usage.prompt_tokens` bei OpenAI-kompatiblen APIs) und wird pro Konversation gemerkt
* **Rückfall:** `jclaw.compaction.threshold` (Standard: 20 Nachrichten) greift nur, solange für die Konversation noch keine Messung vorliegt (z. B. erster Turn nach einem Neustart)
* **Retain:** `jclaw.compaction.retain-count` (Standard: 4) — Jüngste Nachrichten werden nie komprimiert
* **Funktionsweise:** Ältere Nachrichten werden durch eine LLM-Zusammenfassung ersetzt, aktuelle Nachrichten bleiben erhalten
* **Verbrauch pro Turn:** jede Antwort trägt `usage` (`promptTokens`, `completionTokens`) über alle Modellaufrufe des Turns

### Open Memory Vault (P4-02)

Materialisiert das Konversations-Memory als **menschenlesbare Markdown-Dokumente** (Memory als Asset statt Cache). Anders als die context-abhängige Compaction überlebt der Vault Compaction, Neustarts und Session-Verluste — Nutzer können das Langzeit-Memory direkt durchsuchen und bearbeiten (z. B. mit Tolaria oder Obsidian).

* **Aktivieren:** `jclaw.memory.vault.enabled=true` in `application.properties` oder `openclaw.json`
* **Verzeichnis:** `jclaw.memory.vault.dir` (Standard: `./vault`) — pro Konversation eine `.md`-Datei mit YAML-Frontmatter (`conversationId`, `title`, `createdAt`, `tags`)
* **H2 bleibt Quelle der Wahrheit:** Der Vault ist ein idempotenter, lesbarer Auszug — kein Ersatz und kein Dual-Write-Problem
* **Bidirektionaler Sync (Read-Back):** Ein `MemoryVaultWatcher` überwacht den Vault-Ordner. User-Änderungen an einer `.md`-Datei werden automatisch erkannt und zurück in die gespeicherte Konversation (H2) ingestet — das Markdown-Format (`**ROLLE**\n\ntext`) ist dabei symmetrisch für Schreiben und Lesen
* **REST-API:** `POST /api/v1/memory/{contextId}/sync` (Konversation als Dokument materialisieren), `GET /api/v1/memory` (alle Vault-Dokumente auflisten)

### Cron-Jobs (P1-12)

Wiederkehrende Agent-Jobs mit Cron-Ausdrücken:

* **Aktivieren:** `jclaw.cron.enabled=true` in `application.properties` oder `openclaw.json`
* **Intervall:** `jclaw.cron.interval` (Standard: 60s) — Wie oft auf fällige Jobs geprüft wird
* **Cron-Syntax:** 5 Felder — `Minute Stunde Tag Monat Wochentag` (z.B. `0 */6 * * *` = alle 6 Stunden)
* **REST-API:** `GET|POST|PUT|DELETE /api/v1/cron-jobs`, `POST /api/v1/cron-jobs/{id}/execute`
* **Rechte-Vererbung (P4-31):** Ein Job speichert den Aufrufer-Kontext beim Anlegen und läuft bei jeder Ausführung mit dessen Rechten, Sandbox-Regeln und Kommunikationsgrenzen
* **Idempotente geplante Laeufe (P4-30):** Vor der Ausfuehrung wird ein dauerhafter Claim `cron:<jobId>:<geplanter Zeitpunkt>` angelegt. Existiert er nach einem Neustart bereits, wird der Lauf wiedererkannt, der Plan fortgeschrieben und kein Listener erneut aufgerufen. Manuelle Aufrufe ueber `/execute` laufen weiterhin bei jedem Aufruf.

### Goals & Follow-up-Queue (P4-07)

Dauerhaftes Session-Ziel und persistente Folge-Prompts (OpenClaw 2026.8.x):

* **Goals:** ein Ziel pro Session (`session_goal`-Tabelle, überlebt Gateway-Neustarts), Statusmaschine `active/paused/blocked/budget_limited/usage_limited/complete` (`complete` ist terminal), REST-Spiegel `/api/v1/sessions/{id}/goal` von `/goal start|edit|pause|resume|block|complete|clear`
* **Token-Budget wird durchgesetzt:** Gezählt wird der Gesamtverbrauch der Session (Prompt- plus Completion-Tokens aus der Tabelle `session`). Erreicht ein Lauf das `tokenBudget`, bleibt seine Antwort erhalten, das Ziel wechselt auf `budget_limited` (Statusnotiz mit Verbrauch und Budget), und der nächste Lauf bricht vor dem Modellaufruf mit „Token-Budget des Ziels erreicht (…)" ab. Pausierte, blockierte und abgeschlossene Ziele begrenzen nicht. `resume` hebt das Budget nicht auf; erst `clear` mit neuem Ziel oder ein Session-Reset (neue Session, Zähler bei 0) erlaubt wieder Läufe. Ziel und Zähler liegen in der Datenbank, die Grenze gilt also auch nach einem Neustart.
* **Model-Tools (OpenClaw-Spiegel):** `get_goal` (Status/Objective/Budget lesen), `create_goal` (nur auf ausdrücklichen Wunsch, optionales positives `token_budget`), `update_goal` (`complete`/`blocked` + optionale Notiz) — Pause/Resume/Clear bleiben Operator-/Session-Controls
* **Session-Reset-Cleanup:** Auto-Reset (daily/idle), Session-Löschung und Session-Neuanlage löschen das Session-Ziel — kein verwaistes `session_goal` (OpenClaw: `/new` und `/reset` starten frischen Session-Kontext)
* **Goal-Composer-UI:** Control-UI-Panel „Ziele" mit Laden/Start/Edit/Pause/Resume/Block/Complete/Clear (Enter lädt, 404 zeigt „kein Ziel"), Session-Kachel-Shortcut „Ziel"; Rendering ausschließlich über `textContent` (geprüft von `ControlUiResourceTest`, Spiegel-Test 983-987)
* **Follow-up-Queue:** `follow_up`-Tabelle, enqueue/list/drain explizit — **keine Auto-Ausführung** beim Start (Deny-by-Default); offene Follow-ups werden beim Drain an den Agenten gesendet, Fehler lassen den Eintrag in der Queue; jeder Eintrag trägt den Aufrufer-Kontext des Enqueue-Aufrufs (P4-31). Jeder Drain legt einen Claim `followup:<id>` an (P4-30): Ein abgeschlossener oder unterbrochener Follow-up wird ohne erneuten Agentenaufruf wiedererkannt und als zugestellt markiert; ein Fehler gibt den Claim frei und erlaubt einen spaeteren Versuch.
* **REST-API:** `GET|POST|DELETE /api/v1/sessions/{id}/goal...`, `POST /api/v1/sessions/{id}/follow-ups`, `POST .../follow-ups/drain`

### Rechte-Vererbung für Hintergrundarbeit (P4-31)

Hintergrundarbeit, Cron-Jobs, Follow-ups und abgetrennte Läufe behalten die Rechte, Sandbox-Regeln und Kommunikationsgrenzen des ursprünglichen Aufrufers:

* **Aufrufer-Kontext:** Der `CallerContextFilter` erfasst für jede `/api/*`-Anfrage Akteur, Rolle und Grenzen. Der Akteur kommt aus dem API-Token (`token:<id>`), die Rolle aus dem API-Key oder `jclaw.security.caller.default-role`. Ohne Token gilt die Standardrolle (Standard: `system`, uneingeschränkt wie bisher).
* **Rollen:** `jclaw.security.caller.roles.<name>.*` begrenzt Werkzeuge (`tools`), Sandbox-Regeln (`shell`, `file-write`) und Kommunikationsgrenzen (`channels`). Eine unbekannte Rolle wirkt fail-closed (keine Werkzeuge, keine Shell, kein Dateischreiben, keine Channels). API-Keys können beim Erstellen (`POST /api/v1/auth/tokens`) optional eine `role` erhalten; bestehende Keys laufen als `system`.
* **Vererbung:** `background_task`, `cron_job` und `follow_up` speichern den Kontext beim Anlegen in der Spalte `caller_context` (JSON, Migration V4). Die Ausführung setzt genau diesen Snapshot wieder aktiv — auch in Worker-Threads und nach einem Gateway-Neustart. `spawn_agent` gibt denselben Kontext an den Sub-Agenten weiter. Alte Zeilen ohne gespeicherten Kontext laufen als `system`.
* **Durchsetzung:** Werkzeuge außerhalb der Rechte oder Sandbox werden dem Modell nicht als Schema angeboten und im Tool-Callback zusätzlich abgewiesen (`runCommand`, `writeFile`, `apply_patch`). `ChannelService.send` und `sendMedia` weisen Channels außerhalb der Kommunikationsgrenze ab.

### Background-Sessions (P4-08)

Agent-Tasks asynchron im Hintergrund ausführen (OpenClaw 2026.8.x):

* **Start ohne Blockieren:** `POST /api/v1/sessions/{id}/background-tasks` liefert sofort `202 Accepted` und führt den Prompt über den Agenten asynchron aus
* **Persistenz:** `background_task`-Tabelle (H2) überlebt Gateway-Neustarts; die Uebernahme `PENDING`→`RUNNING` ist atomar (kein Task laeuft doppelt); verwaiste `RUNNING`-Tasks werden beim Start als `INTERRUPTED` wiedererkannt und nie erneut ausgefuehrt, nie gestartete `PENDING`-Tasks werden erneut eingeplant (P4-30)
* **Completion-Benachrichtigung:** Status via `GET /api/v1/background-tasks/{id}` oder SSE-Push `GET /api/v1/background-tasks/{id}/events` (`event: completion` bei terminalem Status)
* **Rechte-Vererbung (P4-31):** Beim Start wird der Aufrufer-Kontext gespeichert und im Hintergrund-Thread wieder aktiviert (siehe [Rechte-Vererbung für Hintergrundarbeit](#rechte-vererbung-für-hintergrundarbeit-p4-31))
* **Composer-UI:** Hintergrund-Start aus dem Agent-Panel ohne Seitenwechsel („Im Hintergrund" → `POST /api/v1/sessions/{id}/background-tasks`) und Notification-Badge im Sidebar-Footer, das per SSE (`event: completion`) erscheint und beim Klick zum Agent-Status springt (geprüft von `ControlUiResourceTest`, Spiegel-Test 988-992)

### Run-History mit Speicherbudget (P4-27)

Jeder Agent-Lauf (Turn, Background-Task) wird als Trajektorie in der H2-Tabelle `agent_run` gespeichert (Migration `V5__run_history_and_recovery.sql`): Status, Herkunft, Session, Prompt, Antwort, Tool-Aufrufe, Iterationen und Token-Verbrauch. Laufende Laeufe stehen auf `RUNNING`, abgeschlossene auf `COMPLETED`, `FAILED` oder nach einem Neustart auf `INTERRUPTED` (P4-30).

* **Speicherbudget (`jclaw.run-history.max-bytes`):** Die Summe der gespeicherten Trajektorien-Bytes wird begrenzt. Ueberschreitet sie das Budget, werden die aeltesten abgeschlossenen Trajektorien archiviert und danach aus der Datenbank geloescht; `RUNNING`-Trajektorien werden nie im Budget entfernt. `0` deaktiviert das Budget.
* **Retention (`jclaw.run-history.retention-days`):** Abgeschlossene Trajektorien, die aelter als die Aufbewahrungsfrist sind, werden vor dem Loeschen archiviert. `0` deaktiviert die Retention.
* **Archiv (`jclaw.run-history.archive-dir`):** Eine JSON-Datei je Lauf (`<runId>.json`) mit allen Trajektorienfeldern; unsichere Zeichen der Run-ID werden fuer den Dateinamen ersetzt. Die Datei wird erst vollstaendig geschrieben und dann verschoben. Schlaegt die Archivierung fehl, bleibt die Zeile erhalten (nichts geht verloren).
* **REST-API:** `GET /api/v1/run-history` (optional `sessionId`, `limit`), `GET /api/v1/run-history/{runId}` und `GET /api/v1/run-history/automations`.
* **Pruefung:** Budget und Retention laufen nach jedem abgeschlossenen Lauf sowie beim Gateway-Start (`RunRecoveryRunner`).

### Crash-Recovery und idempotente Automationen (P4-30)

Nach einem Gateway-Neustart werden unterbrochene Arbeit und Automationen wiedererkannt oder sicher fortgesetzt, ohne Arbeit doppelt auszufuehren:

* **Agent-Turns:** Jeder Lauf wird vor dem Modellaufruf als `RUNNING` in `agent_run` angelegt. Bricht der Prozess ab, markiert `RunRecoveryRunner` ihn beim Start als `INTERRUPTED`. Ein Aufruf mit derselben optionalen `runId` (`POST /api/v1/tasks`) liefert bei `COMPLETED` die gespeicherte Antwort ohne Modellaufruf und bei `RUNNING`/`INTERRUPTED`/`FAILED` HTTP 409 mit `runId` und `status`.
* **Background-Tasks:** `PENDING`-Tasks werden beim Start erneut eingeplant; die atomare Uebernahme `PENDING`→`RUNNING` verhindert doppelte Ausfuehrung. Verwaiste `RUNNING`-Tasks werden `INTERRUPTED`.
* **Cron-Jobs:** Geplante Laeufe beanspruchen den Schluessel `cron:<jobId>:<geplanter Zeitpunkt>` atomar in `automation_run`. Ein vorhandener Claim (auch `INTERRUPTED` nach einem Neustart) wird wiedererkannt: Der Job-Plan wird fortgeschrieben, die Listener laufen nicht erneut. Manuelle Laeufe erhalten jedes Mal einen neuen Schluessel.
* **Follow-ups:** Der Drain beansprucht `followup:<id>` vor der Ausfuehrung. Ein wiedererkannter `COMPLETED`- oder `INTERRUPTED`-Claim wird ohne erneuten Agentenaufruf als zugestellt markiert; ein Ausfuehrungsfehler gibt den Claim frei.
* **Aufraeumen:** `RunRecoveryRunner` entfernt abgeschlossene Automation-Claims aelter als `jclaw.run-history.retention-days` und wendet Retention und Speicherbudget der Run-History an.

### Paritäts-Testsuite (P4-05)

Automatisierte Konformitäts-Checks als CI-Gate (Basis für P4-16 Stable API) im Paket `biz.brumm.conformity`:

* **API-Surface:** `ApiSurfaceConformityTest` introspiziert `RequestMappingHandlerMapping` und erzwingt den 1:1-Abgleich mit dem deklarierten API-Contract (125 Endpoints) — neue/entfernte/umbenannte Routen brechen den Test
* **Konfig-Konformität:** OpenClaw-Referenz-Fixiture (`fixtures/config/openclaw-reference.json5`) muss laden und validieren; legitime OpenClaw-Sektionen (`channels`, `security`, `auth`, `memory`, `compaction`, `background`, `config`) werden akzeptiert, unbekannte Sektionen bleiben strikt verboten
* **Guardrail-Deny-by-Default-Gate:** Guardrail-Beans verdrahtet; alle Feature-Schalter und Policy-Listen im Auslieferungszustand aus
* **Tool-Schema:** aktivierte Agent-Tools liefern wohlgeformte LLM-Schemas (Name, Beschreibung, `type: object`); Kern-Tools `calculate`/`getCurrentDateTime` immer exponiert

### Channels (P3-01)

Abstraktionsschicht für externe Nachrichten-Plattformen (Telegram, Slack, Discord, etc.):

* **Aktivieren:** `jclaw.channels.enabled=true` in `application.properties` oder `openclaw.json`
* **Channel-Typen:** TELEGRAM, SLACK, DISCORD, WHATSAPP, SIGNAL, X, EMAIL, IRC, MATTERMOST, FEISHU, GOOGLE_CHAT, SONSTIGE
* **Session-Bindung:** Externe Thread/DM-IDs werden über `ChannelBinding` (DM oder Thread) einer JClaw-Session zugeordnet
* **Adapter-Interface:** `ChannelAdapter`-Port — Channel-Adapter implementieren `send()`, `isAvailable()`, `startReceiving()`/`stopReceiving()`
* **REST-API:** CRUD für Channels, Senden, Inbound-Verarbeitung, Bindungsverwaltung, Adapter-Liste

#### Webhook-Verifikation (Issue #64)

Eingehende Webhook-Nachrichten werden vor `ChannelService.handleInbound` verifiziert:

* **Endpunkt:** `POST /api/v1/channels/{id}/inbound` — die Channel-ID aus dem Pfad ist massgeblich. Ein abweichendes `channelId` im Body wird mit HTTP 400 abgelehnt, bevor ein Adapter oder `handleInbound` laeuft.
* **Modi:** `jclaw.security.webhook.verification=required` (Default, fail-closed) oder `off` (nur explizit, unsicher; beim Start wird gewarnt). In `off` bleibt der bisherige generische Body-Ablauf (`content`, optional `externalId`/`senderId`/`senderName`/`threadId`/`sessionId`) ohne Herkunftspruefung erhalten.
* **Webhook-Adapter:** Mattermost und Synology Chat pruefen `outgoingWebhookToken`, Google Chat und Feishu `verifyToken`, WhatsApp die Meta-Signatur `X-Hub-Signature-256` (HMAC-SHA256 ueber den rohen Body, Secret `signingSecret` oder `appSecret`). Fehlt das Geheimnis, wird fail-closed mit HTTP 403 abgelehnt.
* **Krypto:** Token werden konstantzeitlich verglichen; Signaturen nutzen den rohen Request-Body (HMAC-SHA256; Ed25519-Unterstuetzung im gemeinsamen Pruefer). Geheimnisse erscheinen nicht in Logs, Audit oder API-Antworten.
* **Zeitstempel und Replay:** Der Zeitstempel kommt aus `X-Webhook-Timestamp` (oder anbieterspezifisch: Mattermost/Synology `timestamp`, Feishu `header.create_time`, WhatsApp `messages[0].timestamp`, Google Chat `message.createTime`; Sekunden, Millisekunden oder ISO-8601). Werte ausserhalb von `jclaw.security.webhook.timestamp-tolerance` oder ohne Zeitstempel werden abgelehnt. Bereits verarbeitete Event-/Message-IDs (Fallback: SHA-256 des Bodys) werden im Replay-Fenster mit HTTP 403 abgelehnt.
* **Fehler und Audit:** Ungueltiges JSON, fehlende Pflichtfelder oder zu grosse Payloads liefern HTTP 400; unbekannte Channels 404; Verifikationsfehler 401/403. Jede Ablehnung speichert keine Nachricht, startet keinen Lauf und schreibt das Audit-Ereignis `channel.webhook_rejected` mit Channel-ID, Grund und gekuerzter, ueber `CredentialLeakGuard` redigierter Remote-Referenz.
* **Unveraendert:** Polling-/Socket-Adapter (Telegram, Slack Socket Mode, Discord Gateway, IRC, E-Mail, X, ClickClack, Buzz) und der Versand bleiben unberuehrt; Prompt-Injection-Schutz, Tool-Policies, CallerContext und Taint-Tracking wirken weiter unabhaengig.

#### Telegram (P3-02)

Der `TelegramChannelAdapter` verbindet JClaw mit der Telegram Bot API über **Long-Polling**:

* **Aktivieren:** Channel mit `type: TELEGRAM` und folgender Konfiguration erstellen:
  ```json5
  {
    "name": "Mein Telegram Bot",
    "type": "TELEGRAM",
    "config": {
      "token": "<BOT_TOKEN>",          // Pflicht – von @BotFather
      "pollTimeoutSeconds": 30,        // optional, Long-Polling-Timeout
      "baseUrl": "https://api.telegram.org"  // optional, API-Basis-URL
    }
  }
  ```
* **Senden:** `POST /api/v1/channels/{id}/send` — `chatId` wird aus `threadId` bzw. `senderId` aufgelöst
* **Empfangen:** `startReceiving` (Long-Polling `getUpdates` in einem Daemon-Thread) — eingehende Nachrichten werden an den `InboundMessageHandler` delegiert; der Offset wird per `update_id` fortgeschrieben (keine Duplikate)
* **Verfügbarkeit:** `isAvailable()` liefert `true`, wenn der Channel aktiv ist und ein `token` gesetzt ist

#### Slack (P3-03)

Der `SlackChannelAdapter` verbindet JClaw mit Slack über **Socket Mode** (WebSocket) und die REST-API:

* **Aktivieren:** Channel mit `type: SLACK` und folgender Konfiguration erstellen:
  ```json5
  {
    "name": "Mein Slack App",
    "type": "SLACK",
    "config": {
      "token": "<BOT_TOKEN>",          // Pflicht – z. B. xoxb-…
      "baseUrl": "https://slack.com/api"  // optional, Slack-API-Basis-URL
    }
  }
  ```
  Voraussetzung: die Slack-App muss **Socket Mode** aktiviert haben (Events-API mit Socket Mode, keine Request-URL nötig; Bot-Scope für `chat:write` und die gewünschten Events).
* **Senden:** `POST /api/v1/channels/{id}/send` — `chat.postMessage` mit `Authorization: Bearer <token>`; `channel` wird aus `threadId` bzw. `senderId` aufgelöst, die externe `ts` wird erfasst
* **Empfangen:** `startReceiving` öffnet via `apps.connections.open` eine Socket-Mode-WebSocket-URL und verbindet sich mit dem eingebauten Jakarta-WebSocket-Client; eingehende `events_api`-Envelopes werden per `envelope_id` bestätigt (Ack) und `event_callback`-Nachrichten an den `InboundMessageHandler` delegiert
* **Verfügbarkeit:** `isAvailable()` liefert `true`, wenn der Channel aktiv ist und ein `token` gesetzt ist

#### Discord (P3-04)

Der `DiscordChannelAdapter` verbindet JClaw mit Discord über den **Gateway-WebSocket** und die REST-API:

* **Aktivieren:** Channel mit `type: DISCORD` und folgender Konfiguration erstellen:
  ```json5
  {
    "name": "Mein Discord Bot",
    "type": "DISCORD",
    "config": {
      "token": "<BOT_TOKEN>",          // Pflicht – Bot-Token aus dem Developer Portal
      "baseUrl": "https://discord.com/api/v10",  // optional, REST-API-Basis-URL
      "intents": 4609                  // optional, Gateway-Intents (GUILDS | GUILD_MESSAGES | DIRECT_MESSAGES)
    }
  }
  ```
  Voraussetzung: eine Discord-Bot-Anwendung mit Bot-Token und den nötigen Gateway-Intents (für Server-Nachrichten `GUILD_MESSAGES`, für DMs `DIRECT_MESSAGES`).
* **Senden:** `POST /api/v1/channels/{id}/send` — `POST {baseUrl}/channels/{channelId}/messages` mit `Authorization: Bot <token>`; `channelId` wird aus `threadId` bzw. `senderId` aufgelöst, die externe `id` wird erfasst
* **Empfangen:** `startReceiving` ermittelt via `GET {baseUrl}/gateway` die Gateway-URL und verbindet sich mit dem eingebauten Jakarta-WebSocket-Client; beim `Hello`-Frame (op 10) wird ein `Identify`-Frame (op 2) mit Token und Intents gesendet, Heartbeat-Anfragen (op 1) werden beantwortet, und `MESSAGE_CREATE`-Dispatches werden an den `InboundMessageHandler` delegiert
* **Verfügbarkeit:** `isAvailable()` liefert `true`, wenn der Channel aktiv ist und ein `token` gesetzt ist

#### WhatsApp (P3-05)

Der `WhatsAppChannelAdapter` verbindet JClaw mit WhatsApp über die **Meta WhatsApp Cloud API** (Graph API):

* **Aktivieren:** Channel mit `type: WHATSAPP` und folgender Konfiguration erstellen:
  ```json5
  {
    "name": "Mein WhatsApp Bot",
    "type": "WHATSAPP",
    "config": {
      "token": "<META_ACCESS_TOKEN>",   // Pflicht – System-User-Token der Meta-App
      "phoneNumberId": "<PHONE_NUMBER_ID>", // Pflicht – WhatsApp Business Phone Number ID
      "graphUrl": "https://graph.facebook.com/v21.0", // optional, Graph-API-Basis-URL
      "verifyToken": "<WEBHOOK_VERIFY_TOKEN>", // optional, für den Meta-Webhook-Handshake (GET)
      "signingSecret": "<META_APP_SECRET>"     // Pflicht fuer Empfang (fail-closed) – Meta-App-Secret fuer X-Hub-Signature-256
    }
  }
  ```
  Voraussetzung: eine Meta-App mit **WhatsApp Business Platform-Cloud-API**-Produkt, ein System-User-Token und eine registrierte WhatsApp-Business-Telefonnummer.
* **Senden:** `POST /api/v1/channels/{id}/send` — `POST {graphUrl}/{phoneNumberId}/messages` mit `Authorization: Bearer <token>` und `{"messaging_product":"whatsapp","to":…,"text":{"body":…}}`; `to` wird aus `threadId` bzw. `senderId` aufgelöst, die externe `messages[0].id` wird erfasst
* **Empfangen:** push-basiert über den **Meta-Webhook** an `POST /api/v1/channels/{id}/inbound`. `verifyInbound()` prueft `X-Hub-Signature-256` (HMAC-SHA256 ueber den rohen Body) konstantzeitlich gegen `signingSecret` (Fallback `appSecret`) und lehnt ohne Geheimnis oder mit ungueltiger Signatur fail-closed ab; `inboundFromWebhook()` parst den Meta-Payload. Der Zeitstempel (`messages[0].timestamp` oder `X-Webhook-Timestamp`) muss innerhalb der Toleranz liegen; die Message-ID wird gegen Replay geprueft. Der GET-Handshake `verifyWebhook()` vergleicht `verifyToken` konstantzeitlich und lehnt ohne konfiguriertes `verifyToken` ab.
* **Verfügbarkeit:** `isAvailable()` liefert `true`, wenn der Channel aktiv ist und `token` sowie `phoneNumberId` gesetzt sind

#### IRC (P3-06)

Der `IrcChannelAdapter` verbindet JClaw über eine **direkte TCP-Verbindung** mit einem IRC-Server:

* **Aktivieren:** Channel mit `type: IRC` und folgender Konfiguration erstellen:
  ```json5
  {
    "name": "Mein IRC Bot",
    "type": "IRC",
    "config": {
      "server": "irc.example.org",      // Pflicht – IRC-Server-Hostname
      "port": 6667,                     // optional, Standard 6667
      "nick": "jclaw",                  // optional, Standard "jclaw"
      "channel": "#general",            // optional, Standard "#general"; fehlendes #/&-Präfix wird ergänzt
      "nickservPassword": "<PASSWORD>"  // optional – wird als PRIVMSG NickServ :IDENTIFY gesendet
    }
  }
  ```
* **Senden:** `POST /api/v1/channels/{id}/send` — `PRIVMSG <target> :<text>`; `target` wird aus `threadId` bzw. `senderId` aufgelöst
* **Empfangen:** `startReceiving` verbindet per TCP-Socket, sendet `NICK`/`USER`/`JOIN` und liest in einem Daemon-Thread eingehende `PRIVMSG`-Zeilen (andere Zeilen wie `PING` oder numerische Replies werden ignoriert)
* **Verfügbarkeit:** `isAvailable()` liefert `true`, wenn der Channel aktiv ist und ein `server` gesetzt ist

#### E-Mail (P3-06)

Der `EmailChannelAdapter` verbindet JClaw über **SMTP** (Senden) und **IMAP** (Empfang) mit einem Mail-Server:

* **Aktivieren:** Channel mit `type: EMAIL` und folgender Konfiguration erstellen:
  ```json5
  {
    "name": "Mein Mail Bot",
    "type": "EMAIL",
    "config": {
      "server": "mail.example.org",      // Pflicht – SMTP- und IMAP-Host
      "username": "jclaw@example.org",   // Pflicht – Login
      "password": "<PASSWORD>",          // Pflicht
      "from": "jclaw@example.org",       // optional, Standard: username
      "smtpPort": 587,                   // optional, Standard 25
      "imapPort": 143,                   // optional, Standard 143
      "imapFolder": "INBOX",             // optional, Standard "INBOX"
      "pollIntervalSeconds": 30,         // optional, Standard 30
      "subject": "JClaw",                // optional, Betreff für ausgehende Nachrichten
      "useTls": false                    // optional, Implicit-TLS (SSLSocket)
    }
  }
  ```
* **Senden:** `POST /api/v1/channels/{id}/send` — SMTP-Dialog (`EHLO`/`MAIL FROM`/`RCPT TO`/`DATA` mit From/To/Subject/Date, Dot-Stuffing, `QUIT`); Empfänger wird aus `threadId` bzw. `senderId` aufgelöst
* **Empfangen:** `startReceiving` pollt per IMAP (`LOGIN`/`SELECT`/`UID SEARCH UNSEEN`/`UID FETCH (RFC822)`/`UID STORE +FLAGS (\Seen)`) in einem Daemon-Thread und parsed eingehende Nachrichten mit Jakarta Mail (text/plain bevorzugt, HTML-Fallback)
* **Verfügbarkeit:** `isAvailable()` liefert `true`, wenn der Channel aktiv ist und `server`, `username` sowie `password` gesetzt sind

#### Mattermost (P3-06)

Der `MattermostChannelAdapter` verbindet JClaw über **Webhooks** mit Mattermost — Senden über einen Incoming Webhook, Empfang push-basiert über einen Outgoing Webhook:

* **Aktivieren:** Channel mit `type: MATTERMOST` und folgender Konfiguration erstellen:
  ```json5
  {
    "name": "Mein Mattermost Bot",
    "type": "MATTERMOST",
    "config": {
      "incomingWebhookUrl": "https://mm.example.org/hooks/abc123", // Pflicht – Incoming-Webhook-URL (Senden)
      "outgoingWebhookToken": "mm-token", // Pflicht fuer Empfang (fail-closed) – Token des Outgoing-Webhooks
      "channel": "town-square",           // optional – Channel-Override im Payload
      "username": "jclaw"                 // optional – Anzeigename des Bots
    }
  }
  ```
* **Senden:** `POST /api/v1/channels/{id}/send` — `POST` des JSON-Payloads `{"channel":…,"username":…,"text":…}` an den Incoming Webhook; Ziel aus `threadId` bzw. `senderId` (ohne Ziel übernimmt der Webhook seinen Default-Channel)
* **Empfangen (push-basiert):** Der Mattermost-Outgoing-Webhook `POST`et an `POST /api/v1/channels/{id}/inbound`; `verifyInbound()` prüft den `token` (Payload oder `Authorization`/`X-Webhook-Token`) konstantzeitlich gegen `outgoingWebhookToken` und lehnt ohne konfiguriertes Geheimnis fail-closed ab; `inboundFromWebhook()` parsed den Payload (`user_id`→senderId, `channel_id`→threadId, `post_id`→externalId) und entfernt ein gesetztes `trigger_word` aus dem Text. Der Zeitstempel (`timestamp` im Payload oder `X-Webhook-Timestamp`) muss innerhalb der Toleranz liegen; Replays werden abgelehnt.
* **Verfügbarkeit:** `isAvailable()` liefert `true`, wenn der Channel aktiv ist und `incomingWebhookUrl` gesetzt ist

#### Google Chat (P3-06)

Der `GoogleChatChannelAdapter` verbindet JClaw über **Webhooks** mit Google Chat — Senden über einen Incoming Webhook, Empfang push-basiert über Ereignis-Webhooks:

* **Aktivieren:** Channel mit `type: GOOGLE_CHAT` und folgender Konfiguration erstellen:
  ```json5
  {
    "name": "Mein Google Chat Bot",
    "type": "GOOGLE_CHAT",
    "config": {
      "webhookUrl": "https://chat.googleapis.com/v1/spaces/AAA/messages?key=...&token=..", // Pflicht – Incoming-Webhook-URL (Senden)
      "verifyToken": "gc-token" // Pflicht fuer Empfang (fail-closed) – Token für die Empfangs-Verifikation
    }
  }
  ```
* **Senden:** `POST /api/v1/channels/{id}/send` — `POST` des JSON-Payloads `{"text": "..."}` an den Incoming Webhook; die erzeugte Nachricht (`name` = `spaces/.../messages/...`) wird als `externalId` übernommen
* **Empfangen (push-basiert):** Google-Chat-Ereignis-Webhooks (Bot-Erwähnungen) `POST`en an `POST /api/v1/channels/{id}/inbound`; `verifyInbound()` prüft den Token (`Authorization: Bearer`, `X-Webhook-Token`, `X-Google-Chat-Token`, Query `token` oder Payload `token`) konstantzeitlich gegen `verifyToken` und lehnt ohne konfiguriertes Geheimnis fail-closed ab; `inboundFromWebhook()` parsed den Payload (`argumentText`→content mit Erwähnungs-Stripping, `sender.name`→senderId, `space.name`→threadId, `message.name`→externalId). Der Zeitstempel (`X-Webhook-Timestamp`, Payload `timestamp` oder `message.createTime`) muss innerhalb der Toleranz liegen; Replays werden abgelehnt.
* **Verfügbarkeit:** `isAvailable()` liefert `true`, wenn der Channel aktiv ist und `webhookUrl` gesetzt ist

#### Feishu (P3-06)

Der `FeishuChannelAdapter` verbindet JClaw über **Webhooks** mit Feishu (Lark) — Senden über einen Incoming Webhook, Empfang push-basiert über die Event Subscription:

* **Aktivieren:** Channel mit `type: FEISHU` und folgender Konfiguration erstellen:
  ```json5
  {
    "name": "Mein Feishu Bot",
    "type": "FEISHU",
    "config": {
      "webhookUrl": "https://open.feishu.cn/open-apis/bot/v2/hook/abc123", // Pflicht – Incoming-Webhook-URL (Senden)
      "verifyToken": "fs-token" // Pflicht fuer Empfang (fail-closed) – Token für die Empfangs-Verifikation
    }
  }
  ```
* **Senden:** `POST /api/v1/channels/{id}/send` — `POST` des JSON-Payloads `{"msg_type":"text","content":{"text":"..."}}` an den Incoming Webhook; die erzeugte Nachricht (`data.message_id`) wird bei `code==0` als `externalId` übernommen
* **Empfangen (push-basiert):** Die Feishu-Event-Subscription (`event_callback`) `POST`et an `POST /api/v1/channels/{id}/inbound`; `verifyInbound()` prüft den `token` (Payload `token`, `X-Lark-Request-Token` oder `X-Webhook-Token`) konstantzeitlich gegen `verifyToken` und lehnt ohne konfiguriertes Geheimnis fail-closed ab; `inboundFromWebhook()` parsed Text-Events (`message_type=="text"` → `content.text`, `sender.sender_id.user_id`→senderId, `message.chat_id`→threadId, `message.message_id`→externalId). Der Zeitstempel (`header.create_time` oder `X-Webhook-Timestamp`) muss innerhalb der Toleranz liegen; Replays werden abgelehnt.
* **Verfügbarkeit:** `isAvailable()` liefert `true`, wenn der Channel aktiv ist und `webhookUrl` gesetzt ist

#### Synology Chat (P3-06)

Der `SynologyChatChannelAdapter` verbindet JClaw über **Webhooks** mit Synology Chat — Senden über einen Incoming Webhook, Empfang push-basiert über einen Outgoing Webhook:

* **Aktivieren:** Channel mit `type: SYNOSOLOGY_CHAT` und folgender Konfiguration erstellen:
  ```json5
  {
    "name": "Mein Synology Chat Bot",
    "type": "SYNOSOLOGY_CHAT",
    "config": {
      "incomingWebhookUrl": "https://synology:5000/webhook/abc123", // Pflicht – Incoming-Webhook-URL (Senden)
      "outgoingWebhookToken": "sc-token", // Pflicht fuer Empfang (fail-closed) – Token des Outgoing-Webhooks
      "channel": "#general"                // optional – Standard-Channel-Override
    }
  }
  ```
* **Senden:** `POST /api/v1/channels/{id}/send` — `POST` des JSON-Payloads `{"text":"...","channel_name":"..."}` an den Incoming Webhook; Ziel aus `threadId`/`senderId` mit Fallback auf den konfigurierten `channel`
* **Empfangen (push-basiert):** Der Synology-Outgoing-Webhook `POST`et an `POST /api/v1/channels/{id}/inbound`; `verifyInbound()` prüft den `token` (Payload, `Authorization` oder `X-Webhook-Token`) konstantzeitlich gegen `outgoingWebhookToken` und lehnt ohne konfiguriertes Geheimnis fail-closed ab; `inboundFromWebhook()` parsed den Payload (`user_id`→senderId, `channel_id`→threadId mit Fallback auf `channel_name`, `post_id`→externalId). Der Zeitstempel (`timestamp` im Payload oder `X-Webhook-Timestamp`) muss innerhalb der Toleranz liegen; Replays werden abgelehnt.
* **Verfügbarkeit:** `isAvailable()` liefert `true`, wenn der Channel aktiv ist und `incomingWebhookUrl` gesetzt ist

#### X / Twitter Direct Messages (P3-06)

Der `XChannelAdapter` verbindet JClaw über die **X-API-v2-DM-Endpunkte** mit X (Twitter) Direct Messages — Senden per REST, Empfang per DM-Polling:

* **Aktivieren:** Channel mit `type: X` und folgender Konfiguration erstellen:
  ```json5
  {
    "name": "Mein X Bot",
    "type": "X",
    "config": {
      "token": "<OAUTH2_USER_CONTEXT_TOKEN>", // Pflicht – User-Context-Token des Bot-Kontos
      "baseUrl": "https://api.x.com/2",        // optional – API-Basis-URL
      "pollIntervalSeconds": 30               // optional – aktualisieren der DMs, Standard 30
    }
  }
  ```
* **Senden:** `POST /api/v1/channels/{id}/send` — `POST /dm_conversations/with/{participantId}/messages` mit `Authorization: Bearer <token>` und `{"text":"..."}`; Teilnehmer aus `threadId`/`senderId`, die erzeugte Nachricht (`data.id`) wird als `externalId` übernommen
* **Empfangen:** `startReceiving` pollt `GET /dm_events` in einem Daemon-Thread; `MessageCreate`-Events werden chronologisch (älteste zuerst) geliefert und über die Event-Ids dedupliziert (`sender_id`→senderId, `dm_conversation_id`→threadId, Event-`id`→externalId)
* **Verfügbarkeit:** `isAvailable()` liefert `true`, wenn der Channel aktiv ist und `token` gesetzt ist

#### ClickClack (P3-06)

Der `ClickClackChannelAdapter` verbindet JClaw über die **ClickClack-REST-API** (Bot-User) mit ClickClack — Senden per REST, Empfang per Polling der Real-Time-Events über die Ingress-Monitor-Abstraktion (P3-08):

* **Aktivieren:** Channel mit `type: CLICKCLACK` und folgender Konfiguration erstellen:
  ```json5
  {
    "name": "Mein ClickClack Bot",
    "type": "CLICKCLACK",
    "config": {
      "token": "ccb_...",               // Pflicht – Bot-Token (Bearer)
      "workspace": "default",           // Pflicht – Workspace-Name oder -Slug
      "baseUrl": "https://your.clickclack.app", // Pflicht – Host
      "pollIntervalSeconds": 30,        // optional – Poll-Intervall der Real-Time-Events, Standard 30
      "defaultTo": "channel:general"    // optional – Standard-Ziel, wenn threadId/senderId fehlen
    }
  }
  ```
* **Senden:** `POST /api/v1/channels/{id}/send` — REST-Aufrufe mit `Authorization: Bearer <token>`; Ziel aus `threadId` → `senderId` → `defaultTo`, Normalisierung `channel:`/`dm:`/`thread:` (ohne Präfix = Channel); Channels und DMs werden über die Workspace-Id (`GET /api/workspaces` → `GET /api/workspaces/{id}/channels`, `GET /api/dms`/`POST /api/dms`) aufgelöst und gecacht; Nachrichten über `POST /api/channels/{id}/messages` bzw. `POST /api/dms/{id}/messages` (bzw. `thread/replies` für Thread-Antworten); die erzeugte Nachricht (`message.id`) wird als `externalId` übernommen
* **Empfangen:** `startReceiving` pollt fortlaufend `GET /api/realtime/events` über den `ChannelIngressMonitor` (durable, dedupliziert über die Store-Items, s. u.); der erste Lauf bootstrappt per `include_tail=true` direkt auf den `tail_cursor` (keine Historie), danach werden `message.created`/`thread.reply_created`-Events verarbeitet — die Nachricht wird per `GET /api/messages/{id}` geholt, eigene Bot-Nachrichten (`author_id` = Bot-User-Id aus `GET /api/me`) werden übersprungen; schlägt der Nachrichten-Abruf fehl, bleibt der Cursor für den nächsten Poll stehen
* **Verfügbarkeit:** `isAvailable()` liefert `true`, wenn der Channel aktiv ist und `token`, `workspace` sowie `baseUrl` gesetzt sind

#### Buzz (Nostr) (P3-06)

Der `BuzzChannelAdapter` verbindet JClaw über ein **NIP-01-WebSocket** direkt mit einem **Buzz-Relay** (NIP-29-Gruppen) — Senden und Empfang per signierter Nostr-Events, Empfang über die Ingress-Monitor-Abstraktion (P3-08):

* **Aktivieren:** Channel mit `type: BUZZ` und folgender Konfiguration erstellen:
  ```json5
  {
    "name": "Mein Buzz Bot",
    "type": "BUZZ",
    "config": {
      "relay": "wss://relay.example.com",     // Pflicht – Relay-WebSocket-URL
      "privateKey": "<64-Hex>",               // Pflicht – privater Nostr-Schlüssel des Bots
      "defaultTo": "<Raum-UUID>",             // Pflicht – Buzz-Raum (UUID), in dem der Bot lauscht
      "pollIntervalSeconds": 30,              // optional – Poll-Intervall, Standard 30
      "relayTimeoutSeconds": 10               // optional – Timeout für Relay-Antworten, Standard 10
    }
  }
  ```
* **Senden:** `POST /api/v1/channels/{id}/send` — veröffentlicht ein NIP-01-Event (kind 9) mit `h`-Tag (Raum-UUID) am Relay; Ziel aus `threadId` → `defaultTo` mit den Formaten `buzz:<raum>`, `room:<raum>`, `<raum>` (kanonisch ausgehend: `buzz:room:<raum>`); Thread-Antworten über `buzz:thread:<raum>:<root-event-id>` (NIP-10-`e`-Tag mit `reply`-Marker); Event-`id` als `externalId`, Signaturen BIP-340-Schnorr (secp256k1) über die Event-Id
* **Empfangen:** `startReceiving` pollt über den `ChannelIngressMonitor` (durable, dedupliziert über die Store-Items) eine NIP-01-Subscription (`REQ` mit `{"kinds":[9],"#h":[raum],"since":…}`); der erste Lauf bootstrappt nur den Zeit-Cursor (kein History-Replay), danach werden neue Events chronologisch übernommen, eigene Nachrichten (Selbst-Filter über die eigene Pubkey) übersprungen; durable Cursor = `externalId` `"<created_at>:<event-id>"`, Room-`threadId` = `buzz:room:<raum>`, Thread-Replies (NIP-10-`e`-Tag) = `buzz:thread:<raum>:<root>`
* **NIP-42:** Fordert das Relay eine `AUTH`-Challenge, signiert der Adapter automatisch ein kind-22242-Event (`relay`- und `challenge`-Tags) und wiederholt die Operation
* **Verfügbarkeit:** `isAvailable()` liefert `true`, wenn der Channel aktiv ist und `relay` sowie `privateKey` gesetzt sind
* **Dependency:** Neuerdings **BouncyCastle** (secp256k1/BIP-340) — die übrigen Channel-Adapter bleiben dependency-frei

## OpenClaw-Versionsmonitor

Ein **wöchentlicher GitHub-Workflow** (`.github/workflows/openclaw-monitor.yml`) hält JClaw über neue OpenClaw-Versionen und Community-Feature-Wünsche auf dem Laufenden und prüft sie automatisch gegen die JClaw-Vision (100 % Parität — zuletzt geprüfte Version in `.github/state/openclaw-last-checked.txt`):

* **Release-Scan:** Vergleicht die neueste stabile OpenClaw-Version (`openclaw/openclaw` Releases) mit der zuletzt geprüften Version.
* **Community-Scan:** Durchsucht OpenClaw-Issues/PRs der letzten 7 Tage nach neuen Feature-Requests (Labels `feature`/`enhancement`/`rfc`).
* **Triage-Issue:** Bei Neuigkeiten legt der Workflow automatisch ein GitHub-Issue an — mit Zusammenfassung neuer Features/Wünsche und einer **Checkliste zum Abgleich gegen die JClaw-Vision** (Relevanz → Roadmap-Einordnung → Differenzierung → Priorisierung). Er trifft keine Roadmap-Entscheidung selbst, sondern erzeugt einen Triage-Anreiz.

Ausführung: jeden Montag 08:00 UTC sowie manuell über den Workflow-Tab (parameter `scan_days`). Der Workflow committet die STATE-Datei nach jedem Lauf, sodass er nur bei echten Neuigkeiten feuert.

## Tests

```bash
mvnw test
```

Die komplette Suite läuft in CI bei jedem Push auf `master`/`develop` und bei jedem Pull Request (`.github/workflows/test.yml`, `./mvnw verify`); Surefire-Reports werden bei Fehlschlägen als Artifact hochgeladen. Der Workflow ist als Required Check zu setzen.

## Lizenz

JClaw ist unter der **Apache License, Version 2.0** lizenziert — siehe [LICENSE](LICENSE). Die Lizenz erlaubt Nutzung, Modifikation und Verteilung (auch kommerziell), inklusive explizitem Patent-Grant. Der Maven-Wrapper (`mvnw`/`mvnw.cmd`) unterliegt der Apache-2.0-Lizenz der ASF.
