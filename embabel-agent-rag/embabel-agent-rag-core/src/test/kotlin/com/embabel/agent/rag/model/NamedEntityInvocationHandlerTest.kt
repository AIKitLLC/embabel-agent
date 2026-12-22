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
package com.embabel.agent.rag.model

import com.embabel.agent.rag.service.RetrievableIdentifier
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import com.embabel.agent.rag.model.relationship.RelationshipDirection
import com.embabel.agent.rag.model.relationship.deriveRelationshipName

class NamedEntityInvocationHandlerTest {

    // Test interfaces
    interface Address : NamedEntity {
        val street: String
        val city: String
    }

    interface Person : NamedEntity {
        val age: Int

        @Relationship("HAS_ADDRESS")
        fun getAddresses(): List<Address>

        @Relationship  // Defaults to "HAS_EMPLOYER"
        fun getEmployer(): Company?

        @Relationship("HAS_EMPLOYER")
        fun getEmployers(): List<Company>

        /**
         * Business logic method that invokes relationship methods.
         * This should NOT be proxied as a property/relationship.
         */
        fun addressHistory(): String {
            val addresses = getAddresses()
            return addresses.joinToString(" -> ") { "${it.street}, ${it.city}" }
        }

        /**
         * Another business logic method using a single relationship.
         */
        fun employerName(): String {
            return getEmployer()?.name ?: "Unemployed"
        }
    }

    interface Company : NamedEntity {
        val industry: String
    }

    // Test navigator that returns mock data
    class TestNavigator : RelationshipNavigator {
        val relationships = mutableMapOf<String, MutableMap<String, MutableList<NamedEntityData>>>()

        fun addRelationship(
            entityId: String,
            relationshipName: String,
            direction: RelationshipDirection,
            target: NamedEntityData,
        ) {
            val key = "$entityId:$relationshipName:$direction"
            relationships.getOrPut(key) { mutableMapOf() }
                .getOrPut(relationshipName) { mutableListOf() }
                .add(target)
        }

        override fun findRelated(
            source: RetrievableIdentifier,
            relationshipName: String,
            direction: RelationshipDirection,
        ): List<NamedEntityData> {
            val key = "${source.id}:$relationshipName:$direction"
            return relationships[key]?.get(relationshipName) ?: emptyList()
        }
    }

    private lateinit var navigator: TestNavigator

    @BeforeEach
    fun setUp() {
        navigator = TestNavigator()
    }

    private fun createAddress(id: String, street: String, city: String): NamedEntityData =
        SimpleNamedEntityData(
            id = id,
            name = "$street, $city",
            description = "Address",
            labels = setOf("Address"),
            properties = mapOf("street" to street, "city" to city),
        )

    private fun createCompany(id: String, name: String, industry: String): NamedEntityData =
        SimpleNamedEntityData(
            id = id,
            name = name,
            description = "A company",
            labels = setOf("Company"),
            properties = mapOf("industry" to industry),
        )

    private fun createPerson(id: String, name: String, age: Int): NamedEntityData =
        SimpleNamedEntityData(
            id = id,
            name = name,
            description = "A person",
            labels = setOf("Person"),
            properties = mapOf("age" to age),
        )

