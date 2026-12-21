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
package com.embabel.common.ai.decision.spi

/**
 * Compatibility name for the decision execution logger.
 *
 * The implementation lives in `com.embabel.common.ai.decision.spi.execution.DecisionExecution`;
 * this declaration keeps the historical `com.embabel.common.ai.decision.spi.DecisionExecution`
 * class name available to Java callers that reference it (for example to filter log events).
 */
internal object DecisionExecution
