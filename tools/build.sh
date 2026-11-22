#!/usr/bin/env bash
# Offline build + test runner for the pure-Kotlin modules (:core-model, :core-domain).
# The Android modules cannot be built in this environment (no Android SDK, no network),
# so this script uses the Kotlin compiler bundled with Gradle and JUnit 4.
#
# Usage: tools/build.sh            -> checks + compile + run every test
#        tools/build.sh <pattern>  -> same, but only run test classes whose name matches <pattern>
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
# Override with GRADLE_LIB=<gradle-8.14.3>/lib when Gradle lives elsewhere (e.g. on Windows: D:/Android/gradle-8.14.3/lib).
LIB="${GRADLE_LIB:-/opt/gradle-8.14.3/lib}"
KOTLIN_VERSION=2.0.21

STDLIB="$LIB/kotlin-stdlib-$KOTLIN_VERSION.jar"
SERIALIZATION="$LIB/kotlinx-serialization-core-jvm-1.6.2.jar:$LIB/kotlinx-serialization-json-jvm-1.6.2.jar"
JUNIT="$LIB/junit-4.13.2.jar:$LIB/hamcrest-core-1.3.jar"
COMPILER_CP="$LIB/kotlin-compiler-embeddable-$KOTLIN_VERSION.jar:$STDLIB:$LIB/kotlin-script-runtime-$KOTLIN_VERSION.jar:$LIB/kotlin-reflect-$KOTLIN_VERSION.jar:$LIB/kotlin-daemon-embeddable-$KOTLIN_VERSION.jar:$LIB/kotlinx-coroutines-core-jvm-1.6.4.jar:$LIB/trove4j-1.0.20200330.jar:$LIB/annotations-24.0.1.jar"

OUT="$ROOT/build"
MODEL_MAIN="$OUT/core-model/main"
MODEL_TEST="$OUT/core-model/test"
DOMAIN_MAIN="$OUT/core-domain/main"
DOMAIN_TEST="$OUT/core-domain/test"

quiet() { grep -v -E "^Picked up (JAVA_TOOL_OPTIONS|_JAVA_OPTIONS)" || true; }

kotlinc() {
  # -Werror turns every compiler warning into a build failure (stand-in for lint in this environment).
  java -cp "$COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 17 -Werror -language-version 2.0 "$@" 2>&1 | quiet
  return "${PIPESTATUS[0]}"
}

sources() { find "$1" -name '*.kt' 2>/dev/null | sort; }

echo "== [1/4] static checks"
bash "$ROOT/tools/check.sh"

echo "== [2/4] compile :core-model"
rm -rf "$OUT"; mkdir -p "$MODEL_MAIN" "$MODEL_TEST" "$DOMAIN_MAIN" "$DOMAIN_TEST"
kotlinc -cp "$STDLIB" -d "$MODEL_MAIN" $(sources "$ROOT/core/model/src/main/kotlin")

echo "== [3/4] compile :core-domain"
kotlinc -cp "$STDLIB:$SERIALIZATION:$MODEL_MAIN" -d "$DOMAIN_MAIN" $(sources "$ROOT/core/domain/src/main/kotlin")

echo "== [4/4] compile and run tests"
TEST_CP="$STDLIB:$SERIALIZATION:$JUNIT:$MODEL_MAIN:$DOMAIN_MAIN"
if [ -n "$(sources "$ROOT/core/model/src/test/kotlin")" ]; then
  kotlinc -cp "$TEST_CP" -d "$MODEL_TEST" $(sources "$ROOT/core/model/src/test/kotlin")
fi
if [ -n "$(sources "$ROOT/core/domain/src/test/kotlin")" ]; then
  kotlinc -cp "$TEST_CP:$MODEL_TEST" -d "$DOMAIN_TEST" $(sources "$ROOT/core/domain/src/test/kotlin")
fi

# Resources (built-in data packages) are copied next to the classes.
for res in "$ROOT/core/domain/src/main/resources" "$ROOT/core/model/src/main/resources"; do
  if [ -d "$res" ]; then cp -r "$res"/. "$DOMAIN_MAIN"/; fi
done

classes=()
for dir in "$ROOT/core/model/src/test/kotlin" "$ROOT/core/domain/src/test/kotlin"; do
  while IFS= read -r f; do
    pkg=$(grep -m1 '^package ' "$f" | awk '{print $2}')
    name=$(basename "$f" .kt)
    if [[ "$name" == *Test ]]; then
      if [ -z "${1:-}" ] || [[ "$name" == *"$1"* ]]; then classes+=("$pkg.$name"); fi
    fi
  done < <(sources "$dir")
done

if [ ${#classes[@]} -eq 0 ]; then echo "no test classes matched"; exit 1; fi
java -cp "$TEST_CP:$MODEL_TEST:$DOMAIN_TEST" org.junit.runner.JUnitCore "${classes[@]}" 2>&1 | quiet
exit "${PIPESTATUS[0]}"
