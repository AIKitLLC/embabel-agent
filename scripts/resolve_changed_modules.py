#!/usr/bin/env python3
"""Resolve changed Maven modules for safe scoped CI execution.

Walks root ``pom.xml`` ``<modules>`` recursively (default reactor only) to map
changed files onto leaf Maven modules and compute transitive upstream/downstream
closures. Always fails safe to ``scope=full`` when anything is ambiguous,
outside a leaf module, in a core hub module, or above the module threshold.
"""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import xml.etree.ElementTree as ET
from collections import defaultdict, deque
from dataclasses import dataclass
from pathlib import Path
from typing import Any

CORE_HUB_MODULES = frozenset(
    {
        "embabel-agent-dependencies",
        "embabel-agent-api",
        "embabel-agent-common/embabel-agent-ai",
    }
)

DEFAULT_MAX_CHANGED_MODULES = 6
DEFAULT_MAX_VERIFY_RATIO = 0.5


@dataclass(frozen=True)
class ModuleInfo:
    rel_path: str
    artifact_id: str
    group_id: str
    version: str
    packaging: str
    is_aggregator: bool
    dependencies: frozenset[str]
    has_dynamic_dep: bool


@dataclass(frozen=True)
class ReactorGraph:
    modules_by_path: dict[str, ModuleInfo]
    artifact_to_path: dict[str, str]
    leaf_paths: frozenset[str]
    forward_deps: dict[str, frozenset[str]]
    reverse_deps: dict[str, frozenset[str]]


def _xml_ns(root: ET.Element) -> str:
    if root.tag.startswith("{"):
        return root.tag.split("}", 1)[0] + "}"
    return ""


def _parse_pom(pom_path: Path, repo_root: Path) -> tuple[ModuleInfo, list[str]]:
    rel_path = pom_path.parent.resolve().relative_to(repo_root.resolve()).as_posix()
    tree = ET.parse(pom_path)
    root = tree.getroot()
    ns = _xml_ns(root)

    artifact_id = (root.findtext(f"./{ns}artifactId") or "").strip()
    group_id = (root.findtext(f"./{ns}groupId") or "").strip()
    if not group_id:
        group_id = (root.findtext(f"./{ns}parent/{ns}groupId") or "").strip()
    version = (root.findtext(f"./{ns}version") or "").strip()
    if not version:
        version = (root.findtext(f"./{ns}parent/{ns}version") or "").strip()
    packaging = (root.findtext(f"./{ns}packaging") or "jar").strip()

    child_modules = [
        el.text.strip()
        for el in root.findall(f"./{ns}modules/{ns}module")
        if el.text and el.text.strip()
    ]

    deps: set[str] = set()
    has_dynamic_dep = False
    for dep_el in root.findall(f"./{ns}dependencies/{ns}dependency"):
        dg = (dep_el.findtext(f"{ns}groupId") or "").strip()
        da = (dep_el.findtext(f"{ns}artifactId") or "").strip()
        if not da:
            continue
        if dg == "com.embabel.agent" or (("${" in dg or "${" in da) and dg != "org.springframework.boot"):
            if "${" in da or "${" in dg:
                # Only treat project-internal property expressions conservatively
                if dg == "com.embabel.agent" or "embabel" in da or "project.groupId" in dg:
                    has_dynamic_dep = True
            else:
                deps.add(da)

    info = ModuleInfo(
        rel_path=rel_path,
        artifact_id=artifact_id,
        group_id=group_id,
        version=version,
        packaging=packaging,
        is_aggregator=bool(child_modules),
        dependencies=frozenset(deps),
        has_dynamic_dep=has_dynamic_dep,
    )
    return info, child_modules


def load_reactor_graph(repo_root: Path) -> ReactorGraph:
    root_pom = repo_root / "pom.xml"
    if not root_pom.is_file():
        raise FileNotFoundError(f"Root pom.xml not found at {root_pom}")

    modules_by_path: dict[str, ModuleInfo] = {}
    artifact_to_path: dict[str, str] = {}
    visited: set[Path] = set()

    def walk(pom_path: Path) -> None:
        resolved = pom_path.resolve()
        if resolved in visited:
            return
        visited.add(resolved)
        info, children = _parse_pom(resolved, repo_root)
        modules_by_path[info.rel_path] = info
        if info.rel_path != "." and info.group_id == "com.embabel.agent" and info.artifact_id:
            artifact_to_path[info.artifact_id] = info.rel_path
        for child in children:
            child_pom = resolved.parent / child / "pom.xml"
            if child_pom.is_file():
                walk(child_pom)

    walk(root_pom)

    leaf_paths = frozenset(
        path for path, info in modules_by_path.items() if path != "." and not info.is_aggregator
    )
    forward: dict[str, frozenset[str]] = {}
    rev_sets: dict[str, set[str]] = defaultdict(set)
    for path, info in modules_by_path.items():
        resolved_deps = frozenset(
            artifact_to_path[aid]
            for aid in info.dependencies
            if aid in artifact_to_path and artifact_to_path[aid] != path
        )
        forward[path] = resolved_deps
        for dep_path in resolved_deps:
            rev_sets[dep_path].add(path)

    reverse = {path: frozenset(deps) for path, deps in rev_sets.items()}
    return ReactorGraph(
        modules_by_path=modules_by_path,
        artifact_to_path=artifact_to_path,
        leaf_paths=leaf_paths,
        forward_deps=forward,
        reverse_deps=reverse,
    )


