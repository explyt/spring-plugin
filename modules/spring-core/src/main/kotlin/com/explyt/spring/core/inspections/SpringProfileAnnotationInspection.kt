/*
 * Copyright (c) 2024 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.inspections

import com.explyt.inspection.SpringBaseUastLocalInspectionTool
import com.explyt.spring.core.SpringCoreBundle
import com.explyt.spring.core.SpringCoreClasses
import com.explyt.spring.core.SpringProperties
import com.explyt.spring.core.language.profiles.ProfilesLanguage
import com.intellij.codeInspection.InspectionManager
import com.intellij.codeInspection.ProblemDescriptor
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiLanguageInjectionHost
import com.intellij.psi.PsiLiteralExpression
import org.jetbrains.kotlin.psi.KtStringTemplateExpression
import org.jetbrains.uast.*


class SpringProfileAnnotationInspection : SpringBaseUastLocalInspectionTool() {

    override fun checkClass(
        uClass: UClass, manager: InspectionManager, isOnTheFly: Boolean
    ): Array<ProblemDescriptor>? {
        val annotation = uClass.findAnnotation(SpringCoreClasses.PROFILE) ?: return null
        return problemDescriptors(annotation, manager, isOnTheFly)
    }

    override fun checkMethod(
        method: UMethod,
        manager: InspectionManager,
        isOnTheFly: Boolean
    ): Array<ProblemDescriptor>? {
        val annotation = method.findAnnotation(SpringCoreClasses.PROFILE) ?: return null
        return problemDescriptors(annotation, manager, isOnTheFly)
    }

    private fun problemDescriptors(
        annotation: UAnnotation, manager: InspectionManager, isOnTheFly: Boolean
    ): Array<ProblemDescriptor>? {
        val attributeValue = annotation.findAttributeValue(SpringProperties.VALUE)
            ?: return noProfileProblem(annotation.sourcePsi, manager, isOnTheFly)
        return when (attributeValue) {
            is UCallExpression -> {
                val profiles = attributeValue.valueArguments
                if (profiles.isEmpty()) return noProfileProblem(attributeValue.sourcePsi, manager, isOnTheFly)
                profiles.flatMap { collectProblems(it, manager, isOnTheFly) }.toTypedArray()
            }

            else -> collectProblems(attributeValue, manager, isOnTheFly).toTypedArray()
        }
    }

    private fun noProfileProblem(
        sourcePsi: PsiElement?, manager: InspectionManager, isOnTheFly: Boolean
    ): Array<ProblemDescriptor>? = sourcePsi?.let {
        arrayOf(
            manager.createProblemDescriptor(
                it, SpringCoreBundle.message("explyt.spring.inspection.profile.noProfile"),
                isOnTheFly, emptyArray(), ProblemHighlightType.GENERIC_ERROR
            )
        )
    }

    private fun collectProblems(
        attributeValue: UExpression, manager: InspectionManager, isOnTheFly: Boolean
    ): List<ProblemDescriptor> {
        val sourcePsi = when (val source = attributeValue.sourcePsi) {
            is PsiLiteralExpression -> (source as? PsiLanguageInjectionHost)?.takeIf { source.value is String }
            is KtStringTemplateExpression -> source.takeUnless { it.hasInterpolation() }
            else -> null
        } ?: return emptyList()
        val escaper = sourcePsi.createLiteralTextEscaper()
        val valueRange = escaper.relevantTextRange
        val decoded = StringBuilder()
        if (!escaper.decode(valueRange, decoded)) return emptyList()
        val valueText = decoded.toString()
        if (valueText.isEmpty()) {
            return listOf(
                manager.createProblemDescriptor(
                    sourcePsi, SpringCoreBundle.message("explyt.spring.inspection.profile.empty"),
                    isOnTheFly, emptyArray(), ProblemHighlightType.GENERIC_ERROR
                )
            )
        }

        val errorElements = PsiFileFactory.getInstance(manager.project)
            .createFileFromText(ProfilesLanguage.INSTANCE, valueText).children
            .filterIsInstance<PsiErrorElement>()
        if (errorElements.isEmpty()) return emptyList()
        return errorElements.mapNotNull { errorElement ->
            val errorRange = errorElement.textRange
            val start = escaper.getOffsetInHost(errorRange.startOffset, valueRange)
            val end = escaper.getOffsetInHost(errorRange.endOffset, valueRange)
            if (start < valueRange.startOffset || end < start || end > valueRange.endOffset) return@mapNotNull null
            manager.createProblemDescriptor(
                sourcePsi, TextRange(start, end),
                errorElement.errorDescription, ProblemHighlightType.GENERIC_ERROR, isOnTheFly
            )
        }
    }
}