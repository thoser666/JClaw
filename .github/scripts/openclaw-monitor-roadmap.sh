#!/usr/bin/env bash
#
# OpenClaw Monitor – Roadmap & Parity-Liste aktualisieren (JClaw)
#
# Prüft auf neue OpenClaw-Releases und Community-Feature-Requests und trägt
# relevante Neuerungen als neue P-Items in docs/parity-roadmap.md bzw.
# docs/openclaw-compat.md ein (Status: offen / ⬜). Zudem wird die
# STATE-Datei (.github/state/openclaw-last-checked.txt) aktualisiert.
#
# Wird wöchentlich vom GitHub-Workflow .github/workflows/openclaw-monitor-roadmap.yml
# ausgeführt oder manuell per workflow_dispatch.
#
# Umgebung (vom Workflow gesetzt):
#   GH_TOKEN           GitHub-Token (lesend + issues:write + contents:write)
#   UPSTREAM           Repo, z. B. "openclaw/openclaw"
#   STATE_FILE         Pfad zur STATE-Datei (relativ zum Repo-Root)
#   ROADMAP_FILE       Pfad zur Paritäts-Roadmap (relativ zum Repo-Root)
#   COMPAT_FILE        Pfad zur Kompatibilitäts-Doku (relativ zum Repo-Root)
#   SCAN_DAYS          Community-Scan-Fenster in Tagen (Default 7)
#   NEXT_ID            Nächste freie P-ID (Default: P4-18)

set -euo pipefail

UPSTREAM="${UPSTREAM:-openclaw/openclaw}"
STATE_FILE="${STATE_FILE:-.github/state/openclaw-last-checked.txt}"
ROADMAP_FILE="${ROADMAP_FILE:-docs/parity-roadmap.md}"
COMPAT_FILE="${COMPAT_FILE:-docs/openclaw-compat.md}"
SCAN_DAYS="${SCAN_DAYS:-7}"
NEXT_ID="${NEXT_ID:-P4-18}"

ROADMAP_URL="https://github.com/thoser666/JClaw/blob/develop/${ROADMAP_FILE}"

die() { echo "❌ $*" >&2; exit 1; }
info() { echo "ℹ️  $*"; }
ok()   { echo "✅ $*"; }

# Extrahiert den stabilen Versionskern (YYYY.M.P) aus einem Tag-Namen.
# Beispiele: "v2026.8.2" -> 2026.8.2 | "2026.7.1-1" -> 2026.7.1
# Pre-Release-Tags (z. B. "2026.8.1-beta.2") und Nicht-Versions-Tags liefern einen leeren Wert.
stable_core() {
  local tag="${1#v}"
  case "$tag" in
    *-alpha*|*-beta*|*-rc*) return 0 ;;
    *) : ;;
  esac
  if [[ "$tag" =~ ^([0-9]+\.[0-9]+\.[0-9]+) ]]; then
    printf '%s\n' "${BASH_REMATCH[1]}"
  fi
}

# Vergleicht zwei Versionen a b: gibt 0 (true) aus, wenn a > b.
version_gt() {
  local a b
  a=$(stable_core "$1"); b=$(stable_core "$2")
  [ "$(printf '%s\n%s\n' "$a" "$b" | sort -V | tail -1)" = "$a" ] && [ "$a" != "$b" ]
}

# ---------------------------------------------------------------- STATE lesen
LAST_CHECKED=""
if [ -f "$STATE_FILE" ]; then
  LAST_CHECKED="$(head -n1 "$STATE_FILE" | tr -d '[:space:]')"
fi
info "Zuletzt geprüfte OpenClaw-Version: '${LAST_CHECKED:-<keine>}'"

# ---------------------------------------------------------------- Releases abrufen
info "Rufe Releases von $UPSTREAM ab..."
RELEASES_JSON="$(gh api "repos/$UPSTREAM/releases?per_page=25" 2>/dev/null)" || die "Release-API fehlgeschlagen"

