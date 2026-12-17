/*
 * Copyright (c) 2026 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.reference.kotlin

import com.explyt.spring.core.SpringProperties
import com.explyt.spring.test.ExplytKotlinLightTestCase
import com.intellij.psi.PsiClass
import junit.framework.TestCase.assertEquals

class AutoConfigurationImportsReferenceTest : ExplytKotlinLightTestCase() {

    fun testProjectKotlinClassIsReference() {
        val qualifiedName = "com.explyt.demo.ProjectAutoConfiguration"
        myFixture.addFileToProject(
            "com/explyt/demo/ProjectAutoConfiguration.kt",
            "package com.explyt.demo\nclass ProjectAutoConfiguration"
        )

        val importsFile = myFixture.configureByText(
            SpringProperties.AUTOCONFIGURATION_IMPORTS,
            qualifiedName
        )

        val reference = importsFile.findReferenceAt(importsFile.text.indexOf(qualifiedName))
        assertEquals(qualifiedName, (reference?.resolve() as? PsiClass)?.qualifiedName)
    }
}
