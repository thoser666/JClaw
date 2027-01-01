#!/usr/bin/env bash
set -euo pipefail

DEFAULT_VERSION="0.1.0-rc.1"
IMAGE_REPO="ghcr.io/thoser666/jclaw"

VERSION="${JCLAW_VERSION:-$DEFAULT_VERSION}"
CONTAINER_NAME="${JCLAW_CONTAINER_NAME:-jclaw}"
HOST_PORT="${JCLAW_PORT:-8080}"
VOLUME_NAME="${JCLAW_VOLUME:-jclaw-data}"
HEALTH_TIMEOUT="${JCLAW_HEALTH_TIMEOUT:-90}"
OLLAMA_URL="${JCLAW_OLLAMA_URL:-http://127.0.0.1:11434}"
MODEL="${JCLAW_MODEL:-qwen3:8b}"
DOCTOR=false

usage() {
    cat <<EOF
Startet JClaw aus dem Release-Image.

Verwendung: ./setup.sh [Optionen]

Optionen:
  --version VERSION     Image-Tag (Standard: ${DEFAULT_VERSION}, oder JCLAW_VERSION)
  --port PORT           Lokaler HTTP-Port (Standard: 8080, oder JCLAW_PORT)
  --name NAME           Container-Name (Standard: jclaw, oder JCLAW_CONTAINER_NAME)
  --volume NAME         Docker-Volume fuer /app/data (Standard: jclaw-data, oder JCLAW_VOLUME)
  --timeout SEKUNDEN    Wartezeit auf den Health-Endpunkt (Standard: 90, oder JCLAW_HEALTH_TIMEOUT)
  --doctor              Umgebung pruefen: Docker, Port, Ollama, Modell und Auth
  --ollama-url URL      Ollama-URL fuer --doctor und Container (Standard: http://127.0.0.1:11434, oder JCLAW_OLLAMA_URL)
  --model MODEL         Modellname fuer --doctor (Standard: qwen3:8b, oder JCLAW_MODEL)
  -h, --help            Diese Hilfe anzeigen

Hinweis: Ollama-URLs mit localhost, 127.0.0.1 oder [::1] werden fuer den Container
als http://host.docker.internal:<Port> gesetzt (mit --add-host host.docker.internal:host-gateway).
EOF
}

fail() {
    echo "Fehler: $*" >&2
    exit 1
}

usage_error() {
    echo "Fehler: $*" >&2
    exit 2
}

is_number() {
    case "$1" in
        ''|*[!0-9]*) return 1 ;;
    esac
}

while [ "$#" -gt 0 ]; do
    case "$1" in
        --version|--port|--name|--volume|--timeout|--ollama-url|--model)
            [ "$#" -ge 2 ] || usage_error "$1 braucht einen Wert."
            case "$1" in
                --version) VERSION="$2" ;;
                --port) HOST_PORT="$2" ;;
                --name) CONTAINER_NAME="$2" ;;
                --volume) VOLUME_NAME="$2" ;;
                --timeout) HEALTH_TIMEOUT="$2" ;;
                --ollama-url) OLLAMA_URL="$2" ;;
                --model) MODEL="$2" ;;
            esac
            shift 2 ;;
        --doctor)
            DOCTOR=true; shift ;;
        -h|--help)
            usage; exit 0 ;;
        *)
            echo "Fehler: Unbekannte Option: $1" >&2
            usage >&2
            exit 2 ;;
    esac
done

if ! is_number "${HOST_PORT}" || [ "${#HOST_PORT}" -gt 5 ] || [ "${HOST_PORT}" -lt 1 ] || [ "${HOST_PORT}" -gt 65535 ]; then
    usage_error "--port muss eine Zahl zwischen 1 und 65535 sein."
fi

if ! is_number "${HEALTH_TIMEOUT}" || [ "${#HEALTH_TIMEOUT}" -gt 9 ] || [ "${HEALTH_TIMEOUT}" -lt 1 ]; then
    usage_error "--timeout muss eine positive Zahl sein."
fi

