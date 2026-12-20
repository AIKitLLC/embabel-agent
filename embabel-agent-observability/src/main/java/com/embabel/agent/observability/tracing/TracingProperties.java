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
package com.embabel.agent.observability.tracing;

import java.util.ArrayList;
import java.util.List;

/**
 * Tracing concern formerly embedded in the monolithic observability properties: master tracing
 * switch, content-capture gate and every {@code trace-*} flag. Lives in the tracing package
 * alongside its consumers; flat binding is preserved because the root properties class extends it.
 */
public class TracingProperties implements TracingSettings {
    private boolean tracingEnabled = true;
    private boolean captureMessageContent = true;
    private int maxAttributeLength = 4000;
    private boolean traceAgentEvents = true;
    private boolean traceAgent = true;
    private boolean traceAction = true;
    private boolean traceToolCalls = true;
    private boolean traceToolLoop = true;
    private boolean traceToolLoopCompleted = true;
    private boolean traceLlmCalls = true;
    private boolean tracePlanning = true;
    private boolean traceStateTransitions = true;
    private boolean traceLifecycleStates = true;
    private boolean traceEmbedding = true;
    private boolean traceRag = true;
    private boolean traceRanking = true;
    private boolean traceDynamicAgentCreation = true;
    private boolean traceHttpDetails = false;
    private boolean traceTrackedOperations = true;
    private List<String> disabledTraces = new ArrayList<>();
    public boolean isTracingEnabled() { return tracingEnabled; }
    public void setTracingEnabled(boolean tracingEnabled) { this.tracingEnabled = tracingEnabled; }
    @Override public boolean isCaptureMessageContent() { return captureMessageContent; }
    public void setCaptureMessageContent(boolean captureMessageContent) { this.captureMessageContent = captureMessageContent; }
    @Override public int getMaxAttributeLength() { return maxAttributeLength; }
    public void setMaxAttributeLength(int maxAttributeLength) { this.maxAttributeLength = maxAttributeLength; }
    public boolean isTraceAgentEvents() { return traceAgentEvents; }
    public void setTraceAgentEvents(boolean traceAgentEvents) { this.traceAgentEvents = traceAgentEvents; }
    public boolean isTraceAgent() { return traceAgent; }
    public void setTraceAgent(boolean traceAgent) { this.traceAgent = traceAgent; }
    public boolean isTraceAction() { return traceAction; }
    public void setTraceAction(boolean traceAction) { this.traceAction = traceAction; }
    @Override public boolean isTraceToolCalls() { return traceToolCalls; }
    public void setTraceToolCalls(boolean traceToolCalls) { this.traceToolCalls = traceToolCalls; }
    @Override public boolean isTraceToolLoop() { return traceToolLoop; }
    public void setTraceToolLoop(boolean traceToolLoop) { this.traceToolLoop = traceToolLoop; }
    @Override public boolean isTraceToolLoopCompleted() { return traceToolLoopCompleted; }
    public void setTraceToolLoopCompleted(boolean traceToolLoopCompleted) { this.traceToolLoopCompleted = traceToolLoopCompleted; }
    @Override public boolean isTraceLlmCalls() { return traceLlmCalls; }
    public void setTraceLlmCalls(boolean traceLlmCalls) { this.traceLlmCalls = traceLlmCalls; }
    @Override public boolean isTracePlanning() { return tracePlanning; }
    public void setTracePlanning(boolean tracePlanning) { this.tracePlanning = tracePlanning; }
    @Override public boolean isTraceStateTransitions() { return traceStateTransitions; }
    public void setTraceStateTransitions(boolean traceStateTransitions) { this.traceStateTransitions = traceStateTransitions; }
    @Override public boolean isTraceLifecycleStates() { return traceLifecycleStates; }
    public void setTraceLifecycleStates(boolean traceLifecycleStates) { this.traceLifecycleStates = traceLifecycleStates; }
    @Override public boolean isTraceEmbedding() { return traceEmbedding; }
    public void setTraceEmbedding(boolean traceEmbedding) { this.traceEmbedding = traceEmbedding; }
    @Override public boolean isTraceRag() { return traceRag; }
    public void setTraceRag(boolean traceRag) { this.traceRag = traceRag; }
    @Override public boolean isTraceRanking() { return traceRanking; }
    public void setTraceRanking(boolean traceRanking) { this.traceRanking = traceRanking; }
    @Override public boolean isTraceDynamicAgentCreation() { return traceDynamicAgentCreation; }
    public void setTraceDynamicAgentCreation(boolean traceDynamicAgentCreation) { this.traceDynamicAgentCreation = traceDynamicAgentCreation; }
    public boolean isTraceHttpDetails() { return traceHttpDetails; }
    public void setTraceHttpDetails(boolean traceHttpDetails) { this.traceHttpDetails = traceHttpDetails; }
    public boolean isTraceTrackedOperations() { return traceTrackedOperations; }
    public void setTraceTrackedOperations(boolean traceTrackedOperations) { this.traceTrackedOperations = traceTrackedOperations; }
    public List<String> getDisabledTraces() { return disabledTraces; }
    public void setDisabledTraces(List<String> disabledTraces) { this.disabledTraces = disabledTraces == null ? new ArrayList<>() : disabledTraces; }
}
