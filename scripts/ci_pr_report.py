#!/usr/bin/env python3
"""Unified deterministic CI PR Score & Decision Reporter.

Combines deterministic JSON outputs from:
  - ARCADE polyglot architecture spec check (``scripts/arcade_check.py``)
  - ArcadeAttest evidence pack (``arcade-attest evaluate``)
  - Redteam Doctrine verdict (``pr_redteam run``)

Produces a structured longitudinal JSON snapshot (``embabel-ci-score-report@1``)
and a sticky Markdown PR comment with an aggregated fail-closed decision,
``scoring@1`` criteria breakdown, architecture metrics, and optional deltas
against a previous PR snapshot.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import math
import sys
from pathlib import Path
from typing import Any

REPORT_SCHEMA = "embabel-ci-score-report@1"
VERDICT_ORDER = {"PASS": 0, "WARN": 1, "BLOCK": 2}


class InputLoadError(ValueError):
    """Raised when an explicitly provided gate JSON input cannot be loaded."""


def normalize_verdict(raw: Any) -> str:
    """Normalize a gate verdict to PASS, WARN, or BLOCK (fail-closed)."""
    if not isinstance(raw, str):
        return "BLOCK"
    upper = raw.strip().upper()
    if upper in ("PASS", "OK"):
        return "PASS"
    if upper in ("WARN", "WARNING"):
        return "WARN"
    if upper in ("BLOCK", "FAIL", "ERROR"):
        return "BLOCK"
    return "BLOCK"


def combine_verdicts(gate_verdicts: list[str]) -> str:
    """Aggregate normalized gate verdicts with fail-closed precedence."""
    if not gate_verdicts:
        return "BLOCK"
    worst = "PASS"
    for verdict in gate_verdicts:
        norm = normalize_verdict(verdict)
        if VERDICT_ORDER[norm] > VERDICT_ORDER[worst]:
            worst = norm
    return worst


def _is_finite_number(value: Any) -> bool:
    return (
        isinstance(value, (int, float))
        and not isinstance(value, bool)
        and math.isfinite(value)
    )


def _criteria_list(attest: dict[str, Any]) -> list[dict[str, Any]]:
    raw = attest.get("criteria")
    if not isinstance(raw, list):
        return []
    return [item for item in raw if isinstance(item, dict)]


def _criterion_map(criteria: list[dict[str, Any]]) -> dict[str, dict[str, Any]]:
    result: dict[str, dict[str, Any]] = {}
    for item in criteria:
        cid = item.get("id")
        if isinstance(cid, str) and cid:
            result[cid] = item
    return result


def _metric_value(
    criteria: dict[str, dict[str, Any]], criterion_id: str, key: str
) -> float | int | None:
    crit = criteria.get(criterion_id)
    if not isinstance(crit, dict):
        return None
    measured = crit.get("measured")
    if not isinstance(measured, dict):
        return None
    val = measured.get(key)
    if _is_finite_number(val):
        return val
    return None


def _format_delta(
    current: Any,
    previous: Any,
    precision: int = 4,
) -> str:
    if not _is_finite_number(current) or not _is_finite_number(previous):
        return "n/a"
    diff = current - previous
    if isinstance(current, int) and isinstance(previous, int):
        if diff == 0:
            return "0"
        return f"+{diff}" if diff > 0 else str(diff)
    rounded = round(float(diff), precision)
    if rounded == 0.0:
        return "0"
    fmt = f"{{:+.{precision}f}}"
    return fmt.format(rounded)


def _escape_cell(value: Any) -> str:
    """Escape values interpolated into GFM table cells."""
    if value is None:
        return "—"
    text = str(value).replace("\r\n", " ").replace("\n", " ").replace("\r", " ")
    return text.replace("|", "\\|")


def _fmt_metric(value: Any) -> str:
    return "—" if value is None else _escape_cell(value)


def build_report(
    *,
    pr_label: str = "",
    head_sha: str = "",
    base_sha: str = "",
    arcade: dict[str, Any] | None = None,
    attest: dict[str, Any] | None = None,
    doctrine: dict[str, Any] | None = None,
    doctrine_raw_bytes: bytes | None = None,
    previous: dict[str, Any] | None = None,
    maven_summary: str = "",
) -> dict[str, Any]:
    """Build the unified deterministic CI score & decision report dictionary."""
    gates: dict[str, dict[str, Any]] = {}
    active_verdicts: list[str] = []

    if attest is not None:
        attest_verdict = normalize_verdict(attest.get("verdict"))
        active_verdicts.append(attest_verdict)
        raw_criteria = _criteria_list(attest)
        criteria = _criterion_map(raw_criteria)
        hashes = attest.get("hashes") if isinstance(attest.get("hashes"), dict) else {}
        overall_raw = attest.get("overall_score")
        overall_score = overall_raw if _is_finite_number(overall_raw) else None
        gates["arcade_attest"] = {
            "verdict": attest_verdict,
            "decision_id": str(attest.get("decision_id") or ""),
            "record_version": attest.get("record_version"),
            "mode": str(attest.get("mode") or ""),
            "overall_score": overall_score,
            "evidence_id": str(attest.get("id") or ""),
            "evidence_hash": str(hashes.get("evidence_hash") or "")[:16],
            "decision_record_hash": str(hashes.get("decision_record_hash") or "")[:16],
            "new_smells": _metric_value(criteria, "smell_regression", "new_smells"),
            "responsibility_shifts": _metric_value(
                criteria, "responsibility_stability", "responsibility_shifts"
            ),
            "turbo_mq": _metric_value(criteria, "modularity_trend", "b"),
            "intra_connectivity": _metric_value(criteria, "cohesion_trend", "b"),
            "rci": _metric_value(criteria, "recovery_confidence_trend", "b"),
            "criteria": [
                {
                    "id": str(c.get("id") or ""),
                    "weight": c.get("weight"),
                    "score": c.get("score"),
                    "status": str(c.get("status") or ""),
                }
                for c in raw_criteria
            ],
        }

    if arcade is not None:
        scoped_raw = arcade.get("scoped_verdict")
        arcade_verdict = normalize_verdict(
            scoped_raw if scoped_raw is not None else arcade.get("verdict")
        )
        active_verdicts.append(arcade_verdict)
        raw_langs = arcade.get("languages")
        languages = (
            [str(lang) for lang in raw_langs if isinstance(lang, str) and lang]
            if isinstance(raw_langs, list)
            else []
        )
        gates["arcade_spec"] = {
            "verdict": arcade_verdict,
            "repo_verdict": normalize_verdict(arcade.get("verdict")),
            "languages": languages,
            "num_entities": arcade.get("num_entities", 0),
            "unmapped_entities": arcade.get("unmapped_entities", 0),
            "num_edges": arcade.get("num_edges", 0),
            "num_component_edges": arcade.get("num_component_edges", 0),
            "num_components": arcade.get("num_components", 0),
            "errors": arcade.get("errors", 0),
            "warnings": arcade.get("warnings", 0),
            "scoped_errors": arcade.get("scoped_errors", 0),
            "scoped_warnings": arcade.get("scoped_warnings", 0),
            "elapsed_seconds": arcade.get("elapsed_seconds"),
        }

    if doctrine is not None:
        doctrine_verdict = normalize_verdict(doctrine.get("verdict"))
        active_verdicts.append(doctrine_verdict)
        counters = (
            doctrine.get("counters")
            if isinstance(doctrine.get("counters"), dict)
            else {}
        )
        attestation_val = doctrine.get("attestation")
        if isinstance(attestation_val, str) and attestation_val.strip():
            verdict_hash = attestation_val.strip()[:12]
        elif doctrine_raw_bytes is not None:
            verdict_hash = hashlib.sha256(doctrine_raw_bytes).hexdigest()[:12]
        else:
            canonical = json.dumps(doctrine, sort_keys=True).encode("utf-8")
            verdict_hash = hashlib.sha256(canonical).hexdigest()[:12]
        gates["redteam_doctrine"] = {
            "verdict": doctrine_verdict,
            "hash": verdict_hash,
            "files_touched": counters.get("filesTouched", 0),
            "net_loc_changed": counters.get("netLocChanged", 0),
            "secrets_found": counters.get("secretsFound", 0),
            "unresolved_symbols": counters.get("unresolvedSymbols", 0),
            "protected_path_hits": counters.get("protectedPathHits", 0),
            "new_smells": counters.get("newSmells", 0),
        }

    overall_verdict = combine_verdicts(active_verdicts)

    deltas: dict[str, str] = {}
    if isinstance(previous, dict):
        prev_gates = previous.get("gates", {})
        if isinstance(prev_gates, dict):
            cur_att = gates.get("arcade_attest", {})
            prev_att = prev_gates.get("arcade_attest", {})
            if isinstance(cur_att, dict) and isinstance(prev_att, dict) and cur_att and prev_att:
                deltas["overall_score"] = _format_delta(
                    cur_att.get("overall_score"),
                    prev_att.get("overall_score"),
                    precision=2,
                )
                deltas["turbo_mq"] = _format_delta(
                    cur_att.get("turbo_mq"), prev_att.get("turbo_mq"), precision=4
                )
                deltas["rci"] = _format_delta(
                    cur_att.get("rci"), prev_att.get("rci"), precision=4
                )
            cur_arc = gates.get("arcade_spec", {})
            prev_arc = prev_gates.get("arcade_spec", {})
            if isinstance(cur_arc, dict) and isinstance(prev_arc, dict) and cur_arc and prev_arc:
                deltas["num_entities"] = _format_delta(
                    cur_arc.get("num_entities"), prev_arc.get("num_entities")
                )
                deltas["unmapped_entities"] = _format_delta(
                    cur_arc.get("unmapped_entities"),
                    prev_arc.get("unmapped_entities"),
                )
                deltas["spec_errors"] = _format_delta(
                    cur_arc.get("errors"), prev_arc.get("errors")
                )

    return {
        "schema": REPORT_SCHEMA,
        "pr": pr_label,
        "base_sha": base_sha,
        "head_sha": head_sha,
        "decision": overall_verdict,
        "llm_in_verdict": False,
        "maven_summary": maven_summary,
        "gates": gates,
        "deltas_vs_previous": deltas,
    }


def render_markdown(
    report: dict[str, Any],
    *,
    marker: str = "<!-- arcade-attest-verdict -->",
    extra_sections: list[str] | None = None,
) -> str:
    """Render a deterministic Markdown PR comment from a report dictionary."""
    decision = report.get("decision", "BLOCK")
    icon = {"PASS": "✅", "WARN": "⚠️", "BLOCK": "❌"}.get(decision, "❌")
    pr_part = f" — {report['pr']}" if report.get("pr") else ""
    sha_part = f" (`{report['head_sha'][:9]}`)" if report.get("head_sha") else ""

    lines: list[str] = []
    if marker:
        lines.append(marker)
    lines.append(f"## {icon} CI Score & Decision Report{pr_part}{sha_part}")
    lines.append("")
    lines.append(
        f"**Overall Decision:** `{_escape_cell(decision)}` · **Deterministic:** `llm_in_verdict=false`"
    )

    if report.get("maven_summary"):
        lines.append(f"- **Build & Tests:** {report['maven_summary']}")

    lines.append("")
    lines.append("| Gate | Decision | Key Score / Metrics |")
    lines.append("|---|---|---|")

    gates = report.get("gates", {})
    rows_written = 0

    att = gates.get("arcade_attest")
    if isinstance(att, dict):
        score = att.get("overall_score")
        score_str = f"**{score}**" if score is not None else "n/a"
        delta_s = report.get("deltas_vs_previous", {}).get("overall_score")
        delta_part = f" (Δ {delta_s})" if delta_s and delta_s != "n/a" else ""
        metrics = (
            f"score {score_str}{delta_part} · "
            f"new_smells=`{_fmt_metric(att.get('new_smells'))}` · "
            f"shifts=`{_fmt_metric(att.get('responsibility_shifts'))}` · "
            f"TurboMQ=`{_fmt_metric(att.get('turbo_mq'))}` · "
            f"RCI=`{_fmt_metric(att.get('rci'))}` · "
            f"evidence=`{_fmt_metric(att.get('evidence_hash') or None)}`"
        )
        lines.append(
            f"| ArcadeAttest (`scoring@1`) | `{_escape_cell(att.get('verdict'))}` | {metrics} |"
        )
        rows_written += 1

    arc = gates.get("arcade_spec")
    if isinstance(arc, dict):
        delta_e = report.get("deltas_vs_previous", {}).get("num_entities")
        delta_e_part = f" (Δ {delta_e})" if delta_e and delta_e != "n/a" else ""
        langs = arc.get("languages") or []
        lang_label = ",".join(langs) if langs else "java,kotlin"
        metrics = (
            f"entities=`{_fmt_metric(arc.get('num_entities'))}`{delta_e_part} · "
            f"unmapped=`{_fmt_metric(arc.get('unmapped_entities'))}` · "
            f"module_edges=`{_fmt_metric(arc.get('num_component_edges'))}`/"
            f"{_fmt_metric(arc.get('num_components'))} · "
            f"errors=`{_fmt_metric(arc.get('errors'))}` "
            f"(scoped `{_fmt_metric(arc.get('scoped_errors'))}`) · "
            f"warnings=`{_fmt_metric(arc.get('warnings'))}`"
        )
        lines.append(
            f"| ARCADE Spec (`{_escape_cell(lang_label)}`) | "
            f"`{_escape_cell(arc.get('verdict'))}` | {metrics} |"
        )
        rows_written += 1

    doc = gates.get("redteam_doctrine")
    if isinstance(doc, dict):
        metrics = (
            f"hash=`{_fmt_metric(doc.get('hash') or None)}` · "
            f"files=`{_fmt_metric(doc.get('files_touched'))}` · "
            f"netLOC=`{_fmt_metric(doc.get('net_loc_changed'))}` · "
            f"secrets=`{_fmt_metric(doc.get('secrets_found'))}` · "
            f"unresolved=`{_fmt_metric(doc.get('unresolved_symbols'))}`"
        )
        lines.append(
            f"| Redteam Doctrine | `{_escape_cell(doc.get('verdict'))}` | {metrics} |"
        )
        rows_written += 1

    if rows_written == 0:
        lines.append("| (none) | `BLOCK` | No gate evidence supplied (fail-closed) |")

    if isinstance(att, dict) and att.get("criteria"):
        criteria = att["criteria"]
        lines.append("")
        lines.append("<details>")
        lines.append(
            f"<summary>ArcadeAttest {len(criteria)}-Criterion Breakdown (scoring@1)</summary>"
        )
        lines.append("")
        lines.append("| # | Criterion | Weight | Score | Status |")
        lines.append("|---|---|---|---|---|")
        for idx, crit in enumerate(criteria, start=1):
            lines.append(
                f"| {idx} | `{_escape_cell(crit.get('id'))}` | "
                f"{_fmt_metric(crit.get('weight'))} | "
                f"{_fmt_metric(crit.get('score'))} | "
                f"{_escape_cell(crit.get('status'))} |"
            )
        lines.append("")
        lines.append("</details>")

    for section in extra_sections or []:
        text = section.strip()
        if text:
            lines.append("")
            lines.append("---")
            lines.append("")
            lines.append(text)

    return "\n".join(lines) + "\n"


def _load_gate_json(path_str: str, label: str) -> tuple[dict[str, Any] | None, bytes | None]:
    """Load an explicitly provided gate JSON object; fail closed on missing/invalid input."""
    if not path_str:
        return None, None
    path = Path(path_str)
    if not path.is_file():
        raise InputLoadError(f"{label} file not found: {path}")
    try:
        raw = path.read_bytes()
        data = json.loads(raw.decode("utf-8"))
    except (OSError, UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise InputLoadError(f"Failed to parse {label} JSON ({path}): {exc}") from exc
    if not isinstance(data, dict):
        raise InputLoadError(
            f"{label} JSON root must be an object, got {type(data).__name__}: {path}"
        )
    return data, raw


def _load_optional_previous(path_str: str) -> dict[str, Any] | None:
    """Load optional --previous-json; treat missing or malformed previous snapshots gracefully."""
    if not path_str:
        return None
    path = Path(path_str)
    if not path.is_file():
        return None
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, UnicodeDecodeError, json.JSONDecodeError) as exc:
        print(
            f"Warning: ignoring invalid --previous-json ({path}): {exc}",
            file=sys.stderr,
        )
        return None
    if not isinstance(data, dict):
        print(
            f"Warning: ignoring non-object --previous-json ({path}): got {type(data).__name__}",
            file=sys.stderr,
        )
        return None
    return data


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Build unified deterministic CI PR score and decision report."
    )
    parser.add_argument("--pr", default="", help="PR label (e.g. 'PR #14')")
    parser.add_argument("--base-sha", default="", help="Base commit SHA")
    parser.add_argument("--head-sha", default="", help="Head commit SHA")
    parser.add_argument("--arcade-json", default="", help="Path to arcade_check.py JSON")
    parser.add_argument("--attest-json", default="", help="Path to evidence-pack.json")
    parser.add_argument("--doctrine-json", default="", help="Path to pr_redteam verdict.json")
    parser.add_argument("--previous-json", default="", help="Previous report JSON for delta")
    parser.add_argument("--maven-summary", default="", help="Optional Maven test summary line")
    parser.add_argument(
        "--marker",
        default="<!-- arcade-attest-verdict -->",
        help="Sticky PR comment HTML marker",
    )
    parser.add_argument("--json-out", default="", help="Path to write unified JSON snapshot")
    parser.add_argument("--md-out", default="", help="Path to write Markdown report")
    parser.add_argument(
        "--fail-on-block",
        action="store_true",
        help="Exit with code 1 when aggregated decision is BLOCK",
    )
    args = parser.parse_args(argv)

    try:
        arcade, _ = _load_gate_json(args.arcade_json, "--arcade-json")
        attest, _ = _load_gate_json(args.attest_json, "--attest-json")
        doctrine, doctrine_raw = _load_gate_json(args.doctrine_json, "--doctrine-json")
    except InputLoadError as exc:
        print(f"Error: {exc}", file=sys.stderr)
        return 2

    previous = _load_optional_previous(args.previous_json)

    report = build_report(
        pr_label=args.pr,
        head_sha=args.head_sha,
        base_sha=args.base_sha,
        arcade=arcade,
        attest=attest,
        doctrine=doctrine,
        doctrine_raw_bytes=doctrine_raw,
        previous=previous,
        maven_summary=args.maven_summary,
    )
    markdown = render_markdown(report, marker=args.marker)

    if args.json_out:
        out_json = Path(args.json_out)
        out_json.parent.mkdir(parents=True, exist_ok=True)
        out_json.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")

    if args.md_out:
        out_md = Path(args.md_out)
        out_md.parent.mkdir(parents=True, exist_ok=True)
        out_md.write_text(markdown, encoding="utf-8")
    else:
        sys.stdout.write(markdown)

    if args.fail_on_block and report["decision"] == "BLOCK":
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
