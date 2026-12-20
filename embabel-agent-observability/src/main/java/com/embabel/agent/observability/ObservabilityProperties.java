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
package com.embabel.agent.observability;

import com.embabel.agent.observability.mdc.MdcPropagationSettings;
import com.embabel.agent.observability.metrics.MetricsSettings;
import com.embabel.agent.observability.tracing.TracingProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for Embabel Agent observability.
 *
 * <p>Works with any OpenTelemetry-compatible exporter (Zipkin, OTLP, Langfuse, etc.).
 *
 * <p>The tracing concern (master tracing switch, content-capture gate and all {@code trace-*}
 * flags) lives in {@link TracingProperties} in the tracing package and is inherited here, so
 * flat {@code embabel.agent.platform.observability.*} binding and the full getter/setter API
 * are unchanged. This class retains only the cross-cutting switches: the grand master switch,
 * service name, metrics switch and MDC propagation switch.
 *
 * @since 0.3.4
 */
@ConfigurationProperties(prefix = "embabel.agent.platform.observability")
public class ObservabilityProperties extends TracingProperties implements MdcPropagationSettings, MetricsSettings {

    /**
     * Grand master switch for all observability. When false, neither tracing nor metrics
     * auto-configuration is activated. Sits above {@link #isTracingEnabled()} and
     * {@link #metricsEnabled}, which independently gate the two pillars.
     */
    private boolean enabled = true;

    /** Master switch for Micrometer business metrics (counters, gauges). Independent of tracing. */
    private boolean metricsEnabled = true;

    /** Service name for traces. */
    private String serviceName = "embabel-agent";

    /** Propagate Embabel context (run_id, agent name, action name) into SLF4J MDC for log correlation. */
    private boolean mdcPropagation = true;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getServiceName() { return serviceName; }
    public void setServiceName(String serviceName) { this.serviceName = serviceName; }
    @Override public boolean isMetricsEnabled() { return metricsEnabled; }
    public void setMetricsEnabled(boolean metricsEnabled) { this.metricsEnabled = metricsEnabled; }
    @Override public boolean isMdcPropagation() { return mdcPropagation; }
    public void setMdcPropagation(boolean mdcPropagation) { this.mdcPropagation = mdcPropagation; }
}