if [ -z "${VERSION}" ] || [ -z "${CONTAINER_NAME}" ] || [ -z "${VOLUME_NAME}" ]; then
    usage_error "Version, Container-Name und Volume duerfen nicht leer sein."
fi

if [ -z "${OLLAMA_URL}" ] || [ -z "${MODEL}" ]; then
    usage_error "Ollama-URL und Modell duerfen nicht leer sein."
fi

# Der Container erreicht Host-Loopback nicht; dort gilt host.docker.internal.
container_ollama_url() {
    printf '%s\n' "$1" | sed -E 's#^http://(localhost|127\.0\.0\.1|\[::1\])([:/]|$)#http://host.docker.internal\2#'
}

IMAGE="${IMAGE_REPO}:${VERSION}"
BASE_URL="http://127.0.0.1:${HOST_PORT}"
HEALTH_URL="${BASE_URL}/api/v1/gateway/health"
CONTAINER_OLLAMA_URL="$(container_ollama_url "${OLLAMA_URL}")"
EXTRA_RUN_ARGS=""
case "${CONTAINER_OLLAMA_URL}" in
    http://host.docker.internal|http://host.docker.internal[:/]*)
        EXTRA_RUN_ARGS="--add-host host.docker.internal:host-gateway" ;;
esac

http_get() {
    if command -v curl >/dev/null 2>&1; then
        curl -fsS --max-time 3 "$1" 2>/dev/null
    else
        wget -qO- --timeout=3 --tries=1 "$1" 2>/dev/null
    fi
}

http_status() {
    if command -v curl >/dev/null 2>&1; then
        curl -s -o /dev/null -w '%{http_code}' --max-time 3 "$1" 2>/dev/null || true
    else
        wget -S -O /dev/null --timeout=3 --tries=1 "$1" 2>&1 | awk '/^[[:space:]]*HTTP\//{code=$2} END{print (code ? code : "000")}' || true
    fi
}

http_body_any() {
    if command -v curl >/dev/null 2>&1; then
        curl -s --max-time 3 "$1" 2>/dev/null || true
    elif wget --help 2>&1 | grep -q -- '--content-on-error'; then
        wget -qO- --timeout=3 --tries=1 --content-on-error "$1" 2>/dev/null || true
    else
        wget -qO- --timeout=3 --tries=1 "$1" 2>/dev/null || true
    fi
}

port_in_use() {
    (exec 3<>"/dev/tcp/127.0.0.1/$1") 2>/dev/null
}

require_http_tool() {
    if ! command -v curl >/dev/null 2>&1 && ! command -v wget >/dev/null 2>&1; then
        fail "Fuer HTTP-Abfragen (Health, Readiness, Ollama, Auth) wird curl oder wget benoetigt."
    fi
}

doctor_ok()   { echo "[OK]   $*"; }
doctor_warn() { echo "[WARN] $*"; }
doctor_hint() { echo "       Hinweis: $*"; }
doctor_fail() {
    echo "[FAIL] $*"
    DOCTOR_FAILURES=$((DOCTOR_FAILURES + 1))
}

