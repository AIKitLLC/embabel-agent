#!/usr/bin/env python3
"""Deterministically partition all Maven leaf modules into balanced CI test shards.

Uses ``load_reactor_graph`` from ``scripts/resolve_changed_modules.py`` as the
single source of truth for the reactor module list so newly added modules are
automatically assigned to a shard and can never be silently dropped.

Invariants guaranteed by construction (and unit-tested):
  1. Every leaf module in the default Maven reactor appears in exactly one shard.
  2. Shards are pairwise disjoint.
  3. ``embabel-agent-api`` (the largest single test suite, ~65% of all tests)
     is isolated on shard 0 so it can use dedicated runner cores without
     starving downstream modules.
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import Any

SCRIPT_DIR = Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

import resolve_changed_modules as rcm

# Empirical CI test+compile duration weights (seconds, from CI (full) #51232066164).
# Modules absent from this map default to DEFAULT_WEIGHT so newly added modules
# are automatically balanced without requiring manual updates.
MODULE_WEIGHTS: dict[str, int] = {
    "embabel-agent-api": 250,
    "embabel-agent-a2a": 80,
    "embabel-agent-openai": 74,
    "embabel-agent-mcp/embabel-agent-mcpserver": 70,
    "embabel-agent-skills": 63,
    "embabel-agent-rag/embabel-agent-rag-core": 61,
    "embabel-agent-common/embabel-agent-ai": 40,
    "embabel-agent-autoconfigure/models/embabel-agent-bedrock-autoconfigure": 43,
    "embabel-agent-common/embabel-agent-webmvc": 40,
    "embabel-agent-rag/embabel-agent-rag-lucene": 34,
    "embabel-agent-anthropic": 33,
    "embabel-agent-autoconfigure/models/embabel-agent-dockermodels-autoconfigure": 29,
    "embabel-agent-shell": 28,
    "embabel-agent-autoconfigure/models/embabel-agent-lmstudio-autoconfigure": 28,
    "embabel-agent-autoconfigure/models/embabel-agent-openai-autoconfigure": 28,
    "embabel-agent-rag/embabel-agent-rag-tika": 28,
    "embabel-agent-autoconfigure/models/embabel-agent-byok-autoconfigure": 27,
    "embabel-agent-autoconfigure/models/embabel-agent-ollama-autoconfigure": 26,
    "embabel-agent-jdbc": 26,
    "embabel-agent-rag/embabel-agent-rag-pipeline": 23,
    "embabel-agent-autoconfigure/models/embabel-agent-deepseek-autoconfigure": 22,
    "embabel-agent-autoconfigure/embabel-agent-jdbc-autoconfigure": 22,
    "embabel-agent-autoconfigure/models/embabel-agent-mistral-ai-autoconfigure": 22,
    "embabel-agent-autoconfigure/models/embabel-agent-anthropic-autoconfigure": 21,
    "embabel-agent-code": 20,
    "embabel-agent-test-support/embabel-agent-test-internal": 19,
    "embabel-agent-autoconfigure/models/embabel-agent-oci-genai-autoconfigure": 19,
    "embabel-agent-starters/embabel-agent-starter-typesafe": 18,
    "embabel-agent-autoconfigure/models/embabel-agent-openai-custom-autoconfigure": 17,
    "embabel-agent-autoconfigure/models/embabel-agent-google-genai-autoconfigure": 17,
    "embabel-agent-onnx": 16,
    "embabel-agent-autoconfigure/models/embabel-agent-cloudflare-autoconfigure": 16,
    "embabel-agent-autoconfigure/models/embabel-agent-onnx-autoconfigure": 16,
    "embabel-agent-autoconfigure/embabel-agent-platform-autoconfigure": 15,
    "embabel-agent-autoconfigure/embabel-agent-netty-client-autoconfigure": 14,
    "embabel-agent-autoconfigure/models/embabel-agent-zai-autoconfigure": 14,
    "embabel-agent-cache/embabel-agent-cache-core": 13,
    "embabel-agent-autoconfigure/models/embabel-agent-gemini-autoconfigure": 13,
    "embabel-agent-autoconfigure/models/embabel-agent-minimax-autoconfigure": 12,
    "embabel-agent-autoconfigure/models/embabel-agent-dashscope-autoconfigure": 12,
    "embabel-agent-starters/embabel-agent-starter-byok": 12,
    "embabel-agent-test-support/embabel-agent-test": 11,
    "embabel-agent-autoconfigure/models/embabel-agent-typesafe-autoconfigure": 11,
}

DEFAULT_WEIGHT = 5
POM_PACKAGING_WEIGHT = 1
ISOLATED_API_MODULE = "embabel-agent-api"


def partition_leaf_modules(
    graph: rcm.ReactorGraph,
    shard_count: int = 4,
) -> list[dict[str, Any]]:
    """Partition all reactor leaf modules into ``shard_count`` balanced shards."""
    if shard_count < 2:
        raise ValueError(f"shard_count must be >= 2, got {shard_count}")

    all_leaves = sorted(graph.leaf_paths)
    has_api = ISOLATED_API_MODULE in graph.leaf_paths

    shards: list[dict[str, Any]] = []
    if has_api:
        shards.append(
            {
                "id": "shard-0-core-api",
                "index": 0,
                "modules": [ISOLATED_API_MODULE],
                "estimated_weight": MODULE_WEIGHTS.get(ISOLATED_API_MODULE, 250),
                "is_core_api": True,
            }
        )
        remaining = [m for m in all_leaves if m != ISOLATED_API_MODULE]
        start_idx = 1
    else:
        remaining = list(all_leaves)
        start_idx = 0

    bins: list[dict[str, Any]] = [
        {
            "id": f"shard-{idx}",
            "index": idx,
            "modules": [],
            "estimated_weight": 0,
            "is_core_api": False,
        }
        for idx in range(start_idx, shard_count)
    ]

    def weight_of(mod: str) -> int:
        if mod in MODULE_WEIGHTS:
            return MODULE_WEIGHTS[mod]
        info = graph.modules_by_path[mod]
        return POM_PACKAGING_WEIGHT if info.packaging == "pom" else DEFAULT_WEIGHT

    # Longest Processing Time (LPT) greedy assignment with deterministic tie-breaking
    remaining_sorted = sorted(remaining, key=lambda m: (-weight_of(m), m))
    for mod in remaining_sorted:
        w = weight_of(mod)
        target = min(bins, key=lambda b: (b["estimated_weight"], len(b["modules"]), b["index"]))
        target["modules"].append(mod)
        target["estimated_weight"] += w

    for b in bins:
        b["modules"].sort()
        shards.append(b)

    # Strict completeness & disjointness self-check
    seen: list[str] = []
    for s in shards:
        seen.extend(s["modules"])
    if sorted(seen) != all_leaves or len(seen) != len(set(seen)):
        raise RuntimeError("Shard partitioning violated completeness or disjointness invariant")

    return [
        {
            "id": s["id"],
            "index": s["index"],
            "modules": ",".join(s["modules"]),
            "module_count": len(s["modules"]),
            "estimated_weight": s["estimated_weight"],
            "is_core_api": s["is_core_api"],
        }
        for s in shards
        if s["modules"]
    ]


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", default=".", help="Path to repository root.")
    parser.add_argument("--shards", type=int, default=4, help="Number of parallel test shards.")
    parser.add_argument("--github-output", default="", help="Optional $GITHUB_OUTPUT path.")
    args = parser.parse_args(argv)

    graph = rcm.load_reactor_graph(Path(args.repo_root).resolve())
    shards = partition_leaf_modules(graph, shard_count=args.shards)
    matrix_json = json.dumps({"include": shards}, separators=(",", ":"))

    if args.github_output:
        with Path(args.github_output).open("a", encoding="utf-8") as fh:
            fh.write(f"matrix={matrix_json}\n")
            fh.write(f"shard_count={len(shards)}\n")

    print(json.dumps(shards, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
