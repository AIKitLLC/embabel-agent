#!/usr/bin/env python3
"""Polyglot (Java + Kotlin) 2-level ARCADE FQN architecture check.

Runs two complementary levels on a single parsed JVM dependency graph:
  Level 1 (Inter-Module): Maven module conformance against ``architecture.spec.json``
      (layers, forbid rules, no cycles, 0 unmapped) plus inter-module smells & metrics.
  Level 2 (Per-Module FQN): Inside EACH Maven module, groups entities by full package
      FQN (e.g. ``com.embabel.agent.core`` — never stripped short names) and computes
      intra-module smells, cycles, and coupling/cohesion metrics.

Usage:
    python3 scripts/arcade_check.py --repo-root . --fail-on error
    python3 scripts/arcade_check.py --repo-root . --levels both --base-ref origin/main --changed-only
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


def _serialize_smells(smells: list[Any]) -> list[dict[str, Any]]:
    return [
        {
            "smell_type": str(getattr(s.smell_type, "value", s.smell_type)),
            "severity": str(getattr(s.severity, "value", s.severity)),
            "affected_components": list(s.affected_components),
            "description": str(s.description),
        }
        for s in smells
    ]


def _serialize_metrics(metrics: list[Any]) -> dict[str, Any]:
    out: dict[str, Any] = {}
    for m in metrics:
        val = m.value
        out[str(m.name)] = round(val, 4) if isinstance(val, float) else val
    return out


def _fqn_package_key(package: str, max_depth: int | None) -> str:
    """Return full package FQN (optionally capped at max_depth segments from root)."""
    cleaned = (package or "").strip()
    if not cleaned:
        return "(default)"
    if max_depth is None:
        return cleaned
    parts = cleaned.split(".")
    return ".".join(parts[:max_depth])


def _maven_module_for_entity(entity: Any, repo_root: Path) -> str:
    """Resolve the real Maven module path (e.g. ``embabel-agent-rag/embabel-agent-rag-core``)."""
    raw = str(getattr(entity, "file_path", "") or "").strip()
    norm = _normalize_changed_path(raw, repo_root)
    for marker in ("/src/main/", "/src/test/", "/src/"):
        idx = norm.find(marker)
        if idx > 0:
            return norm[:idx].rstrip("/")
    parts = [p for p in norm.split("/") if p]
    return parts[0] if len(parts) > 1 else "(root)"


def _build_inter_module_analysis(
    dep_graph: Any,
    repo_root: Path,
    spec: Any,
    mapping: dict[str, str],
) -> dict[str, Any]:
    """Level 1: Run ARCADE smells & metrics across ALL real Maven modules."""
    from arcade_agent.algorithms.architecture import Architecture, Component
    from arcade_agent.tools.compute_metrics import compute_metrics
    from arcade_agent.tools.detect_smells import detect_smells

    spec_layers = {sc.name: sc.layer for sc in spec.components}
    by_module: dict[str, list[str]] = {}
    module_entity_map: dict[str, str] = {}
    module_layer: dict[str, str] = {}
    for fqn, entity in dep_graph.entities.items():
        mod = _maven_module_for_entity(entity, repo_root)
        by_module.setdefault(mod, []).append(fqn)
        module_entity_map[fqn] = mod
        if mod not in module_layer:
            spec_comp = mapping.get(fqn, "")
            module_layer[mod] = spec_layers.get(spec_comp, "unmapped")

    mod_edge_counts: dict[tuple[str, str], int] = {}
    for edge in dep_graph.edges:
        src_mod = module_entity_map.get(edge.source)
        tgt_mod = module_entity_map.get(edge.target)
        if src_mod and tgt_mod and src_mod != tgt_mod:
            mod_edge_counts[(src_mod, tgt_mod)] = mod_edge_counts.get((src_mod, tgt_mod), 0) + 1

    components = [
        Component(
            name=mod_name,
            responsibility=f"Maven module {mod_name} (layer={module_layer.get(mod_name, 'unmapped')})",
            entities=sorted(by_module[mod_name]),
        )
        for mod_name in sorted(by_module.keys())
    ]
    arch = Architecture(
        components=components,
        rationale=f"Level 1 inter-module Maven architecture across {len(components)} real Maven modules",
        algorithm="inter-module-maven",
    )
    smells = detect_smells(arch, dep_graph, use_llm=False)
    metrics = compute_metrics(arch, dep_graph)
    serialized_smells = _serialize_smells(smells)
    high_smells = sum(1 for s in serialized_smells if s["severity"] == "high")
    inter_cycles = sum(1 for s in serialized_smells if "cycle" in s["smell_type"].lower())
    return {
        "level": "inter-module",
        "naming": "maven-module-path",
        "num_modules": len(components),
        "num_module_edges": len(mod_edge_counts),
        "cycle_count": inter_cycles,
        "smells_total": len(serialized_smells),
        "high_smells": high_smells,
        "module_entities": {m: len(fqns) for m, fqns in sorted(by_module.items())},
        "module_edges": [
            {"source": s, "target": t, "count": cnt}
            for (s, t), cnt in sorted(mod_edge_counts.items())
        ],
        "smells": serialized_smells,
        "metrics": _serialize_metrics(metrics),
    }


def _build_per_module_fqn_analysis(
    dep_graph: Any,
    repo_root: Path,
    spec: Any,
    mapping: dict[str, str],
    *,
    fqn_depth: int | None = None,
) -> list[dict[str, Any]]:
    """Level 2: Run FQN package architecture recovery, smells & metrics inside EACH real Maven module."""
    from arcade_agent.algorithms.architecture import Architecture, Component
    from arcade_agent.parsers.graph import DependencyGraph
    from arcade_agent.tools.compute_metrics import compute_metrics
    from arcade_agent.tools.detect_smells import detect_smells

    spec_layers = {sc.name: sc.layer for sc in spec.components}
    entities_by_module: dict[str, set[str]] = {}
    module_spec_comp: dict[str, str] = {}
    for fqn, entity in dep_graph.entities.items():
        mod = _maven_module_for_entity(entity, repo_root)
        entities_by_module.setdefault(mod, set()).add(fqn)
        if mod not in module_spec_comp:
            module_spec_comp[mod] = mapping.get(fqn, "unmapped")

    results: list[dict[str, Any]] = []
    for mod_name in sorted(entities_by_module.keys()):
        mod_fqns = entities_by_module[mod_name]
        spec_comp_name = module_spec_comp.get(mod_name, "unmapped")
        layer = spec_layers.get(spec_comp_name, "unmapped")

        mod_entities = {fqn: dep_graph.entities[fqn] for fqn in mod_fqns if fqn in dep_graph.entities}
        mod_edges = [
            e for e in dep_graph.edges
            if e.source in mod_entities and e.target in mod_entities
        ]
        pkg_groups: dict[str, list[str]] = {}
        for fqn, entity in mod_entities.items():
            pkg_fqn = _fqn_package_key(getattr(entity, "package", ""), fqn_depth)
            pkg_groups.setdefault(pkg_fqn, []).append(fqn)

        mod_graph = DependencyGraph(
            entities=mod_entities,
            edges=mod_edges,
            packages=sorted(pkg_groups.keys()),
            metadata={"module": mod_name, "spec_component": spec_comp_name, "layer": layer},
        )
        components = [
            Component(
                name=pkg_fqn,
                responsibility=f"FQN package {pkg_fqn} in {mod_name}",
                entities=sorted(pkg_groups[pkg_fqn]),
            )
            for pkg_fqn in sorted(pkg_groups.keys())
        ]
        mod_arch = Architecture(
            components=components,
            rationale=f"Level 2 intra-module FQN package architecture for {mod_name}",
            algorithm="per-module-fqn",
        )

        entity_to_pkg = {
            fqn: _fqn_package_key(getattr(ent, "package", ""), fqn_depth)
            for fqn, ent in mod_entities.items()
        }
        pkg_edge_counts: dict[tuple[str, str], int] = {}
        for edge in mod_edges:
            src_pkg = entity_to_pkg.get(edge.source)
            tgt_pkg = entity_to_pkg.get(edge.target)
            if src_pkg and tgt_pkg and src_pkg != tgt_pkg:
                pkg_edge_counts[(src_pkg, tgt_pkg)] = pkg_edge_counts.get((src_pkg, tgt_pkg), 0) + 1

        smells = detect_smells(mod_arch, mod_graph, use_llm=False) if len(components) > 1 else []
        metrics = compute_metrics(mod_arch, mod_graph) if components else []
        serialized_smells = _serialize_smells(smells)
        high_smells = sum(1 for s in serialized_smells if s["severity"] == "high")
        cycles = [s for s in serialized_smells if "cycle" in s["smell_type"].lower()]

        results.append(
            {
                "module": mod_name,
                "spec_component": spec_comp_name,
                "layer": layer,
                "naming": "fqn",
                "num_entities": len(mod_entities),
                "num_fqn_packages": len(components),
                "num_internal_edges": len(mod_edges),
                "num_internal_package_edges": len(pkg_edge_counts),
                "smells_total": len(serialized_smells),
                "high_smells": high_smells,
                "cycle_count": len(cycles),
                "status": "WARN" if high_smells > 0 else "PASS",
                "fqn_packages": {pkg: len(fqns) for pkg, fqns in sorted(pkg_groups.items())},
                "smells": serialized_smells,
                "metrics": _serialize_metrics(metrics),
            }
        )

    return results


def run_check(
    repo_root: Path,
    spec_path: Path,
    languages: list[str],
    changed_files: list[str] | None = None,
    *,
    levels: str = "both",
    module_fqn_depth: int | None = None,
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

    inter_module = (
        _build_inter_module_analysis(dep_graph, repo_root, spec, mapping)
        if levels in ("both", "inter-module")
        else None
    )
    per_module = (
        _build_per_module_fqn_analysis(dep_graph, repo_root, spec, mapping, fqn_depth=module_fqn_depth)
        if levels in ("both", "per-module")
        else []
    )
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
        "naming_mode": "fqn",
        "levels": levels,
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
        "inter_module": inter_module,
        "per_module": per_module,
        "per_module_smells_total": sum(m["smells_total"] for m in per_module),
        "per_module_high_smells": sum(m["high_smells"] for m in per_module),
    }


def _format_smell_preview(smells: list[dict[str, Any]], limit: int = 2) -> str:
    if not smells:
        return "none"
    parts = []
    for s in smells[:limit]:
        comps = ", ".join(s["affected_components"][:4])
        if len(s["affected_components"]) > 4:
            comps += f" (+{len(s['affected_components']) - 4})"
        parts.append(f"`{s['smell_type']}` [{s['severity']}]: {comps}")
    if len(smells) > limit:
        parts.append(f"+{len(smells) - limit} more")
    return "; ".join(parts)


def _render_markdown(result: dict[str, Any], *, changed_only: bool) -> str:
    lines = [
        "## ARCADE 2-Level Architecture Analysis (FQN · Java + Kotlin)",
        "",
        f"- **Level 1 (Inter-Module) Verdict:** `{result['scoped_verdict'] if changed_only else result['verdict']}` "
        f"(repo: `{result['verdict']}`)",
        f"- **Languages:** `{', '.join(result['languages'])}` | **Naming:** `FQN` | **Spec:** `{result['spec']}`",
        f"- **Parsed:** `{result['num_entities']}` entities (`{result['unmapped_entities']}` unmapped), "
        f"`{result['num_edges']}` symbol edges, `{result['num_component_edges']}` spec-layer edges across "
        f"`{result['num_components']}` spec groups (`{result['inter_module']['num_modules'] if result.get('inter_module') else result['num_components']}` real Maven modules) in `{result['elapsed_seconds']}s`",
        f"- **Spec Conformance:** `{result['errors']}` error(s), `{result['warnings']}` warning(s)",
    ]
    if changed_only:
        touched = ", ".join(result["touched_components"]) or "none"
        lines.append(
            f"- **Touched modules:** `{touched}` "
            f"(`{result['scoped_errors']}` error(s), `{result['scoped_warnings']}` warning(s))"
        )

    inter = result.get("inter_module")
    if inter:
        lines.extend(
            [
                "",
                "### Level 1 — Inter-Module (between real Maven modules)",
                "",
                f"- **Maven modules (with source):** `{inter['num_modules']}` | "
                f"**Inter-module edges:** `{inter['num_module_edges']}` | "
                f"**Inter-module cycles:** `{inter['cycle_count']}` | "
                f"**Inter-module smells:** `{inter['smells_total']}` (`{inter['high_smells']}` high)",
            ]
        )
        if inter["smells"]:
            for s in inter["smells"][:12]:
                comps = ", ".join(f"`{c}`" for c in s["affected_components"])
                lines.append(f"  - **[{s['severity'].upper()}] `{s['smell_type']}`**: {comps} — {s['description']}")
            if len(inter["smells"]) > 12:
                lines.append(f"  - _…and {len(inter['smells']) - 12} more in JSON artifact._")
        else:
            lines.append("- **Inter-module smells:** none (0 dependency cycles between modules)")

    if result["violations"]:
        lines.extend(["", "### Conformance Violations", ""])
        for v in result["violations"]:
            lines.append(f"- **[{v['severity'].upper()}] `{v['rule']}`**: {v['message']}")

    per_mod = result.get("per_module") or []
    if per_mod:
        active_smell_mods = [m for m in per_mod if m["smells_total"] > 0]
        lines.extend(
            [
                "",
                f"### Level 2 — Per-Module FQN Architecture ({len(per_mod)} modules, `{result['per_module_smells_total']}` intra-module smells / `{result['per_module_high_smells']}` high)",
                "",
                "| Module | Layer | Entities | FQN Packages | Intra Edges | Pkg Edges | Smells (high) | Top FQN Findings |",
                "|---|---|---:|---:|---:|---:|---:|---|",
            ]
        )
        for m in per_mod:
            lines.append(
                f"| `{m['module']}` | `{m['layer']}` | {m['num_entities']} | {m['num_fqn_packages']} | "
                f"{m['num_internal_edges']} | {m['num_internal_package_edges']} | "
                f"{m['smells_total']} ({m['high_smells']}) | {_format_smell_preview(m['smells'])} |"
            )
        if not active_smell_mods:
            lines.append("")
            lines.append("_All modules reported 0 intra-module FQN package smells._")

    return "\n".join(lines) + "\n"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Run 2-level polyglot ARCADE FQN architecture check.")
    parser.add_argument("--repo-root", default=".", help="Path to repository root")
    parser.add_argument("--spec", default="architecture.spec.json", help="Spec path relative to repo root")
    parser.add_argument("--languages", default="java,kotlin", help="Comma-separated languages")
    parser.add_argument(
        "--levels",
        choices=["both", "inter-module", "per-module"],
        default="both",
        help="Architecture levels to analyze (default: both)",
    )
    parser.add_argument(
        "--module-fqn-depth",
        type=int,
        default=None,
        help="Optional FQN package segment depth cap for Level 2 per-module grouping (default: full FQN)",
    )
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

    result = run_check(
        repo_root,
        spec_path,
        languages,
        changed_files=changed_files,
        levels=args.levels,
        module_fqn_depth=args.module_fqn_depth,
    )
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
