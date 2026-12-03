/*
 * Copyright (c) 2026 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.providers.java

import com.explyt.spring.core.SpringCoreClasses
import com.explyt.spring.core.SpringIcons
import com.explyt.spring.core.inspections.SpringBeanIncorrectAutowiringInspection
import com.explyt.spring.core.service.SpringSearchService
import com.explyt.spring.core.service.SpringSearchServiceFacade
import com.explyt.spring.test.ExplytMultiModuleTestCase
import com.explyt.spring.test.TestLibrary
import com.explyt.spring.test.util.SpringGutterTestUtil.getGutterTargetsStrings
import com.intellij.codeInspection.JavaSuppressionUtil
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.pom.java.LanguageLevel
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiJavaFile
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.builders.JavaModuleFixtureBuilder

class InheritedGenericAutowiringTest : ExplytMultiModuleTestCase() {
    override val libraries: Array<TestLibrary> = arrayOf(TestLibrary.springContext_6_0_7)

    override fun tuneFixture(moduleBuilder: JavaModuleFixtureBuilder<*>) {
        moduleBuilder.addJdkVersion(LanguageLevel.JDK_21)
    }

    fun testFieldWithMixedBindingsHasNoDiagnostic() =
        assertDiagnostics(addSources(FIELD, alpha = true), emptyList())

    fun testPrivateSetterWithMixedBindingsHasNoDiagnostic() =
        assertDiagnostics(addSources(SETTER, alpha = true), emptyList())

    fun testMissingFieldIsReportedOnlyAtItsDeclaration() =
        assertDiagnostics(addSources(FIELD), listOf("Base.java:fieldPort"))

    fun testMissingDifferentFieldBindingsUsePluralDiagnostic() =
        assertEquals(
            listOf("Base.java:fieldPort" to "Autowire failed. No beans of types 'AlphaPort', 'BetaPort' found"),
            diagnostics(addSources(FIELD)),
        )

    fun testAutowiredBaseConstructorStillRequiresRegisteredOwner() {
        val files = addSources("@Autowired protected Base(Port port) {}",
            middleBody = "protected Middle() { super(null); }")
        assertEquals(
            listOf("Base.java:Base" to "Must be defined in valid Spring bean (@Component|@Service|...)"),
            diagnostics(files.take(1)),
        )
    }

    fun testManagedGenericBeanWithoutSubclassesStillReportsMissingDependency() {
        val holder = addFileToModule(module, "example/owned/Holder.java", """
            package example.owned;
            import ${SpringCoreClasses.AUTOWIRED};
            import ${SpringCoreClasses.QUALIFIER};
            import ${SpringCoreClasses.COMPONENT};
            interface Port {}
            @Component public class Holder<T extends Port> {
                @Autowired @Qualifier("missing") T port;
            }
        """.trimIndent())
        assertEquals(setOf("example.owned.Holder"), activeBeans(module).filter { it.startsWith("example.owned.") }.toSet())
        assertDiagnostics(listOf(holder), listOf("Holder.java:port"), missingType = "Port")
    }

    fun testOptionalInheritedFieldWithoutCandidatesHasNoDiagnostic() =
        assertDiagnostics(addSources(FIELD.replace("@Autowired", "@Autowired(required = false)")), emptyList())

    fun testOptionalInheritedPrivateSetterWithoutCandidatesHasNoDiagnostic() {
        val file = addNestedBase(registeredPort = false, setter = SETTER.replace("@Autowired", "@Autowired(required = false)"))
        assertDiagnostics(listOf(file), emptyList())
    }

    fun testTestSourceConsumerDoesNotReportMissingBeanOnProductionField() {
        val shared = addSharedModule()
        val base = addFileToModule(shared, "example/shared/Base.java", """
            package example.shared;
            import ${SpringCoreClasses.AUTOWIRED};
            public abstract class Base<T> { $FIELD }
        """.trimIndent())
        val wiring = addTestSourceFileToModule(module, "example/testapp/TestWiring.java", """
            package example.testapp;
            import example.shared.Base;
            import ${SpringCoreClasses.CONFIGURATION};
            import ${SpringCoreClasses.BEAN};
            import org.springframework.context.annotation.ComponentScan;
            @Configuration(proxyBeanMethods = false)
            @ComponentScan("example.testapp")
            public class TestWiring {
                public static class TestPort {}
                public static class TestConsumer extends Base<TestPort> {}
                @Bean TestConsumer testConsumer() { return new TestConsumer(); }
            }
        """.trimIndent())
        val index = ProjectFileIndex.getInstance(project)
        assertFalse(index.isInTestSourceContent(base.virtualFile))
        assertTrue(index.isInTestSourceContent(wiring.virtualFile))
        val service = SpringSearchService.getInstance(project)
        val beans = service.getActiveBeansClassesWithTests(module)
        val consumer = beans.single { it.psiClass.qualifiedName == "example.testapp.TestWiring.TestConsumer" }
        assertEquals(wiring.virtualFile, consumer.psiMember.containingFile.virtualFile)
        assertTrue(index.isInTestSourceContent(consumer.psiClass.containingFile.virtualFile))
        assertFalse("Test port must be missing", beans.any { it.psiClass.qualifiedName == "example.testapp.TestWiring.TestPort" })
        assertDiagnostics(listOf(base), emptyList())
    }

    fun testQualifiedInheritedFieldNavigatesOnlyToNamedCandidate() =
        assertTargets(addQualifiedField("alpha"), listOf("alphaPort()"))

    fun testUnmatchedQualifierOnInheritedFieldReportsMissingDependency() =
        assertDiagnostics(addQualifiedField("missing"), listOf("Base.java:fieldPort"), missingTypes = listOf("AlphaPort", "BetaPort"))

    fun testNonGenericInheritedFieldNavigatesToDownstreamBean() =
        assertTargets(addNonGenericSources("@Autowired Foo foo;"), listOf("fooBean()"))

    fun testNonGenericInheritedSetterNavigatesToDownstreamBean() =
        assertTargets(addNonGenericSources("@Autowired public void setFoo(Foo foo) {}"), listOf("fooBean()"))

    fun testNonGenericInheritedFieldStillNavigatesWithinSameModule() =
        assertTargets(addNonGenericSources("@Autowired Foo foo;", sameModule = true), listOf("fooBean()"))

    fun testMissingNonGenericInheritedFieldIsReportedAtBaseField() =
        assertDiagnostics(addNonGenericSources("@Autowired Foo foo;", registerFoo = false), listOf("Base.java:foo"), missingType = "Foo")

    fun testNonGenericInheritedFieldWithDownstreamBeanHasNoDiagnostic() =
        assertDiagnostics(addNonGenericSources("@Autowired Foo foo;"), emptyList())

    fun testMissingPrivateSetterIsReportedOnlyAtItsDeclaration() =
        assertDiagnostics(addSources(SETTER), listOf("Base.java:setterPort"))

    fun testSuppressedPrivateSetterHasNoDiagnosticAtDeclarationOrSubclass() {
        val files = addSources("@SuppressWarnings(\"$INSPECTION_ID\")\n$SETTER")
        val setter = (files.first() as PsiJavaFile).classes.single().findMethodsByName("setPort", false).single()
        val annotation = setter.modifierList.annotations.single { it.nameReferenceElement?.referenceName == "SuppressWarnings" }
        assertTrue("The suppression must be a physical annotation on the base setter", annotation.isPhysical)
        assertEquals(
            JavaSuppressionUtil.SUPPRESS_INSPECTIONS_ANNOTATION_NAME,
            (annotation.nameReferenceElement?.resolve() as? PsiClass)?.qualifiedName
        )
        assertTrue(INSPECTION_ID in JavaSuppressionUtil.getInspectionIdsSuppressedInAnnotation(setter.modifierList))
        assertDiagnostics(files, emptyList())
    }

    fun testFieldNavigatesToDistinctDownstreamBeans() =
        assertTargets(addSources(FIELD, alpha = true, beta = true), listOf("alphaPort()", "betaPort()"))

    fun testPrivateSetterNavigatesToDistinctDownstreamBeans() =
        assertTargets(addSources(SETTER, alpha = true, beta = true), listOf("alphaPort()", "betaPort()"))

    fun testUnregisteredDescendantsDoNotContributeFieldTargets() =
        assertTargets(addSources(FIELD, alpha = true, beta = true, registerConsumers = false), emptyList())

    fun testOverriddenSetterDoesNotGetAnInjectionGutter() {
        val files = addSources("@Autowired protected void setPort(T setterPort) {}", alpha = true, beta = true,
            consumerBody = { name -> "@Override protected void setPort(${name}Port port) {}" })
        assertTargets(files, emptyList())
    }

    fun testPrivateSetterStillGetsTargetsWithSameSignatureMethodsOnSubclasses() {
        val files = addSources(SETTER, alpha = true, beta = true,
            consumerBody = { name -> "private void setPort(${name}Port port) {}" })
        assertTargets(files, listOf("alphaPort()", "betaPort()"))
    }

    fun testPrivateNestedBaseReportsMissingConcreteTypeAtItsSetter() {
        val file = addNestedBase(registeredPort = false)
        assertDiagnostics(listOf(file), listOf("Wiring.java:setterPort"), missingType = "NestedPort")
    }

    fun testPrivateNestedBaseWithMatchingBeanHasNoDiagnostic() {
        val file = addNestedBase(registeredPort = true)
        assertDiagnostics(listOf(file), emptyList())
    }

    private fun addNestedBase(registeredPort: Boolean, setter: String = SETTER): PsiFile {
        val file = addFileToModule(module, "example/nested/Wiring.java", """
            package example.nested;
            import ${SpringCoreClasses.AUTOWIRED};
            import ${SpringCoreClasses.BEAN};
            import ${SpringCoreClasses.CONFIGURATION};
            @Configuration(proxyBeanMethods = false)
            public class Wiring {
                private abstract static class Base<T> {
                    $setter
                }
                public static class Consumer extends Base<NestedPort> {}
                public static class NestedPort {}
                @Bean Consumer consumer() { return new Consumer(); }
                ${if (registeredPort) "@Bean NestedPort nestedPort() { return new NestedPort(); }" else ""}
            }
        """.trimIndent())
        val beans = SpringSearchServiceFacade.getInstance(project).getAllActiveBeans(module)
            .mapNotNull { it.psiClass.qualifiedName }.toSet()
        assertTrue("The concrete nested class must be a registered bean: $beans", "example.nested.Wiring.Consumer" in beans)
        assertEquals(registeredPort, "example.nested.Wiring.NestedPort" in beans)
        return file
    }

    private fun assertDiagnostics(
        files: List<PsiFile>,
        expected: List<String>,
        missingType: String? = null,
        missingTypes: List<String> = emptyList(),
    ) {
        val diagnostics = diagnostics(files)
        assertEquals("Autowiring highlights: $diagnostics", expected, diagnostics.map { it.first })
        for ((anchor, description) in diagnostics) {
            val expectedMessage = when {
                missingTypes.isNotEmpty() -> "No beans of types ${missingTypes.joinToString(", ") { "'$it'" }} found"
                missingType != null -> "No beans of '$missingType'"
                else -> "No beans"
            }
            assertTrue("Expected '$expectedMessage' at $anchor, got $description", description.orEmpty().contains(expectedMessage))
        }
    }

    private fun diagnostics(files: List<PsiFile>): List<Pair<String, String?>> {
        myFixture.enableInspections(SpringBeanIncorrectAutowiringInspection::class.java)
        return files.flatMap { file ->
            myFixture.configureFromExistingVirtualFile(file.virtualFile)
            myFixture.doHighlighting().filter { it.inspectionToolId == INSPECTION_ID }.map {
                val anchor = file.text.substring(it.startOffset, it.endOffset)
                "${file.name}:$anchor" to it.description
            }
        }
    }

    private fun assertTargets(files: List<PsiFile>, expected: List<String>) {
        myFixture.configureFromExistingVirtualFile(files.first().virtualFile)
        val gutters = myFixture.findAllGutters().filter { it.icon == SpringIcons.SpringBeanDependencies }
        val targets = gutters.flatMap { getGutterTargetsStrings(it) }.sorted()
        assertEquals("Forward injection targets (${gutters.size} gutters)", expected, targets)
        assertEquals(if (expected.isEmpty()) 0 else 1, gutters.size)
    }

    private fun addSources(
        injection: String,
        alpha: Boolean = false,
        beta: Boolean = false,
        registerConsumers: Boolean = true,
        consumerBody: (String) -> String = { "" },
        middleBody: String = "",
        competingAlpha: Boolean = false,
    ): List<PsiFile> {
        val shared = addSharedModule()
        val base = addFileToModule(shared, "example/shared/Base.java", """
            package example.shared;
            import ${SpringCoreClasses.AUTOWIRED};
            public abstract class Base<T extends Base.Port> {
                public interface Port {}
                $injection
            }
        """.trimIndent())
        addFileToModule(shared, "example/shared/Middle.java", """
            package example.shared;
            public abstract class Middle<U extends Base.Port> extends Base<U> { $middleBody }
        """.trimIndent())

        val consumers = listOf("Alpha", "Beta").map { name ->
            addFileToModule(module, "example/app/${name}Consumer.java", """
                package example.app;
                import example.shared.Middle;
                ${if (registerConsumers) "@${SpringCoreClasses.COMPONENT}" else ""}
                public class ${name}Consumer extends Middle<${name}Port> { ${consumerBody(name)} }
            """.trimIndent())
        }
        addFileToModule(module, "example/app/Wiring.java", """
            package example.app;
            import example.shared.Base.Port;
            import ${SpringCoreClasses.BEAN};
            import ${SpringCoreClasses.CONFIGURATION};
            class AlphaPort implements Port {}
            class BetaPort implements Port {}
            class OtherPort implements Port {}
            @Configuration(proxyBeanMethods = false)
            public class Wiring {
                ${if (alpha) "@Bean${if (competingAlpha) "(\"alpha\")" else ""} AlphaPort alphaPort() { return new AlphaPort(); }" else ""}
                ${if (competingAlpha) "@Bean AlphaPort otherAlphaPort() { return new AlphaPort(); }" else ""}
                ${if (beta) "@Bean BetaPort betaPort() { return new BetaPort(); }" else ""}
                @Bean OtherPort otherPort() { return new OtherPort(); }
            }
        """.trimIndent())

        assertEquals(shared, ModuleUtilCore.findModuleForPsiElement(base))
        assertTrue(module in consumers.map { ModuleUtilCore.findModuleForPsiElement(it) }.toSet())
        assertTrue(shared in ModuleRootManager.getInstance(module).dependencies)
        assertFalse(module in ModuleRootManager.getInstance(shared).dependencies)
        val service = SpringSearchServiceFacade.getInstance(project)
        val appBeans = service.getAllActiveBeans(module).mapNotNull { it.psiClass.qualifiedName }.toSet()
        val expectedBeans = buildSet {
            add("example.app.OtherPort")
            if (alpha) add("example.app.AlphaPort")
            if (beta) add("example.app.BetaPort")
            if (registerConsumers) addAll(listOf("example.app.AlphaConsumer", "example.app.BetaConsumer"))
        }
        val appBeansUnderTest = appBeans.filter { it.startsWith("example.app.") && it != "example.app.Wiring" }.toSet()
        assertEquals("Beans in the consuming module", expectedBeans, appBeansUnderTest)
        if (competingAlpha) {
            val names = service.getAllActiveBeans(module).filter { it.psiClass.qualifiedName == "example.app.AlphaPort" }
                .map { it.psiMember.name }.sortedBy { it }
            assertEquals(listOf("alphaPort", "otherAlphaPort"), names)
        }
        val sharedBeans = service.getAllActiveBeans(shared).mapNotNull { it.psiClass.qualifiedName }
        assertTrue("The shared module must not see downstream beans: $sharedBeans", sharedBeans.none { it.startsWith("example.app.") })
        return listOf(base) + consumers
    }

    private fun addQualifiedField(qualifier: String): List<PsiFile> =
        addSources("@${SpringCoreClasses.QUALIFIER}(\"$qualifier\") $FIELD", alpha = true, competingAlpha = true)

    private fun addNonGenericSources(injection: String, sameModule: Boolean = false, registerFoo: Boolean = true): List<PsiFile> {
        val ownerModule = if (sameModule) module else addSharedModule()
        addFileToModule(ownerModule, "example/shared/Foo.java", "package example.shared; public class Foo {}")
        val base = addFileToModule(ownerModule, "example/shared/Base.java", """
            package example.shared;
            import ${SpringCoreClasses.AUTOWIRED};
            public abstract class Base { $injection }
        """.trimIndent())
        val consumer = addFileToModule(module, "example/app/Consumer.java", """
            package example.app;
            import example.shared.Base;
            @${SpringCoreClasses.COMPONENT} public class Consumer extends Base {}
        """.trimIndent())
        if (registerFoo) {
            addFileToModule(module, "example/app/Wiring.java", """
                package example.app;
                import example.shared.Foo;
                @${SpringCoreClasses.CONFIGURATION}(proxyBeanMethods = false)
                public class Wiring {
                    @${SpringCoreClasses.BEAN} Foo fooBean() { return new Foo(); }
                }
            """.trimIndent())
        }
        assertEquals(ownerModule, ModuleUtilCore.findModuleForPsiElement(base))
        assertEquals(module, ModuleUtilCore.findModuleForPsiElement(consumer))
        val beans = activeBeans(module)
        assertTrue("Consumer must be registered: $beans", "example.app.Consumer" in beans)
        assertEquals(registerFoo, "example.shared.Foo" in beans)
        val ownerBeans = activeBeans(ownerModule)
        assertFalse("Base must not itself be registered: $ownerBeans", "example.shared.Base" in ownerBeans)
        if (!sameModule) {
            assertTrue(ownerModule in ModuleRootManager.getInstance(module).dependencies)
            assertFalse(module in ModuleRootManager.getInstance(ownerModule).dependencies)
            assertFalse("Downstream registrations must not be in the owner's scope: $ownerBeans", ownerBeans.any { it.startsWith("example.") })
        }
        return listOf(base, consumer)
    }

    private fun activeBeans(target: Module): List<String> = SpringSearchServiceFacade.getInstance(project)
        .getAllActiveBeans(target).mapNotNull { it.psiClass.qualifiedName }

    private fun addSharedModule(): Module {
        val shared = addDependencyModule("shared")
        val sdk = checkNotNull(ModuleRootManager.getInstance(module).sdk) { "The fixture must provide a registered Java SDK" }
        ModuleRootModificationUtil.setModuleSdk(shared, sdk)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        return shared
    }

    private companion object {
        const val INSPECTION_ID = "SpringInjectionAutowiringInspection"
        const val FIELD = "@Autowired private T fieldPort;"
        const val SETTER = "@Autowired private void setPort(T setterPort) {}"
    }
}
