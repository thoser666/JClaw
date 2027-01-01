#!/usr/bin/env bash
# Tests fuer .github/scripts/render-setup-release.sh:
# feste Release-Version in beiden Setup-Skripten, Hilfe-Text und Pruefsummen.
set -uo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
RENDER="${ROOT_DIR}/.github/scripts/render-setup-release.sh"
WORK_DIR="$(mktemp -d "${TMPDIR:-/tmp}/jclaw-release-assets.XXXXXX")"
trap 'rm -rf "${WORK_DIR}"' EXIT

FAILURES=0
pass() { echo "PASS: $*"; }
fail_test() { echo "FAIL: $*" >&2; FAILURES=$((FAILURES + 1)); }

run_render() {
    OUTPUT="$(bash "${RENDER}" "$@" 2>&1)"
    RC=$?
}

check_contains() {
    local file="$1"
    local needle="$2"
    local name="$3"
    if grep -Fq -- "${needle}" "${file}"; then
        pass "${name}"
    else
        fail_test "${name}: ${file} enthaelt nicht '${needle}'"
    fi
}

# --- Gueltige Release-Version
run_render 0.2.3 "${WORK_DIR}/release"
if [[ "${RC}" -eq 0 ]]; then
    pass "Render: Exit-Code 0"
else
    fail_test "Render: Exit-Code ${RC}"
    printf '%s\n' "${OUTPUT}" >&2
fi

check_contains "${WORK_DIR}/release/setup.sh" 'DEFAULT_VERSION="0.2.3"' "setup.sh hat feste Release-Version"
check_contains "${WORK_DIR}/release/setup.ps1" '[string]$Version = "0.2.3",' "setup.ps1 hat feste Release-Version"
check_contains "${WORK_DIR}/release/setup.ps1" 'Image-Tag (Standard: 0.2.3)' "setup.ps1 Hilfe nennt feste Release-Version"

if bash -n "${WORK_DIR}/release/setup.sh"; then
    pass "Syntax: gerendertes setup.sh"
else
    fail_test "Syntax: gerendertes setup.sh"
fi

if [[ -x "${WORK_DIR}/release/setup.sh" ]]; then
    pass "gerendertes setup.sh ist ausfuehrbar"
else
    fail_test "gerendertes setup.sh ist ausfuehrbar"
fi

HELP_OUTPUT="$("${WORK_DIR}/release/setup.sh" --help 2>&1)"
if printf '%s' "${HELP_OUTPUT}" | grep -Fq -- 'Image-Tag (Standard: 0.2.3'; then
    pass "setup.sh Hilfe nennt feste Release-Version"
else
    fail_test "setup.sh Hilfe nennt feste Release-Version"
    printf '%s\n' "${HELP_OUTPUT}" >&2
fi

# --- Pruefsummen
if grep -Fq -- "setup.sh" "${WORK_DIR}/release/SHA256SUMS" && grep -Fq -- "setup.ps1" "${WORK_DIR}/release/SHA256SUMS"; then
    pass "SHA256SUMS nennt setup.sh und setup.ps1"
else
    fail_test "SHA256SUMS nennt setup.sh und setup.ps1"
fi

if command -v sha256sum >/dev/null 2>&1; then
    if (cd "${WORK_DIR}/release" && sha256sum -c SHA256SUMS >/dev/null 2>&1); then
        pass "SHA256SUMS ist gueltig"
    else
        fail_test "SHA256SUMS ist gueltig"
    fi
elif command -v shasum >/dev/null 2>&1; then
    if (cd "${WORK_DIR}/release" && shasum -a 256 -c SHA256SUMS >/dev/null 2>&1); then
        pass "SHA256SUMS ist gueltig"
    else
        fail_test "SHA256SUMS ist gueltig"
    fi
else
    fail_test "SHA256SUMS ist gueltig: sha256sum oder shasum nicht gefunden"
fi

# --- Vorabversion (rc) bleibt gueltig
run_render 0.1.0-rc.2 "${WORK_DIR}/rc"
if [[ "${RC}" -eq 0 ]]; then
    pass "Render: Vorabversion akzeptiert"
else
    fail_test "Render: Vorabversion abgelehnt (Exit-Code ${RC})"
    printf '%s\n' "${OUTPUT}" >&2
fi
check_contains "${WORK_DIR}/rc/setup.sh" 'DEFAULT_VERSION="0.1.0-rc.2"' "setup.sh uebernimmt Vorabversion"
check_contains "${WORK_DIR}/rc/setup.ps1" '[string]$Version = "0.1.0-rc.2",' "setup.ps1 uebernimmt Vorabversion"

# --- Fehlerfaelle
run_render
if [[ "${RC}" -eq 2 ]]; then
    pass "Aufruf ohne Argumente wird abgelehnt"
else
    fail_test "Aufruf ohne Argumente: Exit-Code ${RC}, erwartet 2"
fi

run_render "0.2.3;echo" "${WORK_DIR}/bad"
if [[ "${RC}" -eq 2 ]]; then
    pass "Ungueltige Version wird abgelehnt"
else
    fail_test "Ungueltige Version: Exit-Code ${RC}, erwartet 2"
fi

if [[ ! -d "${WORK_DIR}/bad" ]]; then
    pass "Ungueltige Version erzeugt keine Assets"
else
    fail_test "Ungueltige Version erzeugt keine Assets"
fi

echo
if [[ "${FAILURES}" -gt 0 ]]; then
    echo "${FAILURES} Test(s) fehlgeschlagen."
    exit 1
fi
echo "Alle Tests bestanden."
