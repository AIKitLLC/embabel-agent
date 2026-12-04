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
import net.aikit.agent.ossmaintainer.domain.LabelDecision
import net.aikit.agent.ossmaintainer.domain.LabelProposal
import net.aikit.agent.ossmaintainer.domain.TriageCategory

/**
 * Deterministic, non-LLM label decision for OSM-TRIAGE ($0 baseline).
 * An LLM classifier may be added later behind the same output type; these rules stay
 * as the fallback and as the test oracle.
 */
object TriageRules {

    private val signals: Map<TriageCategory, List<Regex>> = mapOf(
        TriageCategory.SECURITY to listOf(
            "\\bsecurity\\b", "\\bvulnerab", "\\bcve-\\d", "\\bxss\\b", "\\bsql injection\\b",
            "\\bleak(ed)? (token|secret|key)", "\\brce\\b",
        ).map { it.toRegex(RegexOption.IGNORE_CASE) },
        TriageCategory.BUG to listOf(
            "\\bbug\\b", "\\berror\\b", "\\bexception\\b", "\\bcrash", "\\bfails?\\b", "\\bfailing\\b",
            "\\bbroken\\b", "\\bstack ?trace\\b", "\\bregression\\b", "\\bdoes ?n[o']t work\\b",
        ).map { it.toRegex(RegexOption.IGNORE_CASE) },
        TriageCategory.FEATURE to listOf(
            "\\bfeature request\\b", "\\badd support\\b", "\\bwould be nice\\b", "\\bproposal\\b",
            "\\benhancement\\b", "\\bplease add\\b", "\\bsupport for\\b",
        ).map { it.toRegex(RegexOption.IGNORE_CASE) },
        TriageCategory.DOCS to listOf(
            "\\bdocs?\\b", "\\bdocumentation\\b", "\\breadme\\b", "\\btypo\\b",
        ).map { it.toRegex(RegexOption.IGNORE_CASE) },
        TriageCategory.QUESTION to listOf(
            "^how (do|can|to)\\b", "^is it possible\\b", "^question\\b", "\\?\\s*$",
        ).map { it.toRegex(setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)) },
    )

    /** Candidate repo label names per category, in order of preference. */
    private val labelAliases: Map<TriageCategory, List<String>> = mapOf(
        TriageCategory.BUG to listOf("bug", "type: bug", "kind/bug"),
        TriageCategory.FEATURE to listOf("enhancement", "feature", "type: feature", "kind/feature"),
        TriageCategory.QUESTION to listOf("question", "type: question"),
        TriageCategory.DOCS to listOf("documentation", "docs", "type: docs"),
        TriageCategory.SECURITY to listOf("security"),
    )

    fun decide(issue: IssueSnapshot, maxLabels: Int = 2): LabelProposal {
        skipReason(issue)?.let { return LabelProposal(issue, emptySet(), emptyList(), needsHuman = false, skipReason = it) }

        val title = issue.title.trim()
        val text = "$title\n${issue.body}"
        val decisions = TriageCategory.entries.mapNotNull { category ->
            val source = if (category == TriageCategory.QUESTION) title else text
            val matched = signals.getValue(category).filter { it.containsMatchIn(source) }.map { it.pattern }
            if (matched.isEmpty()) null else LabelDecision(category, matched, repoLabelFor(category, issue.repoLabels))
        }

        // Possible security report: never label publicly, hand to a human (private reporting path).
        if (decisions.any { it.category == TriageCategory.SECURITY }) {
            return LabelProposal(issue, emptySet(), decisions, needsHuman = true)
        }

        val labels = decisions
            .sortedByDescending { it.matchedSignals.size }
            .mapNotNull { it.repoLabel }
            .distinct()
            .take(maxLabels)
            .toSet()
        return LabelProposal(issue, labels, decisions, needsHuman = false)
    }

    private fun skipReason(issue: IssueSnapshot): String? = when {
        issue.isPullRequest -> "is a pull request (handled by OSM-PR-FIRST-PASS)"
        !issue.state.equals("open", ignoreCase = true) -> "issue is not open"
        issue.labels.isNotEmpty() -> "already labeled by a human"
        else -> null
    }

    private fun repoLabelFor(category: TriageCategory, repoLabels: Set<String>): String? {
        val byLower = repoLabels.associateBy { it.lowercase() }
        return labelAliases.getValue(category).firstNotNullOfOrNull { byLower[it.lowercase()] }
    }
}
