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

import net.aikit.agent.ossmaintainer.domain.IssueSnapshot
import net.aikit.agent.ossmaintainer.domain.RepoRef
import java.time.Instant

/** Fake data only. No network, no tokens. */
object Fixtures {
    val repo = RepoRef("example-org", "example-repo")
    val repoLabels = setOf("bug", "enhancement", "question", "documentation", "good first issue")

    fun issue(
        title: String,
        body: String = "",
        labels: Set<String> = emptySet(),
        state: String = "open",
        isPullRequest: Boolean = false,
        repoLabels: Set<String> = this.repoLabels,
        number: Int = 1,
    ) = IssueSnapshot(
        repo = repo,
        number = number,
        title = title,
        body = body,
        author = "someone",
        state = state,
        labels = labels,
        isPullRequest = isPullRequest,
        createdAt = Instant.parse("2026-12-01T00:00:00Z"),
        repoLabels = repoLabels,
    )
}
