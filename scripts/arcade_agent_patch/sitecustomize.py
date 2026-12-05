"""ARCADE runtime patches for JVM (Kotlin/Java) multi-module accuracy (arcade-agent 0.4.2).

Loaded automatically via PYTHONPATH=scripts/arcade_agent_patch during local and CI runs.

Fixes false-positive resolution bugs in arcade-agent 0.4.2's KotlinParser and JavaParser
(mirrors arcade_agent.parsers.multilang.resolve_name):
1. Reject method targets (kind == 'method') for import, extends, and implements edges so
   wildcard/package segments like 'model' or 'chat' never link to unrelated methods.
2. Reject cross-package leaf-name collisions for import, extends, and implements edges
   when an external JDK/Spring/third-party type (e.g., java.util.function.Function or
   org.springframework.boot.env.EnvironmentPostProcessor) happens to share a leaf name
   with an internal class in another package.
"""

from __future__ import annotations

import logging
from pathlib import Path

logger = logging.getLogger(__name__)


def _is_valid_jvm_target(src: object, tgt: object) -> bool:
    """Return True if tgt is a genuine in-repo target referenced by src."""
    src_imports = getattr(src, "imports", ()) or ()
    src_pkg = getattr(src, "package", "") or ""
    src_file = getattr(src, "file_path", "") or ""
    tgt_fqn = getattr(tgt, "fqn", "") or ""
    tgt_pkg = getattr(tgt, "package", "") or ""
    tgt_file = getattr(tgt, "file_path", "") or ""
    tgt_kind = getattr(tgt, "kind", "") or ""

    # Exact FQN import always resolves directly.
    if tgt_fqn in src_imports:
        return True

    # Never resolve type/import relations to methods unless explicitly imported by exact FQN.
    if tgt_kind == "method":
        return False

    # Check explicit alias map (Kotlin `import a.b.C as D`).
    src_props = getattr(src, "properties", None) or {}
    aliases = src_props.get("import_aliases") or {}
    if tgt_fqn in aliases.values():
        return True

    # Same file or same package (Java/Kotlin do not require imports within the same package).
    if src_file and src_file == tgt_file:
        return True
    if src_pkg and src_pkg == tgt_pkg:
        return True

    # Wildcard package import (`imp == tgt.package`) or enclosing-type import (`tgt.fqn`
    # starts with `imp.`) — e.g., importing `com.embabel.agent.core` or `Outer` for `Outer.Inner`.
    return any(
        imp == tgt_pkg or tgt_fqn.startswith(f"{imp}.")
        for imp in src_imports
    )


def _apply_jvm_import_patches() -> None:
    try:
        from arcade_agent.parsers import java as java_mod
        from arcade_agent.parsers import kotlin as kotlin_mod
        from arcade_agent.parsers import multilang as multilang_mod
        from arcade_agent.parsers.graph import DependencyGraph, Edge
    except Exception:
        return

    if getattr(kotlin_mod.KotlinParser, "_aikit_patched", False):
        return

    orig_kotlin_parse = kotlin_mod.KotlinParser.parse
    orig_java_parse = java_mod.JavaParser.parse
    orig_merge_and_relink = getattr(multilang_mod, "merge_and_relink", None)
    orig_relink_edges = getattr(multilang_mod, "relink_edges", None)

    def _clean_jvm_edges(graph: DependencyGraph) -> DependencyGraph:
        """Drop false-positive import/extends/implements edges from external leaf collisions."""
        entities = graph.entities
        cleaned_edges: list[Edge] = []
        seen: set[tuple[str, str, str]] = set()

        for edge in graph.edges:
            if edge.relation in ("import", "extends", "implements"):
                src = entities.get(edge.source)
                tgt = entities.get(edge.target)
                if src is None or tgt is None:
                    continue
                if edge.relation == "import":
                    # An import edge must correspond to an explicit import, alias, package
                    # wildcard, or enclosing-type prefix — never merely same-package coincidence.
                    src_imports = src.imports or ()
                    aliases = (src.properties or {}).get("import_aliases") or {}
                    exact = edge.target in src_imports or edge.target in aliases.values()
                    if not exact:
                        if tgt.kind == "method":
                            continue
                        pkg_or_prefix = any(
                            imp == tgt.package or edge.target.startswith(f"{imp}.")
                            for imp in src_imports
                        )
                        if not pkg_or_prefix:
                            continue
                else:
                    if not _is_valid_jvm_target(src, tgt):
                        continue

            key = (edge.source, edge.target, edge.relation)
            if key not in seen:
                seen.add(key)
                cleaned_edges.append(edge)

        graph.edges = cleaned_edges
        return graph

    def _patched_kotlin_parse(self: object, files: list[Path], root: Path) -> DependencyGraph:
        graph = orig_kotlin_parse(self, files, root)
        return _clean_jvm_edges(graph)

    def _patched_java_parse(self: object, files: list[Path], root: Path) -> DependencyGraph:
        graph = orig_java_parse(self, files, root)
        return _clean_jvm_edges(graph)

    kotlin_mod.KotlinParser.parse = _patched_kotlin_parse  # type: ignore[method-assign]
    kotlin_mod.KotlinParser._aikit_patched = True  # type: ignore[attr-defined]
    java_mod.JavaParser.parse = _patched_java_parse  # type: ignore[method-assign]
    java_mod.JavaParser._aikit_patched = True  # type: ignore[attr-defined]

    if orig_relink_edges is not None:
        def _patched_relink_edges(graph: DependencyGraph) -> DependencyGraph:
            return _clean_jvm_edges(orig_relink_edges(graph))

        multilang_mod.relink_edges = _patched_relink_edges  # type: ignore[assignment]

    if orig_merge_and_relink is not None:
        def _patched_merge_and_relink(*graphs: DependencyGraph) -> DependencyGraph:
            return _clean_jvm_edges(orig_merge_and_relink(*graphs))

        multilang_mod.merge_and_relink = _patched_merge_and_relink  # type: ignore[assignment]
        try:
            from arcade_agent.tools import parse as parse_mod
            if hasattr(parse_mod, "merge_and_relink"):
                parse_mod.merge_and_relink = _patched_merge_and_relink  # type: ignore[assignment]
        except Exception:
            pass


_apply_jvm_import_patches()
