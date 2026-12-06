# embabel-agent-oss-maintainer — Design (CP1 OSM-DESIGN)

Status: **draft for review** (Architecture + Security review requested). Date: 2026-12-05.
Owner (R): Opensource director agent. Accountable (A): CTO. Consulted (C): Architecture expert, Security expert.

> Community module in the AIKitLLC fork of `embabel/embabel-agent` (Apache-2.0).
> Not an official Embabel artifact. Not published anywhere; first publication of any artifact is a separate, gated decision.

## 1. Goal

A GOAP agent that helps maintainers of small public repositories keep up with incoming work:
triage new issues, give PRs a first pass, draft stale nudges, draft release notes, summarize dependency PRs.

**MVP rule: every GitHub effect is either a local draft or "add an existing label".**
The agent never comments, closes, merges, pushes, creates labels, or edits issue/PR text.

## 2. Chosen approach

| Option | Summary | Decision |
|---|---|---|
| A — module in fork (`ADR-A MODULE-IN-FORK`) | New self-contained Maven module `embabel-agent-oss-maintainer`, one `<module>` line in the root POM, branch `feat/oss-maintainer` | **Chosen** (matches the owner's instruction "fork and add one module") |
| B — separate repo (`ADR-B STANDALONE-REPO`) | Standalone repo depending on published `embabel-agent-*` artifacts | Fallback. The module is kept self-contained (own package `net.aikit.agent.ossmaintainer`, no edits to other modules) so it can move to B without code changes if upstream drift becomes painful |
| C — patch the core planner (`ADR-C CORE-PATCH`) | Change Embabel GOAP internals | Rejected (high risk, no need) |

Upstream drift: the fork is 4 commits ahead / 61 behind `embabel/embabel-agent` (checked 2026-12-04).
`main` is not touched by this work. Syncing upstream is a **separate follow-up PR** on its own branch.

## 3. Platform

- **JDK 21** — confirmed from `com.embabel.build:embabel-build-parent:2.0.4-SNAPSHOT`:
  `java.version=21`, `maven.compiler.source/target=21`, Kotlin `jvmTarget=${maven.compiler.target}` (21).
  CI uses Temurin 21.
- Kotlin 2.2.21, Spring Boot 4.1.0 (managed by the build parent).
- Dependencies: **only** `com.embabel.agent:embabel-agent-api` (Apache-2.0; transitively `embabel-agent-ai` and `com.embabel.common:embabel-common-*`, Apache-2.0), which already brings
  the Spring AI MCP client (`spring-ai-starter-mcp-client`, `McpSyncClient`) and Embabel's `McpToolGroup`.
- **Forbidden**: Embabel Worlds, Embabel Me, `appliance`, `publisher`, `world.yml` / `realms.yml`
  (closed/commercial or out of scope). Enforced by the module CI "Dependency guard" step and by review
  (`mvn -pl embabel-agent-oss-maintainer dependency:tree`).
  Note: `WorldState` in `embabel-agent-api` is the GOAP planning concept, unrelated to Worlds.

## 4. Typed state (blackboard domain model)

All types are immutable Kotlin data classes in `net.aikit.agent.ossmaintainer.domain` (`Model.kt`).

| Type | Role |
|---|---|
| `RepoRef` | `owner/name` |
| `TriageRequest` | OSM-TRIAGE input: repo + issue number |
| `IssueSnapshot` | Read-only issue view + the repo's existing label names |
| `LabelDecision` | Per-category audit record: matched signals, chosen repo label (or none) |
| `LabelProposal` | Labels to add + decisions + `needsHuman` + `skipReason`. Nothing written yet |
| `TriageOutcome` | Goal type for `IssueTriaged`: mode `DRY_RUN` / `LIVE` / `BLOCKED` / `SKIPPED`, applied labels, notes |
| `PrSummaryDraft` | Goal type for `PrSummarized` (CP2+) |
| `StaleNudgeDraft` | Goal type for `StaleNudgeDrafted` (CP2+) |
| `ReleaseNotesDraft` | Goal type for `ReleaseNotesDrafted` (CP2+) |
| `DepUpdateSummary` | Goal type for `DepUpdateSummarized` (CP2+) |

## 5. GOAP goals, actions, conditions

The planner chains actions by input/output types (preconditions = required types on the blackboard;
effects = returned type). Goals are `@AchievesGoal` actions.

| Code | GOAP goal | Action chain (types) | GitHub effect | CP |
|---|---|---|---|---|
| OSM-TRIAGE (issue labels) | `IssueTriaged` | `TriageRequest` → `fetchIssue` → `IssueSnapshot` → `proposeLabels` → `LabelProposal` → `applyOrRecord` → `TriageOutcome` | dry-run: none. live: add existing labels via `WriteGuard` | **CP1 skeleton**, CP2 dry-run on P1, CP3 live |
| OSM-PR-FIRST-PASS (PR summary) | `PrSummarized` | `PrRef` → `fetchPr` (diff stats, files, CI status) → `PrSummaryDraft` | none (draft file only) | CP2+ |
| OSM-STALE-NUDGE (stale items) | `StaleNudgeDrafted` | `RepoRef` → `listInactive` → `StaleNudgeDraft[]` | none (drafts only, never sent) | CP2+ |
| OSM-RELEASE-NOTES (release notes) | `ReleaseNotesDrafted` | `RepoRef` + last tag → `listMergedPrs` → `ReleaseNotesDraft` | none (draft only) | CP2+ |
| OSM-DEP-SUMMARY (dependency PRs) | `DepUpdateSummarized` | Dependabot `PrRef` → `fetchPr` + changelog → `DepUpdateSummary` | none (draft only) | CP2+ |

Conditions (explicit, enforced in code, not only in prompts):

| Condition | Where | Effect |
|---|---|---|
| `isOpenUnlabeledIssue` | `TriageRules.skipReason` | PRs, closed issues and issues a human already labeled are skipped |
| `labelExistsInRepo` | `TriageRules` + `WriteGuard` | Never propose or write a label the repo does not already have |
| `possibleSecurityReport` | `TriageRules` (SECURITY signals) | `needsHuman = true`, **no public label**; route to private reporting |
| `liveWriteAllowed` | `WriteGuard.check` | Requires `dryRun = false` AND repo in `liveRepos` AND not `needsHuman` AND 1..`maxLabelsPerIssue` labels, all existing |

Actions `fetchIssue` and `proposeLabels` are `readOnly = true`. Only `applyOrRecord` can write, and only through `LabelWritePort`.

## 6. GitHub access

- Transport (CP2): GitHub's official MCP server `github/github-mcp-server` (MIT; latest release v2.3.0, checked 2026-12-04)
  through the Spring AI MCP client already in `embabel-agent-api`, wrapped in an Embabel `McpToolGroup`
  with a **tool allowlist filter** (read tools only for dry-run; plus the single "add labels to issue" tool for live).
  The module only sees two ports: `GitHubReadPort` (read) and `LabelWritePort` (add labels).
- **Dry-run token (CP2)**: fine-grained, read-only, scoped to the 3 pilot repos:
  `metadata:read`, `issues:read`, `pull_requests:read`, `contents:read`.
- **Live label-only (CP3)**: the same plus **`issues:write` on the pilot repos only**. Nothing else.
- Token identity: a dedicated bot/machine identity managed by the CTO. **Never the owner's personal PAT**,
  never a personal account for automated writes. Stored only as a CTO-managed secret (GitHub Actions / Cloudflare).
- Never in code, docs, logs, PR text or chat. The settings object has no token field by design.
- Creating a GitHub App / bot account / token / secret is **Tier B** (owner GO + Security PASS). Not done in CP1.

## 7. Modes

| Mode | Default | What happens |
|---|---|---|
| Dry-run | **Yes** (`OssMaintainerSettings.dryRun = true`, `liveRepos = ∅`) | Reads (from fakes in CP1, MCP in CP2); writes nothing; outcome logged as `DRY_RUN` with reasons |
| Live label-only | No | Needs `dryRun = false` + repo in `liveRepos` + Security PASS at CP3 + owner-approved token |

A misconfiguration (live on, repo not allowlisted) yields `BLOCKED`, never a write.

## 8. LLM choice ($0 constraint)

- CP1/CP2: **no LLM**. OSM-TRIAGE uses deterministic rules (`TriageRules`) — reproducible, testable, $0.
- Later: an optional LLM classifier behind the same `LabelProposal` type, rules kept as fallback and test oracle.
  Candidates: a free/local model (e.g. ONNX/Ollama class, via existing Embabel modules) or an already-approved budget.
- **Open question (Tier B):** any new paid LLM API key needs owner GO + CFO; spend cap for this project is $0 until then.

## 9. Guardrails (summary)

1. Draft/label-only. No comment, close, merge, push, label creation, or text edits.
2. Dry-run default; live needs explicit allowlist + Security PASS.
3. Labels must already exist in the repo; max labels per issue (default 2).
4. Possible security reports: no public label, human first.
5. Skip PRs, closed issues, already-labeled issues (never override a human).
6. Least-privilege token, CTO-managed, never the owner's PAT, never logged.
7. OSS-only dependencies (CI dependency guard).
8. Agents do not merge. Every PR: Security PASS on the head SHA, then the owner merges.

## 10. Checkpoints

| CP | Due (America/Chicago) | Exit criteria |
|---|---|---|
| CP1 OSM-DESIGN | 2026-12-05 18:00 | This doc + skeleton PR on `feat/oss-maintainer` (open, not merged), module compiles, OSM-TRIAGE unit tests green |
| CP2 OSM-DRYRUN | 2026-12-07 18:00 | MCP-backed `GitHubReadPort` (read-only token from CTO), OSM-TRIAGE dry-run over open issues of P1 OSM-PILOT-AGUL, output log posted; CI green |
| CP3 OSM-LIVE-LABEL | 2026-12-09 18:00 | Security PASS on the head SHA, `issues:write` token on pilots, label-only live on P1, metric baseline posted |

Pilots: P1 OSM-PILOT-AGUL `AIKitLLC/Adaptive-Generative-UI-Library-AGUL`, P2 OSM-PILOT-CFADMIN `AIKitLLC/cloudflare-admin-template`,
P3 OSM-PILOT-OFFRADAR `AIKitLLC/OffRadarJob`.

## 11. Metrics (definitions only — no targets until the CP3 baseline)

| Metric | Definition | Source |
|---|---|---|
| M-LABEL24 (label coverage) | % of new issues (opened in window) with ≥1 label within 24h of creation | GitHub issues + timeline events |
| M-FIRST-RESP (first response) | Median time from issue/PR creation to first non-author human comment or review | GitHub timeline |
| M-PR-REVIEW (PR review latency) | Median time from PR open to first review | GitHub reviews |
| M-PRECISION (triage precision) | Of labels proposed in dry-run, % accepted unchanged by a human maintainer | dry-run log vs final labels |
| M-STALE (stale backlog) | Count of open issues/PRs with no activity for > N days (N set at CP3) | GitHub search |
| M-DRAFT-USE (draft usage) | Drafts (PR summary, nudge, release notes) used verbatim or with minor edits / drafts produced | maintainer log |

No numbers are claimed until the CP3 baseline is measured.

## 12. Open questions / asks

- **CTO:** create and hold the read-only fine-grained token for CP2 (pilot repos only); decide identity (bot account vs GitHub App) — Tier B.
- **CTO:** confirm option A (module in fork) vs B fallback; schedule the upstream sync PR (behind 61) on a separate branch.
- **Architecture:** review typed state + GOAP chain; MCP transport choice (official GitHub MCP server vs a thin REST port).
- **Security:** review guardrails, token scopes, security-report handling; PASS on the PR head SHA.
- **Owner (Tier B, only when needed):** bot identity/App, any paid LLM key, first publication of an artifact.
