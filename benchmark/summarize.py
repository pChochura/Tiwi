#!/usr/bin/env python3
"""Summarises benchmark/results/<variant>/*.json: median across iterations and P50/P90/P95/P99 of
frame metrics (taken from the pooled sampled metrics). Usage: summarize.py [variant ...]"""
import glob, json, os, sys

root = os.path.join(os.path.dirname(__file__), "results")
variants = sys.argv[1:] or sorted(os.listdir(root))


def pct(values, p):
    values = sorted(values)
    return values[min(len(values) - 1, int(round(p / 100 * (len(values) - 1))))]


for variant in variants:
    print(f"## {variant}")
    for path in sorted(glob.glob(os.path.join(root, variant, "*.json"))):
        data = json.load(open(path))
        for b in data["benchmarks"]:
            print(f"- {b['className'].split('.')[-1]}.{b['name']} ({os.path.basename(path)})")
            for k, v in b["metrics"].items():
                print(f"    {k}: median {v['median']:.2f} (min {v['minimum']:.2f}, max {v['maximum']:.2f})")
            for k, v in b.get("sampledMetrics", {}).items():
                pool = [x for run in v["runs"] for x in run]
                if pool:
                    ps = ", ".join(f"P{p} {pct(pool, p):.2f}" for p in (50, 90, 95, 99))
                    print(f"    {k}: {ps}")
