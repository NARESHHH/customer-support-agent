#!/usr/bin/env bash
set -euo pipefail

PROFILE="${PROFILE:-smoke}"
BASE_URL="${BASE_URL:-http://host.docker.internal:8080}"

if [[ "$PROFILE" != "smoke" && "$PROFILE" != "full" ]]; then
  printf 'PROFILE must be smoke or full.\n' >&2
  exit 2
fi
if [[ -z "${PASSWORD:-}" ]]; then
  printf 'Set PASSWORD to the development demo password.\n' >&2
  exit 2
fi

mkdir -p load/results
docker run --rm \
  -e BASE_URL="$BASE_URL" \
  -e PASSWORD="$PASSWORD" \
  -e PROFILE="$PROFILE" \
  -v "$PWD/load:/scripts:ro" \
  -v "$PWD/load/results:/results" \
  grafana/k6:2.4.0 run \
  --summary-export="/results/${PROFILE}-summary.json" \
  /scripts/k6/chat-load.js
