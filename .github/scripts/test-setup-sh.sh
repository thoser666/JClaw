#!/usr/bin/env bash
# Tests fuer setup.sh auf Linux, macOS und Windows (Git Bash).
# Prueft Syntax, Hilfe, Parameterpruefung und den Doctor-Check.
set -uo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "${ROOT_DIR}"

FAILURES=0
MOCK_PID=""
MOCK_PORT=""
MOCK_READY_FILE=""
MOCK_LOG=""

stop_mock() {
    if [[ -n "${MOCK_PID}" ]]; then
        kill "${MOCK_PID}" 2>/dev/null || true
        wait "${MOCK_PID}" 2>/dev/null || true
        MOCK_PID=""
    fi
    if [[ -n "${MOCK_READY_FILE}" ]]; then
        rm -f "${MOCK_READY_FILE}"
        MOCK_READY_FILE=""
    fi
    if [[ -n "${MOCK_LOG}" ]]; then
        rm -f "${MOCK_LOG}"
        MOCK_LOG=""
    fi
}
trap stop_mock EXIT

pass() { echo "PASS: $*"; }
fail_test() { echo "FAIL: $*" >&2; FAILURES=$((FAILURES + 1)); }

run_setup() {
    OUTPUT="$("$@" 2>&1)"
    RC=$?
}

expect_rc() {
    local expected="$1"
    local name="$2"
    if [[ "${RC}" -eq "${expected}" ]]; then
        pass "${name}"
    else
        fail_test "${name}: Exit-Code ${RC}, erwartet ${expected}"
        printf '%s\n' "${OUTPUT}" >&2
    fi
}

expect_output() {
    local needle="$1"
    local name="$2"
    if printf '%s' "${OUTPUT}" | grep -Fq -- "${needle}"; then
        pass "${name}"
    else
        fail_test "${name}: Ausgabe enthaelt nicht '${needle}'"
        printf '%s\n' "${OUTPUT}" >&2
    fi
}

expect_log() {
    local needle="$1"
    local name="$2"
    if grep -Fq -- "${needle}" "${DOCKER_LOG}"; then
        pass "${name}"
    else
        fail_test "${name}: Docker-Aufruf enthaelt nicht '${needle}'"
        cat "${DOCKER_LOG}" >&2
    fi
}

port_in_use() {
    local port="$1"
    [[ -n "${PYTHON:-}" ]] || return 1
    "${PYTHON}" - "${port}" <<'PY'
import socket
import sys

with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as probe:
    probe.settimeout(0.2)
    sys.exit(0 if probe.connect_ex(("127.0.0.1", int(sys.argv[1]))) == 0 else 1)
PY
}

find_free_port() {
    local port=18081
    while [[ "${port}" -lt 18150 ]]; do
        if ! port_in_use "${port}"; then
            echo "${port}"
            return 0
        fi
        port=$((port + 1))
    done
    return 1
}

find_python() {
    local candidate
    for candidate in python3 python; do
        if command -v "${candidate}" >/dev/null 2>&1 && "${candidate}" --version >/dev/null 2>&1; then
            printf '%s\n' "${candidate}"
            return 0
        fi
    done
    return 1
}

start_mock() {
    stop_mock
    MOCK_PORT=""
    local ready_file log_file
    ready_file="$(mktemp "${TMPDIR:-/tmp}/jclaw-mock-ready.XXXXXX")"
    log_file="$(mktemp "${TMPDIR:-/tmp}/jclaw-mock-log.XXXXXX")"
    rm -f "${ready_file}"
    MOCK_READY_FILE="${ready_file}"
    MOCK_LOG="${log_file}"
    "${PYTHON}" .github/scripts/mock-jclaw.py --port 0 --ready-file "${ready_file}" "$@" >"${log_file}" 2>&1 &
    MOCK_PID=$!
    local i=0
    while [[ "${i}" -lt 200 ]]; do
        if [[ -s "${ready_file}" ]]; then
            MOCK_PORT="$(cat "${ready_file}")"
            rm -f "${log_file}"
            MOCK_LOG=""
            return 0
        fi
        if ! kill -0 "${MOCK_PID}" 2>/dev/null; then
            break
        fi
        sleep 0.05
        i=$((i + 1))
    done
    echo "DEBUG ready=${ready_file} log=${log_file} pid=${MOCK_PID}" >&2
    ps -p "${MOCK_PID}" -o pid,stat,command >&2 2>&1 || true
    ls -l "${ready_file}" "${log_file}" >&2 2>&1 || true
    if [[ -s "${log_file}" ]]; then
        echo "Mock-Ausgabe:" >&2
        cat "${log_file}" >&2
    fi
    return 1
}

