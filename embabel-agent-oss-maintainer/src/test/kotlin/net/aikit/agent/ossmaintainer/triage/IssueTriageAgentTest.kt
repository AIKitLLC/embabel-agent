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

import net.aikit.agent.ossmaintainer.config.OssMaintainerSettings
import net.aikit.agent.ossmaintainer.domain.IssueSnapshot
import net.aikit.agent.ossmaintainer.domain.OutcomeMode
import net.aikit.agent.ossmaintainer.domain.RepoRef
import net.aikit.agent.ossmaintainer.domain.TriageRequest
import net.aikit.agent.ossmaintainer.github.GitHubReadPort
import net.aikit.agent.ossmaintainer.github.RecordingLabelWriter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class IssueTriageAgentTest {

    private val fakeGitHub = object : GitHubReadPort {
        override fun issue(repo: RepoRef, number: Int): IssueSnapshot =
            Fixtures.issue("Login fails with error 500", number = number)
    }

    private fun run(agent: IssueTriageAgent) =
        agent.applyOrRecord(agent.proposeLabels(agent.fetchIssue(TriageRequest(Fixtures.repo, 42))))

    @Test
    fun `default settings are dry-run and write nothing`() {
        val writer = RecordingLabelWriter()
        val outcome = run(IssueTriageAgent(fakeGitHub, writer))
        assertEquals(OutcomeMode.DRY_RUN, outcome.mode)
        assertEquals(setOf("bug"), outcome.proposal.labelsToAdd)
        assertTrue(outcome.appliedLabels.isEmpty())
        assertTrue(writer.calls.isEmpty())
    }

    @Test
    fun `live mode on a repo outside the allowlist is blocked`() {
        val writer = RecordingLabelWriter()
        val outcome = run(IssueTriageAgent(fakeGitHub, writer, OssMaintainerSettings(dryRun = false)))
        assertEquals(OutcomeMode.BLOCKED, outcome.mode)
        assertTrue(writer.calls.isEmpty())
    }

    @Test
    fun `live mode on an allowlisted repo adds labels only`() {
        val writer = RecordingLabelWriter()
        val settings = OssMaintainerSettings(dryRun = false, liveRepos = setOf(Fixtures.repo))
        val outcome = run(IssueTriageAgent(fakeGitHub, writer, settings))
        assertEquals(OutcomeMode.LIVE, outcome.mode)
        assertEquals(listOf(Triple(Fixtures.repo, 42, setOf("bug"))), writer.calls)
    }
}
