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
package com.embabel.ux.form

import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KClass
import kotlin.reflect.KProperty
import kotlin.reflect.KProperty1
import kotlin.reflect.jvm.kotlinProperty

/**
 * Cached Kotlin reflection metadata shared by the form generator and binder.
 *
 * Every reflective lookup (the property scan and the Java backing-field declaration
 * order scan) is resolved once per [KClass] and reused, so repeated form generation
 * and form binding never re-run expensive reflection.
 */
internal object FormReflection {

    /**
     * Combined per-class reflection metadata: all member properties, plus the subset
     * backed by Java fields in declaration order.
     */
    private class FormClassMetadata(
        val properties: List<KProperty1<*, *>>,
        val orderedProperties: List<KProperty<*>>,
    )

    private val metadataCache = ConcurrentHashMap<KClass<*>, FormClassMetadata>()

    /**
     * All Kotlin properties of [kClass], cached per class.
     */
    fun properties(kClass: KClass<*>): List<KProperty1<*, *>> = metadata(kClass).properties

    /**
     * Kotlin properties ordered by the declaration order of their backing Java fields.
     */
    fun propertiesInDeclarationOrder(kClass: KClass<*>): List<KProperty<*>> = metadata(kClass).orderedProperties

    private fun metadata(kClass: KClass<*>): FormClassMetadata =
        metadataCache[kClass] ?: metadataCache.computeIfAbsent(kClass) { buildMetadata(it) }

    private fun buildMetadata(kClass: KClass<*>): FormClassMetadata {
        // Single pass over declared backing fields maps each one straight to its Kotlin
        // property: the class's own fields give declaration order, and walking superclasses
        // restores the full member listing (inherited properties included) without any extra
        // reflection pass, so neither a name index nor a second scan is needed.
        val declaredProperties = ArrayList<KProperty1<*, *>>()
        val ordered = ArrayList<KProperty<*>>()
        val javaClass = kClass.java
        var current: Class<*>? = javaClass
        while (current != null && current != Any::class.java) {
            val isOwnClass = current === javaClass
            for (field in current.declaredFields) {
                val property = field.kotlinProperty
                if (property is KProperty1<*, *>) {
                    declaredProperties.add(property)
                    if (isOwnClass) {
                        ordered.add(property)
                    }
                }
            }
            current = current.superclass
        }
        // Keep the same name-ordered listing previously produced by memberProperties
        declaredProperties.sortBy { it.name }
        return FormClassMetadata(declaredProperties, ordered)
    }
}
