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

/**
 * Compatibility shim for the former root-package location of the span attribute constants.
 * The canonical definitions now live in
 * {@link com.embabel.agent.observability.tracing.SpanAttributes}; this subclass preserves
 * source compatibility for existing callers referencing
 * {@code com.embabel.agent.observability.SpanAttributes}.
 */
public class SpanAttributes extends com.embabel.agent.observability.tracing.SpanAttributes {

    protected SpanAttributes() {
    }
}
