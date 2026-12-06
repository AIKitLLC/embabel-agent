#!/usr/bin/env python3
"""Self-tests for scripts/ci_pr_report.py (stdlib unittest, zero network)."""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

import ci_pr_report  # noqa: E402


def _sample_attest(verdict: str = "PASS", score: float = 0.8) -> dict:
    return {
        "decision_id": "ADR-EMBABEL-AGENT-001",
        "record_version": 2,
        "mode": "advisory",
        "verdict": verdict,
        "overall_score": score,
        "id": "att_abc1234567890000",
        "hashes": {
            "evidence_hash": "abc1234567890000ffff",
            "decision_record_hash": "def4567890123456aaaa",
        },
        "criteria": [
            {
                "id": "smell_regression",
                "weight": 2.5,
                "score": 1.0,
                "status": "scored",
                "measured": {"new_smells": 0, "weighted_smells": 0},
            },
            {
                "id": "responsibility_stability",
                "weight": 2.0,
                "score": 1.0,
                "status": "scored",
                "measured": {"responsibility_shifts": 0},
            },
            {
                "id": "modularity_trend",
                "weight": 1.0,
                "score": 0.5,
                "status": "scored",
                "measured": {"metric": "TurboMQ", "a": 3.3806, "b": 3.4106},
            },
            {
                "id": "cohesion_trend",
                "weight": 0.75,
                "score": 0.5,
                "status": "scored",
                "measured": {"metric": "IntraConnectivity", "a": 0.0111, "b": 0.0112},
            },
            {
                "id": "recovery_confidence_trend",
                "weight": 0.75,
                "score": 0.5,
                "status": "scored",
                "measured": {"metric": "RCI", "a": 0.7668, "b": 0.7680},
            },
        ],
    }


def _sample_arcade(verdict: str = "PASS", entities: int = 7114) -> dict:
    return {
        "verdict": verdict,
        "scoped_verdict": verdict,
        "languages": ["java", "kotlin"],
        "num_entities": entities,
        "unmapped_entities": 0,
        "num_edges": 43127,
        "num_component_edges": 62,
        "num_components": 29,
        "errors": 0 if verdict == "PASS" else 1,
        "warnings": 0,
        "scoped_errors": 0 if verdict == "PASS" else 1,
        "scoped_warnings": 0,
        "elapsed_seconds": 1.75,
    }


def _sample_doctrine(verdict: str = "pass") -> dict:
    return {
        "verdict": verdict,
        "attestation": "",
        "counters": {
            "filesTouched": 2,
            "netLocChanged": 42,
            "secretsFound": 0,
            "unresolvedSymbols": 0,
            "protectedPathHits": 1,
            "newSmells": 0,
        },
    }


