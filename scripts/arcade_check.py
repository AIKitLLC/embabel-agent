#!/usr/bin/env python3
"""Polyglot (Java + Kotlin) ARCADE architecture spec conformance and metrics check.

Runs deterministic Maven-module conformance against ``architecture.spec.json`` using
the repo-local JVM parser accuracy patch in ``scripts/arcade_agent_patch``.

Usage:
    python3 scripts/arcade_check.py --repo-root . --fail-on error
    python3 scripts/arcade_check.py --repo-root . --base-ref origin/main --changed-only
"""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
import time
from pathlib import Path
from typing import Any


def _ensure_patch_loaded(repo_root: Path) -> None:
    import importlib.util

    candidates = [
        (repo_root / "scripts" / "arcade_agent_patch" / "sitecustomize.py").resolve(),
        (Path(__file__).resolve().parent / "arcade_agent_patch" / "sitecustomize.py").resolve(),
    ]
    patch_file = next((p for p in candidates if p.is_file()), None)
    if patch_file is None:
        return
    spec = importlib.util.spec_from_file_location("_aikit_arcade_patch", patch_file)
    if spec is None or spec.loader is None:
        return
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)


def _git_changed_files(repo_root: Path, base_ref: str) -> list[str]:
    proc = subprocess.run(
        ["git", "-C", str(repo_root), "diff", "--name-only", f"{base_ref}...HEAD"],
        capture_output=True,
        text=True,
        check=False,
    )
    if proc.returncode != 0:
        raise RuntimeError(
            f"git diff --name-only {base_ref}...HEAD failed (exit {proc.returncode}): "
            f"{proc.stderr.strip()}"
        )
    return [line.strip() for line in proc.stdout.splitlines() if line.strip()]


def _normalize_changed_path(raw: str, repo_root: Path) -> str:
    cleaned = raw.strip().replace("\\", "/")
    while cleaned.startswith("./"):
        cleaned = cleaned[2:]
    try:
        candidate = Path(raw.strip())
        if candidate.is_absolute():
            return candidate.resolve().relative_to(repo_root.resolve()).as_posix()
    except ValueError:
        pass
    return cleaned


def _match_changed_components(
    spec: Any,
    repo_root: Path,
    changed_files: list[str],
    glob_to_regex: Any,
) -> list[str]:
    """Map changed file paths onto spec component names in spec order (compatible with arcade-agent 0.4.2)."""
    matchers = [(comp.name, glob_to_regex(comp.match)) for comp in spec.components if comp.match]
    matched: set[str] = set()
    for raw in changed_files:
        norm = _normalize_changed_path(raw, repo_root)
        for name, rx in matchers:
            if rx.match(norm):
                matched.add(name)
                break
    return [comp.name for comp in spec.components if comp.name in matched]


def run_check(
    repo_root: Path,
    spec_path: Path,
    languages: list[str],
    changed_files: list[str] | None = None,
) -> dict[str, Any]:
    _ensure_patch_loaded(repo_root)

    from arcade_agent.algorithms import conformance as c
    from arcade_agent.tools.parse import parse

    t0 = time.perf_counter()
    dep_graph = parse(
        str(repo_root),
        languages=languages,
        use_cache=False,
        exclude_tests=True,
    )
    spec = c.load_spec(spec_path)
    mapping = c.map_entities(dep_graph, spec)
    edges = c.component_edges(dep_graph, mapping)
    violations = c.check_conformance(spec, mapping, edges)
    elapsed_s = round(time.perf_counter() - t0, 3)

    unmapped = [fqn for fqn, comp in mapping.items() if comp == c.UNMAPPED]
    errors = [v for v in violations if v.severity == "error"]
    warnings = [v for v in violations if v.severity != "error"]

    component_counts: dict[str, int] = {}
    for comp in mapping.values():
        if comp != c.UNMAPPED:
            component_counts[comp] = component_counts.get(comp, 0) + 1

    touched: list[str] = []
    scoped_violations = violations
    if changed_files is not None:
        touched = _match_changed_components(spec, repo_root, changed_files, c.glob_to_regex)
        touched_set = set(touched)
        scoped_violations = [
            v
            for v in violations
            if v.source in touched_set
            or v.target in touched_set
            or (
                v.rule == "dependency-cycle"
                and bool(
                    {m.strip() for m in v.message.split(":", 1)[-1].split(",")} & touched_set
                )
            )
        ]

    scoped_errors = [v for v in scoped_violations if v.severity == "error"]
    scoped_warnings = [v for v in scoped_violations if v.severity != "error"]

    verdict = "FAIL" if errors else ("WARN" if warnings else "PASS")
    scoped_verdict = "FAIL" if scoped_errors else ("WARN" if scoped_warnings else "PASS")

    try:
        spec_display = str(spec_path.relative_to(repo_root))
    except ValueError:
        spec_display = str(spec_path)

    return {
        "schema": "embabel-arcade-check@1",
        "languages": languages,
        "spec": spec_display,
        "elapsed_seconds": elapsed_s,
        "verdict": verdict,
        "scoped_verdict": scoped_verdict,
        "num_entities": len(mapping),
        "unmapped_entities": len(unmapped),
        "unmapped_sample": [dep_graph.entities[fqn].file_path for fqn in unmapped[:10]],
        "num_edges": len(dep_graph.edges),
        "num_component_edges": len(edges),
        "num_components": len(component_counts),
        "errors": len(errors),
        "warnings": len(warnings),
        "scoped_errors": len(scoped_errors),
        "scoped_warnings": len(scoped_warnings),
        "touched_components": touched,
        "violations": [
            {
                "severity": v.severity,
                "rule": v.rule,
                "source": v.source,
                "target": v.target,
                "message": v.message,
                "fix": v.fix,
            }
            for v in violations
        ],
        "component_entities": dict(sorted(component_counts.items())),
        "component_edges": [
            {"source": s, "target": t, "count": cnt}
            for (s, t), cnt in sorted(edges.items())
        ],
    }


