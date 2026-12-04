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
import net.aikit.agent.ossmaintainer.domain.RepoRef
import net.aikit.agent.ossmaintainer.triage.Fixtures
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WriteGuardTest {

    private val live = OssMaintainerSettings(dryRun = false, liveRepos = setOf(Fixtures.repo))

    private fun proposal(labels: Set<String>, needsHuman: Boolean = false) =
        LabelProposal(Fixtures.issue("x"), labels, emptyList(), needsHuman)

    @Test
    fun `default settings never allow a live write`() {
        assertFalse(WriteGuard(OssMaintainerSettings()).check(proposal(setOf("bug"))).allowLiveWrite)
    }

    @Test
    fun `blocks labels missing from the repo`() {
        val v = WriteGuard(live).check(proposal(setOf("invented-label")))
        assertFalse(v.allowLiveWrite)
        assertTrue(v.reasons.any { it.contains("not present") })
    }

    @Test
    fun `blocks proposals that need a human`() {
        assertFalse(WriteGuard(live).check(proposal(setOf("bug"), needsHuman = true)).allowLiveWrite)
    }

    @Test
    fun `allows existing labels on allowlisted repo when live`() {
        assertTrue(WriteGuard(live).check(proposal(setOf("bug"))).allowLiveWrite)
    }

    @Test
    fun `repo ref parses owner and name`() {
        assertEquals(RepoRef("AIKitLLC", "OffRadarJob"), RepoRef.parse("AIKitLLC/OffRadarJob"))
    }
}
