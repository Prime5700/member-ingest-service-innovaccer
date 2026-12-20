#!/usr/bin/env bash
# Posts the five member pages, then the claims file, to the ingest API.
#
#   INGEST_KEY=... scripts/post-data.sh https://your-host [data-dir]
#
# The key is read from INGEST_KEY and handed to curl on stdin, so it never appears in
# shell history or the process list. Ingest is idempotent, so re-running (or curl's
# retries while Render/Neon wake up) cannot double-count. Stops at the first error.
set -euo pipefail

base="${1:?usage: INGEST_KEY=... $0 <base-url> [data-dir]}"
base="${base%/}"
dir="${2:-data}"
member_source="${MEMBER_SOURCE:-export}"
claims_source="${CLAIMS_SOURCE:-claims}"
: "${INGEST_KEY:?set INGEST_KEY to an ingest API key}"

post() {
  local file="$1" path="$2" out code
  out=$(printf 'header = "Authorization: Bearer %s"\n' "$INGEST_KEY" |
    curl -sS -K - --retry 3 --retry-delay 5 --max-time 120 -w '\n%{http_code}' \
      -X POST "$base$path" -H 'Content-Type: application/json' --data-binary "@$file")
  code="${out##*$'\n'}"
  echo "$(basename "$file"): HTTP $code ${out%$'\n'*}"
  [[ "$code" == 200 ]] || exit 1
}

for i in 1 2 3 4 5; do
  post "$dir/members_page_$i.json" "/v1/ingest/members?source=$member_source"
done
post "$dir/recent_claims.json" "/v1/ingest/claims?source=$claims_source"