def _render_markdown(result: dict[str, Any], *, changed_only: bool) -> str:
    lines = [
        "## ARCADE Architecture Spec Check (Java + Kotlin)",
        "",
        f"- **Verdict:** `{result['scoped_verdict'] if changed_only else result['verdict']}` "
        f"(repo: `{result['verdict']}`)",
        f"- **Languages:** `{', '.join(result['languages'])}` | **Spec:** `{result['spec']}`",
        f"- **Parsed:** `{result['num_entities']}` entities (`{result['unmapped_entities']}` unmapped), "
        f"`{result['num_edges']}` symbol edges, `{result['num_component_edges']}` module edges across "
        f"`{result['num_components']}` components in `{result['elapsed_seconds']}s`",
        f"- **Findings:** `{result['errors']}` error(s), `{result['warnings']}` warning(s)",
    ]
    if changed_only:
        touched = ", ".join(result["touched_components"]) or "none"
        lines.append(
            f"- **Touched components:** `{touched}` "
            f"(`{result['scoped_errors']}` error(s), `{result['scoped_warnings']}` warning(s))"
        )
    if result["violations"]:
        lines.extend(["", "### Violations", ""])
        for v in result["violations"]:
            lines.append(f"- **[{v['severity'].upper()}] `{v['rule']}`**: {v['message']}")
    return "\n".join(lines) + "\n"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Run polyglot ARCADE spec conformance check.")
    parser.add_argument("--repo-root", default=".", help="Path to repository root")
    parser.add_argument("--spec", default="architecture.spec.json", help="Spec path relative to repo root")
    parser.add_argument("--languages", default="java,kotlin", help="Comma-separated languages")
    parser.add_argument("--base-ref", default="", help="Git base ref for changed-file scoping")
    parser.add_argument("--changed-only", action="store_true", help="Evaluate touched components only")
    parser.add_argument(
        "--fail-on",
        choices=["error", "touched", "never"],
        default="error",
        help="Exit non-zero on error, touched error, or never",
    )
    parser.add_argument("--json-out", default="", help="Optional path to write JSON report")
    parser.add_argument("--summary-out", default="", help="Optional path to write Markdown summary")
    args = parser.parse_args(argv)

    repo_root = Path(args.repo_root).resolve()
    spec_path = (repo_root / args.spec).resolve()
    languages = [lang.strip() for lang in args.languages.split(",") if lang.strip()]

    changed_files: list[str] | None = None
    if args.base_ref:
        changed_files = _git_changed_files(repo_root, args.base_ref)

    result = run_check(repo_root, spec_path, languages, changed_files=changed_files)
    summary_md = _render_markdown(result, changed_only=args.changed_only)

    if args.json_out:
        out_path = Path(args.json_out)
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    if args.summary_out:
        md_path = Path(args.summary_out)
        md_path.parent.mkdir(parents=True, exist_ok=True)
        md_path.write_text(summary_md, encoding="utf-8")

    print(summary_md)

    if result["unmapped_entities"] > 0 and args.fail_on == "error":
        print(
            f"ERROR: {result['unmapped_entities']} unmapped entities found: {result['unmapped_sample']}",
            file=sys.stderr,
        )
        return 1
    if args.fail_on == "error" and result["errors"] > 0:
        return 1
    if args.fail_on == "touched" and result["scoped_errors"] > 0:
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
