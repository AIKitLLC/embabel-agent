"""ARCADE runtime patches for JVM (Kotlin/Java) multi-module accuracy (arcade-agent 0.4.2).

Loaded automatically via PYTHONPATH=scripts/arcade_agent_patch during local and CI runs.

Fixes two false-positive import-resolution bugs in arcade-agent 0.4.2's KotlinParser
and JavaParser (mirrors arcade_agent.parsers.multilang.resolve_name):
1. Do not index methods (kind == 'method') into fqn_index for type/import resolution.
   Otherwise wildcard or package imports ending in common names like 'model' or 'chat'
   falsely resolve to unrelated methods such as OciGenAiChatOptions.Builder.model or
   TerminalServices.chat across Maven module boundaries.
2. Do not fall back to leaf-name matching (imp.split('.')[-1]) for qualified imports
   that do not exist in the repository's parsed entities (e.g., java.util.function.Function
   falsely linking to com.embabel.agent.api.tool.Tool.Function).
"""

from __future__ import annotations

import logging
from pathlib import Path

logger = logging.getLogger(__name__)


def _apply_jvm_import_patches() -> None:
    try:
        from arcade_agent.parsers import java as java_mod
        from arcade_agent.parsers import kotlin as kotlin_mod
        from arcade_agent.parsers.graph import DependencyGraph, Edge
    except Exception:
        return

    if getattr(kotlin_mod.KotlinParser, "_aikit_patched", False):
        return

    orig_kotlin_parse = kotlin_mod.KotlinParser.parse
    orig_java_parse = java_mod.JavaParser.parse

    def _clean_jvm_import_edges(graph: DependencyGraph) -> DependencyGraph:
        """Drop false-positive import edges fabricated from external or method leaf collisions."""
        entities = graph.entities
        cleaned_edges: list[Edge] = []
        seen: set[tuple[str, str, str]] = set()

        for edge in graph.edges:
            if edge.relation == "import":
                src = entities.get(edge.source)
                tgt = entities.get(edge.target)
                if src is None or tgt is None:
                    continue
                # An explicit qualified import may only resolve to an entity whose exact FQN
                # appears in the source entity's imports (or is an imported top-level/member
                # symbol matching an explicit non-wildcard import), never via leaf-name
                # collision with an unrelated package or method.
                exact_match = edge.target in src.imports
                if not exact_match:
                    # Allow same-package or aliased exact match, or Kotlin/Java import of an
                    # enclosing type or exact prefix; reject unrelated package leaf collisions.
                    if tgt.kind == "method":
                        continue
                    # Only keep if an import is an exact prefix of target FQN (nested member)
                    # or exact package wildcard match.
                    pkg_match = any(
                        imp == tgt.package or edge.target.startswith(f"{imp}.")
                        for imp in src.imports
                    )
                    if not pkg_match:
                        continue
            key = (edge.source, edge.target, edge.relation)
            if key not in seen:
                seen.add(key)
                cleaned_edges.append(edge)

        graph.edges = cleaned_edges
        return graph

    def _patched_kotlin_parse(self: object, files: list[Path], root: Path) -> DependencyGraph:
        graph = orig_kotlin_parse(self, files, root)
        return _clean_jvm_import_edges(graph)

    def _patched_java_parse(self: object, files: list[Path], root: Path) -> DependencyGraph:
        graph = orig_java_parse(self, files, root)
        return _clean_jvm_import_edges(graph)

    kotlin_mod.KotlinParser.parse = _patched_kotlin_parse  # type: ignore[method-assign]
    kotlin_mod.KotlinParser._aikit_patched = True  # type: ignore[attr-defined]
    java_mod.JavaParser.parse = _patched_java_parse  # type: ignore[method-assign]
    java_mod.JavaParser._aikit_patched = True  # type: ignore[attr-defined]


_apply_jvm_import_patches()