start_mock_checked() {
    if ! start_mock "$@"; then
        fail_test "Mock-Server startet nicht: $*"
        stop_mock
        echo >&2
        echo "${FAILURES} Test(s) fehlgeschlagen." >&2
        exit 1
    fi
}

# --- Syntax und Hilfe
if bash -n setup.sh; then pass "Syntax: bash -n setup.sh"; else fail_test "Syntax: bash -n setup.sh"; fi

run_setup ./setup.sh --help
expect_rc 0 "Hilfe: Exit-Code 0"
expect_output "--doctor" "Hilfe nennt --doctor"

# --- Parameterpruefung
run_setup ./setup.sh --port 0
expect_rc 2 "Port 0 wird abgelehnt"
expect_output "--port muss eine Zahl zwischen 1 und 65535 sein." "Meldung fuer Port 0"

run_setup ./setup.sh --port 999999999999
expect_rc 2 "Sehr grosser Port wird abgelehnt"

run_setup ./setup.sh --timeout 0
expect_rc 2 "Timeout 0 wird abgelehnt"

run_setup ./setup.sh --port
expect_rc 2 "Fehlender Wert wird abgelehnt"

run_setup ./setup.sh --unbekannt
expect_rc 2 "Unbekannte Option wird abgelehnt"

PYTHON="$(find_python || true)"

# --- Doctor ohne Ollama: Port frei, Ollama nicht erreichbar
FREE_PORT="$(find_free_port)"
CLOSED_PORT=$((FREE_PORT + 1))
while [[ "${CLOSED_PORT}" -lt 18150 ]] && port_in_use "${CLOSED_PORT}"; do
    CLOSED_PORT=$((CLOSED_PORT + 1))
done

run_setup ./setup.sh --doctor --port "${FREE_PORT}" --ollama-url "http://127.0.0.1:${CLOSED_PORT}"
expect_rc 1 "Doctor ohne Ollama: Exit-Code 1"
expect_output "Port ${FREE_PORT}: frei." "Doctor meldet freien Port"
expect_output "[FAIL] Ollama: nicht erreichbar unter http://127.0.0.1:${CLOSED_PORT}." "Doctor meldet fehlendes Ollama"
expect_output "[WARN] Modell qwen3:8b: nicht pruefbar" "Doctor meldet nicht pruefbares Modell"
expect_output "[WARN] Auth: nicht pruefbar" "Doctor meldet nicht pruefbare Auth"

# --- Doctor mit Mock-Server
if [[ -z "${PYTHON}" ]]; then
    echo "SKIP: Python nicht gefunden; Doctor-Tests mit Mock-Server uebersprungen."
