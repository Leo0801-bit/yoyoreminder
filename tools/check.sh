#!/usr/bin/env bash
# Static checks that stand in for the CI gates of plan section 4 that can run here:
#  - dependency whitelist: pure modules may only import the JDK, Kotlin stdlib and kotlinx.serialization
#  - module boundaries: :core-model must not import :core-domain; no Android / GMS imports in the pure modules
#    (:core-model, :core-domain); :core-ui / :core-data / :core-notification are Android modules by design (PRD 1.4)
#  - no TODO / FIXME left in production code
#  - time access only through TimeProvider (no Instant.now()/System.currentTimeMillis() in domain code)
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
fail=0

allowed='^import (java\.|javax\.crypto\.|kotlin\.|kotlinx\.serialization\.|com\.yoyo\.reminder\.)'
while IFS= read -r line; do
  file="${line%%:*}"; imp="${line#*:}"
  if ! [[ "$imp" =~ $allowed ]]; then echo "whitelist: $file -> $imp"; fail=1; fi
done < <(grep -rhn --include='*.kt' -H '^import ' "$ROOT/core/model/src/main" "$ROOT/core/domain/src/main" | sed -E 's/:[0-9]+:/:/')

# Tests may additionally use JUnit, nothing else.
while IFS= read -r line; do
  file="${line%%:*}"; imp="${line#*:}"
  if ! [[ "$imp" =~ $allowed ]] && ! [[ "$imp" =~ ^import\ org\.junit\. ]]; then echo "whitelist(test): $file -> $imp"; fail=1; fi
done < <(grep -rhn --include='*.kt' -H '^import ' "$ROOT/core/model/src/test" "$ROOT/core/domain/src/test" 2>/dev/null | sed -E 's/:[0-9]+:/:/')

if grep -rn --include='*.kt' -E '^import com\.yoyo\.reminder\.core\.domain' "$ROOT/core/model/src/main" ; then
  echo "boundary: :core-model must not depend on :core-domain"; fail=1
fi
if grep -rn --include='*.kt' -E '^import (android\.|androidx\.|com\.google\.android\.gms)' "$ROOT/core/model" "$ROOT/core/domain"; then
  echo "boundary: Android / GMS imports are not allowed in pure modules"; fail=1
fi
if grep -rn --include='*.kt' -E '\b(TODO|FIXME)\b' "$ROOT/core/model/src/main" "$ROOT/core/domain/src/main"; then
  echo "no TODO/FIXME in production code"; fail=1
fi
if grep -rn --include='*.kt' -E '(Instant\.now\(|LocalDate\.now\(|LocalDateTime\.now\(|System\.currentTimeMillis\(|ZonedDateTime\.now\()' "$ROOT/core/domain/src/main" "$ROOT/core/model/src/main" | grep -v 'TimeProvider.kt'; then
  echo "time: read the clock only through TimeProvider (PRD R27.7)"; fail=1
fi

# W9-01a §7.3: the glass lives only in :core-ui. Business modules must not record graphics layers themselves, and
# must not use raw colours or dp / sp literals (only tokens; Modifier.liquidGlass takes its values from GlassToken).
if grep -rn --include='*.kt' -E '^import androidx\.compose\.ui\.graphics\.layer' "$ROOT/feature"; then
  echo "glass: feature modules must not import androidx.compose.ui.graphics.layer (W9-01a §7.3)"; fail=1
fi
if grep -rn --include='*.kt' -E '(Color\(0x[0-9A-Fa-f]+\)|[0-9]\.(dp|sp)\b)' "$ROOT/feature" | grep -v '/build/' | grep -v 'liquidGlass'; then
  echo "tokens: raw colour or dp / sp literal in a feature module (W9-01a §7.3, PRD C1)"; fail=1
fi

if [ "$fail" -ne 0 ]; then echo "static checks FAILED"; exit 1; fi
echo "static checks passed"
