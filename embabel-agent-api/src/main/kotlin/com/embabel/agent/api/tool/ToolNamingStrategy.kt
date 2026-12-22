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
package com.embabel.agent.api.tool

import org.slf4j.LoggerFactory

/**
 * Controls how published tool names are formed across MCP and LLM tool boundaries.
 *
 * Examples (before -> after):
 * - [LEGACY_NAME_ONLY]: `("AgentA", "search")` -> `"search"` (unchanged default).
 * - [FULLY_QUALIFIED]: `("AgentA", "search")` -> `"AgentA-search"`.
 * - [FULLY_QUALIFIED] with dotted owner: `("com.acme.SearchAgent", "search")` -> `"com_acme_SearchAgent-search"`.
 *
 * Published names are fail-fast validated against `[a-zA-Z0-9_-]+` and [MAX_NAME_LENGTH] (64 characters)
 * instead of silently truncating or hash-mangling names.
 */
enum class ToolNamingStrategy {
    /** Preserve existing unqualified / legacy tool names. */
    LEGACY_NAME_ONLY,

    /** Qualify tool names with their owning agent name joined by `-`. */
    FULLY_QUALIFIED,
    ;

    /**
     * Return the published name for a tool with the given [ownerName].
     *
     * Tool names must match `[a-zA-Z0-9_-]+` and the resulting published name must not exceed
     * [MAX_NAME_LENGTH]. Under [FULLY_QUALIFIED], a non-blank [ownerName] is sanitized by replacing
     * characters outside `[a-zA-Z0-9_-]` with `_` and joined with [toolName] using `-`.
     * A null or blank [ownerName] leaves [toolName] unqualified.
     *
     * @throws IllegalArgumentException if [toolName] has invalid characters or the result exceeds [MAX_NAME_LENGTH]
     */
    fun nameFor(
        ownerName: String?,
        toolName: String,
    ): String {
        require(TOOL_NAME_REGEX.matches(toolName)) {
            "Invalid tool name '$toolName': must match [a-zA-Z0-9_-]+"
        }
        val prefix = ownerName?.takeIf { it.isNotBlank() }?.let { sanitizeSegment(it) }
        val published = when (this) {
            LEGACY_NAME_ONLY -> toolName
            FULLY_QUALIFIED -> if (prefix != null) "$prefix-$toolName" else toolName
        }
        return validatePublishedName(published)
    }