def _closure(starts: set[str], adjacency: dict[str, frozenset[str]]) -> set[str]:
    seen = set(starts)
    queue = deque(sorted(starts))
    while queue:
        current = queue.popleft()
        for nxt in adjacency.get(current, ()):
            if nxt not in seen:
                seen.add(nxt)
                queue.append(nxt)
    return seen


def _normalize_path(raw: str) -> str:
    cleaned = raw.strip().replace("\\", "/")
    while cleaned.startswith("./"):
        cleaned = cleaned[2:]
    return cleaned.strip("/")


def _match_leaf_module(rel_path: str, leaf_paths_desc: list[str]) -> str | None:
    """Return the most specific leaf module directory containing ``rel_path``."""
    for mod in leaf_paths_desc:
        if rel_path == mod or rel_path.startswith(f"{mod}/"):
            return mod
    return None


def git_changed_files(repo_root: Path, base_sha: str, head_sha: str) -> list[str]:
    proc = subprocess.run(
        [
            "git",
            "-C",
            str(repo_root),
            "diff",
            "--name-only",
            "--no-renames",
            f"{base_sha}...{head_sha}",
        ],
        capture_output=True,
        text=True,
        check=False,
    )
    if proc.returncode != 0:
        raise RuntimeError(
            f"git diff --name-only --no-renames {base_sha}...{head_sha} failed "
            f"(exit {proc.returncode}): {proc.stderr.strip()}"
        )
    return [line.strip() for line in proc.stdout.splitlines() if line.strip()]


def resolve_scope(
    graph: ReactorGraph,
    changed_files: list[str] | None,
    *,
    event_name: str = "pull_request",
    max_changed_modules: int = DEFAULT_MAX_CHANGED_MODULES,
    max_verify_ratio: float = DEFAULT_MAX_VERIFY_RATIO,
    diff_error: str | None = None,
) -> dict[str, Any]:
    def full(reason: str, **extra: Any) -> dict[str, Any]:
        payload: dict[str, Any] = {
            "scope": "full",
            "reason": reason,
            "modules": [],
            "verify_modules": [],
            "upstream_modules": [],
            "changed_file_count": len(changed_files) if changed_files is not None else 0,
            "leaf_module_count": len(graph.leaf_paths),
        }
        payload.update(extra)
        return payload

    if event_name != "pull_request":
        return full(f"non_pr_event:{event_name or 'unknown'}")

    if diff_error:
        return full(f"git_diff_failed:{diff_error}")

    if not changed_files:
        return full("empty_changed_files")

    leaf_paths_desc = sorted(graph.leaf_paths, key=len, reverse=True)
    touched: set[str] = set()
    outside_files: list[str] = []

    for raw in changed_files:
        norm = _normalize_path(raw)
        if not norm:
            continue
        matched = _match_leaf_module(norm, leaf_paths_desc)
        if matched is None:
            outside_files.append(norm)
        else:
            touched.add(matched)

    if outside_files:
        sample = sorted(outside_files)[0]
        return full(f"non_module_change:{sample}", outside_files=sorted(outside_files))

    if not touched:
        return full("no_modules_matched")

    hub_hits = sorted(touched & CORE_HUB_MODULES)
    if hub_hits:
        return full(f"core_hub_module:{','.join(hub_hits)}", modules=sorted(touched))

    if len(touched) > max_changed_modules:
        return full(
            f"too_many_changed_modules:{len(touched)}>{max_changed_modules}",
            modules=sorted(touched),
        )

    verify_set = {
        m for m in _closure(touched, graph.reverse_deps) if m in graph.leaf_paths
    }
    max_verify = max(1, int(len(graph.leaf_paths) * max_verify_ratio))
    if len(verify_set) > max_verify:
        return full(
            f"wide_downstream_blast_radius:{len(verify_set)}>{max_verify}",
            modules=sorted(touched),
            verify_modules=sorted(verify_set),
        )

    dynamic_hits = sorted(
        m for m in verify_set if graph.modules_by_path[m].has_dynamic_dep
    )
    if dynamic_hits:
        return full(
            f"dynamic_internal_dependency:{','.join(dynamic_hits)}",
            modules=sorted(touched),
        )

    all_needed = _closure(verify_set, graph.forward_deps)
    upstream_set = {
        m
        for m in all_needed
        if m not in verify_set and m in graph.leaf_paths
    }
    if "embabel-agent-dependencies" in graph.leaf_paths and "embabel-agent-dependencies" not in verify_set:
        upstream_set.add("embabel-agent-dependencies")
    dynamic_up_hits = sorted(
        m for m in upstream_set if graph.modules_by_path[m].has_dynamic_dep
    )
    if dynamic_up_hits:
        return full(
            f"dynamic_upstream_dependency:{','.join(dynamic_up_hits)}",
            modules=sorted(touched),
        )

    # Guard against any dependency cycle between upstream_set and verify_set
    verify_from_upstream = {
        m for m in _closure(upstream_set, graph.forward_deps) if m in verify_set
    }
    if verify_from_upstream:
        return full(
            f"upstream_verify_cycle:{','.join(sorted(verify_from_upstream))}",
            modules=sorted(touched),
        )

    upstream_sorted = sorted(upstream_set)
    upstream_artifacts = [
        f"{graph.modules_by_path[m].artifact_id}:{graph.modules_by_path[m].version}:{graph.modules_by_path[m].packaging}"
        for m in upstream_sorted
    ]

    return {
        "scope": "scoped",
        "reason": "leaf_or_mid_tier",
        "modules": sorted(touched),
        "verify_modules": sorted(verify_set),
        "upstream_modules": upstream_sorted,
        "upstream_artifacts": upstream_artifacts,
        "changed_file_count": len(changed_files),
        "leaf_module_count": len(graph.leaf_paths),
    }


