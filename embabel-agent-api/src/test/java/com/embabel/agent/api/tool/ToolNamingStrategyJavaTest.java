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
package com.embabel.agent.api.tool;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolNamingStrategyJavaTest {

    @Test
    void javaCallersCanUseToolNamingStrategyAndBackwardMappingOptions() {
        assertEquals("search", ToolNamingStrategy.LEGACY_NAME_ONLY.nameFor("AgentA", "search"));
        assertEquals("AgentA-search", ToolNamingStrategy.FULLY_QUALIFIED.nameFor("AgentA", "search"));
        assertEquals("com_acme_AgentA-search", ToolNamingStrategy.FULLY_QUALIFIED.nameFor("com.acme.AgentA", "search"));

        assertTrue(ToolNamingOptions.DEFAULT.isDefault());

        ToolNamingOptions options = new ToolNamingOptions(
            ToolNamingStrategy.FULLY_QUALIFIED,
            true,
            Map.of("AgentA-search", "legacy_search_pinned")
        );
        Tool tool = Tool.create("search", "Search tool", input -> Tool.Result.text("ok:" + input));
        List<Tool> published = ToolNamingStrategy.applyNaming(List.of(tool), "AgentA", options);

        assertEquals(2, published.size());
        assertEquals("legacy_search_pinned", published.get(0).getDefinition().getName());
        assertEquals("search", published.get(1).getDefinition().getName());
        assertEquals(Tool.Result.text("ok:hi"), published.get(0).call("hi"));
        assertEquals(Tool.Result.text("ok:hi"), published.get(1).call("hi"));
    }
}
