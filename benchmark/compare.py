#!/usr/bin/env python3
"""Compares benchmark/results/compose with benchmark/results/xml.

Scalar metrics: median of the per-run medians (each run is one `run_benchmark.sh` invocation).
Frame metrics: percentiles over all frames of all runs pooled; jank = share of frames whose
frameOverrunMs > 0 (the frame missed its deadline). Prints JSON for the report."""
import glob
import json
import os
import statistics
import sys

root = os.path.join(os.path.dirname(__file__), "results")


def pct(values, p):
    values = sorted(values)
    return values[min(len(values) - 1, int(round(p / 100 * (len(values) - 1))))]


def collect(variant, cls, pattern):
    scalars, samples = {}, {}
    for path in sorted(glob.glob(os.path.join(root, variant, f"{cls}-{pattern}.json"))):
        for b in json.load(open(path))["benchmarks"]:
            name = b["name"]
            for k, v in b["metrics"].items():
                scalars.setdefault(name, {}).setdefault(k, []).append(v["median"])
            for k, v in b.get("sampledMetrics", {}).items():
                samples.setdefault(name, {}).setdefault(k, []).extend(x for run in v["runs"] for x in run)
    return scalars, samples


out = {}
for cls, pattern in (("StartupBenchmark", "run?"), ("StartupBenchmark", "ttfd-run?"),
                     ("HomeScrollBenchmark", "run?"), ("DetailsScrollBenchmark", "run?")):
    for variant in ("compose", "xml"):
        scalars, samples = collect(variant, cls, pattern)
        for name in sorted(set(scalars) | set(samples)):
            key = f"{cls}.{name}{'.ttfd' if 'ttfd' in pattern else ''}"
            row = out.setdefault(key, {}).setdefault(variant, {})
            for k, runs in scalars.get(name, {}).items():
                row[k] = round(statistics.median(runs), 2)
                row[k + "_runs"] = [round(r, 1) for r in runs]
            s = samples.get(name, {})
            if "frameDurationCpuMs" in s:
                cpu = s["frameDurationCpuMs"]
                row.update({f"cpuP{p}": round(pct(cpu, p), 2) for p in (50, 90, 95, 99)})
            if "frameOverrunMs" in s:
                over = s["frameOverrunMs"]
                row.update({f"overrunP{p}": round(pct(over, p), 2) for p in (50, 90, 95, 99)})
                row["jankPct"] = round(100 * sum(1 for x in over if x > 0) / len(over), 1)
                row["frames"] = len(over)
json.dump(out, sys.stdout, indent=1)
