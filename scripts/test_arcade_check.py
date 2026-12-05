#!/usr/bin/env python3
"""Deterministic self-tests for scripts/arcade_check.py and JVM import patch.

Includes a clean control, a planted upward-dependency failure, and a leaf-collision
regression test verifying external JDK imports do not fabricate cross-module edges.
"""

from __future__ import annotations

import json
import sys
import tempfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO_ROOT / "scripts"))
import arcade_check  # noqa: E402


def _write(root: Path, rel: str, content: str) -> None:
    path = root / rel
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")


def _minimal_spec() -> dict:
    return {
        "intent": "Minimal two-layer test spec",
        "layers": ["core", "foundation"],
        "components": [
            {"name": "core-api", "match": "embabel-agent-api/**", "layer": "core"},
            {
                "name": "foundation-ai",
                "match": "embabel-agent-common/embabel-agent-ai/**",
                "layer": "foundation",
            },
        ],
        "allow": [],
        "forbid": [
            {
                "from": "foundation-ai",
                "to": "core-api",
                "why": "foundation must never depend on core",
            }
        ],
        "budgets": {"no_cycles": True},
    }


def test_clean_control_and_external_leaf_collision() -> None:
    """External JDK import java.util.function.Function must not link to core Tool.Function."""
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        (root / "scripts" / "arcade_agent_patch").mkdir(parents=True)
        (root / "scripts" / "arcade_agent_patch" / "sitecustomize.py").write_text(
            (REPO_ROOT / "scripts" / "arcade_agent_patch" / "sitecustomize.py").read_text(encoding="utf-8"),
            encoding="utf-8",
        )
        _write(root, "architecture.spec.json", json.dumps(_minimal_spec(), indent=2))
        _write(
            root,
            "embabel-agent-common/embabel-agent-ai/src/main/kotlin/com/embabel/common/ai/Model.kt",
            """package com.embabel.common.ai
import java.util.function.Function

class Model : Function<String, String> {
    override fun apply(value: String): String = value
}
""",
        )
        _write(
            root,
            "embabel-agent-api/src/main/kotlin/com/embabel/agent/api/Tool.kt",
            """package com.embabel.agent.api
import com.embabel.common.ai.Model

interface Tool {
    interface Function
    fun model(): Model
}
""",
        )
        result = arcade_check.run_check(root, root / "architecture.spec.json", ["java", "kotlin"])
        assert result["verdict"] == "PASS", f"Expected PASS, got {result}"
        assert result["unmapped_entities"] == 0, f"Unexpected unmapped: {result['unmapped_sample']}"
        assert result["errors"] == 0, f"Unexpected violations: {result['violations']}"
        edges = {(e["source"], e["target"]) for e in result["component_edges"]}
        assert ("core-api", "foundation-ai") in edges, f"Missing valid downward edge: {edges}"
        assert ("foundation-ai", "core-api") not in edges, f"Phantom upward edge leaked: {edges}"


def test_planted_failure_upward_dependency() -> None:
    """A genuine upward import foundation-ai -> core-api must FAIL the gate."""
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        (root / "scripts" / "arcade_agent_patch").mkdir(parents=True)
        (root / "scripts" / "arcade_agent_patch" / "sitecustomize.py").write_text(
            (REPO_ROOT / "scripts" / "arcade_agent_patch" / "sitecustomize.py").read_text(encoding="utf-8"),
            encoding="utf-8",
        )
        _write(root, "architecture.spec.json", json.dumps(_minimal_spec(), indent=2))
        _write(
            root,
            "embabel-agent-common/embabel-agent-ai/src/main/kotlin/com/embabel/common/ai/BadModel.kt",
            """package com.embabel.common.ai
import com.embabel.agent.api.Tool

class BadModel(val tool: Tool)
""",
        )
        _write(
            root,
            "embabel-agent-api/src/main/kotlin/com/embabel/agent/api/Tool.kt",
            """package com.embabel.agent.api
interface Tool
""",
        )
        result = arcade_check.run_check(root, root / "architecture.spec.json", ["java", "kotlin"])
        assert result["verdict"] == "FAIL", f"Expected FAIL on planted violation, got {result}"
        rules = {v["rule"] for v in result["violations"]}
        assert "forbidden-dependency" in rules, f"Expected forbidden-dependency, got {rules}"
        assert "layer-violation" in rules, f"Expected layer-violation, got {rules}"


if __name__ == "__main__":
    test_clean_control_and_external_leaf_collision()
    test_planted_failure_upward_dependency()
    print("OK: all arcade_check self-tests passed (clean control, leaf-collision guard, planted failure).")
