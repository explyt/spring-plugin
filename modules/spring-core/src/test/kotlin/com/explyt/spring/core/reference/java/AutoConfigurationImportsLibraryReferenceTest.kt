/*
 * Copyright (c) 2026 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.reference.java

import com.explyt.spring.core.SpringProperties
import com.explyt.spring.test.ExplytJavaLightTestCase
import com.explyt.spring.test.TestLibrary
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiClass
import com.intellij.psi.impl.source.resolve.reference.impl.PsiMultiReference
import com.intellij.psi.search.GlobalSearchScope
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertNotNull
import junit.framework.TestCase.assertTrue

class AutoConfigurationImportsLibraryReferenceTest : ExplytJavaLightTestCase() {

    override val libraries: Array<TestLibrary> = arrayOf(TestLibrary.springBootAutoConfigure_3_1_1)

    fun testCompiledLibraryJavaClassIsReference() {
        val qualifiedName = "org.springframework.boot.autoconfigure.EnableAutoConfiguration"
        val libraryClass = JavaPsiFacade.getInstance(project).findClass(qualifiedName, GlobalSearchScope.allScope(project))
        assertNotNull(libraryClass)
        assertTrue(ProjectFileIndex.getInstance(project).isInLibraryClasses(libraryClass!!.containingFile.virtualFile))

        val importsFile = myFixture.addFileToProject(
            "META-INF/spring/${SpringProperties.AUTOCONFIGURATION_IMPORTS}",
            qualifiedName
        )

        val reference = importsFile.findReferenceAt(importsFile.text.indexOf(qualifiedName))
        assertNotNull(reference)
        val resolvedReference = (reference as? PsiMultiReference)?.references?.first { it.resolve() != null } ?: reference
        val resolvedClass = resolvedReference?.resolve() as? PsiClass
        assertEquals(qualifiedName, resolvedClass?.qualifiedName)
        assertTrue(ProjectFileIndex.getInstance(project).isInLibraryClasses(resolvedClass!!.containingFile.virtualFile))
    }
}
