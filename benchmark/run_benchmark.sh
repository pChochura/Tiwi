#!/usr/bin/env bash
# Usage: benchmark/run_benchmark.sh <compose|xml> <ClassName> [run-label]
# Runs one Macrobenchmark class on the connected device and stores the JSON under
# benchmark/results/<variant>/<ClassName>-<run-label>.json (results/ is git-ignored).
set -euo pipefail
cd "$(dirname "$0")/.."
VARIANT="${1:?variant compose|xml}"
CLASS="${2:?class name}"
LABEL="${3:-run1}"
OUT_DIR="benchmark/build/outputs/connected_android_test_additional_output/benchmarkRelease/connected"

rm -rf "$OUT_DIR"
./gradlew :benchmark:connectedBenchmarkReleaseAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR \
  -Pandroid.testInstrumentationRunnerArguments.variant="$VARIANT" \
  -Pandroid.testInstrumentationRunnerArguments.class="com.pointlessapps.filman.benchmark.$CLASS" \
  > "/tmp/bench-$VARIANT-$CLASS-$LABEL.log" 2>&1 || { tail -30 "/tmp/bench-$VARIANT-$CLASS-$LABEL.log"; exit 1; }

mkdir -p "benchmark/results/$VARIANT"
JSON=$(find "$OUT_DIR" -name '*benchmarkData.json' | head -1)
cp "$JSON" "benchmark/results/$VARIANT/$CLASS-$LABEL.json"
echo "saved benchmark/results/$VARIANT/$CLASS-$LABEL.json"
