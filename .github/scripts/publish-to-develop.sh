#!/usr/bin/env bash
# Veroeffentlicht den aktuellen Commit trotz Required-Status-Checks auf develop:
# 1. Commit auf einen temporaeren Automations-Branch pushen.
# 2. Required Workflows (Tests, CodeQL) auf diesem Branch starten.
# 3. Warten, bis alle Required Checks auf dem Commit bestanden sind.
# 4. Den geprueften Commit fast-forward nach develop pushen.
set -euo pipefail

BRANCH="${1:?Branch-Name fehlt}"
REPO="${GITHUB_REPOSITORY:?GITHUB_REPOSITORY fehlt}"
SHA="$(git rev-parse HEAD)"
REQUIRED_CHECKS=("test" "Analyze (java-kotlin)" "Analyze (actions)")
TIMEOUT_SECONDS=1200

echo "Pushe ${SHA} auf Automations-Branch ${BRANCH}..."
git push --force origin "HEAD:refs/heads/${BRANCH}"

echo "Starte Required Workflows auf ${BRANCH}..."
gh workflow run test.yml --repo "${REPO}" --ref "${BRANCH}"
gh workflow run codeql.yml --repo "${REPO}" --ref "${BRANCH}"

check_state() {
  local name="$1"
  local json="$2"
  local result
  result="$(jq -r --arg name "${name}" '
    [.check_runs[] | select(.name == $name)] | sort_by(.id) | last |
    if . == null then "missing"
    elif .status != "completed" then "pending"
    elif .conclusion == "success" then "success"
    else ("failed:" + (.conclusion // "unknown"))
    end
  ' <<<"${json}")"
  printf '%s' "${result}"
  return 0
}

deadline=$((SECONDS + TIMEOUT_SECONDS))
last_summary=""
all_success=0
while (( SECONDS < deadline )); do
  checks_json="$(gh api "repos/${REPO}/commits/${SHA}/check-runs?per_page=100")"
  summary=""
  all_success=1
  for check in "${REQUIRED_CHECKS[@]}"; do
    state="$(check_state "${check}" "${checks_json}")"
    summary+="${check}=${state}; "
    case "${state}" in
      success) ;;
      failed:*)
        echo "Required Check fehlgeschlagen: ${check} (${state})" >&2
        exit 1
        ;;
      *) all_success=0 ;;
    esac
  done
  if [[ "${summary}" != "${last_summary}" ]]; then
    echo "Checks: ${summary}"
    last_summary="${summary}"
  fi
  if [[ "${all_success}" -eq 1 ]]; then
    break
  fi
  sleep 15
done

if [[ "${all_success}" -ne 1 ]]; then
  echo "Zeitueberschreitung beim Warten auf die Required Checks." >&2
  exit 1
fi

echo "Alle Required Checks bestanden; pushe ${SHA} nach develop..."
git fetch origin develop
if ! git merge-base --is-ancestor origin/develop HEAD; then
  echo "develop hat sich waehrend der Checks bewegt; Lauf wird beim naechsten Mal wiederholt." >&2
  exit 1
fi
git push origin "HEAD:refs/heads/develop"
git push origin --delete "${BRANCH}" >/dev/null 2>&1 || true
echo "Commit ${SHA} ist auf develop angekommen."
