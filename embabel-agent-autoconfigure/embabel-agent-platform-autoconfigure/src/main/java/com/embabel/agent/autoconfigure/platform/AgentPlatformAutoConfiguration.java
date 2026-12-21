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
package com.embabel.agent.autoconfigure.platform;


import com.embabel.agent.spi.config.spring.AgentPlatformConfiguration;
import com.embabel.agent.spi.config.spring.EmbeddingTrackingConfiguration;
import com.embabel.agent.spi.config.spring.ToolGroupsConfiguration;
import com.embabel.common.core.config.CommonPlatformPropertiesLoader;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Import;


/**
 * Bootstraps Agent Platform Configuration, Tools Configuration, and Rag Service Configuration
 */
@AutoConfiguration
@ConfigurationPropertiesScan(
        basePackages = {
                "com.embabel.agent.api",
                "com.embabel.agent.core",
                "com.embabel.agent.experimental",
                "com.embabel.agent.prompt",
                "com.embabel.agent.spi",
                "com.embabel.agent.test",
                "com.embabel.agent.tools",
                "com.embabel.agent.web"
        }
)
@ComponentScan(
        basePackages = {
                "com.embabel.agent.api",
                "com.embabel.agent.core",
                "com.embabel.agent.experimental",
                "com.embabel.agent.prompt",
                "com.embabel.agent.spi",
                "com.embabel.agent.test",
                "com.embabel.agent.tools",
                "com.embabel.agent.web"
        }
)
@ImportAutoConfiguration({
        QuiteMcpClientAutoConfiguration.class
})
@Import({CommonPlatformPropertiesLoader.class, AgentPlatformConfiguration.class, ToolGroupsConfiguration.class, EmbeddingTrackingConfiguration.class,})
public class AgentPlatformAutoConfiguration {
    final private static Logger logger = LoggerFactory.getLogger(AgentPlatformAutoConfiguration.class);

    static {
        logger.info("AgentPlatformAutoConfiguration has been initialized.");
    }

    @PostConstruct
    public void logEvent() {
        logger.info("AgentPlatformAutoConfiguration about to be processed...");
    }

    /**
     * Kept nested here because {@code META-INF/spring.factories} registers the filter by
     * fully-qualified class name ({@code ...platform.AgentPlatformAutoConfigurationFilter});
     * Spring's {@code ClassUtils.forName} resolves that name to this nested class. The
     * implementation lives in the {@code mcp} sub-package.
     */
    public static class AgentPlatformAutoConfigurationFilter
            extends com.embabel.agent.autoconfigure.platform.mcp.AgentPlatformAutoConfigurationFilter {
    }
}

