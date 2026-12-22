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
package com.embabel.agent.mcpserver

import com.embabel.agent.AgentTestApplication
import com.embabel.agent.api.common.autonomy.Autonomy
import com.embabel.agent.api.dsl.agent
import com.embabel.agent.api.dsl.aggregate
import com.embabel.agent.core.Export
import com.embabel.agent.spi.support.AgentScanningBeanPostProcessorEvent
import com.embabel.agent.test.domain.Frog
import com.embabel.agent.test.domain.MagicVictim
import com.embabel.agent.test.dsl.SnakeMeal
import com.embabel.common.test.ai.config.FakeAiConfiguration
import io.modelcontextprotocol.client.McpClient
import io.modelcontextprotocol.client.McpSyncClient
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport
import io.modelcontextprotocol.spec.McpSchema
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun fqnTestWizard(
    agentName: String,
    goalName: String,
) = agent(agentName, description = "Turn a person into a snake meal") {
    flow {
        aggregate<MagicVictim, Frog, SnakeMeal>(
            transforms = listOf({ Frog(it.input.name) }),
            merge = { frogs, _ -> SnakeMeal(frogs) },
        )
    }

    goal(
        name = goalName,
        description = "Turn the victim into a snake meal",
        satisfiedBy = SnakeMeal::class,
        export = Export(remote = true, startingInputTypes = setOf(MagicVictim::class.java)),
    )
}

/**
 * In-process MCP wire-protocol integration test verifying:
 * - [com.embabel.agent.api.tool.ToolNamingStrategy.FULLY_QUALIFIED] publishes distinct tools for two
 *   agents sharing the same goal name (`sharedGoal`) without dropping either goal.
 * - `embabel.agent.platform.tools.name-mappings` pins a specific FQN tool to a backward-compatible name.
 * - `embabel.agent.platform.tools.publish-legacy-aliases=true` publishes an unambiguous legacy alias
 *   for a unique goal while safely skipping ambiguous aliases shared by multiple agents.
 */
@SpringBootTest(
    classes = [AgentTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "spring.ai.mcp.server.enabled=true",
        "spring.ai.mcp.server.protocol=STREAMABLE",
        "spring.ai.mcp.server.name=embabel-mcp-fqn-it",
        "spring.ai.mcp.server.version=1.0.0",
        "spring.ai.mcp.client.enabled=false",
        "embabel.agent.application.name=myapp",
        "embabel.agent.platform.tools.naming-strategy=fully-qualified",
        "embabel.agent.platform.tools.publish-legacy-aliases=true",
        "embabel.agent.platform.tools.name-mappings[AlphaWizard-sharedGoal]=alpha_legacy_mapped",
    ],
)
@ActiveProfiles("test")
@Import(FakeAiConfiguration::class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class McpServerFqnToolNamingIntegrationTest(
    @param:Autowired
    private val autonomy: Autonomy,
    @param:Autowired
    private val applicationContext: ConfigurableApplicationContext,
    @param:Value("\${local.server.port}")
    private val port: Int,
) {

    private lateinit var client: McpSyncClient

    @BeforeAll
    fun deployAndConnect() {
        autonomy.agentPlatform.deploy(fqnTestWizard("AlphaWizard", "sharedGoal"))
        autonomy.agentPlatform.deploy(fqnTestWizard("BetaWizard", "sharedGoal"))
        autonomy.agentPlatform.deploy(fqnTestWizard("SoloWizard", "soloGoal"))
        applicationContext.publishEvent(AgentScanningBeanPostProcessorEvent(this))
        client = McpClient
            .sync(HttpClientStreamableHttpTransport.builder("http://localhost:$port/mcp").build())
            .requestTimeout(Duration.ofSeconds(30))
            .build()
        client.initialize()
    }

    @AfterAll
    fun closeClient() {
        client.closeGracefully()
    }

    @Test
    fun `publishes distinct FQN tools, explicit mapped tool, and unambiguous legacy alias over MCP wire`() {
        val toolNames = client.listTools().tools().map { it.name() }.toSet()

        assertTrue("alpha_legacy_mapped" in toolNames, "Mapped FQN tool must be published: $toolNames")
        assertTrue("BetaWizard-sharedGoal" in toolNames, "Second agent's FQN tool must not be dropped: $toolNames")
        assertTrue("SoloWizard-soloGoal" in toolNames, "Solo FQN tool must be published: $toolNames")
        assertTrue("myapp_soloGoal" in toolNames, "Unambiguous legacy alias must be published: $toolNames")
        assertFalse(
            "myapp_sharedGoal" in toolNames,
            "Ambiguous legacy alias shared by AlphaWizard and BetaWizard must be skipped: $toolNames",
        )
    }

    @Test
    fun `calling FQN tool, explicitly mapped tool, and legacy alias all execute over MCP wire`() {
        for (toolName in listOf("alpha_legacy_mapped", "BetaWizard-sharedGoal", "SoloWizard-soloGoal", "myapp_soloGoal")) {
            val result = client.callTool(
                McpSchema.CallToolRequest(toolName, mapOf("name" to "Hamish")),
            )
            assertEquals(false, result.isError(), "Call to '$toolName' should succeed: ${result.content()}")
            val text = result.content().filterIsInstance<McpSchema.TextContent>().joinToString("\n") { it.text() }
            assertTrue(text.contains("SnakeMeal"), "Tool '$toolName' should return SnakeMeal: $text")
            assertTrue(text.contains("Hamish"), "Tool '$toolName' should carry caller input: $text")
        }
    }
}
