/*
 * Copyright 2024-2026 Embabel Pty Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package net.aikit.agent.ossmaintainer.domain

import java.time.Instant

/**
 * Typed GOAP state for the OSS maintainer agent.
 * Every type here is an immutable value placed on the Embabel blackboard;
 * the planner chains actions by their input and output types.
 */

/** A GitHub repository, e.g. `AIKitLLC/OffRadarJob`. */
data class RepoRef(
    val owner: String,
    val name: String,
) {
    val fullName: String get() = "$owner/$name"

    override fun toString(): String = fullName

    companion object {
        fun parse(fullName: String): RepoRef {
            val parts = fullName.trim().split("/")
            require(parts.size == 2 && parts.all { it.isNotBlank() }) { "Expected owner/name, got '$fullName'" }
            return RepoRef(parts[0], parts[1])
        }
    }
}

/** Goal input for OSM-TRIAGE: triage one issue in one repo. */
data class TriageRequest(
    val repo: RepoRef,
    val issueNumber: Int,
)

/** Read-only snapshot of an issue, as returned by the GitHub read port. */
data class IssueSnapshot(
    val repo: RepoRef,
    val number: Int,
    val title: String,
    val body: String,
    val author: String,
    val state: String,
    val labels: Set<String>,
    val isPullRequest: Boolean,
    val createdAt: Instant,
    /** Label names that already exist in the repository; the agent never creates labels. */
    val repoLabels: Set<String>,
)

/** Canonical triage categories, mapped to each repo's own label names. */
enum class TriageCategory {
    BUG,
    FEATURE,
    QUESTION,
    DOCS,
    SECURITY,
}

/** Why the agent decided what it decided. Kept for audit and for the dry-run log. */
data class LabelDecision(
    val category: TriageCategory,
    val matchedSignals: List<String>,
    /** The repo label chosen for this category, or null if the repo has no matching label. */
    val repoLabel: String?,
)

/** Output of the OSM-TRIAGE decision step. Pure data: nothing has been written yet. */
data class LabelProposal(
    val issue: IssueSnapshot,
    val labelsToAdd: Set<String>,
    val decisions: List<LabelDecision>,
    /** True when a human must look first (e.g. possible security report); no labels are proposed then. */
    val needsHuman: Boolean,
    val skipReason: String? = null,
)

enum class OutcomeMode {
    DRY_RUN,
    LIVE,
    BLOCKED,
    SKIPPED,
}

/** Goal type for OSM-TRIAGE (GOAP goal `IssueTriaged`). */
data class TriageOutcome(
    val proposal: LabelProposal,
    val mode: OutcomeMode,
    val appliedLabels: Set<String>,
    val notes: List<String>,
)

// ---- CP2+ goal types (declared now so the design is typed end to end; no actions yet) ----

/** Goal type for OSM-PR-FIRST-PASS (`PrSummarized`). A draft for a human reviewer; never posted. */
data class PrSummaryDraft(
    val repo: RepoRef,
    val number: Int,
    val summary: String,
    val risks: List<String>,
    val checklist: Map<String, Boolean>,
)

/** Goal type for OSM-STALE-NUDGE (`StaleNudgeDrafted`). Drafts only; never sent. */
data class StaleNudgeDraft(
    val repo: RepoRef,
    val number: Int,
    val daysInactive: Long,
    val draftText: String,
)

/** Goal type for OSM-RELEASE-NOTES (`ReleaseNotesDrafted`). */
data class ReleaseNotesDraft(
    val repo: RepoRef,
    val fromTag: String?,
    val toRef: String,
    val sections: Map<String, List<String>>,
)

/** Goal type for OSM-DEP-SUMMARY (`DepUpdateSummarized`). */
data class DepUpdateSummary(
    val repo: RepoRef,
    val number: Int,
    val dependency: String,
    val fromVersion: String?,
    val toVersion: String?,
    val breakingChangeSignals: List<String>,
    val ciGreen: Boolean?,
)