run_doctor() {
    local health_body tags auth_code ready_code ready_body
    local jclaw_running=false

    DOCTOR_FAILURES=0

    echo "JClaw Doctor (Port ${HOST_PORT}, Ollama ${OLLAMA_URL}, Container-Ollama ${CONTAINER_OLLAMA_URL}, Modell ${MODEL})"
    echo

    if ! command -v docker >/dev/null 2>&1; then
        doctor_fail "Docker: nicht installiert oder nicht im PATH."
        doctor_hint "Docker installieren und den Daemon starten."
    elif docker info >/dev/null 2>&1; then
        doctor_ok "Docker: Daemon erreichbar."
    else
        doctor_fail "Docker: Daemon nicht erreichbar."
        doctor_hint "Docker Desktop oder den Docker-Dienst starten."
    fi

    if health_body="$(http_get "${HEALTH_URL}")" && printf '%s' "${health_body}" | grep -Eq '"status"[[:space:]]*:[[:space:]]*"UP"'; then
        jclaw_running=true
        doctor_ok "Port ${HOST_PORT}: JClaw antwortet (Health UP)."
    elif port_in_use "${HOST_PORT}"; then
        doctor_fail "Port ${HOST_PORT}: belegt, dort antwortet kein bereites JClaw."
        doctor_hint "Anderen Port waehlen, z. B. --port 8081."
    else
        doctor_ok "Port ${HOST_PORT}: frei."
    fi

    if tags="$(http_get "${OLLAMA_URL}/api/tags")"; then
        doctor_ok "Ollama: erreichbar unter ${OLLAMA_URL}."
        if printf '%s' "${tags}" | grep -Fq "\"${MODEL}\"" || printf '%s' "${tags}" | grep -Fq "\"${MODEL}:latest\""; then
            doctor_ok "Modell ${MODEL}: in Ollama vorhanden."
        else
            doctor_fail "Modell ${MODEL}: fehlt in Ollama."
            doctor_hint "Laden mit: ollama pull ${MODEL}"
        fi
    else
        doctor_fail "Ollama: nicht erreichbar unter ${OLLAMA_URL}."
        doctor_hint "Ollama starten oder andere URL setzen: --ollama-url URL."
        doctor_warn "Modell ${MODEL}: nicht pruefbar, weil Ollama nicht erreichbar ist."
    fi

    if [ "${jclaw_running}" = true ]; then
        auth_code="$(http_status "${BASE_URL}/api/v1/auth/tokens")"
        case "${auth_code}" in
            401|403)
                doctor_ok "Auth: aktiv (ohne Token HTTP ${auth_code})." ;;
            200)
                doctor_warn "Auth: aus (API ohne Token erreichbar)."
                doctor_hint "Fuer Produktion jclaw.auth.enabled=true setzen, z. B. Container-Variable JCLAW_AUTH_ENABLED=true." ;;
            *)
                doctor_warn "Auth: nicht erkannt (HTTP ${auth_code:-000} auf /api/v1/auth/tokens)." ;;
        esac
    else
        doctor_warn "Auth: nicht pruefbar, weil JClaw auf Port ${HOST_PORT} nicht antwortet."
        doctor_hint "Standard ist aus (jclaw.auth.enabled=false); fuer Produktion jclaw.auth.enabled=true setzen."
    fi

    if [ "${jclaw_running}" = true ]; then
        ready_code="$(http_status "${BASE_URL}/api/v1/gateway/ready")"
        if [ "${ready_code}" = "200" ]; then
            doctor_ok "JClaw Readiness: UP (Datenbank und Modell erreichbar)."
        else
            doctor_fail "JClaw Readiness: DOWN (HTTP ${ready_code:-000}; Datenbank oder Modell nicht erreichbar)."
            ready_body="$(http_body_any "${BASE_URL}/api/v1/gateway/ready")"
            if printf '%s' "${ready_body}" | grep -Eq '"model"[[:space:]]*:[[:space:]]*\{[^}]*"status"[[:space:]]*:[[:space:]]*"DOWN"'; then
                doctor_hint "Der Container erreicht Ollama oder das Modell nicht. Der Container nutzt ${CONTAINER_OLLAMA_URL}; der Doctor prueft den Host unter ${OLLAMA_URL}."
                case "${CONTAINER_OLLAMA_URL}" in
                    http://host.docker.internal|http://host.docker.internal[:/]*)
                        doctor_hint "Auf Linux muss Ollama aus dem Container erreichbar sein: OLLAMA_HOST=0.0.0.0:11434 setzen und Ollama neu starten. Unter Docker Desktop reicht die Standardbindung."
                        ;;
                esac
                doctor_hint "Laeuft der Container noch ohne SPRING_AI_OLLAMA_BASE_URL, mit ./setup.sh neu starten. Angaben unter ${BASE_URL}/api/v1/gateway/ready."
            elif printf '%s' "${ready_body}" | grep -Eq '"database"[[:space:]]*:[[:space:]]*\{[^}]*"status"[[:space:]]*:[[:space:]]*"DOWN"'; then
                doctor_hint "Der Container erreicht die Datenbank nicht; Angaben unter ${BASE_URL}/api/v1/gateway/ready."
            else
                doctor_hint "Details unter ${BASE_URL}/api/v1/gateway/ready."
            fi
        fi
    fi

    echo
    if [ "${DOCTOR_FAILURES}" -gt 0 ]; then
        echo "Ergebnis: ${DOCTOR_FAILURES} Pruefung(en) fehlgeschlagen."
        exit 1
    fi
    echo "Ergebnis: alle Pruefungen bestanden."
    exit 0
}

