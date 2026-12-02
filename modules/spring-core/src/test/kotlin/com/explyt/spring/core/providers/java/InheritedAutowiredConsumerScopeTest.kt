/*
 * Copyright (c) 2026 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.providers.java

import com.explyt.spring.core.SpringCoreClasses
import com.explyt.spring.core.inspections.SpringBeanIncorrectAutowiringInspection
import com.explyt.spring.core.service.PsiBean
import com.explyt.spring.core.service.beans.discoverer.AdditionalBeansDiscoverer
import com.explyt.spring.core.tracker.ModificationTrackerManager
import com.explyt.spring.test.ExplytMultiModuleTestCase
import com.explyt.spring.test.TestLibrary
import com.intellij.openapi.module.Module
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.pom.java.LanguageLevel
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.builders.JavaModuleFixtureBuilder
import java.util.concurrent.ConcurrentHashMap

class InheritedAutowiredConsumerScopeTest : ExplytMultiModuleTestCase() {
    override val libraries: Array<TestLibrary> = arrayOf(TestLibrary.springContext_6_0_7)

    override fun tuneFixture(moduleBuilder: JavaModuleFixtureBuilder<*>) {
        moduleBuilder.addJdkVersion(LanguageLevel.JDK_21)
    }

    fun testBaseHighlightingBuildsNoBeanModelOfDependentsWithoutSubclasses() {
        val shared = addDependencyModule("shared")
        ModuleRootModificationUtil.setModuleSdk(shared, checkNotNull(ModuleRootManager.getInstance(module).sdk))
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        val unrelated = addStandaloneModule("unrelated")
        ModuleRootModificationUtil.addDependency(unrelated, shared)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        assertTrue(shared in ModuleRootManager.getInstance(unrelated).dependencies)
        assertFalse(module in ModuleRootManager.getInstance(unrelated).dependencies)
        val base = addFileToModule(shared, "example/shared/Base.java", """
            package example.shared;
            import ${SpringCoreClasses.AUTOWIRED};
            public abstract class Base<T> {
                @Autowired private T port;
                @Autowired private Runnable task;
            }
        """.trimIndent())
        addFileToModule(module, "example/app/Consumer.java", """
            package example.app;
            @${SpringCoreClasses.COMPONENT} public class Consumer extends example.shared.Base<String> {}
        """.trimIndent())
        addFileToModule(unrelated, "example/other/Other.java", """
            package example.other;
            @${SpringCoreClasses.COMPONENT} public class Other {}
        """.trimIndent())
        val modelBuilds = recordBeanModelBuilds()

        myFixture.enableInspections(SpringBeanIncorrectAutowiringInspection::class.java)
        myFixture.configureFromExistingVirtualFile(base.virtualFile)
        myFixture.doHighlighting()
        myFixture.findAllGutters()

        assertTrue("Precondition: the subclass module is inspected, got $modelBuilds", module in modelBuilds)
        assertFalse("A dependent module without a subclass must not build its bean model", unrelated in modelBuilds)
    }

    private fun recordBeanModelBuilds(): Set<Module> {
        val modules = ConcurrentHashMap.newKeySet<Module>()
        AdditionalBeansDiscoverer.EP_NAME.getPoint(project).registerExtension(object : AdditionalBeansDiscoverer() {
            override fun accepts(module: Module): Boolean {
                modules += module
                return false
            }

            override fun discoverBeans(module: Module): Collection<PsiBean> = emptyList()
        }, testRootDisposable)
        ModificationTrackerManager.getInstance(project).invalidateAll()
        return modules
    }
}
