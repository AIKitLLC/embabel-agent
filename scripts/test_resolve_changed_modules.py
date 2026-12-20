#!/usr/bin/env python3
"""Deterministic unit tests for scripts/resolve_changed_modules.py."""

from __future__ import annotations

import json
import sys
import tempfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO_ROOT / "scripts"))
import resolve_changed_modules as rcm  # noqa: E402


def _write(root: Path, rel: str, content: str) -> None:
    path = root / rel
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")


def _real_graph() -> rcm.ReactorGraph:
    return rcm.load_reactor_graph(REPO_ROOT)


def test_real_repo_discovery() -> None:
    graph = _real_graph()
    assert len(graph.leaf_paths) >= 80, f"Expected >=80 leaf modules, got {len(graph.leaf_paths)}"
    assert "embabel-agent-api" in graph.leaf_paths
    assert "embabel-agent-rag/embabel-agent-rag-core" in graph.leaf_paths
    assert "embabel-agent-autoconfigure/models/embabel-agent-google-genai-autoconfigure" in graph.leaf_paths
    # Aggregators must NOT be treated as leaf modules
    assert "." not in graph.leaf_paths
    assert "embabel-agent-rag" not in graph.leaf_paths
    assert "embabel-agent-autoconfigure" not in graph.leaf_paths


def test_non_pr_events_always_full() -> None:
    graph = _real_graph()
    for event in ("push", "workflow_dispatch", "schedule", ""):
        res = rcm.resolve_scope(
            graph,
            ["embabel-agent-skills/src/main/kotlin/Foo.kt"],
            event_name=event,
        )
        assert res["scope"] == "full", f"Expected full for event={event!r}, got {res}"


def test_empty_and_diff_error_always_full() -> None:
    graph = _real_graph()
    assert rcm.resolve_scope(graph, [], event_name="pull_request")["scope"] == "full"
    assert (
        rcm.resolve_scope(graph, None, event_name="pull_request", diff_error="bad sha")["scope"]
        == "full"
    )


def test_root_and_non_module_files_always_full() -> None:
    graph = _real_graph()
    for bad_file in (
        "pom.xml",
        ".mvn/public-maven-settings.xml",
        "scripts/resolve_changed_modules.py",
        ".github/workflows/ci-full.yml",
        "spotbugs-concurrency.xml",
        "AGENTS.md",
        "docs/ARCADE-OPTIMIZATION.md",
        "embabel-agent-rag/pom.xml",
        "embabel-agent-autoconfigure/pom.xml",
        "embabel-agent-docs/src/docs/asciidoc/index.adoc",
    ):
        res = rcm.resolve_scope(
            graph,
            ["embabel-agent-skills/src/main/kotlin/Foo.kt", bad_file],
            event_name="pull_request",
        )
        assert res["scope"] == "full", f"Expected full when {bad_file} changed, got {res}"


def test_core_hub_modules_always_full() -> None:
    graph = _real_graph()
    for hub in sorted(rcm.CORE_HUB_MODULES):
        res = rcm.resolve_scope(graph, [f"{hub}/src/main/kotlin/Hub.kt"], event_name="pull_request")
        assert res["scope"] == "full", f"Expected full for hub {hub}, got {res}"
        assert "core_hub_module" in res["reason"], res["reason"]


def test_leaf_module_scoped_with_upstream() -> None:
    graph = _real_graph()
    mod = "embabel-agent-autoconfigure/models/embabel-agent-google-genai-autoconfigure"
    res = rcm.resolve_scope(graph, [f"{mod}/src/main/kotlin/Config.kt"], event_name="pull_request")
    assert res["scope"] == "scoped", res
    assert res["modules"] == [mod], res["modules"]
    assert mod in res["verify_modules"]
    assert "embabel-agent-starters/embabel-agent-starter-google-genai" in res["verify_modules"]
    assert "embabel-agent-api" in res["upstream_modules"]
    assert "embabel-agent-api" not in res["verify_modules"]
    # Disjointness invariant
    assert set(res["verify_modules"]).isdisjoint(set(res["upstream_modules"]))


