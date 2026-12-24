/*
 * Copyright (c) 2026 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.autoconfigure.reference

import com.explyt.spring.core.SpringProperties
import com.explyt.spring.core.autoconfigure.language.AutoConfigurationImportsFileType
import com.intellij.lang.properties.psi.impl.PropertyKeyImpl
import com.intellij.openapi.util.TextRange
import com.intellij.patterns.PlatformPatterns
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiReference
import com.intellij.psi.PsiReferenceBase
import com.intellij.psi.PsiReferenceContributor
import com.intellij.psi.PsiReferenceProvider
import com.intellij.psi.PsiReferenceRegistrar
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.util.ProcessingContext

class AutoConfigurationImportsReferenceContributor : PsiReferenceContributor() {
    override fun registerReferenceProviders(registrar: PsiReferenceRegistrar) {
        registrar.registerReferenceProvider(
            PlatformPatterns.psiElement()
                .inVirtualFile(PlatformPatterns.virtualFile().withName(SpringProperties.AUTOCONFIGURATION_IMPORTS)),
            AutoConfigurationImportsReferenceProvider
        )
    }
}

private object AutoConfigurationImportsReferenceProvider : PsiReferenceProvider() {
    override fun getReferencesByElement(element: PsiElement, context: ProcessingContext): Array<PsiReference> {
        val file = element.containingFile.virtualFile
        if (file == null ||
            (!AutoConfigurationImportsFileType.isMyFileType(file) &&
                (file.parent?.name != SpringProperties.SPRING ||
                    file.parent?.parent?.name != SpringProperties.META_INF))
        ) return PsiReference.EMPTY_ARRAY

        val text = element.text
        val start = text.indexOfFirst { !it.isWhitespace() }
        if (start < 0 || text[start] == '#') return PsiReference.EMPTY_ARRAY
        val comment = text.indexOf('#', start)
        val end = (if (comment < 0) text.length else comment)
            .let { text.substring(0, it).trimEnd().length }
        if (end <= start) return PsiReference.EMPTY_ARRAY
        val name = text.substring(start, end)
        return arrayOf(object : PsiReferenceBase<PsiElement>(element, TextRange(start, end), true) {
            override fun resolve(): PsiElement? = JavaPsiFacade.getInstance(element.project)
                .findClass(name, GlobalSearchScope.allScope(element.project))
        })
    }
}