if [ "${DOCTOR}" = true ]; then
    require_http_tool
    run_doctor
fi

command -v docker >/dev/null 2>&1 || fail "Docker ist nicht installiert oder nicht im PATH."
docker info >/dev/null 2>&1 || fail "Der Docker-Daemon ist nicht erreichbar. Docker Desktop oder den Docker-Dienst starten."
require_http_tool

echo "Lade Image ${IMAGE} ..."
docker pull "${IMAGE}" || fail "Image ${IMAGE} konnte nicht geladen werden."

if docker container inspect "${CONTAINER_NAME}" >/dev/null 2>&1; then
    echo "Entferne vorhandenen Container ${CONTAINER_NAME} ..."
    docker rm -f "${CONTAINER_NAME}" >/dev/null || fail "Vorhandener Container ${CONTAINER_NAME} konnte nicht entfernt werden."
fi

echo "Starte Container ${CONTAINER_NAME} auf ${BASE_URL} (Ollama im Container: ${CONTAINER_OLLAMA_URL}) ..."
docker run -d \
    --name "${CONTAINER_NAME}" \
    --restart unless-stopped \
    ${EXTRA_RUN_ARGS} \
    -p "127.0.0.1:${HOST_PORT}:8080" \
    -v "${VOLUME_NAME}:/app/data" \
    -e "SPRING_AI_OLLAMA_BASE_URL=${CONTAINER_OLLAMA_URL}" \
    "${IMAGE}" >/dev/null || fail "Container ${CONTAINER_NAME} konnte nicht gestartet werden."

cleanup_failed() {
    docker rm -f "${CONTAINER_NAME}" >/dev/null 2>&1 || true
    echo "Container ${CONTAINER_NAME} wurde entfernt; das Daten-Volume ${VOLUME_NAME} bleibt erhalten." >&2
}

echo "Warte auf ${HEALTH_URL} ..."
deadline=$(( $(date +%s) + HEALTH_TIMEOUT ))
while [ "$(date +%s)" -le "${deadline}" ]; do
    running="$(docker container inspect -f '{{.State.Running}}' "${CONTAINER_NAME}" 2>/dev/null | tr -d '\r' || true)"
    if [ "${running}" != "true" ]; then
        echo "Fehler: Container ${CONTAINER_NAME} ist beendet." >&2
        echo "--- Container-Logs ---" >&2
        docker logs --tail 80 "${CONTAINER_NAME}" >&2 || true
        cleanup_failed
        exit 1
    fi

    response="$(http_get "${HEALTH_URL}" || true)"
    if printf '%s' "${response}" | grep -Eq '"status"[[:space:]]*:[[:space:]]*"UP"'; then
        echo "JClaw ist bereit: ${BASE_URL}"
        echo "Health: ${response}"
        echo "Container: ${CONTAINER_NAME} (Image: ${IMAGE})"
        echo "Ollama (Container): ${CONTAINER_OLLAMA_URL}"
        echo "Daten-Volume: ${VOLUME_NAME} (/app/data)"
        echo "Stoppen: docker stop ${CONTAINER_NAME} && docker rm ${CONTAINER_NAME}"
        exit 0
    fi

    sleep 1
done

echo "Fehler: Der Health-Endpunkt hat nicht innerhalb von ${HEALTH_TIMEOUT} Sekunden geantwortet." >&2
echo "--- Container-Logs ---" >&2
docker logs --tail 80 "${CONTAINER_NAME}" >&2 || true
cleanup_failed
exit 1
