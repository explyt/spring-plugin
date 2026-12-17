/*
 * Copyright (c) 2026 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.reference.java

import com.explyt.spring.core.SpringProperties
import com.explyt.spring.test.ExplytJavaLightTestCase
import com.intellij.psi.PsiClass
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertNull

class AutoConfigurationImportsReferenceTest : ExplytJavaLightTestCase() {

    fun testProjectJavaClassIsReference() {
        val qualifiedName = "com.explyt.demo.ProjectAutoConfiguration"
        myFixture.addFileToProject(
            "com/explyt/demo/ProjectAutoConfiguration.java",
            "package com.explyt.demo; public class ProjectAutoConfiguration {}"
        )

        val importsFile = myFixture.configureByText(
            SpringProperties.AUTOCONFIGURATION_IMPORTS,
            qualifiedName
        )

        val reference = importsFile.findReferenceAt(importsFile.text.indexOf(qualifiedName))
        assertEquals(qualifiedName, (reference?.resolve() as? PsiClass)?.qualifiedName)
    }

    fun testTrailingCommentIsOutsideReferenceRange() {
        val qualifiedName = "com.explyt.demo.ProjectAutoConfiguration"
        val text = "$qualifiedName # Boot explanation"
        myFixture.addFileToProject(
            "com/explyt/demo/ProjectAutoConfiguration.java",
            "package com.explyt.demo; public class ProjectAutoConfiguration {}"
        )

        val importsFile = myFixture.configureByText(SpringProperties.AUTOCONFIGURATION_IMPORTS, text)
        assertEquals(
            qualifiedName,
            (importsFile.findReferenceAt(text.indexOf(qualifiedName))?.resolve() as? PsiClass)?.qualifiedName
        )
        assertNull(importsFile.findReferenceAt(text.indexOf("Boot explanation")))
    }

    fun testBlankAndCommentLinesHaveNoReference() {
        val text = "# comment\n\n   \n"
        val importsFile = myFixture.configureByText(SpringProperties.AUTOCONFIGURATION_IMPORTS, text)

        assertNull(importsFile.findReferenceAt(text.indexOf("comment")))
        assertNull(importsFile.findReferenceAt(text.indexOf("\n\n") + 1))
    }
}
