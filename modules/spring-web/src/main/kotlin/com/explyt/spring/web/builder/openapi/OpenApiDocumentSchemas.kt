/*
 * Copyright (c) 2026 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.web.builder.openapi

import com.explyt.spring.web.util.SpringWebUtil
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.CommonClassNames
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiArrayType
import com.intellij.psi.PsiClassType
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiEnumConstant
import com.intellij.psi.PsiModifier
import com.intellij.psi.PsiPrimitiveType
import com.intellij.psi.PsiType
import com.intellij.psi.PsiTypeParameter
import com.intellij.psi.PsiWildcardType
import com.intellij.psi.util.InheritanceUtil
import com.intellij.psi.util.PropertyUtilBase
import com.intellij.psi.util.TypeConversionUtil
import com.intellij.util.IncorrectOperationException

internal class OpenApiDocumentSchemas {
    val components = linkedMapOf<String, Map<String, Any>>()
    private val componentIds = mutableMapOf<String, String>()
    private val usedIds = mutableSetOf<String>()

    fun schema(canonicalType: String, context: PsiElement): Map<String, Any> {
        scalar(canonicalType)?.let { return it }
        if (canonicalType == SpringWebUtil.MULTIPART_FILE) {
            return mapOf("type" to "object", "properties" to mapOf("file" to mapOf("type" to "string", "format" to "binary")))
        }
        val type = try {
            JavaPsiFacade.getElementFactory(context.project).createTypeFromText(canonicalType, context)
        } catch (_: IncorrectOperationException) {
            return objectSchema
        }
        return schema(type, 0)
    }

    private fun schema(type: PsiType, depth: Int): Map<String, Any> {
        ProgressManager.checkCanceled()
        if (depth > MAX_DEPTH) return objectSchema
        scalar((type as? PsiPrimitiveType)?.boxedTypeName ?: type.canonicalText)?.let { return it }
        if (type is PsiArrayType) return mapOf("type" to "array", "items" to schema(type.componentType, depth + 1))
        if (type is PsiWildcardType) return schema(type.extendsBound, depth + 1)
        if (type !is PsiClassType) return objectSchema
        val resolved = type.resolveGenerics()
        val cls = resolved.element ?: return objectSchema
        val qualifiedName = cls.qualifiedName ?: return objectSchema
        if (cls is PsiTypeParameter || qualifiedName == "java.lang.Object") return objectSchema
        val item = type.parameters.firstOrNull()
        if (qualifiedName == CommonClassNames.JAVA_UTIL_OPTIONAL) {
            return item?.let { schema(it, depth + 1) } ?: objectSchema
        }
        if (qualifiedName in SpringWebUtil.arrayTypes || InheritanceUtil.isInheritor(cls, "java.util.Collection")) {
            return mapOf("type" to "array", "items" to (item?.let { schema(it, depth + 1) } ?: objectSchema))
        }
        if (InheritanceUtil.isInheritor(cls, "java.util.Map")) {
            val valueType = type.parameters.getOrNull(1)
            return mapOf("type" to "object", "additionalProperties" to (valueType?.let { schema(it, depth + 1) } ?: objectSchema))
        }
        if (cls.isEnum) {
            return mapOf("type" to "string", "enum" to cls.fields.filterIsInstance<PsiEnumConstant>().map { it.name })
        }
        if (qualifiedName.startsWith("java.") || qualifiedName.startsWith("kotlin.")) return objectSchema

        val key = type.canonicalText
        componentIds[key]?.let { return reference(it) }
        val simpleName = cls.name ?: return objectSchema
        var id = simpleName
        var suffix = 2
        while (!usedIds.add(id)) id = "$simpleName${suffix++}"
        componentIds[key] = id
        components[id] = objectSchema

        val properties = linkedMapOf<String, Map<String, Any>>()
        for (field in cls.allFields) {
            ProgressManager.checkCanceled()
            if (!field.hasModifierProperty(PsiModifier.PUBLIC) || field.hasModifierProperty(PsiModifier.STATIC)
                || field.hasModifierProperty(PsiModifier.TRANSIENT)) continue
            val owner = field.containingClass ?: continue
            val substitutor = TypeConversionUtil.getSuperClassSubstitutor(owner, cls, resolved.substitutor)
            properties[field.name] = schema(substitutor.substitute(field.type), depth + 1)
        }
        for (getter in cls.allMethods) {
            ProgressManager.checkCanceled()
            if (!getter.hasModifierProperty(PsiModifier.PUBLIC) || getter.hasModifierProperty(PsiModifier.STATIC)
                || !PropertyUtilBase.isSimplePropertyGetter(getter) || getter.name == "getClass") continue
            val name = PropertyUtilBase.getPropertyNameByGetter(getter) ?: continue
            val owner = getter.containingClass ?: continue
            val returnType = getter.returnType ?: continue
            val substitutor = TypeConversionUtil.getSuperClassSubstitutor(owner, cls, resolved.substitutor)
            if (name !in properties) properties[name] = schema(substitutor.substitute(returnType), depth + 1)
        }
        if (properties.isNotEmpty()) components[id] = mapOf("type" to "object", "properties" to properties)
        return reference(id)
    }

    private fun reference(id: String): Map<String, Any> = mapOf("\$ref" to "#/components/schemas/$id")

    companion object {
        private const val MAX_DEPTH = 24
        private val objectSchema = mapOf("type" to "object")
        private val scalars = SpringWebUtil.simpleTypesMap.mapValues { (_, yaml) ->
            yaml.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
                .associate { it.substringBefore(':') to it.substringAfter(':').trim() }
        }

        fun scalar(canonicalType: String): Map<String, String>? = scalars[canonicalType]
    }
}
