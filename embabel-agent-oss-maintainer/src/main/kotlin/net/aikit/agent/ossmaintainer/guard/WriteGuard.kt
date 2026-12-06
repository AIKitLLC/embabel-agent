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
package net.aikit.agent.ossmaintainer.guard

import net.aikit.agent.ossmaintainer.config.OssMaintainerSettings
import net.aikit.agent.ossmaintainer.domain.LabelProposal

/** Result of the guard check: either allowed, or blocked with reasons. */
data class GuardVerdict(
    val allowLiveWrite: Boolean,
    val reasons: List<String>,
)

/**
 * Single choke point for GitHub writes. Live writes are allowed only when every check passes;
 * otherwise the caller must stay in dry-run.
 */
class WriteGuard(private val settings: OssMaintainerSettings) {

    fun check(proposal: LabelProposal): GuardVerdict {
        val reasons = mutableListOf<String>()
        if (settings.dryRun) reasons += "dry-run is on (default)"
        if (proposal.issue.repo !in settings.liveRepos) reasons += "repo ${proposal.issue.repo} is not in liveRepos"
        if (proposal.needsHuman) reasons += "proposal needs a human first"
        if (proposal.labelsToAdd.isEmpty()) reasons += "no labels to add"
        if (proposal.labelsToAdd.size > settings.maxLabelsPerIssue) {
            reasons += "too many labels (${proposal.labelsToAdd.size} > ${settings.maxLabelsPerIssue})"
        }
        val unknown = proposal.labelsToAdd - proposal.issue.repoLabels
        if (unknown.isNotEmpty()) reasons += "labels not present in repo: ${unknown.sorted()}"
        return GuardVerdict(allowLiveWrite = reasons.isEmpty(), reasons = reasons)
    }
}
