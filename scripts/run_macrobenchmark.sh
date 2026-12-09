#!/usr/bin/env bash
# Runs the macrobenchmarks on the connected device and stores the results under
# benchmark/results/<label>/ so that two runs can be compared with compare_macrobenchmark.py.
#
#   ./scripts/run_macrobenchmark.sh <label> [benchmark class, e.g. StartupBenchmark]
#
# Typical A/B run: check out the baseline commit, run with label "before", check out the change,
# run with label "after", then compare.
set -euo pipefail

cd "$(dirname "$0")/.."

LABEL="${1:?usage: $0 <label> [BenchmarkClass]}"
CLASS_FILTER="${2:-}"
PKG="com.pointlessapps.filman.benchmark"
OUT="benchmark/results/$LABEL"

if ! adb get-state >/dev/null 2>&1; then
  echo "No device connected. Start an emulator or connect a TV box first." >&2
  exit 1
fi

ARGS=(
  "-Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.enabledRules=macrobenchmark"
)
# Emulators are rejected by default. Their absolute numbers are not representative, but relative
# before/after comparisons on the same emulator still show regressions.
if [ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = "1" ]; then
  ARGS+=("-Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR,LOW-BATTERY")
fi
if [ -n "$CLASS_FILTER" ]; then
  ARGS+=("-Pandroid.testInstrumentationRunnerArguments.class=$PKG.$CLASS_FILTER")
fi

# A full run replaces the label's results; a single class run only replaces that class's file.
[ -z "$CLASS_FILTER" ] && rm -rf "$OUT"
rm -rf benchmark/build/outputs/connected_android_test_additional_output
./gradlew :benchmark:connectedBenchmarkReleaseAndroidTest "${ARGS[@]}"

mkdir -p "$OUT"
SUFFIX="${CLASS_FILTER:-all}"
find benchmark/build/outputs/connected_android_test_additional_output -name '*benchmarkData.json' \
  -exec cp {} "$OUT/$SUFFIX-benchmarkData.json" \;
if ! ls "$OUT"/*benchmarkData.json >/dev/null 2>&1; then
  echo "No benchmark results were produced; see the Gradle output above." >&2
  exit 1
fi
echo "Results saved to $OUT"
