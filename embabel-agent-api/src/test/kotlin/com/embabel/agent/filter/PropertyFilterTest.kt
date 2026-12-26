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
package com.embabel.agent.filter

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class PropertyFilterTest {

    @Nested
    inner class RegexCacheTests {

        @Test
        fun `Like filter compiles and caches the regex for a pattern`() {
            val pattern = "cache-test-pattern-[0-9]+"
            val filter = PropertyFilter.Like("name", pattern)

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("name" to "cache-test-pattern-42")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("name" to "no-match")))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("name" to "cache-test-pattern-7")))

            val cache = regexCacheEntries()
            assertTrue(cache[pattern] is Regex, "Expected compiled Regex to be cached for pattern")
        }

        @Test
        fun `Like filter caches invalid patterns and always returns false`() {
            val pattern = "[unclosed-bracket"
            val filter = PropertyFilter.Like("name", pattern)

            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("name" to "anything")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("name" to "anything else")))

            val cache = regexCacheEntries()
            assertNotNull(cache[pattern], "Expected invalid pattern to be cached as a sentinel")
            assertFalse(cache[pattern] is Regex)
        }

        @Test
        fun `Like filter does not match when property is missing`() {
            val filter = PropertyFilter.Like("name", ".*")
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("other" to "value")))
        }

        @Test
        fun `Like filter evaluates metacharacter-free patterns as literal substring search without caching a Regex`() {
            val pattern = "literal-fast-path-pattern"
            val filter = PropertyFilter.Like("name", pattern)

            assertTrue(
                InMemoryPropertyFilter.matches(
                    filter,
                    mapOf("name" to "prefix-literal-fast-path-pattern-suffix"),
                ),
            )
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("name" to "literal-fast-path")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("name" to null)))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("other" to pattern)))

            assertNull(
                regexCacheEntries()[pattern],
                "Literal patterns must not require a compiled Regex",
            )
        }

        @Test
        fun `Like filter reuses the same compiled Regex instance across repeated evaluations`() {
            val pattern = "reuse-check-pattern-[0-9]+"
            val filter = PropertyFilter.Like("name", pattern)
            val properties = mapOf("name" to "reuse-check-pattern-99")

            repeat(3) {
                assertTrue(InMemoryPropertyFilter.matches(filter, properties))
            }
            val first = regexCacheEntries()[pattern]
            assertTrue(first is Regex, "Expected compiled Regex to be cached for pattern")

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("name" to "reuse-check-pattern-1")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("name" to "no-match")))
            assertSame(
                first,
                regexCacheEntries()[pattern],
                "Compiled Regex must be reused rather than recompiled on each evaluation",
            )
        }

        @Test
        fun `Like filter with empty pattern matches any non-null value`() {
            val filter = PropertyFilter.Like("name", "")

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("name" to "anything")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("name" to null)))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("other" to "anything")))
        }

        @Test
        fun `Like filter handles non-string properties and composes with logical filters`() {
            val like = PropertyFilter.Like("code", "[0-9]+")

            assertTrue(InMemoryPropertyFilter.matches(like, mapOf("code" to 42)))
            assertFalse(InMemoryPropertyFilter.matches(like, mapOf("code" to "abc")))
            assertFalse(InMemoryPropertyFilter.matches(like, mapOf("other" to 42)))
            assertTrue(
                InMemoryPropertyFilter.matches(
                    PropertyFilter.And(listOf(like, PropertyFilter.Eq("active", true))),
                    mapOf("code" to "7", "active" to true),
                ),
            )
            assertFalse(InMemoryPropertyFilter.matches(PropertyFilter.Not(like), mapOf("code" to 42)))
            assertTrue(
                InMemoryPropertyFilter.matches(
                    PropertyFilter.Or(listOf(PropertyFilter.Like("name", "plain-literal"), like)),
                    mapOf("code" to 1),
                ),
            )
        }

        @Test
        fun `case-insensitive filters cache lowercased operands and stay correct across repeated calls`() {
            val containsFilter = PropertyFilter.ContainsIgnoreCase("name", "Alice")
            val eqFilter = PropertyFilter.EqIgnoreCase("status", "Active")
            val properties = mapOf("name" to "Meet ALICE today", "status" to "ACTIVE")

            repeat(3) {
                assertTrue(InMemoryPropertyFilter.matches(containsFilter, properties))
                assertTrue(InMemoryPropertyFilter.matches(eqFilter, properties))
            }
            assertFalse(InMemoryPropertyFilter.matches(containsFilter, mapOf("name" to "Bob")))
            assertFalse(InMemoryPropertyFilter.matches(eqFilter, mapOf("status" to "inactive")))
            assertFalse(InMemoryPropertyFilter.matches(containsFilter, mapOf("name" to null)))
            assertFalse(InMemoryPropertyFilter.matches(eqFilter, mapOf("status" to null)))
            assertTrue(InMemoryPropertyFilter.matches(containsFilter, mapOf("name" to 12345)) == false)
        }

        @Test
        fun `numeric comparisons handle numbers and numeric strings consistently`() {
            val properties = mapOf("n" to 5, "s" to "7.5", "bad" to "not-a-number", "nil" to null)

            assertTrue(InMemoryPropertyFilter.matches(PropertyFilter.Gt("n", 4), properties))
            assertFalse(InMemoryPropertyFilter.matches(PropertyFilter.Gt("n", 5), properties))
            assertTrue(InMemoryPropertyFilter.matches(PropertyFilter.Gte("n", 5), properties))
            assertTrue(InMemoryPropertyFilter.matches(PropertyFilter.Lt("n", 6), properties))
            assertFalse(InMemoryPropertyFilter.matches(PropertyFilter.Lt("n", 5), properties))
            assertTrue(InMemoryPropertyFilter.matches(PropertyFilter.Lte("n", 5), properties))
            assertTrue(InMemoryPropertyFilter.matches(PropertyFilter.Gt("s", 7), properties))
            assertTrue(InMemoryPropertyFilter.matches(PropertyFilter.Lte("s", 7.5), properties))
            assertFalse(InMemoryPropertyFilter.matches(PropertyFilter.Gt("bad", 1), properties))
            assertFalse(InMemoryPropertyFilter.matches(PropertyFilter.Gt("nil", 1), properties))
            assertFalse(InMemoryPropertyFilter.matches(PropertyFilter.Gt("missing", 1), properties))
        }

        @Test
        fun `Like filter reuses one compiled Regex for repeated evaluations and never matches invalid patterns`() {
            val pattern = "bench-[0-9]+-pattern"
            val filter = PropertyFilter.Like("name", pattern)
            val properties = mapOf("name" to "bench-42-pattern")

            repeat(1000) {
                assertTrue(InMemoryPropertyFilter.matches(filter, properties))
            }
            val compiled = regexCacheEntries()[pattern]
            assertTrue(compiled is Regex, "Expected a single cached Regex for the pattern")

            val invalidFilter = PropertyFilter.Like("name", "[unclosed-bench")
            repeat(1000) {
                assertFalse(InMemoryPropertyFilter.matches(invalidFilter, properties))
            }
            val invalidEntry = regexCacheEntries()["[unclosed-bench"]
            assertNotNull(invalidEntry, "Expected invalid patterns to be memoized as a sentinel")
            assertFalse(invalidEntry is Regex)
        }

        @Test
        fun `case-insensitive filters stay correct across repeated evaluations`() {
            val containsFilter = PropertyFilter.ContainsIgnoreCase("name", "Alice")
            val eqFilter = PropertyFilter.EqIgnoreCase("status", "Active")
            val properties = mapOf("name" to "Meet ALICE today", "status" to "ACTIVE")

            repeat(100) {
                assertTrue(InMemoryPropertyFilter.matches(containsFilter, properties))
                assertTrue(InMemoryPropertyFilter.matches(eqFilter, properties))
            }
            assertFalse(InMemoryPropertyFilter.matches(containsFilter, mapOf("name" to 12345)))
            assertFalse(InMemoryPropertyFilter.matches(eqFilter, mapOf("status" to "inactive")))
            assertFalse(InMemoryPropertyFilter.matches(containsFilter, mapOf("name" to null)))
            assertFalse(InMemoryPropertyFilter.matches(eqFilter, emptyMap()))
        }

        @Test
        fun `Like filter hot path reuses cached Regex without recompilation`() {
            val pattern = "perf-bench-[a-z]+-[0-9]+"
            val filter = PropertyFilter.Like("name", pattern)
            val properties = mapOf("name" to "perf-bench-abc-123")

            // Warmup so the pattern is compiled and cached before timing.
            repeat(10_000) {
                InMemoryPropertyFilter.matches(filter, properties)
            }

            val iterations = 100_000
            val startNs = System.nanoTime()
            var matched = 0
            repeat(iterations) {
                if (InMemoryPropertyFilter.matches(filter, properties)) matched++
            }
            val elapsedNs = System.nanoTime() - startNs
            assertEquals(iterations, matched)
            assertTrue(regexCacheEntries()[pattern] is Regex)
            println(
                "[PERF_BENCH] InMemoryPropertyFilter.Like cached-pattern: iterations=$iterations " +
                    "total_ns=$elapsedNs ns_per_op=${elapsedNs / iterations} (single compiled Regex reused, no recompilation)",
            )
        }

        @Suppress("UNCHECKED_CAST")
        private fun regexCacheEntries(): Map<String, Any> {
            val field = InMemoryPropertyFilter::class.java.getDeclaredField("regexCache")
            field.isAccessible = true
            return field.get(InMemoryPropertyFilter) as Map<String, Any>
        }
    }

    @Nested
    inner class InMemoryMatchingTests {

        @Test
        fun `HasElement matches when list property contains the value`() {
            val filter = PropertyFilter.HasElement("visibleTo", "bob")
            val metadata = mapOf("visibleTo" to listOf("alice", "bob"), "type" to "document")

            assertTrue(InMemoryPropertyFilter.matches(filter, metadata))
        }

        @Test
        fun `HasElement does not match when list property lacks the value`() {
            val filter = PropertyFilter.HasElement("visibleTo", "carol")
            val metadata = mapOf("visibleTo" to listOf("alice", "bob"))

            assertFalse(InMemoryPropertyFilter.matches(filter, metadata))
        }

        @Test
        fun `HasElement does not match when key is missing`() {
            val filter = PropertyFilter.HasElement("visibleTo", "bob")
            val metadata = mapOf("type" to "document")

            assertFalse(InMemoryPropertyFilter.matches(filter, metadata))
        }

        @Test
        fun `HasElement does not match a scalar property`() {
            val filter = PropertyFilter.HasElement("visibleTo", "bob")
            val metadata = mapOf("visibleTo" to "bob")

            assertFalse(InMemoryPropertyFilter.matches(filter, metadata))
        }

        @Test
        fun `Eq matches when key equals value`() {
            val filter = PropertyFilter.Eq("owner", "alice")
            val metadata = mapOf("owner" to "alice", "type" to "document")

            assertTrue(InMemoryPropertyFilter.matches(filter, metadata))
        }

        @Test
        fun `Eq does not match when key has different value`() {
            val filter = PropertyFilter.Eq("owner", "alice")
            val metadata = mapOf("owner" to "bob", "type" to "document")

            assertFalse(InMemoryPropertyFilter.matches(filter, metadata))
        }

        @Test
        fun `Eq does not match when key is missing`() {
            val filter = PropertyFilter.Eq("owner", "alice")
            val metadata = mapOf("type" to "document")

            assertFalse(InMemoryPropertyFilter.matches(filter, metadata))
        }

        @Test
        fun `Ne matches when key has different value`() {
            val filter = PropertyFilter.Ne("owner", "alice")
            val metadata = mapOf("owner" to "bob")

            assertTrue(InMemoryPropertyFilter.matches(filter, metadata))
        }

        @Test
        fun `Ne does not match when key equals value`() {
            val filter = PropertyFilter.Ne("owner", "alice")
            val metadata = mapOf("owner" to "alice")

            assertFalse(InMemoryPropertyFilter.matches(filter, metadata))
        }

        @Test
        fun `Gt matches when value is greater`() {
            val filter = PropertyFilter.Gt("score", 0.5)
            val metadata = mapOf("score" to 0.8)

            assertTrue(InMemoryPropertyFilter.matches(filter, metadata))
        }

        @Test
        fun `Gt does not match when value equals`() {
            val filter = PropertyFilter.Gt("score", 0.5)
            val metadata = mapOf("score" to 0.5)

            assertFalse(InMemoryPropertyFilter.matches(filter, metadata))
        }

        @Test
        fun `Gt does not match when value is less`() {
            val filter = PropertyFilter.Gt("score", 0.5)
            val metadata = mapOf("score" to 0.3)

            assertFalse(InMemoryPropertyFilter.matches(filter, metadata))
        }

        @Test
        fun `Gte matches when value is greater or equal`() {
            val filter = PropertyFilter.Gte("score", 0.5)

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("score" to 0.8)))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("score" to 0.5)))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("score" to 0.3)))
        }

        @Test
        fun `Lt matches when value is less`() {
            val filter = PropertyFilter.Lt("score", 0.5)

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("score" to 0.3)))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("score" to 0.5)))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("score" to 0.8)))
        }

        @Test
        fun `Lte matches when value is less or equal`() {
            val filter = PropertyFilter.Lte("score", 0.5)

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("score" to 0.3)))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("score" to 0.5)))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("score" to 0.8)))
        }

        @Test
        fun `numeric comparison works with string values`() {
            val filter = PropertyFilter.Gt("score", 0.5)
            val metadata = mapOf("score" to "0.8")

            assertTrue(InMemoryPropertyFilter.matches(filter, metadata))
        }

        @Test
        fun `numeric comparison works with integer values`() {
            val filter = PropertyFilter.Gte("count", 10)
            val metadata = mapOf("count" to 15)

            assertTrue(InMemoryPropertyFilter.matches(filter, metadata))
        }

        @Test
        fun `In matches when value is in list`() {
            val filter = PropertyFilter.In("status", listOf("active", "pending"))

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("status" to "active")))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("status" to "pending")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("status" to "inactive")))
        }

        @Test
        fun `Nin matches when value is not in list`() {
            val filter = PropertyFilter.Nin("status", listOf("deleted", "archived"))

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("status" to "active")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("status" to "deleted")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("status" to "archived")))
        }

        @Test
        fun `Contains matches when string contains substring`() {
            val filter = PropertyFilter.Contains("description", "machine learning")

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("description" to "intro to machine learning")))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("description" to "machine learning basics")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("description" to "deep learning")))
        }

        @Test
        fun `Contains is case-sensitive`() {
            val filter = PropertyFilter.Contains("name", "Alice")

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("name" to "Alice Smith")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("name" to "alice smith")))
        }

        @Test
        fun `ContainsIgnoreCase matches when string contains substring regardless of case`() {
            val filter = PropertyFilter.ContainsIgnoreCase("name", "alice")

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("name" to "Alice Smith")))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("name" to "ALICE SMITH")))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("name" to "alice smith")))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("name" to "Meet Alice today")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("name" to "Bob Smith")))
        }

        @Test
        fun `ContainsIgnoreCase handles null values`() {
            val filter = PropertyFilter.ContainsIgnoreCase("name", "alice")

            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("name" to null)))
            assertFalse(InMemoryPropertyFilter.matches(filter, emptyMap()))
        }

        @Test
        fun `EqIgnoreCase matches when strings are equal regardless of case`() {
            val filter = PropertyFilter.EqIgnoreCase("status", "active")

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("status" to "active")))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("status" to "Active")))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("status" to "ACTIVE")))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("status" to "AcTiVe")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("status" to "inactive")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("status" to "active "))) // trailing space
        }

        @Test
        fun `EqIgnoreCase handles null values`() {
            val filter = PropertyFilter.EqIgnoreCase("status", "active")

            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("status" to null)))
            assertFalse(InMemoryPropertyFilter.matches(filter, emptyMap()))
        }

        @Test
        fun `StartsWith matches when string starts with prefix`() {
            val filter = PropertyFilter.StartsWith("path", "/api/")

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("path" to "/api/users")))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("path" to "/api/")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("path" to "/web/api/users")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("path" to "api/users")))
        }

        @Test
        fun `StartsWith is case-sensitive`() {
            val filter = PropertyFilter.StartsWith("name", "Dr.")

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("name" to "Dr. Smith")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("name" to "dr. smith")))
        }

        @Test
        fun `StartsWith handles null values`() {
            val filter = PropertyFilter.StartsWith("path", "/api/")

            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("path" to null)))
            assertFalse(InMemoryPropertyFilter.matches(filter, emptyMap()))
        }

        @Test
        fun `EndsWith matches when string ends with suffix`() {
            val filter = PropertyFilter.EndsWith("filename", ".pdf")

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("filename" to "report.pdf")))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("filename" to ".pdf")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("filename" to "report.pdf.bak")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("filename" to "report.PDF")))
        }

        @Test
        fun `EndsWith is case-sensitive`() {
            val filter = PropertyFilter.EndsWith("email", "@example.com")

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("email" to "user@example.com")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("email" to "user@EXAMPLE.COM")))
        }

        @Test
        fun `EndsWith handles null values`() {
            val filter = PropertyFilter.EndsWith("filename", ".pdf")

            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("filename" to null)))
            assertFalse(InMemoryPropertyFilter.matches(filter, emptyMap()))
        }

        @Test
        fun `Like matches when regex pattern matches`() {
            val filter = PropertyFilter.Like("code", "ERR-\\d{3}")

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("code" to "ERR-123")))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("code" to "ERR-999")))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("code" to "prefix ERR-456 suffix")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("code" to "ERR-12"))) // only 2 digits
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("code" to "ERR-ABCD")))
        }

        @Test
        fun `Like supports case-insensitive matching with flag`() {
            val filter = PropertyFilter.Like("status", "(?i)^active$")

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("status" to "active")))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("status" to "Active")))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("status" to "ACTIVE")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("status" to "inactive")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("status" to "active-ish")))
        }

        @Test
        fun `Like handles complex patterns`() {
            // Email pattern
            val emailFilter = PropertyFilter.Like("email", "^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}$")

            assertTrue(InMemoryPropertyFilter.matches(emailFilter, mapOf("email" to "user@example.com")))
            assertTrue(InMemoryPropertyFilter.matches(emailFilter, mapOf("email" to "test.user+tag@sub.domain.org")))
            assertFalse(InMemoryPropertyFilter.matches(emailFilter, mapOf("email" to "not-an-email")))
            assertFalse(InMemoryPropertyFilter.matches(emailFilter, mapOf("email" to "user@")))
        }

        @Test
        fun `Like handles invalid regex gracefully`() {
            val filter = PropertyFilter.Like("text", "[invalid(regex")

            // Invalid regex should return false, not throw
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("text" to "anything")))
        }

        @Test
        fun `Like handles null values`() {
            val filter = PropertyFilter.Like("code", "ERR-\\d+")

            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("code" to null)))
            assertFalse(InMemoryPropertyFilter.matches(filter, emptyMap()))
        }

        @Test
        fun `Like with word boundaries`() {
            val filter = PropertyFilter.Like("text", "\\bcat\\b")

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("text" to "the cat sat")))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("text" to "cat")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("text" to "category")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("text" to "concatenate")))
        }

        @Test
        fun `And matches when all filters match`() {
            val filter = PropertyFilter.And(
                PropertyFilter.Eq("owner", "alice"),
                PropertyFilter.Eq("status", "active")
            )
            val metadata = mapOf("owner" to "alice", "status" to "active")

            assertTrue(InMemoryPropertyFilter.matches(filter, metadata))
        }

        @Test
        fun `And does not match when any filter fails`() {
            val filter = PropertyFilter.And(
                PropertyFilter.Eq("owner", "alice"),
                PropertyFilter.Eq("status", "active")
            )

            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "bob", "status" to "active")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "alice", "status" to "inactive")))
        }

        @Test
        fun `Or matches when any filter matches`() {
            val filter = PropertyFilter.Or(
                PropertyFilter.Eq("owner", "alice"),
                PropertyFilter.Eq("owner", "bob")
            )

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "alice")))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "bob")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "charlie")))
        }

        @Test
        fun `Not inverts filter result`() {
            val filter = PropertyFilter.Not(PropertyFilter.Eq("owner", "alice"))

            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "alice")))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "bob")))
        }

        @Test
        fun `complex nested filter works correctly`() {
            // (owner == "alice" AND status == "active") OR role == "admin"
            val filter = PropertyFilter.Or(
                PropertyFilter.And(
                    PropertyFilter.Eq("owner", "alice"),
                    PropertyFilter.Eq("status", "active")
                ),
                PropertyFilter.Eq("role", "admin")
            )

            // alice with active status - matches first branch
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "alice", "status" to "active")))

            // admin role - matches second branch
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "bob", "role" to "admin")))

            // alice but inactive - fails both branches
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "alice", "status" to "inactive")))

            // bob, not admin - fails both branches
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "bob", "status" to "active")))
        }
    }

    @Nested
    inner class CompanionDslTests {

        @Test
        fun `DSL methods create correct filter types`() {
            assertEquals(PropertyFilter.Eq("k", "v"), PropertyFilter.eq("k", "v"))
            assertEquals(PropertyFilter.Ne("k", "v"), PropertyFilter.ne("k", "v"))
            assertEquals(PropertyFilter.Gt("k", 1), PropertyFilter.gt("k", 1))
            assertEquals(PropertyFilter.Gte("k", 1), PropertyFilter.gte("k", 1))
            assertEquals(PropertyFilter.Lt("k", 1), PropertyFilter.lt("k", 1))
            assertEquals(PropertyFilter.Lte("k", 1), PropertyFilter.lte("k", 1))
            assertEquals(PropertyFilter.In("k", listOf("a", "b")), PropertyFilter.`in`("k", "a", "b"))
            assertEquals(PropertyFilter.Nin("k", listOf("a", "b")), PropertyFilter.nin("k", "a", "b"))
            assertEquals(PropertyFilter.Contains("k", "v"), PropertyFilter.contains("k", "v"))
            assertEquals(PropertyFilter.ContainsIgnoreCase("k", "v"), PropertyFilter.containsIgnoreCase("k", "v"))
            assertEquals(PropertyFilter.EqIgnoreCase("k", "v"), PropertyFilter.eqIgnoreCase("k", "v"))
            assertEquals(PropertyFilter.StartsWith("k", "v"), PropertyFilter.startsWith("k", "v"))
            assertEquals(PropertyFilter.EndsWith("k", "v"), PropertyFilter.endsWith("k", "v"))
            assertEquals(PropertyFilter.Like("k", ".*"), PropertyFilter.like("k", ".*"))
        }

        @Test
        fun `DSL and-or-not methods work correctly`() {
            val f1 = PropertyFilter.Eq("a", "1")
            val f2 = PropertyFilter.Eq("b", "2")

            assertEquals(PropertyFilter.And(listOf(f1, f2)), PropertyFilter.and(f1, f2))
            assertEquals(PropertyFilter.Or(listOf(f1, f2)), PropertyFilter.or(f1, f2))
            assertEquals(PropertyFilter.Not(f1), PropertyFilter.not(f1))
        }
    }

    @Nested
    inner class KotlinOperatorTests {

        @Test
        fun `not operator creates Not filter`() {
            val filter = PropertyFilter.eq("owner", "alice")
            val notFilter = !filter

            assertEquals(PropertyFilter.Not(filter), notFilter)
        }

        @Test
        fun `not operator works with matching`() {
            val filter = !PropertyFilter.eq("owner", "alice")

            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "alice")))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "bob")))
        }

        @Test
        fun `infix and creates And filter`() {
            val f1 = PropertyFilter.eq("owner", "alice")
            val f2 = PropertyFilter.eq("status", "active")

            val combined = f1 and f2

            assertEquals(PropertyFilter.And(listOf(f1, f2)), combined)
        }

        @Test
        fun `infix and works with matching`() {
            val filter = PropertyFilter.eq("owner", "alice") and PropertyFilter.eq("status", "active")

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "alice", "status" to "active")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "alice", "status" to "inactive")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "bob", "status" to "active")))
        }

        @Test
        fun `infix or creates Or filter`() {
            val f1 = PropertyFilter.eq("owner", "alice")
            val f2 = PropertyFilter.eq("owner", "bob")

            val combined = f1 or f2

            assertEquals(PropertyFilter.Or(listOf(f1, f2)), combined)
        }

        @Test
        fun `infix or works with matching`() {
            val filter = PropertyFilter.eq("owner", "alice") or PropertyFilter.eq("owner", "bob")

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "alice")))
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "bob")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "charlie")))
        }

        @Test
        fun `operators can be chained for complex expressions`() {
            // (owner == "alice" AND status == "active") OR role == "admin"
            val filter = (PropertyFilter.eq("owner", "alice") and PropertyFilter.eq("status", "active")) or
                PropertyFilter.eq("role", "admin")

            // alice with active status - matches first branch
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "alice", "status" to "active")))

            // admin role - matches second branch
            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "bob", "role" to "admin")))

            // alice but inactive - fails both branches
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "alice", "status" to "inactive")))
        }

        @Test
        fun `not can be combined with and-or`() {
            // owner == "alice" AND NOT status == "deleted"
            val filter = PropertyFilter.eq("owner", "alice") and !PropertyFilter.eq("status", "deleted")

            assertTrue(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "alice", "status" to "active")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "alice", "status" to "deleted")))
            assertFalse(InMemoryPropertyFilter.matches(filter, mapOf("owner" to "bob", "status" to "active")))
        }

        @Test
        fun `double negation works correctly`() {
            val filter = PropertyFilter.eq("owner", "alice")
            val doubleNegated = !!filter

            // Double negation should behave like original
            assertTrue(InMemoryPropertyFilter.matches(doubleNegated, mapOf("owner" to "alice")))
            assertFalse(InMemoryPropertyFilter.matches(doubleNegated, mapOf("owner" to "bob")))
        }
    }
}
