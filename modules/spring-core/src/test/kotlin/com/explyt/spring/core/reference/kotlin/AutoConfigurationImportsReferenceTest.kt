/*
 * Copyright (c) 2026 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.reference.kotlin

import com.explyt.spring.core.SpringProperties
import com.explyt.spring.test.ExplytKotlinLightTestCase
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiClass
import com.intellij.psi.search.GlobalSearchScope
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertNotNull

class AutoConfigurationImportsReferenceTest : ExplytKotlinLightTestCase() {

    fun testProjectKotlinClassIsReference() {
        val qualifiedName = "com.explyt.demo.ProjectAutoConfiguration"
        myFixture.addClass("package com.explyt.demo\nclass ProjectAutoConfiguration")
        assertNotNull(JavaPsiFacade.getInstance(project).findClass(qualifiedName, GlobalSearchScope.allScope(project)))

        val importsFile = myFixture.addFileToProject(
            "META-INF/spring/${SpringProperties.AUTOCONFIGURATION_IMPORTS}",
            qualifiedName
        )

        val reference = importsFile.findReferenceAt(importsFile.text.indexOf(qualifiedName))
        assertNotNull(reference)
        val resolvedReference = (reference as? com.intellij.psi.impl.source.resolve.reference.impl.PsiMultiReference)
            ?.references?.first { it.resolve() != null } ?: reference
        assertEquals(qualifiedName, (resolvedReference?.resolve() as? PsiClass)?.qualifiedName)
    }
}