def format_github_outputs(result: dict[str, Any]) -> str:
    lines = [
        f"scope={result['scope']}",
        f"reason={result['reason']}",
        f"base_sha={result.get('base_sha', '')}",
        f"modules={','.join(result['modules'])}",
        f"verify_modules={','.join(result['verify_modules'])}",
        f"upstream_modules={','.join(result['upstream_modules'])}",
        f"upstream_artifacts={','.join(result.get('upstream_artifacts', []))}",
        f"verify_count={len(result['verify_modules'])}",
        f"upstream_count={len(result['upstream_modules'])}",
        f"leaf_module_count={result['leaf_module_count']}",
    ]
    return "\n".join(lines) + "\n"


def _parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", default=".", help="Path to repository root.")
    parser.add_argument(
        "--event-name",
        default=os.environ.get("EVENT_NAME", "pull_request"),
        help="GitHub Actions event name (non-PR events always run full reactor).",
    )
    parser.add_argument("--base-sha", default="", help="Base commit SHA for git diff.")
    parser.add_argument("--head-sha", default="HEAD", help="Head commit SHA for git diff.")
    parser.add_argument(
        "--changed-files",
        default="",
        help="Optional file containing one changed path per line (overrides git diff).",
    )
    parser.add_argument(
        "--max-modules",
        type=int,
        default=DEFAULT_MAX_CHANGED_MODULES,
        help="Maximum distinct changed leaf modules before falling back to full.",
    )
    parser.add_argument(
        "--github-output",
        default="",
        help="Optional path to append key=value outputs (e.g. $GITHUB_OUTPUT).",
    )
    parser.add_argument("--json-out", default="", help="Optional path to write JSON report.")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = _parse_args(argv)
    repo_root = Path(args.repo_root).resolve()
    graph = load_reactor_graph(repo_root)

    changed_files: list[str] | None = None
    diff_error: str | None = None

    if args.event_name == "pull_request":
        if args.changed_files:
            cf_path = Path(args.changed_files)
            changed_files = [
                line.strip()
                for line in cf_path.read_text(encoding="utf-8").splitlines()
                if line.strip()
            ]
        elif args.base_sha:
            try:
                changed_files = git_changed_files(repo_root, args.base_sha, args.head_sha)
            except RuntimeError as exc:
                diff_error = str(exc)
        else:
            diff_error = "missing_base_sha"

    result = resolve_scope(
        graph,
        changed_files,
        event_name=args.event_name,
        max_changed_modules=args.max_modules,
        diff_error=diff_error,
    )
    result["base_sha"] = args.base_sha if args.event_name == "pull_request" else ""

    if args.github_output:
        with Path(args.github_output).open("a", encoding="utf-8") as fh:
            fh.write(format_github_outputs(result))

    if args.json_out:
        out_path = Path(args.json_out)
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")

    print(format_github_outputs(result), end="")
    return 0


if __name__ == "__main__":
    sys.exit(main())
