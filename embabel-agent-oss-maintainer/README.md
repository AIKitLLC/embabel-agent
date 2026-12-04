# embabel-agent-oss-maintainer

GOAP agent (Embabel, Kotlin) that helps maintain open-source repositories:
issue triage, PR first pass, stale nudges, release notes drafts, dependency PR summaries.

- **Dry-run by default.** The only possible live write is adding labels that already exist, on allowlisted repos.
- No comments, closes, merges or pushes.
- Depends only on Apache-2.0 `embabel-agent-*` modules.
- Community module in the AIKitLLC fork; not an official Embabel artifact.

Design: [docs/DESIGN.md](docs/DESIGN.md).

```bash
mvn -pl embabel-agent-oss-maintainer -am install -DskipTests
mvn -pl embabel-agent-oss-maintainer test
```
