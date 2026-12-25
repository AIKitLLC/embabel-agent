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
package com.embabel.agent.spi.validation

import com.embabel.agent.api.annotation.Action
import com.embabel.agent.api.annotation.Condition
import com.fasterxml.jackson.annotation.JsonTypeInfo
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import tools.jackson.databind.annotation.JsonDeserialize
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentMetadataReaderValidationUtilsTest {

    private val logger = LoggerFactory.getLogger(AgentMetadataReaderValidationUtilsTest::class.java)

    interface PlainInterface {
        val value: String
    }

    @JsonDeserialize(`as` = DeserializableInterfaceImpl::class)
    interface DeserializableInterface {
        val value: String
    }

    data class DeserializableInterfaceImpl(override val value: String) : DeserializableInterface

    @JsonTypeInfo(use = JsonTypeInfo.Id.CLASS, include = JsonTypeInfo.As.PROPERTY, property = "@class")
    interface TypeInfoAnnotatedInterface {
        val value: String
    }

    open class BaseAgent {

        @Action
        fun actionReturningDeserializableInterface(): DeserializableInterface =
            DeserializableInterfaceImpl("deserializable")

        @Action
        fun actionReturningTypeInfoInterface(): TypeInfoAnnotatedInterface =
            object : TypeInfoAnnotatedInterface {
                override val value: String = "type-info"
            }

        @Action
        fun actionReturningPlainInterface(): PlainInterface =
            object : PlainInterface {
                override val value: String = "plain"
            }

        @Condition
        fun conditionMethod(): Boolean = true
    }

    class SubAgent : BaseAgent() {

        @Action
        fun actionReturningString(): String = "ok"

        fun nonAnnotatedMethod(): String = "not-an-annotated-method"
    }

    private fun methodOf(type: Class<*>, name: String) = type.getMethod(name)

    @Test
    fun `accepts interface return type annotated with Jackson 3 JsonDeserialize`() {
        val method = methodOf(SubAgent::class.java, "actionReturningDeserializableInterface")

        assertTrue(isActionMethod(logger, method, SubAgent::class.java, true))
    }

    @Test
    fun `accepts interface return type annotated with Jackson JsonTypeInfo`() {
        val method = methodOf(SubAgent::class.java, "actionReturningTypeInfoInterface")

        assertTrue(isActionMethod(logger, method, SubAgent::class.java, true))
    }

    @Test
    fun `rejects unannotated interface return type when interface deserialization annotations are required`() {
        val method = methodOf(SubAgent::class.java, "actionReturningPlainInterface")

        assertFalse(isActionMethod(logger, method, SubAgent::class.java, true))
    }

    @Test
    fun `accepts unannotated interface return type when interface deserialization annotations are not required`() {
        val method = methodOf(SubAgent::class.java, "actionReturningPlainInterface")

        assertTrue(isActionMethod(logger, method, SubAgent::class.java, false))
    }

    @Test
    fun `accepts concrete non-interface return type regardless of annotation requirement`() {
        val method = methodOf(SubAgent::class.java, "actionReturningString")

        assertTrue(isActionMethod(logger, method, SubAgent::class.java, true))
        assertTrue(isActionMethod(logger, method, SubAgent::class.java, false))
    }

    @Test
    fun `rejects method without Action annotation`() {
        val method = methodOf(SubAgent::class.java, "nonAnnotatedMethod")

        assertFalse(isActionMethod(logger, method, SubAgent::class.java, true))
        assertFalse(isActionMethod(logger, method, SubAgent::class.java, false))
    }

    @Test
    fun `accepts inherited action method declared on super type`() {
        val method = methodOf(SubAgent::class.java, "actionReturningDeserializableInterface")

        assertTrue(isActionMethod(logger, method, BaseAgent::class.java, true))
        assertTrue(isActionMethod(logger, method, SubAgent::class.java, true))
    }

    @Test
    fun `accepts condition method declared on agent class or super type`() {
        val method = methodOf(SubAgent::class.java, "conditionMethod")

        assertTrue(isConditionMethod(method, SubAgent::class.java))
        assertTrue(isConditionMethod(method, BaseAgent::class.java))
    }

    @Test
    fun `rejects non-Condition methods`() {
        val actionMethod = methodOf(SubAgent::class.java, "actionReturningString")
        val plainMethod = methodOf(SubAgent::class.java, "nonAnnotatedMethod")

        assertFalse(isConditionMethod(actionMethod, SubAgent::class.java))
        assertFalse(isConditionMethod(plainMethod, SubAgent::class.java))
    }

    @Test
    fun `repeated Jackson annotation validation is deterministic`() {
        val method = methodOf(SubAgent::class.java, "actionReturningDeserializableInterface")
        repeat(50) {
            isActionMethod(logger, method, SubAgent::class.java, true)
        }
        var accepted = 0
        repeat(100) {
            if (isActionMethod(logger, method, SubAgent::class.java, true)) {
                accepted++
            }
        }
        assertTrue(accepted == 100)
        println("[JAVA_BENCH] agentMetadataReaderValidationUtils: jackson3-annotation-lookup iterations=100 accepted=$accepted")
    }
}
