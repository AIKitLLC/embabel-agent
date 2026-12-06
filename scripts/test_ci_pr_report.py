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
        self.assertIn("ArcadeAttest 10-Criterion Breakdown", md)
        self.assertIn("Redteam Doctrine", md)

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
