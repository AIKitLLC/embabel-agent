# ARCADE 2-Level FQN Score Optimization Playbook

This playbook guides human contributors and autonomous agents on how to **measure, protect, and continuously improve** the architecture score across all modules of `AIKitLLC/embabel-agent`.

---

## 1. How the 2-Level ARCADE FQN Score Works

Running `scripts/arcade_check.py --levels both` with `scripts/arcade_agent_patch/sitecustomize.py` parses the Java + Kotlin codebase once (`~1.0–1.5s`) and evaluates **two architectural levels**:

1. **Level 1 — Inter-Module (between real Maven modules)**:
   - Recovers every real Maven module containing parsed `src/main` Java/Kotlin entities (`ARCADE_RECOVERY_MODE=maven-modules` → `52` modules at baseline `6fd31eb`).
   - Verifies 5-layer dependency direction (`test-support -> autoconfigure -> extensions -> core -> foundation`), explicit `forbid` rules, `no_cycles: true`, and `0` unmapped entities in `architecture.spec.json`.
   - Computes inter-module smells and coupling metrics (`106` inter-module edges, `0` inter-module cycles at baseline).
2. **Level 2 — Per-Module FQN (inside each real Maven module)**:
   - Slices the dependency graph per Maven module (only entities and edges internal to that module).
   - Groups internal entities by **exact full JVM package FQN** (`com.embabel.agent.core`, `com.embabel.agent.rag.filter`, …) — never stripped or title-cased short names.
   - Detects intra-module FQN dependency cycles, concern overload, and scattered functionality per module.

Both levels feed into the deterministic CI score & delta pipeline (`scripts/ci_pr_report.py` + `.github/workflows/ci-full.yml` + `.github/workflows/arcade-agent-analysis.yml`), alongside `Redteam Doctrine Gate` (`.github/workflows/redteam-doctrine.yml`).

---

## 2. Measured Baseline (`6fd31eb` — Run `#47618298630`)

| Metric | Baseline Value | Optimization Goal |
|---|---:|---|
| Parsed entities (`exclude_tests=true`) | `7,114` (`0` unmapped) | Maintain `0` unmapped |
| Level 1: Real Maven modules with source | `52` (`29` spec components) | Keep every new module mapped in `architecture.spec.json` |
| Level 1: Inter-module dependency cycles | `0` | **Hard invariant: always `0`** |
| Level 1: Spec conformance errors | `0` | **Hard invariant: always `0`** |
| Level 1: Inter-module smells (`high`) | `30` (`8` high) | Monotonically decrease; `0` new smells |
| Level 2: Per-module FQN smells (`high`) | `122` (`65` high) across `52` modules | Monotonically ratchet down per PR |
| Redteam Doctrine verdict | `PASS` (`0` zero-tolerance hits) | **Hard invariant: always `PASS`** |

### Modules with Intra-Module FQN Cycles (Highest ROI Targets)

1. **`embabel-agent-api`** (`56` smells / `35` high, `106` FQN packages, `524` pkg edges) — large cycle across `com.embabel.agent.api.*`, `com.embabel.agent.core.*`, `com.embabel.agent.spi.*`.
2. **`embabel-agent-rag/embabel-agent-rag-core`** (`10` smells / `8` high, `10` FQN packages) — cycle across `rag.filter`, `rag.ingestion`, `rag.model`, `rag.service` (+2).
3. **`embabel-agent-common/embabel-agent-ai`** (`14` smells / `6` high, `15` FQN packages) — cycle across `classification`, `decision`, `decision.spi`, `model`.
4. **`embabel-agent-mcp/embabel-agent-mcpserver`** (`6` smells / `1` high, `10` FQN packages) — cycle across `mcpserver`, `mcpserver.async`, `mcpserver.health`, `mcpserver.sync`.
5. **`embabel-agent-rag/embabel-agent-rag-pipeline`** (`5` smells / `2` high, `8` FQN packages) — cycle across `agent.event`, `rag.service`, `rag.tools`.
6. **`embabel-agent-code`** (`3` smells / `0` high) — cycles `(tools.api, tools.ci, tools.jvm)` and `(domain.library.code, coding.tools.git)`.
7. **`embabel-agent-skills`** (`4` smells / `2` high) — 2-package cycle `(skills, skills.support)`.
8. **`embabel-agent-shell`** (`4` smells / `3` high) — 2-package cycle `(shell, shell.config)`.

---

## 3. Safe Refactoring Playbook for Agents (Increase Score Without Breaking APIs)

Follow these rules so architecture improvements remain **clean, reviewable, and upstream-friendly**:

1. **One cycle / one module per PR**: Never mix unrelated multi-module refactors into a bug-fix PR. Keep diffs small and reviewable (respect `.redteam/policy.json` `maxFileAddedLines: 800`).
2. **Invert `support`/`config`/`impl` back-edges first (lowest risk, fastest score gain)**:
   - If package `foo` imports a concrete class from `foo.support` or `foo.config` while `foo.support` implements interfaces in `foo`, extract a minimal interface or factory hook into `foo` (or `foo.spi`) so dependencies point **strictly one way**: `foo.support -> foo` (or `foo.config -> foo`).
   - Start with 2-package cycles (`embabel-agent-skills`, `embabel-agent-shell`, `embabel-agent-code`) before tackling `embabel-agent-api`.
3. **Keep model/event/SPI packages strictly leaf-only**:
   - Packages like `*.model`, `*.event`, `*.spi`, `*.filter` should never import `*.service`, `*.ingestion`, `*.tools`, or `*.support`.
4. **Preserve binary & source compatibility for public APIs**:
   - When moving an internal helper breaks a cycle, keep public type signatures intact or use `@Deprecated` typealiases/delegates where external callers could depend on them.
   - Always run the full touched module test suite (`mvn -pl <module> -B -ntp -Dmaven.gitcommitid.skip=true spotless:check test`).
5. **Never game the metrics**:
   - Do **not** merge unrelated packages into a single giant package to hide a cycle (that worsens `Concern Overload` and cohesion).
   - Do **not** relax `architecture.spec.json`, `.redteam/policy.json`, or `scripts/arcade_check.py` thresholds to make a failing change pass.

---

## 4. Measuring Before/After Score Delta Locally

Compare your branch against `origin/main` before opening a PR:

```bash
# Baseline snapshot on main (or from latest CI artifact arcade-spec-conformance)
# Current branch 2-level FQN check:
PYTHONPATH=scripts/arcade_agent_patch ARCADE_RECOVERY_MODE=maven-modules ARCADE_FQN_NAMES=1 \
  python3 scripts/arcade_check.py \
    --repo-root . \
    --languages java,kotlin \
    --levels both \
    --base-ref origin/main \
    --fail-on error \
    --json-out .arcade-out/arcade-spec-report.json \
    --summary-out .arcade-out/arcade-spec-summary.md
```

Paste the before/after delta for every touched module into your PR description:

```markdown
### Architecture Score Delta (ARCADE 2-Level FQN)
- **Level 1 (Inter-Module):** 52 modules, 0 cycles, 0 spec errors (unchanged)
- **Level 2 (`<module>`):** smells `X -> Y` (high `A -> B`), FQN cycles `C -> D`
- **Gates:** `test_arcade_check.py` PASS · `Redteam Doctrine` PASS · `mvn -pl <module> test` PASS
```
