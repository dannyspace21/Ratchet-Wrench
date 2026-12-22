#!/usr/bin/env bash
# gradle-retry.sh — run Gradle; if it failed ONLY because a library download was refused or timed out
# (Maven Central answering "429 Too Many Requests", D175), wait and try once more.  Any other failure
# (a test, lint, a compile error) fails at once, exactly as before.  Run from android/.
set -o pipefail
log="$(mktemp)"
for attempt in 1 2; do
  ./gradlew --no-daemon "$@" 2>&1 | tee "$log" && exit 0
  if [ "$attempt" = 1 ] && grep -qE "Received status code 429|Could not GET 'https://|Read timed out|Connection reset" "$log" \
     && ! grep -qE "There were failing tests|Lint found errors|^e: |Compilation error" "$log"; then
    echo "::warning::A library download was refused (network, not the code). Waiting 90 seconds and trying once more."
    sleep 90
    continue
  fi
  exit 1
done
exit 1