LATEST_STABLE=""
# Draft- und Pre-Release-Flags der API beachten; Tag-Suffixe prueft zusaetzlich stable_core().
mapfile -t TAGS < <(jq -r '.[] | select(.draft | not) | select(.prerelease | not) | .tag_name' <<<"$RELEASES_JSON")
for tag in "${TAGS[@]}"; do
  core=$(stable_core "$tag")
  if [[ -z "$core" ]]; then
    continue  # Pre-Release oder kein YYYY.M.P-Muster → ignorieren
  fi
  if [ -z "$LATEST_STABLE" ] || version_gt "$core" "$LATEST_STABLE"; then
    LATEST_STABLE="$core"
  fi
done

ok "Neueste stabile OpenClaw-Basis: '$LATEST_STABLE'"

HAS_NEW_RELEASE=0
if [ -n "$LATEST_STABLE" ] && { [ -z "$LAST_CHECKED" ] || version_gt "$LATEST_STABLE" "$LAST_CHECKED"; }; then
  info "Neue OpenClaw-Version erkannt (letzte geprüft: ${LAST_CHECKED:-n/a})."
  HAS_NEW_RELEASE=1
else
  ok "Keine neue stabile OpenClaw-Version seit ${LAST_CHECKED:-n/a}."
fi

# ---------------------------------------------------------------- Release-Notes parsen
NEW_FEATURES=""
if [ "$HAS_NEW_RELEASE" = "1" ]; then
  RELEASE_BODY="$(gh api "repos/$UPSTREAM/releases/tags/v${LATEST_STABLE}" --jq '.body // ""' 2>/dev/null || true)"
  # Highlights/Changes aus den Release Notes extrahieren (Zeilen mit 'Highlights' oder 'Changes')
  NEW_FEATURES="$(printf '%s\n' "$RELEASE_BODY" \
    | sed -n '/### Highlights/,/### Changes/p' \
    | grep -E '^- ' \
    | sed 's/^- //' \
    | head -10 || true)"
  info "Neue Features in $LATEST_STABLE:"
  printf '%s\n' "$NEW_FEATURES" | sed 's/^/  - /'
fi

# ---------------------------------------------------------------- Community-Scan
SINCE="$(date -u -d "-$SCAN_DAYS days" +%Y-%m-%d)"
info "Scanne OpenClaw-Community (Issues/PRs der letzten ${SCAN_DAYS} Tage)..."

COMMUNITY_ISSUES="$(gh search issues --repo "$UPSTREAM" \
  "is:open created:>$SINCE (label:feature OR label:enhancement OR label:rfc OR label:feature-request) sort:reactions-desc" \
  --limit 8 --json number,title,html_url,createdAt,reactions 2>/dev/null | jq -c '.[]' || true)"

COMMUNITY_PRS="$(gh search issues --repo "$UPSTREAM" \
  "is:open is:pr created:>$SINCE head:feat sort:updated-desc" \
  --limit 6 --json number,title,html_url,createdAt 2>/dev/null | jq -c '.[]' || true)"

COMMUNITY_FEATURES=""
if [ -n "$COMMUNITY_ISSUES" ]; then
  while IFS= read -r line; do
    [ -z "$line" ] && continue
    t=$(jq -r '.title' <<<"$line")
    u=$(jq -r '.html_url' <<<"$line")
    r=$(jq -r '.reactions.total_count // 0' <<<"$line")
    COMMUNITY_FEATURES+="${t} — ${u} (👍 $r)${LF}"
  done <<<"$COMMUNITY_ISSUES"
fi
if [ -n "$COMMUNITY_PRS" ]; then
  while IFS= read -r line; do
    [ -z "$line" ] && continue
    t=$(jq -r '.title' <<<"$line")
    u=$(jq -r '.html_url' <<<"$line")
    COMMUNITY_FEATURES+="${t} — ${u} (PR)${LF}"
  done <<<"$COMMUNITY_PRS"
fi

if [ -n "$COMMUNITY_FEATURES" ]; then
  info "Neue Community-Feature-Requests:"
  printf '%s\n' "$COMMUNITY_FEATURES" | sed 's/^/  - /'
else
  ok "Keine neuen Community-Feature-Requests im Zeitfenster."
fi

# ---------------------------------------------------------------- Roadmap-Einträge eintragen
LF=$'\n'
ENTRIES_ADDED=0

