# Agents (`AIKitLLC/embabel-agent` Fork)

This file defines repository-specific rules for all coding and maintainer agents working on the `AIKitLLC/embabel-agent` fork (alongside upstream [CLAUDE.md](CLAUDE.md) and org-level [AIKitLLC/.github/AGENTS.md](https://github.com/AIKitLLC/.github)). Repository-specific rules here win on conflict for fork operations.

## 1. Review Doctrine & Deterministic Gates (No LLM Judge)

Every pull request on this fork is evaluated by three deterministic, reproducible gates — **zero LLM judge**:

1. **Arcade Architecture Analysis** (`.github/workflows/arcade-agent-analysis.yml`, `arcade-agent==0.4.2`):
   - **Level 1 (Inter-Module)**: All real Maven modules (`ARCADE_RECOVERY_MODE=maven-modules`) plus 5-layer spec conformance (`architecture.spec.json`: `test-support -> autoconfigure -> extensions -> core -> foundation`, `no_cycles: true`, `0` unmapped entities).
   - **Level 2 (Per-Module FQN)**: Intra-module package architecture inside **every Maven module**, using full JVM package FQN names (e.g., `com.embabel.agent.rag.filter` — never stripped short names).
2. **ArcadeAttest Decision Gate** (`.github/workflows/ci-full.yml`, `.arcade-attest/decision-record.json`, `scripts/ci_pr_report.py`):
   - Produces unified longitudinal score & delta reports (`embabel-ci-score-report@1`).
3. **Redteam Doctrine Gate** (`.github/workflows/redteam-doctrine.yml`, `.redteam/policy.json`, pinned `AIKitLLC/redteam-doctrine@005aa720`):
   - Deterministic `pass` / `warn` / `block` verdict; zero tolerance for `unresolvedSymbols`, `secretsFound`, `unmappedClaims`, and `newSmells`.

Rules:
- Every claim in a PR description must map to verifiable evidence (a test name, JSON report field, workflow run URL, or commit SHA).
- Agents may open pull requests targeting `AIKitLLC/embabel-agent` (`main`); **agents never merge and never push upstream (`embabel/embabel-agent`)**. The owner merges.

## 2. Repo-Wide Score Optimization Mandate

**Every agent task MUST leave the repository's architecture and quality score equal or strictly better than baseline — never worse.**

### Hard No-Regression Floor (Blocking)
- **Level 1 (Inter-Module)**:
  - `0` inter-module dependency cycles across all real Maven modules (`52` modules with parsed source at baseline `6fd31eb`).
  - `0` `architecture.spec.json` errors (`layer-violation`, `forbidden-dependency`, `dependency-cycle`, `unmapped_entities == 0`).
- **Level 2 (Per-Module FQN)**:
  - Do **not** introduce any new intra-module FQN package cycle or `high`-severity smell in any touched module.
  - When adding new classes/packages, place interfaces/contracts in `api`/`spi` packages and implementations in `support`/`internal` packages with strictly one-way dependencies.
- **Doctrine & Build**:
  - `Redteam Doctrine` verdict = `pass` (`0` `BLOCK`, `0` secrets, `0` unresolved symbols).
  - Test-first (failing test -> minimal fix -> green `mvn -pl <module> -B verify` + `spotless:check` on JDK 21).

### Active Score-Improvement Priorities (Measured Baseline @ `6fd31eb`, Run `#47618298630`)
When executing refactoring, hygiene, or bug-fix tasks in a module, opportunistically reduce Level 2 FQN smells/cycles without breaking public binary compatibility:

| Priority | Module | Baseline (Entities / FQN Pkgs) | Current Level 2 Findings | Target Direction |
|---|---|---:|---|---|
| **P1** | `embabel-agent-api` | 3,874 / 106 | `56` smells (`35` high), 60-pkg FQN cycle | Break `api` ↔ `core` / `spi` / `support` cycles via narrow interfaces |
| **P1** | `embabel-agent-rag/embabel-agent-rag-core` | 484 / 10 | `10` smells (`8` high), 6-pkg FQN cycle | Decouple `rag.model`/`rag.filter` from `rag.ingestion`/`rag.service` |
| **P2** | `embabel-agent-common/embabel-agent-ai` | 689 / 15 | `14` smells (`6` high), 4-pkg FQN cycle | Keep `decision.spi`/`model` leaf-only (no back-edges to `classification`/`decision`) |
| **P2** | `embabel-agent-mcp/embabel-agent-mcpserver` | 145 / 10 | `6` smells (`1` high), 4-pkg FQN cycle | Separate shared MCP contracts from `async`/`sync`/`health` adapters |
| **P2** | `embabel-agent-rag/embabel-agent-rag-pipeline` | 143 / 8 | `5` smells (`2` high), 3-pkg FQN cycle | Keep `agent.event` leaf-only; break cycle with `rag.service`/`rag.tools` |
| **P3** | `embabel-agent-code`, `embabel-agent-skills`, `embabel-agent-shell` | 92–206 / 4–7 | `3–4` smells each, small 2–3 pkg cycles | Quick wins: invert `*.support` / `*.config` back-edges |

Full engineering playbook, refactor patterns, and score-ratchet rules: see [docs/ARCADE-OPTIMIZATION.md](docs/ARCADE-OPTIMIZATION.md).

## 3. Mandatory Pre-PR Verification Checklist

Run locally before opening or updating any PR:

```bash
# 1. Self-tests for ARCADE 2-level checker & CI score reporter
python3 scripts/test_arcade_check.py
python3 scripts/test_ci_pr_report.py

# 2. 2-Level ARCADE FQN check (Level 1 inter-module + Level 2 per-module FQN)
PYTHONPATH=scripts/arcade_agent_patch ARCADE_RECOVERY_MODE=maven-modules ARCADE_FQN_NAMES=1 \
  python3 scripts/arcade_check.py \
    --repo-root . \
    --languages java,kotlin \
    --levels both \
    --fail-on error \
    --json-out .arcade-out/arcade-spec-report.json \
    --summary-out .arcade-out/arcade-spec-summary.md

# 3. Targeted Maven build + tests + formatting (JDK 21)
mvn -pl <touched-module> -B -ntp -Dmaven.gitcommitid.skip=true spotless:check test
```

Include a concise **Before → After Score Delta** block in every PR description showing:
- Level 1 inter-module modules / cycles / conformance errors
- Level 2 per-module FQN smells (`total` / `high` / `cycle_count`) for every touched module
- Exact Maven test pass counts and formatting result.