def test_rag_core_includes_downstream_sibling_upstream_deps() -> None:
    """rag-core downstream modules need embabel-agent-api etc., which are NOT direct deps of rag-core."""
    graph = _real_graph()
    mod = "embabel-agent-rag/embabel-agent-rag-core"
    res = rcm.resolve_scope(
        graph,
        [f"{mod}/src/main/kotlin/com/embabel/agent/rag/store/Foo.kt"],
        event_name="pull_request",
    )
    assert res["scope"] == "scoped", res
    assert res["modules"] == [mod]
    # Downstream modules must be verified
    assert "embabel-agent-rag/embabel-agent-rag-pipeline" in res["verify_modules"]
    assert "embabel-agent-rag/embabel-agent-rag-tika" in res["verify_modules"]
    assert "embabel-agent-observability" in res["verify_modules"]
    # Upstream deps required by downstream modules must be installed in Step 1
    for needed in (
        "embabel-agent-api",
        "embabel-agent-common/embabel-agent-ai",
        "embabel-agent-domain",
        "embabel-agent-test-support/embabel-agent-test",
        "embabel-agent-test-support/embabel-agent-test-common",
    ):
        assert needed in res["upstream_modules"], f"Missing upstream dep {needed}: {res['upstream_modules']}"
    assert set(res["verify_modules"]).isdisjoint(set(res["upstream_modules"]))


def test_openai_includes_downstream_anthropic_upstream_dep() -> None:
    graph = _real_graph()
    res = rcm.resolve_scope(
        graph,
        ["embabel-agent-openai/src/main/kotlin/OpenAi.kt"],
        event_name="pull_request",
    )
    assert res["scope"] == "scoped", res
    assert "embabel-agent-anthropic" in res["upstream_modules"], res["upstream_modules"]
    assert set(res["verify_modules"]).isdisjoint(set(res["upstream_modules"]))


def test_multi_module_sorted_unique_and_threshold() -> None:
    graph = _real_graph()
    six_mods = [
        "embabel-agent-skills/A.kt",
        "embabel-agent-skills/B.kt",
        "embabel-agent-shell/C.kt",
        "embabel-agent-code/D.kt",
        "embabel-agent-onnx/E.kt",
        "embabel-agent-rag/embabel-agent-rag-lucene/F.kt",
        "embabel-agent-rag/embabel-agent-rag-tika/G.kt",
    ]
    res_6 = rcm.resolve_scope(graph, six_mods, event_name="pull_request")
    assert res_6["scope"] == "scoped", res_6
    assert res_6["modules"] == sorted(
        {
            "embabel-agent-code",
            "embabel-agent-onnx",
            "embabel-agent-rag/embabel-agent-rag-lucene",
            "embabel-agent-rag/embabel-agent-rag-tika",
            "embabel-agent-shell",
            "embabel-agent-skills",
        }
    )

    seven_mods = six_mods + ["embabel-agent-observability/H.kt"]
    res_7 = rcm.resolve_scope(graph, seven_mods, event_name="pull_request")
    assert res_7["scope"] == "full", res_7
    assert "too_many_changed_modules:7>6" in res_7["reason"]