if [ -n "$NEW_FEATURES" ] || [ -n "$COMMUNITY_FEATURES" ]; then
  info "Trage neue P-Items in ${ROADMAP_FILE} ein..."

  # Nächste freie P-ID ermitteln (höchste vorhandene P4-… + 1)
  MAX_ID=0
  if [ -f "$ROADMAP_FILE" ]; then
    while IFS= read -r rline; do
      if [[ "$rline" =~ ^\|[[:space:]]+(P4-[0-9]+)[[:space:]]+\| ]]; then
        idnum="${BASH_REMATCH[1]#P4-}"
        if [ "$idnum" -gt "$MAX_ID" ] 2>/dev/null; then
          MAX_ID="$idnum"
        fi
      fi
    done < "$ROADMAP_FILE"
  fi
  NEXT_ID_NUM=$((MAX_ID + 1))
  NEXT_ID="P4-${NEXT_ID_NUM}"

  # Letzte Tabelle-Zeile vor "## Thema" finden und neue Zeilen davor einfügen
  TMP_FILE="$(mktemp)"
  INSERT_DONE=0
  CURRENT_ID="$NEXT_ID"

  while IFS= read -r rline; do
    # Neue P-Item-Zeile vor der ersten "## Thema"-Zeile einfügen
    if [ "$INSERT_DONE" -eq 0 ] && [[ "$rline" == "## Thema "* ]]; then
      # Alle gesammelten Features als P-Items eintragen
      if [ -n "$NEW_FEATURES" ]; then
        while IFS= read -r feat; do
          [ -z "$feat" ] && continue
          # Kurzen Namen ableiten (erste 60 Zeichen, Satzzeichen entfernen)
          short="$(printf '%s' "$feat" | sed -E 's/\([^)]*\)//g' | cut -c1-60 | sed 's/[.,:;!?]*$//')"
          out_line="| ${CURRENT_ID} | ${short} | Neu: ${feat} (OpenClaw ${LATEST_STABLE}) | 🟢 | ⬜ |"
          echo "$out_line" >> "$TMP_FILE"
          CURRENT_ID="P4-$(( ${CURRENT_ID#P4-} + 1 ))"
          INSERT_DONE=1
          ENTRIES_ADDED=$((ENTRIES_ADDED + 1))
        done <<<"$NEW_FEATURES"
      fi
      if [ -n "$COMMUNITY_FEATURES" ]; then
        while IFS= read -r feat; do
          [ -z "$feat" ] && continue
          short="$(printf '%s' "$feat" | sed -E 's/\([^)]*\)//g' | cut -c1-60 | sed 's/[.,:;!?]*$//')"
          out_line="| ${CURRENT_ID} | ${short} | Community-Wunsch: ${feat} | 🟢 | ⬜ |"
          echo "$out_line" >> "$TMP_FILE"
          CURRENT_ID="P4-$(( ${CURRENT_ID#P4-} + 1 ))"
          INSERT_DONE=1
          ENTRIES_ADDED=$((ENTRIES_ADDED + 1))
        done <<<"$COMMUNITY_FEATURES"
      fi
      echo "$rline" >> "$TMP_FILE"
    else
      echo "$rline" >> "$TMP_FILE"
    fi
  done < "$ROADMAP_FILE"

  mv "$TMP_FILE" "$ROADMAP_FILE"
  ok "${ENTRIES_ADDED} neue P-Item(s) in ${ROADMAP_FILE} eingetragen (ab ${NEXT_ID})."
else
  ok "Keine neuen Features zum Eintragen."
fi

# ---------------------------------------------------------------- STATE aktualisieren
if [ -n "$LATEST_STABLE" ]; then
  mkdir -p "$(dirname "$STATE_FILE")"
  printf '%s\n' "$LATEST_STABLE" > "$STATE_FILE"
  ok "STATE aktualisiert: $LATEST_STABLE"
fi

# ---------------------------------------------------------------- Ausgabe an den Workflow
if [ "$HAS_NEW_RELEASE" = "1" ] || [ "$ENTRIES_ADDED" -gt 0 ]; then
  echo "NEWS_DETECTED=1"
  echo "TITLE=OpenClaw ${LATEST_STABLE} — Roadmap-Sync (${ENTRIES_ADDED} neue P-Items)"
  echo "BODY_FILE="
else
  echo "NEWS_DETECTED=0"
  echo "TITLE="
  echo "BODY_FILE="
fi