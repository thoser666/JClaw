#!/usr/bin/env bash
# Erzeugt die Release-Assets setup.sh, setup.ps1 und SHA256SUMS fuer eine Tag-Version.
# Die Setup-Skripte erhalten die Tag-Version als festen Standard-Image-Tag.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"

usage() {
    echo "Verwendung: $(basename "$0") VERSION ZIELVERZEICHNIS" >&2
}

usage_error() {
    echo "Fehler: $*" >&2
    exit 2
}

fail() {
    echo "Fehler: $*" >&2
    exit 1
}

if [ "$#" -ne 2 ]; then
    usage
    exit 2
fi

VERSION="$1"
OUT_DIR="$2"

if ! printf '%s\n' "${VERSION}" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+([.-][0-9A-Za-z]+)*$'; then
    usage_error "Ungueltige Version: ${VERSION}"
fi

if [ -z "${OUT_DIR}" ]; then
    usage_error "Zielverzeichnis darf nicht leer sein."
fi

mkdir -p "${OUT_DIR}"

SH_OUT="${OUT_DIR}/setup.sh"
PS_OUT="${OUT_DIR}/setup.ps1"

sed -E 's/^DEFAULT_VERSION="[^"]*"(\r?)$/DEFAULT_VERSION="'"${VERSION}"'"\1/' \
    "${ROOT_DIR}/setup.sh" > "${SH_OUT}"
if ! grep -Eq '^DEFAULT_VERSION="'"${VERSION}"'"\r?$' "${SH_OUT}"; then
    fail "Standard-Version in setup.sh konnte nicht gesetzt werden."
fi
chmod +x "${SH_OUT}"

sed -E \
    -e 's/^([[:space:]]*\[string\]\$Version = ")[^"]*(",?)(\r?)$/\1'"${VERSION}"'\2\3/' \
    -e 's/^(  -Version VERSION[[:space:]]+Image-Tag \(Standard: )[^)]*(\)\r?)$/\1'"${VERSION}"'\2/' \
    "${ROOT_DIR}/setup.ps1" > "${PS_OUT}"
if ! grep -Fq "[string]\$Version = \"${VERSION}\"," "${PS_OUT}"; then
    fail "Standard-Version in setup.ps1 konnte nicht gesetzt werden."
fi
if ! grep -Fq "Image-Tag (Standard: ${VERSION})" "${PS_OUT}"; then
    fail "Hilfe-Text in setup.ps1 konnte nicht angepasst werden."
fi

if command -v sha256sum >/dev/null 2>&1; then
    (cd "${OUT_DIR}" && sha256sum setup.sh setup.ps1 > SHA256SUMS)
elif command -v shasum >/dev/null 2>&1; then
    (cd "${OUT_DIR}" && shasum -a 256 setup.sh setup.ps1 > SHA256SUMS)
else
    fail "sha256sum oder shasum wird fuer die Pruefsummen benoetigt."
fi

echo "Release-Assets fuer ${VERSION} erzeugt: ${OUT_DIR}"