def test_cli_changed_files_and_github_output() -> None:
    with tempfile.TemporaryDirectory() as tmp:
        tmp_path = Path(tmp)
        changed = tmp_path / "changed.txt"
        gh_out = tmp_path / "gh_out.txt"
        json_out = tmp_path / "out.json"
        changed.write_text("embabel-agent-skills/src/main/kotlin/Skill.kt\n", encoding="utf-8")
        rc = rcm.main(
            [
                "--repo-root",
                str(REPO_ROOT),
                "--event-name",
                "pull_request",
                "--base-sha",
                "deadbeef1234",
                "--changed-files",
                str(changed),
                "--github-output",
                str(gh_out),
                "--json-out",
                str(json_out),
            ]
        )
        assert rc == 0
        out_text = gh_out.read_text(encoding="utf-8")
        assert "scope=scoped\n" in out_text
        assert "base_sha=deadbeef1234\n" in out_text
        assert "modules=embabel-agent-skills\n" in out_text
        assert "embabel-agent-dependencies:" in out_text and ":pom" in out_text
        assert "embabel-agent-api:" in out_text and ":jar" in out_text
        data = json.loads(json_out.read_text(encoding="utf-8"))
        assert data["scope"] == "scoped"
        assert data["base_sha"] == "deadbeef1234"
        assert data["verify_modules"] == ["embabel-agent-skills"]
        assert any(a.startswith("embabel-agent-dependencies:") and a.endswith(":pom") for a in data["upstream_artifacts"])
        assert any(a.startswith("embabel-agent-api:") and a.endswith(":jar") for a in data["upstream_artifacts"])

        # Non-PR events emit empty base_sha
        push_out = tmp_path / "push_out.txt"
        rc_push = rcm.main(
            [
                "--repo-root",
                str(REPO_ROOT),
                "--event-name",
                "push",
                "--base-sha",
                "should-not-appear",
                "--github-output",
                str(push_out),
            ]
        )
        assert rc_push == 0
        push_text = push_out.read_text(encoding="utf-8")
        assert "scope=full\n" in push_text
        assert "base_sha=\n" in push_text


def test_synthetic_dynamic_dep_and_cycle_guard() -> None:
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        _write(
            root,
            "pom.xml",
            """<project>
  <modelVersion>4.0.0</modelVersion>
  <groupId>com.embabel.agent</groupId>
  <artifactId>parent</artifactId>
  <version>1.0.0</version>
  <packaging>pom</packaging>
  <modules>
    <module>mod-a</module>
    <module>mod-b</module>
    <module>mod-c</module>
  </modules>
</project>""",
        )
        _write(
            root,
            "mod-a/pom.xml",
            """<project>
  <parent><groupId>com.embabel.agent</groupId><artifactId>parent</artifactId><version>1.0.0</version></parent>
  <artifactId>mod-a</artifactId>
  <dependencies>
    <dependency><groupId>com.embabel.agent</groupId><artifactId>${dynamic.artifact}</artifactId></dependency>
  </dependencies>
</project>""",
        )
        _write(
            root,
            "mod-b/pom.xml",
            """<project>
  <parent><groupId>com.embabel.agent</groupId><artifactId>parent</artifactId><version>1.0.0</version></parent>
  <artifactId>mod-b</artifactId>
  <dependencies>
    <dependency><groupId>com.embabel.agent</groupId><artifactId>mod-c</artifactId></dependency>
  </dependencies>
</project>""",
        )
        _write(
            root,
            "mod-c/pom.xml",
            """<project>
  <parent><groupId>com.embabel.agent</groupId><artifactId>parent</artifactId><version>1.0.0</version></parent>
  <artifactId>mod-c</artifactId>
  <dependencies>
    <dependency><groupId>com.embabel.agent</groupId><artifactId>mod-b</artifactId></dependency>
  </dependencies>
</project>""",
        )
        graph = rcm.load_reactor_graph(root)
        res = rcm.resolve_scope(
            graph,
            ["mod-a/src/A.kt"],
            event_name="pull_request",
            max_verify_ratio=1.0,
        )
        assert res["scope"] == "full", res
        assert "dynamic_internal_dependency" in res["reason"]


def main() -> None:
    test_real_repo_discovery()
    test_non_pr_events_always_full()
    test_empty_and_diff_error_always_full()
    test_root_and_non_module_files_always_full()
    test_core_hub_modules_always_full()
    test_leaf_module_scoped_with_upstream()
    test_rag_core_includes_downstream_sibling_upstream_deps()
    test_openai_includes_downstream_anthropic_upstream_dep()
    test_multi_module_sorted_unique_and_threshold()
    test_cli_changed_files_and_github_output()
    test_synthetic_dynamic_dep_and_cycle_guard()
    print("OK: all resolve_changed_modules self-tests passed.")


if __name__ == "__main__":
    main()
