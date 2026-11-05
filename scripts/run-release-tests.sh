#!/usr/bin/env bash
# Run before every release: unit suite, e2e suite, then release builds of every published module and the sample.
set -euo pipefail
cd "$(dirname "$0")/.."

# Gradle 8.14 needs JDK 17-24; pick the first JDK 17 if JAVA_HOME is unset or too new.
if [[ -z "${JAVA_HOME:-}" || "$("$JAVA_HOME/bin/java" -version 2>&1 | head -1)" != *'"17.'* ]]; then
  JAVA_HOME="$(/usr/libexec/java_home -v 17 2>/dev/null || true)"
  [[ -n "$JAVA_HOME" ]] || { echo "JDK 17 not found; set JAVA_HOME" >&2; exit 1; }
  export JAVA_HOME
fi

MODULES=(:fyno-kotlin-core :fyno-kotlin-callback)
unit=();  for m in "${MODULES[@]}"; do unit+=("$m:testDebugUnitTest"); done

echo "== Unit tests =="
./gradlew "${unit[@]}" :totp:testDebugUnitTest -Psuite=unit
echo "== E2E tests =="
./gradlew "${unit[@]}" -Psuite=e2e
echo "== Release builds =="
./gradlew :fyno-kotlin-core:assembleRelease :fyno-kotlin-callback:assembleRelease \
          :fyno-kotlin-push:assembleRelease :fyno-kotlin-sdk:assembleRelease :totp:assembleRelease :app:assembleDebug
echo "All release checks passed."
