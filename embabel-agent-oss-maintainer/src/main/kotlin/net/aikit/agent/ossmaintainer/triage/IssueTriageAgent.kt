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
package net.aikit.agent.ossmaintainer.triage

import com.embabel.agent.api.annotation.AchievesGoal
import com.embabel.agent.api.annotation.Action
import com.embabel.agent.api.annotation.Agent
import net.aikit.agent.ossmaintainer.config.OssMaintainerSettings
import net.aikit.agent.ossmaintainer.domain.IssueSnapshot
import net.aikit.agent.ossmaintainer.domain.LabelProposal
import net.aikit.agent.ossmaintainer.domain.OutcomeMode
import net.aikit.agent.ossmaintainer.domain.TriageOutcome
import net.aikit.agent.ossmaintainer.domain.TriageRequest
import net.aikit.agent.ossmaintainer.github.GitHubReadPort
import net.aikit.agent.ossmaintainer.github.LabelWritePort
import net.aikit.agent.ossmaintainer.guard.WriteGuard

/**
 * OSM-TRIAGE. GOAP chain: TriageRequest -> IssueSnapshot -> LabelProposal -> TriageOutcome (goal `IssueTriaged`).
 * No LLM call; dry-run by default; the only possible write is adding existing labels, and only via [WriteGuard].
 */
@Agent(
    name = "OssMaintainerIssueTriage",
    description = "Triage a new GitHub issue by proposing labels (dry-run by default, label-only when live)",
)
class IssueTriageAgent(
    private val github: GitHubReadPort,
    private val labelWriter: LabelWritePort,
    private val settings: OssMaintainerSettings = OssMaintainerSettings(),
) {
    private val guard = WriteGuard(settings)

    @Action(description = "Read the issue and the repo's existing labels", readOnly = true)
    fun fetchIssue(request: TriageRequest): IssueSnapshot = github.issue(request.repo, request.issueNumber)

    @Action(description = "Decide labels with deterministic rules", readOnly = true)
    fun proposeLabels(issue: IssueSnapshot): LabelProposal = TriageRules.decide(issue, settings.maxLabelsPerIssue)

    @AchievesGoal(description = "IssueTriaged: labels proposed (dry-run) or applied (live, label-only)")
    @Action(description = "Apply labels only if the write guard allows it; otherwise record a dry-run outcome")
    fun applyOrRecord(proposal: LabelProposal): TriageOutcome {
        proposal.skipReason?.let {
            return TriageOutcome(proposal, OutcomeMode.SKIPPED, emptySet(), listOf(it))
        }
        val verdict = guard.check(proposal)
        if (!verdict.allowLiveWrite) {
            val mode = if (settings.dryRun) OutcomeMode.DRY_RUN else OutcomeMode.BLOCKED
            return TriageOutcome(proposal, mode, emptySet(), verdict.reasons)
        }
        labelWriter.addLabels(proposal.issue.repo, proposal.issue.number, proposal.labelsToAdd)
        return TriageOutcome(proposal, OutcomeMode.LIVE, proposal.labelsToAdd, listOf("labels added"))
    }
}