    @Nested
    inner class RelationshipNavigationTest {

        @Test
        fun `relationship getter returns list of related entities`() {
            val personData = createPerson("p1", "John", 30)
            val address1 = createAddress("a1", "123 Main St", "Springfield")
            val address2 = createAddress("a2", "456 Oak Ave", "Shelbyville")

            navigator.addRelationship("p1", "HAS_ADDRESS", RelationshipDirection.OUTGOING, address1)
            navigator.addRelationship("p1", "HAS_ADDRESS", RelationshipDirection.OUTGOING, address2)

            val person = personData.toInstance<Person>(navigator, Person::class.java)

            val addresses = person.getAddresses()
            assertEquals(2, addresses.size)
            assertEquals("123 Main St", addresses[0].street)
            assertEquals("456 Oak Ave", addresses[1].street)
        }

        @Test
        fun `nullable relationship returns null when no related entity exists`() {
            val personData = createPerson("p1", "John", 30)
            val person = personData.toInstance<Person>(navigator, Person::class.java)

            // getEmployer() returns Company? (nullable) - should return null without error
            val employer = person.getEmployer()
            assertNull(employer)
        }

        @Test
        fun `collection relationship returns empty list when no related entities exist`() {
            val personData = createPerson("p1", "John", 30)
            val person = personData.toInstance<Person>(navigator, Person::class.java)

            // getAddresses() returns List<Address> - should return empty list without error
            val addresses = person.getAddresses()
            assertNotNull(addresses)
            assertTrue(addresses.isEmpty())
        }

        @Test
        fun `relationship getter returns single entity`() {
            val personData = createPerson("p1", "John", 30)
            val company = createCompany("c1", "Acme Corp", "Technology")

            navigator.addRelationship("p1", "HAS_EMPLOYER", RelationshipDirection.OUTGOING, company)

            val person = personData.toInstance<Person>(navigator, Person::class.java)

            val employer = person.getEmployer()
            assertNotNull(employer)
            assertEquals("Acme Corp", employer?.name)
            assertEquals("Technology", employer?.industry)
        }

        @Test
        fun `default relationship name derived from method name`() {
            val personData = createPerson("p1", "John", 30)
            val company = createCompany("c1", "Acme Corp", "Technology")

            // Note: Using default name "HAS_EMPLOYER" derived from getEmployer()
            navigator.addRelationship("p1", "HAS_EMPLOYER", RelationshipDirection.OUTGOING, company)

            val person = personData.toInstance<Person>(navigator, Person::class.java)

            val employer = person.getEmployer()
            assertNotNull(employer)
            assertEquals("Acme Corp", employer?.name)
        }

        @Test
        fun `relationships are cached after first load`() {
            val personData = createPerson("p1", "John", 30)
            val address1 = createAddress("a1", "123 Main St", "Springfield")

            navigator.addRelationship("p1", "HAS_ADDRESS", RelationshipDirection.OUTGOING, address1)

            val person = personData.toInstance<Person>(navigator, Person::class.java)

            // First call
            val addresses1 = person.getAddresses()
            assertEquals(1, addresses1.size)

            // Add another address to navigator (simulating external change)
            val address2 = createAddress("a2", "456 Oak Ave", "Shelbyville")
            navigator.addRelationship("p1", "HAS_ADDRESS", RelationshipDirection.OUTGOING, address2)

            // Second call should return cached result
            val addresses2 = person.getAddresses()
            assertEquals(1, addresses2.size) // Still 1, cached
        }

        @Test
        fun `null relationship result is cached and navigator is queried once`() {
            val lookups = AtomicInteger(0)
            val countingNavigator = object : RelationshipNavigator {
                override fun findRelated(
                    source: RetrievableIdentifier,
                    relationshipName: String,
                    direction: RelationshipDirection,
                ): List<NamedEntityData> {
                    lookups.incrementAndGet()
                    return emptyList()
                }
            }
            val personData = createPerson("p1", "John", 30)
            val person = personData.toInstance<Person>(countingNavigator, Person::class.java)

            assertNull(person.getEmployer())
            assertNull(person.getEmployer())
            assertEquals(1, lookups.get(), "missing nullable relationship should be cached after first lookup")
        }

        @Test
        fun `same relationship with nullable and collection return types do not collide in cache`() {
            // Empty case: nullable getter caches null, collection getter must still return emptyList()
            val emptyPerson = createPerson("p-empty", "Alice", 28).toInstance<Person>(navigator, Person::class.java)
            assertNull(emptyPerson.getEmployer())
            assertEquals(emptyList<Company>(), emptyPerson.getEmployers())

            // Non-empty case: nullable getter caches single Company, collection getter returns List<Company>
            val company = createCompany("c1", "Acme Corp", "Technology")
            navigator.addRelationship("p-full", "HAS_EMPLOYER", RelationshipDirection.OUTGOING, company)
            val fullPerson = createPerson("p-full", "Bob", 35).toInstance<Person>(navigator, Person::class.java)
            assertEquals("Acme Corp", fullPerson.getEmployer()?.name)
            assertEquals(listOf("Acme Corp"), fullPerson.getEmployers().map { it.name })
        }

        @Test
        fun `concurrent relationship lookups invoke navigator once per cache key`() {
            val company = createCompany("c1", "Acme Corp", "Technology")
            val employerLookups = AtomicInteger(0)
            val addressLookups = AtomicInteger(0)
            val countingNavigator = object : RelationshipNavigator {
                override fun findRelated(
                    source: RetrievableIdentifier,
                    relationshipName: String,
                    direction: RelationshipDirection,
                ): List<NamedEntityData> {
                    return when (relationshipName) {
                        "HAS_EMPLOYER" -> {
                            employerLookups.incrementAndGet()
                            listOf(company)
                        }
                        "HAS_ADDRESS" -> {
                            addressLookups.incrementAndGet()
                            emptyList()
                        }
                        else -> emptyList()
                    }
                }
            }
            val person = createPerson("p1", "John", 30).toInstance<Person>(countingNavigator, Person::class.java)

            val threadCount = 8
            val executor = Executors.newFixedThreadPool(threadCount)
            val ready = CountDownLatch(threadCount)
            val start = CountDownLatch(1)
            try {
                val futures = (1..threadCount).map {
                    executor.submit(Callable {
                        ready.countDown()
                        assertTrue(start.await(5, TimeUnit.SECONDS))
                        repeat(100) {
                            assertEquals("Acme Corp", person.getEmployer()?.name)
                            assertTrue(person.getAddresses().isEmpty())
                        }
                    })
                }
                assertTrue(ready.await(5, TimeUnit.SECONDS))
                start.countDown()
                futures.forEach { it.get(15, TimeUnit.SECONDS) }
                assertEquals(1, employerLookups.get())
                assertEquals(1, addressLookups.get())
            } finally {
                executor.shutdownNow()
            }
        }
    }

