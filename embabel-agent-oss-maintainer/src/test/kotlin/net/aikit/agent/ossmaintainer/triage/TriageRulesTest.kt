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

import net.aikit.agent.ossmaintainer.domain.TriageCategory
import net.aikit.agent.ossmaintainer.triage.Fixtures.issue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TriageRulesTest {

    @Test
    fun `crash report gets bug label`() {
        val p = TriageRules.decide(issue("App crashes on startup", "Stack trace: NullPointerException"))
        assertEquals(setOf("bug"), p.labelsToAdd)
        assertFalse(p.needsHuman)
        assertNull(p.skipReason)
    }

    @Test
    fun `feature request maps to the repo's enhancement label`() {
        val p = TriageRules.decide(issue("Feature request: add support for dark mode"))
        assertEquals(setOf("enhancement"), p.labelsToAdd)
    }

    @Test
    fun `question detected from title only`() {
        val p = TriageRules.decide(issue("How do I configure the API base URL?"))
        assertTrue("question" in p.labelsToAdd)
    }

    @Test
    fun `docs typo gets documentation label`() {
        val p = TriageRules.decide(issue("Typo in README install section"))
        assertEquals(setOf("documentation"), p.labelsToAdd)
    }

    @Test
    fun `uses repo alias when canonical label is missing`() {
        val p = TriageRules.decide(issue("Please add CSV export", repoLabels = setOf("feature", "kind/bug")))
        assertEquals(setOf("feature"), p.labelsToAdd)
    }

    @Test
    fun `never proposes a label that does not exist in the repo`() {
        val p = TriageRules.decide(issue("Build is broken", repoLabels = setOf("wontfix")))
        assertTrue(p.labelsToAdd.isEmpty())
        val bug = p.decisions.single { it.category == TriageCategory.BUG }
        assertNull(bug.repoLabel)
    }

    @Test
    fun `possible security report is handed to a human with no public label`() {
        val p = TriageRules.decide(issue("XSS vulnerability in login form", "error when injecting script"))
        assertTrue(p.needsHuman)
        assertTrue(p.labelsToAdd.isEmpty())
    }

    @Test
    fun `respects max labels`() {
        val p = TriageRules.decide(
            issue("Error in docs example? feature request too", "bug bug, documentation, would be nice"),
            maxLabels = 1,
        )
        assertEquals(1, p.labelsToAdd.size)
    }

    @Test
    fun `skips already labeled issues, closed issues and pull requests`() {
        assertNotNull(TriageRules.decide(issue("Crash", labels = setOf("bug"))).skipReason)
        assertNotNull(TriageRules.decide(issue("Crash", state = "closed")).skipReason)
        assertNotNull(TriageRules.decide(issue("Crash", isPullRequest = true)).skipReason)
    }

    @Test
    fun `no signal means no label`() {
        val p = TriageRules.decide(issue("Thanks for the project", "Great work."))
        assertTrue(p.labelsToAdd.isEmpty())
        assertTrue(p.decisions.isEmpty())
    }
}
