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


def test_two_level_fqn_per_module_analysis() -> None:
    """Level 1 checks inter-module layers; Level 2 uses full FQN package names inside each module."""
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
class Model
""",
        )
        _write(
            root,
            "embabel-agent-api/src/main/kotlin/com/embabel/agent/alpha/Alpha.kt",
            """package com.embabel.agent.alpha
import com.embabel.agent.beta.Beta
import com.embabel.common.ai.Model

class Alpha(val beta: Beta, val model: Model)
""",
        )
        _write(
            root,
            "embabel-agent-api/src/main/kotlin/com/embabel/agent/beta/Beta.kt",
            """package com.embabel.agent.beta
import com.embabel.agent.alpha.Alpha

class Beta(val alpha: Alpha)
""",
        )
        result = arcade_check.run_check(root, root / "architecture.spec.json", ["java", "kotlin"], levels="both")
        assert result["verdict"] == "PASS", f"Expected Level 1 PASS, got {result}"
        assert result["naming_mode"] == "fqn"
        assert result["inter_module"]["num_modules"] == 2
        assert result["inter_module"]["smells_total"] == 0

        per_mod = {m["module"]: m for m in result["per_module"]}
        assert set(per_mod.keys()) == {
            "embabel-agent-api",
            "embabel-agent-common/embabel-agent-ai",
        }, per_mod.keys()
        core = per_mod["embabel-agent-api"]
        assert core["spec_component"] == "core-api"
        assert "com.embabel.agent.alpha" in core["fqn_packages"], core["fqn_packages"]
        assert "com.embabel.agent.beta" in core["fqn_packages"], core["fqn_packages"]
        assert core["cycle_count"] >= 1, f"Expected intra-module FQN cycle in embabel-agent-api: {core}"
        cycle_comps = set(core["smells"][0]["affected_components"])
        assert "com.embabel.agent.alpha" in cycle_comps and "com.embabel.agent.beta" in cycle_comps, cycle_comps
        assert per_mod["embabel-agent-common/embabel-agent-ai"]["smells_total"] == 0


def test_arcade_fqn_names_patch() -> None:
    """When ARCADE_FQN_NAMES=1, pkg recovery preserves full FQN component names instead of short names."""
    import os
    from arcade_agent.tools.parse import parse
    from arcade_agent.tools.recover import recover

    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        _write(
            root,
            "embabel-agent-api/src/main/kotlin/com/embabel/agent/core/Runner.kt",
            "package com.embabel.agent.core\nclass Runner\n",
        )
        _write(
            root,
            "embabel-agent-api/src/main/kotlin/com/embabel/agent/spi/Store.kt",
            "package com.embabel.agent.spi\nclass Store\n",
        )
        arcade_check._ensure_patch_loaded(REPO_ROOT)
        prev_fqn = os.environ.get("ARCADE_FQN_NAMES")
        prev_mode = os.environ.get("ARCADE_RECOVERY_MODE")
        os.environ["ARCADE_FQN_NAMES"] = "1"
        os.environ.pop("ARCADE_RECOVERY_MODE", None)
        try:
            graph = parse(str(root), languages=["kotlin"], use_cache=False, exclude_tests=True)
            arch = recover(graph, algorithm="pkg")
            names = {c.name for c in arch.components}
            assert "com.embabel.agent.core" in names, f"Expected FQN component name, got {names}"
            assert "com.embabel.agent.spi" in names, f"Expected FQN component name, got {names}"

            # Level 1 maven-modules mode recovers real Maven module paths
            os.environ["ARCADE_RECOVERY_MODE"] = "maven-modules"
            mod_arch = recover(graph, algorithm="pkg")
            mod_names = {c.name for c in mod_arch.components}
            assert mod_names == {"embabel-agent-api"}, f"Expected real Maven module name, got {mod_names}"
        finally:
            if prev_fqn is None:
                os.environ.pop("ARCADE_FQN_NAMES", None)
            else:
                os.environ["ARCADE_FQN_NAMES"] = prev_fqn
            if prev_mode is None:
                os.environ.pop("ARCADE_RECOVERY_MODE", None)
            else:
                os.environ["ARCADE_RECOVERY_MODE"] = prev_mode


if __name__ == "__main__":
    test_clean_control_and_external_leaf_collision()
    test_planted_failure_upward_dependency()
    test_two_level_fqn_per_module_analysis()
    test_arcade_fqn_names_patch()
    print("OK: all arcade_check self-tests passed (clean control, leaf-collision guard, planted failure, 2-level FQN).")