else
    start_mock_checked --auth off --ready down
    run_setup ./setup.sh --doctor --port "${MOCK_PORT}" --ollama-url "http://127.0.0.1:${MOCK_PORT}"
    expect_rc 1 "Doctor mit Mock (Auth aus, Readiness DOWN): Exit-Code 1"
    expect_output "Port ${MOCK_PORT}: JClaw antwortet (Health UP)." "Doctor erkennt laufendes JClaw"
    expect_output "[OK]   Modell qwen3:8b: in Ollama vorhanden." "Doctor findet Modell"
    expect_output "[WARN] Auth: aus (API ohne Token erreichbar)." "Doctor meldet Auth aus"
    expect_output "[FAIL] JClaw Readiness: DOWN" "Doctor meldet Readiness DOWN"
    expect_output "Der Container erreicht Ollama oder das Modell nicht." "Doctor nennt Readiness-Ursache"
    expect_output "http://host.docker.internal:${MOCK_PORT}" "Doctor nennt Container-Ollama-URL"
    expect_output "OLLAMA_HOST=0.0.0.0:11434" "Doctor nennt Linux-Bindung"
    stop_mock

    start_mock_checked --auth on --ready up
    run_setup ./setup.sh --doctor --port "${MOCK_PORT}" --ollama-url "http://127.0.0.1:${MOCK_PORT}"
    if command -v docker >/dev/null 2>&1 && docker info >/dev/null 2>&1; then
        expect_rc 0 "Doctor mit Mock (alles OK): Exit-Code 0"
        expect_output "Ergebnis: alle Pruefungen bestanden." "Doctor meldet alle Pruefungen bestanden"
    else
        expect_rc 1 "Doctor mit Mock ohne Docker: Exit-Code 1"
    fi
    expect_output "[OK]   Auth: aktiv (ohne Token HTTP 401)." "Doctor meldet Auth aktiv"
    expect_output "[OK]   JClaw Readiness: UP (Datenbank und Modell erreichbar)." "Doctor meldet Readiness UP"
    stop_mock

    start_mock_checked --auth on --ready up --models llama3.1
    run_setup ./setup.sh --doctor --port "${MOCK_PORT}" --ollama-url "http://127.0.0.1:${MOCK_PORT}" --model doesnotexist
    expect_rc 1 "Doctor mit fehlendem Modell: Exit-Code 1"
    expect_output "[FAIL] Modell doesnotexist: fehlt in Ollama." "Doctor meldet fehlendes Modell"
    expect_output "ollama pull doesnotexist" "Doctor nennt ollama pull"
    stop_mock
fi

# --- Setup mit Docker-Attrappe: Container-Argumente pruefen
FAKE_DIR="${TMPDIR:-/tmp}/jclaw-fake-docker-$$"
mkdir -p "${FAKE_DIR}"
DOCKER_LOG="${FAKE_DIR}/docker.log"
cat > "${FAKE_DIR}/docker" <<'FAKE'
#!/usr/bin/env bash
echo "$*" >> "${DOCKER_LOG}"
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
FAKE
chmod +x "${FAKE_DIR}/docker"
FAKE_PORT="$(find_free_port)"

run_setup env DOCKER_LOG="${DOCKER_LOG}" PATH="${FAKE_DIR}:${PATH}" ./setup.sh --port "${FAKE_PORT}" --name jclaw-fake-test --volume jclaw-fake-vol --timeout 1
expect_log "-e SPRING_AI_OLLAMA_BASE_URL=http://host.docker.internal:11434" "Setup setzt Container-Ollama-URL fuer Loopback"
expect_log "--add-host host.docker.internal:host-gateway" "Setup setzt host-gateway fuer Loopback"

: > "${DOCKER_LOG}"
run_setup env DOCKER_LOG="${DOCKER_LOG}" PATH="${FAKE_DIR}:${PATH}" ./setup.sh --port "${FAKE_PORT}" --name jclaw-fake-test --volume jclaw-fake-vol --timeout 1 --ollama-url "http://10.1.2.3:11434" # NOSONAR: Testdaten, kein echter Netzaufruf
expect_log "-e SPRING_AI_OLLAMA_BASE_URL=http://10.1.2.3:11434" "Setup reicht andere Ollama-URL unveraendert durch" # NOSONAR: Testdaten, kein echter Netzaufruf
if grep -Fq -- "--add-host" "${DOCKER_LOG}"; then
    fail_test "Setup setzt kein --add-host fuer andere Ollama-URL"
    cat "${DOCKER_LOG}" >&2
else
    pass "Setup setzt kein --add-host fuer andere Ollama-URL"
fi
rm -rf "${FAKE_DIR}"

echo
if [[ "${FAILURES}" -gt 0 ]]; then
    echo "${FAILURES} Test(s) fehlgeschlagen."
    exit 1
fi
echo "Alle Tests bestanden."
