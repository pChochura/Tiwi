#!/usr/bin/env python3
"""Compares two macrobenchmark result directories: compare_macrobenchmark.py before after.

Prints the median of every metric and the relative change. Lower is better for all metrics
except frameCount-style counters, which are shown without a verdict.
"""
import glob
import json
import sys


def load(directory):
    results = {}
    for path in glob.glob(f"{directory}/*benchmarkData.json"):
        with open(path) as handle:
            for bench in json.load(handle).get("benchmarks", []):
                name = f'{bench["className"].split(".")[-1]}.{bench["name"]}'
                metrics = {}
                for key, value in bench.get("metrics", {}).items():
                    metrics[key] = value["median"]
                for key, value in bench.get("sampledMetrics", {}).items():
                    for percentile in ("P50", "P90", "P95", "P99"):
                        if percentile in value:
                            metrics[f"{key}.{percentile}"] = value[percentile]
                results[name] = metrics
    return results


def main():
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    before, after = load(sys.argv[1]), load(sys.argv[2])
    for name in sorted(set(before) & set(after)):
        print(f"\n{name}")
        print(f"  {'metric':44} {'before':>12} {'after':>12} {'change':>9}")
        for metric in sorted(set(before[name]) & set(after[name])):
            old, new = before[name][metric], after[name][metric]
            change = "n/a" if not old else f"{(new - old) / old * 100:+.1f}%"
            print(f"  {metric:44} {old:12.2f} {new:12.2f} {change:>9}")
    missing = set(before) ^ set(after)
    if missing:
        print("\nOnly in one run:", ", ".join(sorted(missing)))


if __name__ == "__main__":
    main()