class CiPrReportTests(unittest.TestCase):
    def test_combine_verdicts_fail_closed(self) -> None:
        self.assertEqual(ci_pr_report.combine_verdicts([]), "BLOCK")
        self.assertEqual(ci_pr_report.combine_verdicts(["PASS", "pass"]), "PASS")
        self.assertEqual(ci_pr_report.combine_verdicts(["PASS", "warn"]), "WARN")
        self.assertEqual(
            ci_pr_report.combine_verdicts(["PASS", "WARN", "block"]), "BLOCK"
        )
        self.assertEqual(ci_pr_report.combine_verdicts(["UNKNOWN_STATUS"]), "BLOCK")

    def test_format_delta_ieee754_and_invalid_inputs(self) -> None:
        self.assertEqual(ci_pr_report._format_delta(0.82, 0.81, precision=2), "+0.01")
        self.assertEqual(ci_pr_report._format_delta(0.81, 0.82, precision=2), "-0.01")
        self.assertEqual(
            ci_pr_report._format_delta(0.7681, 0.7680, precision=4), "+0.0001"
        )
        self.assertEqual(
            ci_pr_report._format_delta(0.7680, 0.7681, precision=4), "-0.0001"
        )
        self.assertEqual(ci_pr_report._format_delta(0.8, 0.8, precision=2), "0")
        self.assertEqual(ci_pr_report._format_delta(10, 15), "-5")
        self.assertEqual(ci_pr_report._format_delta(True, 1), "n/a")
        self.assertEqual(ci_pr_report._format_delta("0.8", 0.7), "n/a")
        self.assertEqual(ci_pr_report._format_delta(float("nan"), 0.7), "n/a")
        self.assertEqual(ci_pr_report._format_delta(float("inf"), 0.7), "n/a")

    def test_build_report_with_deltas_and_markdown(self) -> None:
        prev = ci_pr_report.build_report(
            pr_label="PR #13",
            head_sha="aef9f9b3a0000000",
            arcade=_sample_arcade(entities=7110),
            attest=_sample_attest(score=0.75),
            doctrine=_sample_doctrine("pass"),
        )
        cur = ci_pr_report.build_report(
            pr_label="PR #14",
            head_sha="1234567890abcdef",
            arcade=_sample_arcade(entities=7114),
            attest=_sample_attest(score=0.80),
            doctrine=_sample_doctrine("pass"),
            previous=prev,
            maven_summary="`21/21 PASS` | Spotless `CLEAN`",
        )

        self.assertEqual(cur["decision"], "PASS")
        self.assertFalse(cur["llm_in_verdict"])
        self.assertEqual(cur["deltas_vs_previous"]["overall_score"], "+0.05")
        self.assertEqual(cur["deltas_vs_previous"]["num_entities"], "+4")

        md = ci_pr_report.render_markdown(cur)
        self.assertTrue(md.startswith("<!-- arcade-attest-verdict -->\n"))
        self.assertIn("## ✅ CI Score & Decision Report — PR #14 (`123456789`)", md)
        self.assertIn("Δ +0.05", md)
        self.assertIn("Δ +4", md)
        self.assertIn("ArcadeAttest 5-Criterion Breakdown", md)
        self.assertIn("Redteam Doctrine", md)

    def test_zero_score_null_criteria_and_not_run_rendering(self) -> None:
        attest = {
            "verdict": "WARN",
            "overall_score": 0.0,
            "hashes": {"evidence_hash": None, "decision_record_hash": None},
            "criteria": None,
        }
        report = ci_pr_report.build_report(
            pr_label="",
            head_sha="",
            attest=attest,
            arcade={"verdict": "PASS", "scoped_verdict": None, "languages": ["kotlin"]},
        )
        self.assertEqual(report["decision"], "WARN")
        self.assertEqual(report["gates"]["arcade_attest"]["evidence_hash"], "")
        self.assertEqual(report["gates"]["arcade_spec"]["verdict"], "PASS")

        md = ci_pr_report.render_markdown(report)
        self.assertIn("## ⚠️ CI Score & Decision Report\n", md)
        self.assertIn("score **0.0**", md)
        self.assertIn("ARCADE Spec (`kotlin`)", md)
        self.assertNotIn("`None`", md)

        not_run_attest = {
            "verdict": "PASS",
            "overall_score": 0.5,
            "criteria": [
                {"id": "pipe|name", "weight": 1.0, "score": None, "status": "not_run"}
            ],
        }
        nr_md = ci_pr_report.render_markdown(ci_pr_report.build_report(attest=not_run_attest))
        self.assertIn("`pipe\\|name`", nr_md)
        self.assertIn("| — |", nr_md)
        self.assertNotIn("| None |", nr_md)

    def test_empty_gates_fails_closed_with_fallback_row(self) -> None:
        report = ci_pr_report.build_report()
        self.assertEqual(report["decision"], "BLOCK")
        md = ci_pr_report.render_markdown(report)
        self.assertIn("No gate evidence supplied (fail-closed)", md)

    def test_cli_explicit_missing_or_invalid_gate_json_fails_closed(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            valid_arcade = tmp_path / "arcade.json"
            valid_arcade.write_text(json.dumps(_sample_arcade("PASS")), encoding="utf-8")

            # Missing explicitly passed gate file -> non-zero exit (2)
            code_missing = ci_pr_report.main(
                [
                    "--arcade-json",
                    str(valid_arcade),
                    "--attest-json",
                    str(tmp_path / "missing.json"),
                    "--fail-on-block",
                ]
            )
            self.assertEqual(code_missing, 2)

            # JSON null root -> non-zero exit (2)
            null_file = tmp_path / "null.json"
            null_file.write_text("null", encoding="utf-8")
            self.assertEqual(
                ci_pr_report.main(["--attest-json", str(null_file), "--fail-on-block"]),
                2,
            )

            # Non-dict JSON root (list) -> non-zero exit (2)
            list_file = tmp_path / "list.json"
            list_file.write_text("[]", encoding="utf-8")
            self.assertEqual(
                ci_pr_report.main(["--doctrine-json", str(list_file), "--fail-on-block"]),
                2,
            )

            # Malformed JSON -> non-zero exit (2)
            bad_file = tmp_path / "bad.json"
            bad_file.write_text("{not valid json", encoding="utf-8")
            self.assertEqual(
                ci_pr_report.main(["--arcade-json", str(bad_file), "--fail-on-block"]),
                2,
            )

            # Missing --previous-json is tolerated safely
            md_out = tmp_path / "ok.md"
            code_ok = ci_pr_report.main(
                [
                    "--arcade-json",
                    str(valid_arcade),
                    "--previous-json",
                    str(tmp_path / "nonexistent-prev.json"),
                    "--md-out",
                    str(md_out),
                    "--fail-on-block",
                ]
            )
            self.assertEqual(code_ok, 0)

    def test_cli_fail_on_block_returns_nonzero(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            arcade_path = tmp_path / "arcade.json"
            attest_path = tmp_path / "attest.json"
            doctrine_path = tmp_path / "doctrine.json"
            json_out = tmp_path / "report.json"
            md_out = tmp_path / "report.md"

            arcade_path.write_text(json.dumps(_sample_arcade("PASS")), encoding="utf-8")
            attest_path.write_text(json.dumps(_sample_attest("PASS")), encoding="utf-8")
            doctrine_path.write_text(
                json.dumps(_sample_doctrine("block")), encoding="utf-8"
            )

            exit_code = ci_pr_report.main(
                [
                    "--pr",
                    "PR #99",
                    "--head-sha",
                    "deadbeef12345678",
                    "--arcade-json",
                    str(arcade_path),
                    "--attest-json",
                    str(attest_path),
                    "--doctrine-json",
                    str(doctrine_path),
                    "--json-out",
                    str(json_out),
                    "--md-out",
                    str(md_out),
                    "--fail-on-block",
                ]
            )
            self.assertEqual(exit_code, 1)
            report = json.loads(json_out.read_text(encoding="utf-8"))
            self.assertEqual(report["decision"], "BLOCK")
            self.assertIn("## ❌ CI Score & Decision Report — PR #99", md_out.read_text())

    def test_cli_succeeds_without_optional_doctrine(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            arcade_path = tmp_path / "arcade.json"
            attest_path = tmp_path / "attest.json"
            md_out = tmp_path / "report.md"

            arcade_path.write_text(json.dumps(_sample_arcade("PASS")), encoding="utf-8")
            attest_path.write_text(json.dumps(_sample_attest("PASS")), encoding="utf-8")

            exit_code = ci_pr_report.main(
                [
                    "--arcade-json",
                    str(arcade_path),
                    "--attest-json",
                    str(attest_path),
                    "--md-out",
                    str(md_out),
                    "--fail-on-block",
                ]
            )
            self.assertEqual(exit_code, 0)
            rendered = md_out.read_text(encoding="utf-8")
            self.assertIn("ArcadeAttest", rendered)
            self.assertIn("ARCADE Spec", rendered)
            self.assertNotIn("Redteam Doctrine", rendered)


if __name__ == "__main__":
    unittest.main()
