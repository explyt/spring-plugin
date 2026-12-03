/*
 * Copyright (c) 2026 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.providers.java

import com.explyt.spring.core.SpringCoreClasses
import com.explyt.spring.core.SpringIcons
import com.explyt.spring.core.inspections.SpringBeanIncorrectAutowiringInspection
import com.explyt.spring.core.service.SpringSearchServiceFacade
import com.explyt.spring.test.ExplytMultiModuleTestCase
import com.explyt.spring.test.TestLibrary
import com.explyt.spring.test.util.SpringGutterTestUtil.getGutterTargetsStrings
import com.intellij.openapi.module.Module
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.pom.java.LanguageLevel
import com.intellij.psi.PsiFile
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.builders.JavaModuleFixtureBuilder

class InheritedAutowiringOwnerTest : ExplytMultiModuleTestCase() {
    override val libraries: Array<TestLibrary> = arrayOf(TestLibrary.springContext_6_0_7)

    override fun tuneFixture(moduleBuilder: JavaModuleFixtureBuilder<*>) {
        moduleBuilder.addJdkVersion(LanguageLevel.JDK_21)
    }

    fun testManagedGenericBeanKeepsItsOwnQualifierCheckWhenASubclassMatches() {
        val holder = addHolder("@Qualifier(\"missing\")")
        addFileToModule(module, "example/owned/AlphaHolder.java", """
            package example.owned;
            @${SpringCoreClasses.COMPONENT} public class AlphaHolder extends Holder<AlphaPort> {}
        """.trimIndent())
        addFileToModule(module, "example/owned/Wiring.java", wiring("@Bean AlphaPort alphaPort() { return new AlphaPort(); }"))
        assertBeans("example.owned.Holder", "example.owned.AlphaHolder", "example.owned.AlphaPort")
        assertEquals(listOf("Holder.java:port"), diagnostics(holder).map { it.first })
    }


    fun testTestOnlySubclassDoesNotSilenceProductionQualifierCheck() {
        val holder = addHolder("@Qualifier(\"missing\")")
        addTestSourceFileToModule(module, "example/owned/TestWiring.java", """
            package example.owned;
            import ${SpringCoreClasses.BEAN};
            import ${SpringCoreClasses.CONFIGURATION};
            @Configuration(proxyBeanMethods = false)
            public class TestWiring {
                public static class TestHolder extends Holder<AlphaPort> {}
                @Bean TestHolder testHolder() { return new TestHolder(); }
                @Bean AlphaPort alphaPort() { return new AlphaPort(); }
            }
        """.trimIndent())
        assertEquals(listOf("Holder.java:port"), diagnostics(holder).map { it.first })
    }

    fun testSetterInheritedFromGrandparentIsCheckedAgainstConsumers() {
        val shared = addSharedModule()
        addFileToModule(shared, "example/shared/Foo.java", "package example.shared; public class Foo {}")
        val base1 = addFileToModule(shared, "example/shared/Base1.java", """
            package example.shared;
            import ${SpringCoreClasses.AUTOWIRED};
            public abstract class Base1 { @Autowired public void setFoo(Foo foo) {} }
        """.trimIndent())
        val base2 = addFileToModule(shared, "example/shared/Base2.java", """
            package example.shared;
            import ${SpringCoreClasses.AUTOWIRED};
            public abstract class Base2 extends Base1 { @Autowired Foo other; }
        """.trimIndent())
        addConsumerOf("Base2")
        assertBeans("example.app.Consumer", "example.shared.Foo")
        assertEquals(emptyList<String>(), diagnostics(base1, base2).map { it.first })
    }

    fun testInjectSetterOfBaseManagedBySubclassIsCheckedAgainstConsumers() {
        val shared = addSharedModule()
        addFileToModule(shared, "javax/inject/Inject.java", """
            package javax.inject;
            @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
            public @interface Inject {}
        """.trimIndent())
        addFileToModule(shared, "example/shared/Foo.java", "package example.shared; public class Foo {}")
        addFileToModule(shared, "example/shared/Bar.java", "package example.shared; public class Bar {}")
        val base = addFileToModule(shared, "example/shared/Base.java", """
            package example.shared;
            import ${SpringCoreClasses.AUTOWIRED};
            public abstract class Base {
                @Autowired Foo foo;
                @javax.inject.Inject public void setBar(Bar bar) {}
            }
        """.trimIndent())
        addConsumerOf("Base", "@Bean Bar barBean() { return new Bar(); }")
        assertBeans("example.app.Consumer", "example.shared.Foo", "example.shared.Bar")
        assertEquals(emptyList<String>(), diagnostics(base).map { it.first })
    }

    fun testRawSubclassDoesNotHideMissingBindingOfAnotherSubclass() {
        val base = addRawBase(portBean = false)
        addFileToModule(module, "example/app/Consumers.java", """
            package example.app;
            import example.shared.Base;
            @${SpringCoreClasses.COMPONENT} class AlphaConsumer extends Base<AlphaPort> {}
            @${SpringCoreClasses.COMPONENT} class Legacy extends Base {}
        """.trimIndent())
        assertBeans("example.app.AlphaConsumer", "example.app.Legacy")
        val problems = diagnostics(base)
        assertEquals(listOf("Base.java:port"), problems.map { it.first })
        assertTrue(problems.single().second.orEmpty(), problems.single().second.orEmpty().contains("AlphaPort"))
    }

    fun testRawOnlySubclassWithBoundBeanHasNoDiagnostic() {
        val base = addRawBase()
        addFileToModule(module, "example/app/Consumers.java", """
            package example.app;
            import example.shared.Base;
            @${SpringCoreClasses.COMPONENT} class Legacy extends Base {}
        """.trimIndent())
        assertBeans("example.app.Legacy", "example.app.OtherPort")
        assertEquals(emptyList<String>(), diagnostics(base).map { it.first })
    }

    fun testAutowiredConstructorOfBaseManagedBySubclassIsStillReported() {
        val shared = addSharedModule()
        addFileToModule(shared, "example/shared/Foo.java", "package example.shared; public class Foo {}")
        val base = addFileToModule(shared, "example/shared/Base.java", """
            package example.shared;
            import ${SpringCoreClasses.AUTOWIRED};
            public abstract class Base {
                @Autowired Foo foo;
                @Autowired protected Base(Foo foo) {}
            }
        """.trimIndent())
        addFileToModule(module, "example/app/Consumer.java", """
            package example.app;
            import example.shared.Base;
            @${SpringCoreClasses.COMPONENT} public class Consumer extends Base { public Consumer() { super(null); } }
        """.trimIndent())
        addFileToModule(module, "example/app/Wiring.java", appWiring(""))
        assertBeans("example.app.Consumer", "example.shared.Foo")
        assertEquals(
            listOf("Base.java:Base" to "Must be defined in valid Spring bean (@Component|@Service|...)"),
            diagnostics(base),
        )
    }

    fun testPackagePrivateSetterIsNotOverriddenFromAnotherPackage() {
        val shared = addSharedModule()
        val base = addFileToModule(shared, "example/shared/Base.java", """
            package example.shared;
            import ${SpringCoreClasses.AUTOWIRED};
            public abstract class Base<T> { @Autowired void setPort(T port) {} }
        """.trimIndent())
        addFileToModule(module, "example/app/AlphaConsumer.java", """
            package example.app;
            import example.shared.Base;
            @${SpringCoreClasses.COMPONENT} public class AlphaConsumer extends Base<AlphaPort> { void setPort(AlphaPort port) {} }
        """.trimIndent())
        addFileToModule(module, "example/app/Wiring.java", """
            package example.app;
            import ${SpringCoreClasses.BEAN};
            import ${SpringCoreClasses.CONFIGURATION};
            class AlphaPort {}
            @Configuration(proxyBeanMethods = false)
            public class Wiring { @Bean AlphaPort alphaPort() { return new AlphaPort(); } }
        """.trimIndent())
        assertBeans("example.app.AlphaConsumer", "example.app.AlphaPort")
        assertEquals(listOf("alphaPort()"), gutterTargets(base))
    }

    fun testPrimaryCandidateDoesNotNarrowInheritedTargets() {
        val base = addGenericBase()
        addFileToModule(module, "example/app/Consumers.java", """
            package example.app;
            import example.shared.Base;
            @${SpringCoreClasses.COMPONENT} class AlphaConsumer extends Base<AlphaPort> {}
        """.trimIndent())
        addFileToModule(module, "example/app/Wiring.java", """
            package example.app;
            import example.shared.Base.Port;
            import ${SpringCoreClasses.BEAN};
            import ${SpringCoreClasses.CONFIGURATION};
            import ${SpringCoreClasses.PRIMARY};
            class AlphaPort implements Port {}
            @Configuration(proxyBeanMethods = false)
            public class Wiring {
                @Bean @Primary AlphaPort primaryPort() { return new AlphaPort(); }
                @Bean AlphaPort plainPort() { return new AlphaPort(); }
            }
        """.trimIndent())
        assertEquals(listOf("plainPort()", "primaryPort()"), gutterTargets(base))
    }

    fun testOptionalInheritedFieldWithoutCandidateHasNoDiagnostic() {
        val shared = addSharedModule()
        val base = addFileToModule(shared, "example/shared/Base.java", """
            package example.shared;
            import ${SpringCoreClasses.AUTOWIRED};
            public abstract class Base<T> { @Autowired java.util.Optional<T> port; }
        """.trimIndent())
        addFileToModule(module, "example/app/AlphaConsumer.java", """
            package example.app;
            import example.shared.Base;
            class AlphaPort {}
            @${SpringCoreClasses.COMPONENT} public class AlphaConsumer extends Base<AlphaPort> {}
        """.trimIndent())
        assertBeans("example.app.AlphaConsumer")
        assertEquals(emptyList<String>(), diagnostics(base).map { it.first })
    }

    fun testBaseSetterOverriddenByEverySubclassHasNoDiagnostic() {
        val shared = addSharedModule()
        addFileToModule(shared, "example/shared/Foo.java", "package example.shared; public class Foo {}")
        val base = addFileToModule(shared, "example/shared/Base.java", """
            package example.shared;
            import ${SpringCoreClasses.AUTOWIRED};
            public abstract class Base { @Autowired public void setFoo(Foo foo) {} }
        """.trimIndent())
        addFileToModule(module, "example/app/Consumer.java", """
            package example.app;
            import example.shared.Base;
            import example.shared.Foo;
            @${SpringCoreClasses.COMPONENT} public class Consumer extends Base { @Override public void setFoo(Foo foo) {} }
        """.trimIndent())
        assertBeans("example.app.Consumer")
        assertEquals(emptyList<String>(), diagnostics(base).map { it.first })
    }

    fun testBaseManagedBySubclassNeedsNoAutowiredConstructor() {
        val shared = addSharedModule()
        addFileToModule(shared, "example/shared/Foo.java", "package example.shared; public class Foo {}")
        val base = addFileToModule(shared, "example/shared/Base.java", """
            package example.shared;
            import ${SpringCoreClasses.AUTOWIRED};
            public abstract class Base {
                @Autowired Foo foo;
                protected Base() {}
                protected Base(Foo foo) {}
            }
        """.trimIndent())
        addConsumerOf("Base")
        assertBeans("example.app.Consumer", "example.shared.Foo")
        assertEquals(emptyList<String>(), diagnostics(base).map { it.first })
    }

    private fun addHolder(qualifier: String): PsiFile = addFileToModule(module, "example/owned/Holder.java", """
        package example.owned;
        import ${SpringCoreClasses.AUTOWIRED};
        import ${SpringCoreClasses.QUALIFIER};
        import ${SpringCoreClasses.COMPONENT};
        @Component public class Holder<T extends Port> {
            @Autowired $qualifier T port;
        }
    """.trimIndent()).also {
        addFileToModule(module, "example/owned/Port.java", "package example.owned; public interface Port {}")
        addFileToModule(module, "example/owned/AlphaPort.java", "package example.owned; public class AlphaPort implements Port {}")
    }

    private fun wiring(beans: String) = """
        package example.owned;
        import ${SpringCoreClasses.BEAN};
        import ${SpringCoreClasses.CONFIGURATION};
        @Configuration(proxyBeanMethods = false)
        public class Wiring { $beans }
    """.trimIndent()

    private fun addGenericBase(): PsiFile = addFileToModule(addSharedModule(), "example/shared/Base.java", """
        package example.shared;
        import ${SpringCoreClasses.AUTOWIRED};
        public abstract class Base<T extends Base.Port> {
            public interface Port {}
            @Autowired T port;
        }
    """.trimIndent())

    private fun addRawBase(portBean: Boolean = true): PsiFile = addGenericBase().also {
        addFileToModule(module, "example/app/Wiring.java", """
            package example.app;
            import example.shared.Base.Port;
            import ${SpringCoreClasses.BEAN};
            import ${SpringCoreClasses.CONFIGURATION};
            class AlphaPort implements Port {}
            class OtherPort implements Port {}
            @Configuration(proxyBeanMethods = false)
            public class Wiring { ${if (portBean) "@Bean OtherPort otherPort() { return new OtherPort(); }" else ""} }
        """.trimIndent())
    }

    private fun addConsumerOf(baseName: String, extraBeans: String = "") {
        addFileToModule(module, "example/app/Consumer.java", """
            package example.app;
            import example.shared.$baseName;
            @${SpringCoreClasses.COMPONENT} public class Consumer extends $baseName {}
        """.trimIndent())
        addFileToModule(module, "example/app/Wiring.java", appWiring(extraBeans))
    }

    private fun appWiring(extraBeans: String) = """
        package example.app;
        import example.shared.*;
        import ${SpringCoreClasses.BEAN};
        import ${SpringCoreClasses.CONFIGURATION};
        @Configuration(proxyBeanMethods = false)
        public class Wiring {
            @Bean Foo fooBean() { return new Foo(); }
            $extraBeans
        }
    """.trimIndent()

    private fun assertBeans(vararg expected: String) {
        val beans = SpringSearchServiceFacade.getInstance(project).getAllActiveBeans(module)
            .mapNotNull { it.psiClass.qualifiedName }.toSet()
        for (bean in expected) assertTrue("$bean must be registered: $beans", bean in beans)
    }

    private fun diagnostics(vararg files: PsiFile): List<Pair<String, String?>> {
        myFixture.enableInspections(SpringBeanIncorrectAutowiringInspection::class.java)
        return files.flatMap { file ->
            myFixture.configureFromExistingVirtualFile(file.virtualFile)
            myFixture.doHighlighting().filter { it.inspectionToolId == INSPECTION_ID }.map {
                "${file.name}:${file.text.substring(it.startOffset, it.endOffset)}" to it.description
            }
        }
    }

    private fun gutterTargets(file: PsiFile): List<String> {
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        return myFixture.findAllGutters().filter { it.icon == SpringIcons.SpringBeanDependencies }
            .flatMap { getGutterTargetsStrings(it) }.sorted()
    }

    private fun addSharedModule(): Module {
        val shared = addDependencyModule("shared")
        val sdk = checkNotNull(ModuleRootManager.getInstance(module).sdk) { "The fixture must provide a registered Java SDK" }
        ModuleRootModificationUtil.setModuleSdk(shared, sdk)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        return shared
    }

    private companion object {
        const val INSPECTION_ID = "SpringInjectionAutowiringInspection"
    }
}
