/*
 * Copyright (c) 2026 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.providers.kotlin

import com.explyt.spring.core.SpringCoreClasses
import com.explyt.spring.core.SpringIcons
import com.explyt.spring.core.inspections.SpringBeanIncorrectAutowiringInspection
import com.explyt.spring.core.service.SpringSearchServiceFacade
import com.explyt.spring.test.ExplytKotlinLightTestCase
import com.explyt.spring.test.TestLibrary
import com.explyt.spring.test.util.SpringGutterTestUtil.getGutterTargetsStrings
import com.intellij.psi.PsiFile

class InheritedGenericAutowiringTest : ExplytKotlinLightTestCase() {
    override val libraries: Array<TestLibrary> = arrayOf(TestLibrary.springContext_6_0_7)

    fun testFieldWithMixedBindingsHasNoDiagnostic() =
        assertDiagnostics(addSources(FIELD, alpha = true), emptyList())

    fun testPrivateSetterWithMixedBindingsHasNoDiagnostic() =
        assertDiagnostics(addSources(SETTER, alpha = true), emptyList())

    fun testMissingPrivateSetterIsReportedOnlyAtItsDeclaration() =
        assertDiagnostics(addSources(SETTER), listOf("Base.kt:setterPort"))

    fun testSuppressedPrivateSetterHasNoDiagnosticAtDeclarationOrSubclass() =
        assertDiagnostics(addSources("@Suppress(\"$INSPECTION_ID\")\n$SETTER"), emptyList())

    fun testFieldNavigatesToDistinctMatchingBeans() =
        assertTargets(FIELD, listOf("alphaPort()", "betaPort()"))

    fun testPrivateSetterNavigatesToDistinctMatchingBeans() =
        assertTargets(SETTER, listOf("alphaPort()", "betaPort()"))

    fun testNonGenericFieldStillNavigatesToItsBean() =
        assertTargets("@field:Autowired lateinit var port: AlphaPort", listOf("alphaPort()"))

    private fun assertDiagnostics(files: List<PsiFile>, expected: List<String>) {
        myFixture.enableInspections(SpringBeanIncorrectAutowiringInspection::class.java)
        val diagnostics = files.flatMap { file ->
            myFixture.configureFromExistingVirtualFile(file.virtualFile)
            myFixture.doHighlighting().filter { it.inspectionToolId == INSPECTION_ID }.map {
                val anchor = file.text.substring(it.startOffset, it.endOffset)
                "${file.name}:$anchor" to it.description
            }
        }
        assertEquals("Autowiring highlights: $diagnostics", expected, diagnostics.map { it.first })
        for ((anchor, description) in diagnostics) {
            assertTrue("Expected a missing-bean diagnostic at $anchor, got $description", description.orEmpty().contains("No beans"))
        }
    }

    private fun assertTargets(injection: String, expected: List<String>) {
        val (base) = addSources(injection, alpha = true, beta = true)
        myFixture.configureFromExistingVirtualFile(base.virtualFile)
        val gutters = myFixture.findAllGutters().filter { it.icon == SpringIcons.SpringBeanDependencies }
        val targets = gutters.flatMap { getGutterTargetsStrings(it) }.sorted()
        assertEquals("Forward injection targets (${gutters.size} gutters)", expected, targets)
        assertEquals(1, gutters.size)
    }

    private fun addSources(injection: String, alpha: Boolean = false, beta: Boolean = false): List<PsiFile> {
        val base = myFixture.addFileToProject("example/Base.kt", """
            package example
            import ${SpringCoreClasses.AUTOWIRED}
            interface Port
            abstract class Base<T : Port> {
                $injection
            }
            abstract class Middle<U : Port> : Base<U>()
        """.trimIndent())
        val consumers = myFixture.addFileToProject("example/Consumers.kt", """
            package example
            import ${SpringCoreClasses.COMPONENT}
            @Component class AlphaConsumer : Middle<AlphaPort>()
            @Component class BetaConsumer : Middle<BetaPort>()
        """.trimIndent())
        myFixture.addFileToProject("example/Wiring.kt", """
            package example
            import ${SpringCoreClasses.BEAN}
            import ${SpringCoreClasses.CONFIGURATION}
            class AlphaPort : Port
            class BetaPort : Port
            class OtherPort : Port
            @Configuration(proxyBeanMethods = false)
            class Wiring {
                ${if (alpha) "@Bean fun alphaPort(): AlphaPort = AlphaPort()" else ""}
                ${if (beta) "@Bean fun betaPort(): BetaPort = BetaPort()" else ""}
                @Bean fun otherPort(): OtherPort = OtherPort()
            }
        """.trimIndent())

        val expectedBeans = buildSet {
            addAll(listOf("example.AlphaConsumer", "example.BetaConsumer", "example.OtherPort"))
            if (alpha) add("example.AlphaPort")
            if (beta) add("example.BetaPort")
        }
        val beans = SpringSearchServiceFacade.getInstance(project).getAllActiveBeans(module)
            .mapNotNull { it.psiClass.qualifiedName }.filter { it.startsWith("example.") && it != "example.Wiring" }.toSet()
        assertEquals("Registered consumers and candidates", expectedBeans, beans)
        return listOf(base, consumers)
    }

    private companion object {
        const val INSPECTION_ID = "SpringInjectionAutowiringInspection"
        const val FIELD = "@field:Autowired lateinit var fieldPort: T"
        const val SETTER = "@Autowired private fun setPort(setterPort: T) {}"
    }
}