    @Nested
    inner class BusinessLogicMethodTest {

        @Test
        fun `business logic method can invoke relationship methods`() {
            val personData = createPerson("p1", "John", 30)
            val address1 = createAddress("a1", "123 Main St", "Springfield")
            val address2 = createAddress("a2", "456 Oak Ave", "Shelbyville")

            navigator.addRelationship("p1", "HAS_ADDRESS", RelationshipDirection.OUTGOING, address1)
            navigator.addRelationship("p1", "HAS_ADDRESS", RelationshipDirection.OUTGOING, address2)

            val person = personData.toInstance<Person>(navigator, Person::class.java)

            // addressHistory() internally calls getAddresses()
            val history = person.addressHistory()
            assertEquals("123 Main St, Springfield -> 456 Oak Ave, Shelbyville", history)
        }

        @Test
        fun `business logic method handles empty relationships`() {
            val personData = createPerson("p1", "John", 30)
            val person = personData.toInstance<Person>(navigator, Person::class.java)

            // addressHistory() with no addresses
            val history = person.addressHistory()
            assertEquals("", history)
        }

        @Test
        fun `business logic method using single relationship`() {
            val personData = createPerson("p1", "John", 30)
            val company = createCompany("c1", "Acme Corp", "Technology")

            navigator.addRelationship("p1", "HAS_EMPLOYER", RelationshipDirection.OUTGOING, company)

            val person = personData.toInstance<Person>(navigator, Person::class.java)

            // employerName() internally calls getEmployer()
            val name = person.employerName()
            assertEquals("Acme Corp", name)
        }

        @Test
        fun `business logic method handles null relationship`() {
            val personData = createPerson("p1", "John", 30)
            val person = personData.toInstance<Person>(navigator, Person::class.java)

            // employerName() with no employer
            val name = person.employerName()
            assertEquals("Unemployed", name)
        }
    }

    @Nested
    inner class PropertyAccessTest {

        @Test
        fun `scalar properties still work with navigator`() {
            val personData = createPerson("p1", "John", 30)
            val person = personData.toInstance<Person>(navigator, Person::class.java)

            assertEquals("p1", person.id)
            assertEquals("John", person.name)
            assertEquals(30, person.age)
        }
    }

    @Nested
    inner class DeriveRelationshipNameTest {

        @Test
        fun `derives name from getter method`() {
            assertEquals("HAS_EMPLOYER", deriveRelationshipName("getEmployer"))
            assertEquals("HAS_PETS", deriveRelationshipName("getPets"))
            assertEquals("HAS_ADDRESSES", deriveRelationshipName("getAddresses"))
        }

        @Test
        fun `handles camelCase to UPPER_SNAKE_CASE`() {
            assertEquals("HAS_DIRECT_REPORTS", deriveRelationshipName("getDirectReports"))
            assertEquals("HAS_HOME_ADDRESS", deriveRelationshipName("getHomeAddress"))
        }

        @Test
        fun `handles is prefix for boolean-style names`() {
            assertEquals("HAS_ACTIVE", deriveRelationshipName("isActive"))
        }
    }

    // Java interface tests are in JavaInterfaceRelationshipTest.java
}