    companion object {
        const val MAX_NAME_LENGTH = 64
        private val TOOL_NAME_REGEX = Regex("^[a-zA-Z0-9_-]+$")
        private val NON_IDENTIFIER_REGEX = Regex("[^a-zA-Z0-9_-]")
        private val logger = LoggerFactory.getLogger(ToolNamingStrategy::class.java)

        /**
         * Replace characters outside `[a-zA-Z0-9_-]` with `_` so qualified owners and discriminators
         * stay readable to both humans and LLMs.
         */
        @JvmStatic
        fun sanitizeSegment(raw: String): String = NON_IDENTIFIER_REGEX.replace(raw, "_")

        /**
         * Validate a published tool name against provider/MCP identifier rules (`[a-zA-Z0-9_-]+`)
         * and [MAX_NAME_LENGTH].
         */
        @JvmStatic
        fun validatePublishedName(name: String): String {
            require(TOOL_NAME_REGEX.matches(name)) {
                "Invalid published tool name '$name': must match [a-zA-Z0-9_-]+"
            }
            require(name.length <= MAX_NAME_LENGTH) {
                "Published tool name '$name' exceeds maximum length of $MAX_NAME_LENGTH characters"
            }
            return name
        }

        /**
         * Apply [options] (FQN strategy, explicit backward-compatibility [ToolNamingOptions.nameMappings],
         * and optional [ToolNamingOptions.publishLegacyAliases]) to a resolved [Tool] list.
         *
         * Returns [tools] unchanged when [options] is [ToolNamingOptions.DEFAULT].
         * Fails fast on duplicate primary names; skips any legacy alias that collides with a primary
         * tool name or is ambiguous across multiple tools.
         */
        @JvmStatic
        fun applyNaming(
            tools: List<Tool>,
            ownerName: String?,
            options: ToolNamingOptions = ToolNamingOptions.DEFAULT,
        ): List<Tool> {
            if (options.isDefault() || tools.isEmpty()) {
                return tools
            }

            data class NamedTool(
                val original: Tool,
                val legacyName: String,
                val primaryName: String,
            )

            val entries = tools.map { tool ->
                val legacyName = tool.definition.name
                val computed = options.strategy.nameFor(ownerName, legacyName)
                val mapped = options.resolveMappedName(
                    computedName = computed,
                    legacyName = legacyName,
                    bareName = legacyName,
                )
                NamedTool(
                    original = tool,
                    legacyName = legacyName,
                    primaryName = mapped,
                )
            }

            val seenPrimary = linkedSetOf<String>()
            for (entry in entries) {
                require(seenPrimary.add(entry.primaryName)) {
                    "Duplicate published tool name '${entry.primaryName}' after applying $options"
                }
            }

            val primaryTools = entries.map { entry ->
                if (entry.primaryName == entry.legacyName) {
                    entry.original
                } else {
                    entry.original.withName(entry.primaryName)
                }
            }

            if (!options.publishLegacyAliases) {
                return primaryTools
            }

            val aliasCandidates = entries.filter { it.primaryName != it.legacyName }
            if (aliasCandidates.isEmpty()) {
                return primaryTools
            }

            val legacyCounts = aliasCandidates.groupingBy { it.legacyName }.eachCount()
            val aliases = mutableListOf<Tool>()
            for (entry in aliasCandidates) {
                when {
                    entry.legacyName in seenPrimary -> {
                        logger.warn(
                            "Skipping legacy alias '{}' for '{}': name already claimed by a primary published tool",
                            entry.legacyName,
                            entry.primaryName,
                        )
                    }
                    (legacyCounts[entry.legacyName] ?: 0) > 1 -> {
                        logger.warn(
                            "Skipping ambiguous legacy alias '{}' for '{}': multiple tools share this legacy name; " +
                                "configure an explicit nameMappings entry if a single target should own it",
                            entry.legacyName,
                            entry.primaryName,
                        )
                    }
                    else -> {
                        aliases += entry.original.withName(entry.legacyName)
                    }
                }
            }
            return primaryTools + aliases
        }
    }
}

/**
 * Configuration bundle for published tool naming and backward-compatibility migration.
 *
 * - [strategy]: selects [ToolNamingStrategy.LEGACY_NAME_ONLY] (default) or [ToolNamingStrategy.FULLY_QUALIFIED].
 * - [publishLegacyAliases]: when `true`, publishes safe, unambiguous backward-compatible alias tools under
 *   their legacy names alongside the primary FQN/mapped names so existing callers keep working during migration.
 * - [nameMappings]: explicit exact overrides mapping a computed FQN name (e.g. `AgentA-search`), legacy name
 *   (e.g. `myapp_AgentA_search`), or bare tool/goal name (`search`) to a pinned published tool name.
 */
data class ToolNamingOptions @JvmOverloads constructor(
    val strategy: ToolNamingStrategy = ToolNamingStrategy.LEGACY_NAME_ONLY,
    val publishLegacyAliases: Boolean = false,
    val nameMappings: Map<String, String> = emptyMap(),
) {
    /** Returns `true` when all fields are at their zero-impact legacy defaults. */
    fun isDefault(): Boolean =
        strategy == ToolNamingStrategy.LEGACY_NAME_ONLY &&
            !publishLegacyAliases &&
            nameMappings.isEmpty()

    /**
     * Resolve an explicit mapping override if present, falling back to [computedName].
     * Precedence: exact [computedName] -> [legacyName] -> [bareName].
     */
    fun resolveMappedName(
        computedName: String,
        legacyName: String,
        bareName: String = legacyName,
    ): String {
        if (nameMappings.isEmpty()) {
            return computedName
        }
        val mapped = nameMappings[computedName]
            ?: nameMappings[legacyName]
            ?: nameMappings[bareName]
            ?: return computedName
        return ToolNamingStrategy.validatePublishedName(mapped)
    }

    companion object {
        @JvmField
        val DEFAULT = ToolNamingOptions()
    }
}
