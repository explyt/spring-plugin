/*
 * Copyright (c) 2026 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.reference.java

import com.explyt.spring.core.SpringProperties
import com.explyt.spring.test.ExplytJavaLightTestCase
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiClass
import com.intellij.psi.impl.source.resolve.reference.impl.PsiMultiReference
import com.intellij.psi.search.GlobalSearchScope
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertNotNull
import junit.framework.TestCase.assertNull
import junit.framework.TestCase.assertTrue

class AutoConfigurationImportsReferenceTest : ExplytJavaLightTestCase() {

    fun testProjectJavaClassIsReference() {
        val qualifiedName = "com.explyt.demo.ProjectAutoConfiguration"
        myFixture.addClass("package com.explyt.demo; public class ProjectAutoConfiguration {}")
        assertNotNull(JavaPsiFacade.getInstance(project).findClass(qualifiedName, GlobalSearchScope.allScope(project)))

        val importsFile = myFixture.addFileToProject(
            "META-INF/spring/${SpringProperties.AUTOCONFIGURATION_IMPORTS}",
            qualifiedName
        )

        assertNotNull(JavaPsiFacade.getInstance(project).findClass(qualifiedName, GlobalSearchScope.allScope(project)))
        val reference = importsFile.findReferenceAt(importsFile.text.indexOf(qualifiedName))
        assertNotNull(reference)
        val resolvedReference = (reference as? PsiMultiReference)?.references?.first { it.resolve() != null } ?: reference
        assertEquals(qualifiedName, resolvedReference?.rangeInElement?.let { importsFile.text.substring(it.startOffset, it.endOffset) })
        assertEquals(qualifiedName, (resolvedReference?.resolve() as? PsiClass)?.qualifiedName)
    }

    fun testClassNameLineHasOneFullRangeReferenceToItsClass() {
        val qualifiedName = "com.explyt.demo.ProjectAutoConfiguration"
        val targetClass = myFixture.addClass("package com.explyt.demo; public class ProjectAutoConfiguration {}")
        val importsFile = myFixture.addFileToProject(
            "META-INF/spring/${SpringProperties.AUTOCONFIGURATION_IMPORTS}",
            qualifiedName
        )

        val referenceAtClassName = importsFile.findReferenceAt(importsFile.text.indexOf(qualifiedName))
        val references = when (referenceAtClassName) {
            is PsiMultiReference -> referenceAtClassName.references.toList()
            null -> emptyList()
            else -> listOf(referenceAtClassName)
        }

        val actualReferences = references.map {
            it.rangeInElement.substring(importsFile.text) to (it.resolve() as? PsiClass)?.qualifiedName
        }
        assertEquals(listOf(qualifiedName to qualifiedName), actualReferences)
        assertEquals(targetClass, references.singleOrNull()?.resolve())
    }


    fun testExactImportsFilenameOutsideMetaInfSpringHasNoReference() {
        val qualifiedName = "com.explyt.demo.ProjectAutoConfiguration"
        myFixture.addClass("package com.explyt.demo; public class ProjectAutoConfiguration {}")

        val importsFile = myFixture.addFileToProject(
            "META-INF/other/${SpringProperties.AUTOCONFIGURATION_IMPORTS}",
            qualifiedName
        )

        assertNull(importsFile.findReferenceAt(importsFile.text.indexOf(qualifiedName)))
    }

    fun testTrailingCommentIsOutsideReferenceRange() {
        val qualifiedName = "com.explyt.demo.ProjectAutoConfiguration"
        val text = "$qualifiedName # Boot explanation"
        myFixture.addClass("package com.explyt.demo; public class ProjectAutoConfiguration {}")
        assertNotNull(JavaPsiFacade.getInstance(project).findClass(qualifiedName, GlobalSearchScope.allScope(project)))

        val importsFile = myFixture.addFileToProject(
            "META-INF/spring/${SpringProperties.AUTOCONFIGURATION_IMPORTS}",
            text
        )
        assertNotNull(JavaPsiFacade.getInstance(project).findClass(qualifiedName, GlobalSearchScope.allScope(project)))
        val reference = importsFile.findReferenceAt(text.indexOf(qualifiedName))
        assertNotNull(reference)
        val resolvedReference = (reference as? PsiMultiReference)?.references?.first { it.resolve() != null } ?: reference
        assertEquals(qualifiedName, resolvedReference?.rangeInElement?.let { text.substring(it.startOffset, it.endOffset) })
        assertEquals(qualifiedName, (resolvedReference?.resolve() as? PsiClass)?.qualifiedName)
        assertNull(importsFile.findReferenceAt(text.indexOf("Boot explanation")))
    }

    fun testBlankAndCommentLinesHaveNoReference() {
        val text = "# comment\n\n   \n"
        val importsFile = myFixture.addFileToProject(
            "META-INF/spring/${SpringProperties.AUTOCONFIGURATION_IMPORTS}",
            text
        )

        assertNull(importsFile.findReferenceAt(text.indexOf("comment")))
        assertNull(importsFile.findReferenceAt(text.indexOf("\n\n") + 1))
    }

    fun testOrdinaryPropertiesFileHasNoReference() {
        val qualifiedName = "com.explyt.demo.ProjectAutoConfiguration"
        myFixture.addClass("package com.explyt.demo; public class ProjectAutoConfiguration {}")
        assertNotNull(JavaPsiFacade.getInstance(project).findClass(qualifiedName, GlobalSearchScope.allScope(project)))

        val propertiesFile = myFixture.configureByText("application.properties", qualifiedName)

        assertNull(propertiesFile.findReferenceAt(qualifiedName.length / 2))
    }
}
