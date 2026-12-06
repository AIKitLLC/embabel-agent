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
import os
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


def _maven_module_for_path(raw_path: str) -> str:
    """Extract the exact Maven module path from an entity's file_path.

    Examples:
        ``embabel-agent-api/src/main/kotlin/...`` -> ``embabel-agent-api``
        ``embabel-agent-rag/embabel-agent-rag-core/src/main/kotlin/...``
            -> ``embabel-agent-rag/embabel-agent-rag-core``
        ``/abs/repo/embabel-agent-common/embabel-agent-ai/src/main/java/...``
            -> ``embabel-agent-common/embabel-agent-ai``
    """
    norm = (raw_path or "").strip().replace("\\", "/")
    while norm.startswith("./"):
        norm = norm[2:]
    for marker in ("/src/main/", "/src/test/", "/src/"):
        idx = norm.find(marker)
        if idx > 0:
            prefix = norm[:idx].rstrip("/")
            # If file_path was absolute, strip everything before the first embabel-agent-* segment
            parts = [p for p in prefix.split("/") if p]
            for i, seg in enumerate(parts):
                if seg.startswith("embabel-agent"):
                    return "/".join(parts[i:])
            return "/".join(parts)
    parts = [p for p in norm.split("/") if p]
    return parts[0] if len(parts) > 1 else "(root)"


def _apply_fqn_recovery_patch() -> None:
    """Customize pkg recovery for multi-module JVM repos via env flags.

    - ``ARCADE_RECOVERY_MODE=maven-modules``: Level 1 inter-module recovery grouping
      entities by their actual Maven module path (e.g. ``embabel-agent-api``,
      ``embabel-agent-rag/embabel-agent-rag-core``) instead of collapsing all modules
      into shallow ``com.embabel.*`` buckets.
    - ``ARCADE_FQN_NAMES=1``: Preserve full JVM package FQN names (e.g.
      ``com.embabel.agent.core``) instead of stripped/title-cased short names.
    """
    try:
        from arcade_agent.algorithms.architecture import Architecture, Component
        from arcade_agent.tools import recover as recover_mod
    except Exception:
        return

    if getattr(recover_mod, "_aikit_fqn_patched", False):
        return

    orig_pkg_recovery = recover_mod._package_based_recovery

    def _fqn_package_recovery(dep_graph: object, depth: int | None = None) -> Architecture:
        mode = os.environ.get("ARCADE_RECOVERY_MODE", "").strip().lower()
        entities = getattr(dep_graph, "entities", {})

        if mode == "maven-modules" and entities:
            mod_groups: dict[str, list[str]] = {}
            for fqn, entity in entities.items():
                mod_name = _maven_module_for_path(getattr(entity, "file_path", "") or "")
                mod_groups.setdefault(mod_name, []).append(fqn)
            components = [
                Component(
                    name=mod_name,
                    responsibility=f"Maven module {mod_name}",
                    entities=sorted(mod_groups[mod_name]),
                )
                for mod_name in sorted(mod_groups.keys())
            ]
            return Architecture(
                components=components,
                rationale=f"Level 1 Maven multi-module grouping ({len(components)} modules with source entities).",
                algorithm="maven-modules",
            )

        if os.environ.get("ARCADE_FQN_NAMES", "").strip().lower() not in ("1", "true", "yes"):
            return orig_pkg_recovery(dep_graph, depth=depth)

        env_depth = os.environ.get("ARCADE_PKG_DEPTH", "").strip()
        effective_depth = depth
        if effective_depth is None and env_depth.isdigit() and int(env_depth) > 0:
            effective_depth = int(env_depth)

        all_pkgs = [e.package for e in entities.values() if getattr(e, "package", "")]
        common = recover_mod._common_prefix_segments(all_pkgs) if all_pkgs else []
        if effective_depth is None:
            effective_depth = recover_mod._auto_depth(all_pkgs, common)

        prefix = ".".join(common)
        raw_groups = recover_mod._build_package_groups(dep_graph, common, effective_depth)
        fqn_groups: dict[str, list[str]] = {}
        for key, member_fqns in raw_groups.items():
            if key == "(default)":
                full_key = "(default)"
            elif prefix and key != prefix and not key.startswith(f"{prefix}."):
                if common and key == common[-1]:
                    full_key = prefix
                else:
                    full_key = f"{prefix}.{key}"
            else:
                full_key = key
            fqn_groups.setdefault(full_key, []).extend(member_fqns)

        fqn_groups, reassigned_count = recover_mod._refine_facade_groups(dep_graph, fqn_groups)
        components = [
            Component(
                name=fqn_key,
                responsibility=f"FQN package group {fqn_key}",
                entities=sorted(fqn_groups[fqn_key]),
            )
            for fqn_key in sorted(fqn_groups.keys())
        ]
        return Architecture(
            components=components,
            rationale=(
                f"FQN package-based grouping (depth={effective_depth} "
                f"after common prefix '{prefix}')"
                + (
                    f" with dependency-affinity facade refinement ({reassigned_count} entities reassigned)."
                    if reassigned_count
                    else "."
                )
            ),
            algorithm="pkg-fqn",
        )

    recover_mod._package_based_recovery = _fqn_package_recovery  # type: ignore[assignment]
    recover_mod._aikit_fqn_patched = True  # type: ignore[attr-defined]


_apply_jvm_import_patches()
_apply_fqn_recovery_patch()
