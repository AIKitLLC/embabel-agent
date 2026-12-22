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
package com.embabel.common.ai.autoconfig

/**
 * Source-compatibility alias for the decision model catalog loader moved to
 * `com.embabel.common.ai.autoconfig.catalog`.
 */
typealias DecisionModelCatalogLoader<T> =
    com.embabel.common.ai.autoconfig.catalog.DecisionModelCatalogLoader<T>

/**
 * Source-compatibility alias for the decision models registrar moved to
 * `com.embabel.common.ai.autoconfig.catalog`.
 */
typealias DecisionModelsRegistrar = com.embabel.common.ai.autoconfig.catalog.DecisionModelsRegistrar
