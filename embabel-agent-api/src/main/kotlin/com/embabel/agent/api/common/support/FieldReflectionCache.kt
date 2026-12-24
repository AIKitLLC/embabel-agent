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
package com.embabel.agent.api.common.support

import com.embabel.agent.core.IoBinding
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide caches for per-[Class] reflection metadata used on hot paths.
 *
 * Reflection metadata such as declared fields and derived binding sets depends only on the
 * inspected class, so it is computed once and reused across all action instances.
 * All caches are [ConcurrentHashMap]s holding immutable collections, making them
 * safe to share between threads.
 */
internal object FieldReflectionCache {

    private val bindableFieldsByClass = ConcurrentHashMap<Class<*>, List<Field>>()
    private val declaredNamesByClass = ConcurrentHashMap<Class<*>, Set<String>>()
    private val aggregationBindingsByClass = ConcurrentHashMap<Class<*>, Set<IoBinding>>()
    private val eligibleFieldsByClass = ConcurrentHashMap<Class<*>, Set<Field>>()

    /**
     * Non-synthetic, non-static declared fields of the given class, made accessible.
     * Returned in declaration order.
     */
    fun bindableFields(clazz: Class<*>): List<Field> =
        bindableFieldsByClass.computeIfAbsent(clazz) { c ->
            val declaredFields = c.declaredFields
            val bindable = ArrayList<Field>(declaredFields.size)
            for (field in declaredFields) {
                if (!field.isSynthetic && !Modifier.isStatic(field.modifiers)) {
                    field.isAccessible = true
                    bindable.add(field)
                }
            }
            bindable
        }

    /**
     * Non-synthetic, non-static declared fields of the given class, in declaration order.
     *
     * Derived from [bindableFields] so the per-class reflection scan happens only once.
     * The returned set is an immutable snapshot that is safe to share between threads.
     */
    fun eligibleFields(clazz: Class<*>): Set<Field> =
        eligibleFieldsByClass.computeIfAbsent(clazz) { c ->
            java.util.Collections.unmodifiableSet(LinkedHashSet(bindableFields(c)))
        }

    /**
     * Names of all declared fields of the given class, in declaration order.
     */
    fun declaredFieldNames(clazz: Class<*>): Set<String> =
        declaredNamesByClass.computeIfAbsent(clazz) { c ->
            val declaredFields = c.declaredFields
            val names = LinkedHashSet<String>(declaredFields.size)
            for (field in declaredFields) {
                names.add(field.name)
            }
            names
        }

    /**
     * Input bindings derived from the bindable fields of an aggregation type.
     */
    fun aggregationInputBindings(clazz: Class<*>): Set<IoBinding> =
        aggregationBindingsByClass.computeIfAbsent(clazz) { c ->
            val fields = bindableFields(c)
            val bindings = LinkedHashSet<IoBinding>(fields.size.coerceAtLeast(1))
            for (field in fields) {
                bindings.add(IoBinding(type = field.type))
            }
            bindings
        }
}
