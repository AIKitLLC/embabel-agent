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
package net.aikit.agent.ossmaintainer.config

import net.aikit.agent.ossmaintainer.domain.RepoRef

/**
 * Runtime settings. Safe by default: dry-run on, no repos allowed for live writes.
 * Live label writes need BOTH `dryRun = false` AND the repo in [liveRepos].
 * Tokens are never part of these settings; the GitHub port gets its credential
 * from the environment managed by the CTO.
 */
data class OssMaintainerSettings(
    val dryRun: Boolean = true,
    val liveRepos: Set<RepoRef> = emptySet(),
    /** Upper bound on labels added to a single issue in one run. */
    val maxLabelsPerIssue: Int = 2,
) {
    companion object {
        /** Pilot repos (CP1 plan). Listed for reference; live writes stay off until CP3 PASS. */
        val PILOT_REPOS: List<RepoRef> = listOf(
            RepoRef("AIKitLLC", "Adaptive-Generative-UI-Library-AGUL"), // P1 OSM-PILOT-AGUL
            RepoRef("AIKitLLC", "cloudflare-admin-template"), // P2 OSM-PILOT-CFADMIN
            RepoRef("AIKitLLC", "OffRadarJob"), // P3 OSM-PILOT-OFFRADAR
        )
    }
}
