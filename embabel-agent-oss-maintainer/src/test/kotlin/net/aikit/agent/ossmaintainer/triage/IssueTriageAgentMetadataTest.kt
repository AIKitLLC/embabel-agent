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

import com.embabel.agent.api.annotation.support.AgentMetadataReader
import net.aikit.agent.ossmaintainer.domain.IssueSnapshot
import net.aikit.agent.ossmaintainer.domain.RepoRef
import net.aikit.agent.ossmaintainer.github.GitHubReadPort
import net.aikit.agent.ossmaintainer.github.RecordingLabelWriter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

/** Checks that Embabel reads the agent as a GOAP agent: 3 actions, 1 goal. */
class IssueTriageAgentMetadataTest {

    private val noNetwork = object : GitHubReadPort {
        override fun issue(repo: RepoRef, number: Int): IssueSnapshot = error("not called")
    }

    @Test
    fun `agent metadata exposes the OSM-TRIAGE action chain and goal`() {
        val scope = AgentMetadataReader().createAgentMetadata(IssueTriageAgent(noNetwork, RecordingLabelWriter()))
        assertNotNull(scope)
        assertEquals(3, scope!!.actions.size)
        assertEquals(1, scope.goals.size)
    }
}
