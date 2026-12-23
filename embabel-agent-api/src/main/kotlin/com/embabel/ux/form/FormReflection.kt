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
import kotlin.reflect.full.memberProperties

/**
 * Cached Kotlin reflection metadata shared by the form generator and binder.
 *
 * Every reflective lookup (member properties and the Java backing-field declaration
 * order scan) is resolved once per [KClass] and reused, so repeated form generation
 * and form binding never re-run expensive reflection.
 */
internal object FormReflection {

    /**
     * Combined per-class reflection metadata: all member properties, plus the subset
     * backed by Java fields in declaration order.
     */
    private class FormClassMetadata(
        val memberProperties: List<KProperty1<*, *>>,
        val orderedProperties: List<KProperty<*>>,
    )

    private val metadataCache = ConcurrentHashMap<KClass<*>, FormClassMetadata>()

    /**
     * All member properties of [kClass], cached per class.
     */
    fun memberProperties(kClass: KClass<*>): List<KProperty1<*, *>> = metadata(kClass).memberProperties

    /**
     * Kotlin properties ordered by the declaration order of their backing Java fields.
     */
    fun propertiesInDeclarationOrder(kClass: KClass<*>): List<KProperty<*>> = metadata(kClass).orderedProperties

    private fun metadata(kClass: KClass<*>): FormClassMetadata =
        metadataCache.computeIfAbsent(kClass) { buildMetadata(it) }

    private fun buildMetadata(kClass: KClass<*>): FormClassMetadata {
        // Index Kotlin properties by name once, sized to avoid rehashing
        val memberProperties = kClass.memberProperties
        val kotlinProperties = HashMap<String, KProperty<*>>(memberProperties.size * 2)
        for (property in memberProperties) {
            kotlinProperties[property.name] = property
        }
        // Get Java fields in declaration order
        val javaFields = kClass.java.declaredFields
        // Return Kotlin properties in the same order as Java fields, single pass
        val ordered = ArrayList<KProperty<*>>(javaFields.size)
        for (field in javaFields) {
            val property = kotlinProperties[field.name]
            if (property != null) {
                ordered.add(property)
            }
        }
        return FormClassMetadata(memberProperties.toList(), ordered)
    }
}
