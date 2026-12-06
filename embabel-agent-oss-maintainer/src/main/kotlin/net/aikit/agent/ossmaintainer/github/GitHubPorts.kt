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
package net.aikit.agent.ossmaintainer.github

import net.aikit.agent.ossmaintainer.domain.IssueSnapshot
import net.aikit.agent.ossmaintainer.domain.RepoRef

/**
 * Read-only access to GitHub. CP2 implements this over an MCP client
 * (GitHub MCP server) with a read-only, least-privilege token.
 */
interface GitHubReadPort {
    fun issue(repo: RepoRef, number: Int): IssueSnapshot
}

/**
 * The only write the MVP is allowed to perform: adding existing labels to an issue.
 * No comments, no close, no merge, no label creation. Calls must go through
 * [net.aikit.agent.ossmaintainer.guard.WriteGuard].
 */
interface LabelWritePort {
    fun addLabels(repo: RepoRef, issueNumber: Int, labels: Set<String>)
}

/** Default writer: records what would have been written and touches nothing. */
class RecordingLabelWriter : LabelWritePort {
    private val _calls = mutableListOf<Triple<RepoRef, Int, Set<String>>>()
    val calls: List<Triple<RepoRef, Int, Set<String>>> get() = _calls.toList()

    override fun addLabels(repo: RepoRef, issueNumber: Int, labels: Set<String>) {
        _calls += Triple(repo, issueNumber, labels)
    }
}
