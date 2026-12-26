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
package com.embabel.agent.spi.support.persistence

import com.embabel.agent.core.persistence.BlackboardEntryDeserializationContext
import com.embabel.agent.core.persistence.BlackboardEntrySerializationContext
import com.embabel.agent.core.support.InMemoryBlackboard
import com.embabel.agent.core.support.InMemoryBlackboardState
import com.embabel.agent.core.support.InternalAgentStateApi
import java.util.IdentityHashMap

/**
 * Converts [InMemoryBlackboard] instances to and from durable snapshot models.
 *
 * This is support-layer code for the current in-memory blackboard implementation.
 * It preserves ordered entries, hidden entries, named bindings, and protected
 * keys without exposing those implementation details through the public
 * [com.embabel.agent.core.Blackboard] API.
 */
@OptIn(InternalAgentStateApi::class)
internal class InMemoryBlackboardSnapshotter(
    private val serializerResolver: BlackboardEntrySerializerResolver,
) {

    fun snapshot(
        blackboard: InMemoryBlackboard,
        processId: String? = null,
    ): BlackboardSnapshot {
        val state = blackboard.internalState()

        // Index hidden entries once (identity for most values, equality for
        // java.time values) so each entry check is O(1) rather than scanning.
        var hiddenIdentity: IdentityHashMap<Any, Boolean>? = null
        var hiddenJavaTime: HashSet<Any>? = null
        for (hidden in state.hiddenEntries) {
            if (hidden.isJavaTimeValue()) {
                (hiddenJavaTime ?: HashSet<Any>().also { hiddenJavaTime = it }).add(hidden)
            } else {
                (hiddenIdentity ?: IdentityHashMap<Any, Boolean>().also { hiddenIdentity = it })[hidden] = true
            }
        }

        val entries = state.entries
        val entrySnapshots = ArrayList<BlackboardEntrySnapshot>(entries.size)
        // First occurrence wins, matching an ordered first-match scan.
        val linkedByReference = IdentityHashMap<Any, BlackboardEntrySnapshot>()
        val linkedByJavaTimeValue = HashMap<Any, BlackboardEntrySnapshot>()
        for (index in entries.indices) {
            val value = entries[index]
            val sequence = index.toLong()
            val snapshot = BlackboardEntrySnapshot(
                entryId = entryId(state.blackboardId, sequence),
                sequence = sequence,
                value = serializerResolver.serialize(
                    value = value,
                    context = BlackboardEntrySerializationContext(
                        processId = processId,
                        entrySequence = sequence,
                    ),
                ),
                hidden = isHidden(value, hiddenIdentity, hiddenJavaTime),
            )
            entrySnapshots.add(snapshot)
            if (value.isJavaTimeValue()) {
                linkedByJavaTimeValue.putIfAbsent(value, snapshot)
            } else {
                linkedByReference.putIfAbsent(value, snapshot)
            }
        }

        val bindings = LinkedHashMap<String, BlackboardBindingSnapshot>(state.bindings.size)
        for ((key, value) in state.bindings) {
            // If a named binding points at an object already present in the
            // ordered entries list, store the entry id instead of duplicating
            // the value payload. Restore then reuses the same object instance
            // for both the binding and the blackboard entry.
            val linkedEntry = linkedEntryFor(value, linkedByReference, linkedByJavaTimeValue)
            bindings[key] = BlackboardBindingSnapshot(
                key = key,
                value = if (linkedEntry != null) linkedEntry.value else serializerResolver.serialize(
                    value = value,
                    context = BlackboardEntrySerializationContext(
                        processId = processId,
                        key = key,
                    ),
                ),
                entryId = linkedEntry?.entryId,
                protected = key in state.protectedKeys,
            )
        }

        return BlackboardSnapshot(
            blackboardId = state.blackboardId,
            entries = entrySnapshots,
            bindings = bindings,
        )
    }

    fun restore(
        snapshot: BlackboardSnapshot,
        processId: String? = null,
    ): InMemoryBlackboard {
        val entriesById = HashMap<String, Any>(snapshot.entries.size * 2)
        // Last entry wins on duplicate ids, matching an associate() pass.
        for (entry in snapshot.entries) {
            entriesById[entry.entryId] = serializerResolver.deserialize(
                value = entry.value,
                context = BlackboardEntryDeserializationContext(
                    processId = processId,
                    entrySequence = entry.sequence,
                ),
            )
        }
        val entries = ArrayList<Any>(snapshot.entries.size)
        val hiddenEntries = LinkedHashSet<Any>()
        for (entry in snapshot.entries) {
            val value = entriesById.getValue(entry.entryId)
            entries.add(value)
            if (entry.hidden) {
                hiddenEntries.add(value)
            }
        }
        val bindings = LinkedHashMap<String, Any>(snapshot.bindings.size * 2)
        val protectedKeys = LinkedHashSet<String>()
        for ((key, binding) in snapshot.bindings) {
            bindings[key] = binding.entryId?.let { entriesById.getValue(it) }
                ?: serializerResolver.deserialize(
                    value = binding.value,
                    context = BlackboardEntryDeserializationContext(
                        processId = processId,
                        key = key,
                    ),
                )
            if (binding.protected) {
                protectedKeys.add(key)
            }
        }
        val state = InMemoryBlackboardState(
            blackboardId = snapshot.blackboardId,
            bindings = bindings,
            entries = entries,
            hiddenEntries = hiddenEntries,
            protectedKeys = protectedKeys,
        )
        return InMemoryBlackboard(snapshot.blackboardId).apply {
            replaceInternalState(state)
        }
    }

    private fun entryId(
        blackboardId: String,
        sequence: Long,
    ): String = "$blackboardId:$sequence"

    private fun isHidden(
        value: Any,
        hiddenIdentity: IdentityHashMap<Any, Boolean>?,
        hiddenJavaTime: HashSet<Any>?,
    ): Boolean =
        if (value.isJavaTimeValue()) {
            hiddenJavaTime?.contains(value) == true || hiddenIdentity?.containsKey(value) == true
        } else {
            hiddenIdentity?.containsKey(value) == true || hiddenJavaTime?.contains(value) == true
        }

    private fun linkedEntryFor(
        value: Any,
        linkedByReference: IdentityHashMap<Any, BlackboardEntrySnapshot>,
        linkedByJavaTimeValue: HashMap<Any, BlackboardEntrySnapshot>,
    ): BlackboardEntrySnapshot? =
        if (value.isJavaTimeValue()) {
            linkedByJavaTimeValue[value] ?: linkedByReference[value]
        } else {
            linkedByReference[value] ?: linkedByJavaTimeValue[value]
        }

    // Values identified here are matched by structural equality (==) instead of
    // reference equality (===). For all other types, equal-but-distinct objects
    // (e.g. separately constructed data class instances with identical fields) are
    // treated as different blackboard values and serialized separately.
    private fun Any.isJavaTimeValue(): Boolean =
        javaClass.name.startsWith("java.time.")
}
