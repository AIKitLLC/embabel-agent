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
package com.embabel.agent.skills.script

import com.embabel.agent.api.tool.LoopMemo
import com.embabel.agent.api.tool.Tool
import com.embabel.agent.api.tool.ToolCallContext
import com.embabel.agent.skills.support.LoadedSkill

/**
 * Plain [Tool] returned for each loaded skill. The tool's `name` and
 * `description` come from the skill's frontmatter — this is what the
 * LLM sees in its catalog. Calling the tool returns the skill body
 * (instructions + resource manifest + script-tool names) as the tool
 * result. No unfold, no preamble, no swap.
 *
 * **Loop-scoped repeat suppression.** A naive persistent activation tool
 * (no swap, no removal) creates a loop trap: the LLM treats it as a
 * gateway, calls it repeatedly with API-shaped args and gets the same
 * body each time, hoping a different shape will produce data. The fix
 * is two-pronged:
 *
 * 1. The `description` carries an explicit "no args, one call" cue
 *    so the LLM doesn't see this as a parameterised gateway.
 * 2. On the second+ call within a single agentic loop (per
 *    [ToolCallContext.LOOP_ID_KEY]) the tool returns a stern
 *    short-circuit message instead of re-emitting the body — explicitly
 *    redirecting the LLM to call `execute_javascript` / etc per the
 *    body it already received in the prior tool result.
 *
 * The body remains in the LLM's conversation history from the first
 * call, so re-emitting on every repeat would just waste tokens AND
 * reinforce the wrong mental model.
 */
internal class SkillActivationTool(
    private val skill: LoadedSkill,
    private val activatorDescriptionTail: String,
    private val scriptExecutionEngine: SkillScriptExecutionEngine,
    private val activatedSkillNames: MutableSet<String>,
) : Tool {

    /**
     * Per-loop dedup: if the LLM calls this activation tool a second
     * time within the same agentic loop, return a stern short-circuit
     * instead of re-emitting the body. See [LoopMemo].
     */
    private val activations = LoopMemo()

    override val definition = Tool.Definition(
        name = sanitizeToolName(skill.name),
        description = """
            ${skill.description}

            $activatorDescriptionTail
        """.trimIndent(),
        inputSchema = Tool.InputSchema.empty(),
    )

    override fun call(input: String): Tool.Result =
        call(input, ToolCallContext.EMPTY)

    override fun call(input: String, context: ToolCallContext): Tool.Result {
        activatedSkillNames.add(skill.name)
        if (!activations.firstTimeIn(context)) {
            return Tool.Result.text(
                """
                    Skill '${skill.name}' was already activated this turn — its
                    instructions are in your previous tool result. To actually
                    perform the operation the user asked for, call execute_javascript
                    (or execute_python / a script tool) per those instructions.
                    Do NOT call this tool again.
                """.trimIndent()
            )
        }
        return Tool.Result.text(skillBody(skill))
    }

    /**
     * Build the body returned when the LLM activates a skill. Mirrors what
     * the `activate` tool returns, but as a pure function (no
     * `activatedSkillNames` side effect — that's tracked at the call site).
     */
    private fun skillBody(skill: LoadedSkill): String {
        val activationText = skill.getActivationText()
        val scriptTools = skill.getScriptTools(scriptExecutionEngine)
        if (scriptTools.isEmpty()) return activationText
        return """
            |$activationText
            |
            |## Available Script Tools
            |The following script tools can be used for this skill:
            |${scriptTools.joinToString("\n") { "- ${it.definition.name}" }}
        """.trimMargin()
    }

    /**
     * Lower-case + replace `-` with `_`. Mirrors the sanitization the
     * framework applies when wrapping a skill in an
     * `com.embabel.agent.api.tool.progressive.UnfoldingTool`
     * via `LlmReference.toolPrefix`, so existing prompts and acceptance
     * tests that reference e.g. `github_workflows` keep matching.
     */
    private fun sanitizeToolName(name: String): String =
        name.replace('-', '_').lowercase()
}
