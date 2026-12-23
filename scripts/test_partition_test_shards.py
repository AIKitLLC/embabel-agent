#!/usr/bin/env python3
"""Deterministic unit tests for scripts/partition_test_shards.py."""

from __future__ import annotations

import json
import sys
import tempfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO_ROOT / "scripts"))
import partition_test_shards as pts
import resolve_changed_modules as rcm


def test_real_repo_completeness_and_disjointness() -> None:
    graph = rcm.load_reactor_graph(REPO_ROOT)
    shards = pts.partition_leaf_modules(graph, shard_count=4)
    assert len(shards) == 4, f"Expected 4 shards, got {len(shards)}"

    # Shard 0 isolates embabel-agent-api
    assert shards[0]["id"] == "shard-0-core-api"
    assert shards[0]["modules"] == "embabel-agent-api"
    assert shards[0]["is_core_api"] is True

    # Completeness + disjointness across all leaf modules
    assigned: list[str] = []
    for s in shards:
        mods = [m for m in s["modules"].split(",") if m]
        assert mods, f"Empty shard: {s}"
        assert len(mods) == s["module_count"]
        assigned.extend(mods)

    assert len(assigned) == len(set(assigned)), "Duplicate module across shards"
    assert set(assigned) == set(graph.leaf_paths), "Missing or extra modules in shards"

    # Balance check among non-API shards (max/min weight within 1.25x)
    other_weights = [s["estimated_weight"] for s in shards[1:]]
    assert max(other_weights) <= min(other_weights) * 1.25, f"Unbalanced shards: {other_weights}"


def test_determinism_and_github_output() -> None:
    graph = rcm.load_reactor_graph(REPO_ROOT)
    s1 = pts.partition_leaf_modules(graph, shard_count=4)
    s2 = pts.partition_leaf_modules(graph, shard_count=4)
    assert s1 == s2

    with tempfile.TemporaryDirectory() as tmp:
        gh_out = Path(tmp) / "gh_out.txt"
        rc = pts.main(["--repo-root", str(REPO_ROOT), "--shards", "4", "--github-output", str(gh_out)])
        assert rc == 0
        lines = dict(line.split("=", 1) for line in gh_out.read_text(encoding="utf-8").splitlines() if "=" in line)
        assert lines["shard_count"] == "4"
        matrix = json.loads(lines["matrix"])
        assert len(matrix["include"]) == 4


def main() -> int:
    test_real_repo_completeness_and_disjointness()
    test_determinism_and_github_output()
    print("partition_test_shards tests PASSED")
    return 0


if __name__ == "__main__":
    sys.exit(main())
