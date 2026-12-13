/*
 * Copyright (c) 2026 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.test

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.JavaModuleType
import com.intellij.openapi.module.Module
import com.intellij.openapi.roots.DependencyScope
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.fixtures.JavaCodeInsightFixtureTestCase
import org.jetbrains.jps.model.java.JavaSourceRootType

/**
 * Base class for tests that need **several** modules with real dependencies between them.
 *
 * The light fixtures ([ExplytBaseLightTestCase], [ExplytInspectionBaseTestCase]) always create a
 * single module, so they cannot express "the configuration file lives in the application module
 * while the consuming code lives in a dependency module". Anything that resolves through a
 * module-based [com.intellij.psi.search.GlobalSearchScope] behaves differently in that layout, and
 * a single-module fixture silently passes.
 *
 * This is a heavy fixture: it creates a real project on disk, so it is noticeably slower than the
 * light ones. Prefer a light fixture and only reach for this class when the scenario genuinely
 * needs more than one module.
 *
 * Typical usage:
 * ```
 * class MyTest : ExplytMultiModuleTestCase() {
 *     override val libraries = arrayOf(TestLibrary.springContext_6_0_7)
 *
 *     fun testSomething() {
 *         val library = addDependencyModule("library")
 *         addFileToModule(library, "com/example/LibraryBean.kt", "...")
 *         // `module` (the main module) already depends on `library`
 *     }
 * }
 * ```
 */
abstract class ExplytMultiModuleTestCase : JavaCodeInsightFixtureTestCase() {

    /** Libraries attached to the main module and to every module created by [addDependencyModule]. */
    open val libraries: Array<TestLibrary> = arrayOf()

    override fun setUp() {
        super.setUp()
        attachLibraries(module)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    /**
     * Creates a module named [name] with a single source root and makes the main [module] depend on
     * it, mirroring `implementation(project(":name"))`. The new module gets the same [libraries] and
     * inherits the project SDK, so Spring annotations resolve inside it. The edge is [exported] unless
     * told otherwise.
     *
     * @return the created module, to be passed to [addFileToModule].
     */
    protected fun addDependencyModule(name: String, exported: Boolean = true): Module {
        val sourceRoot = myFixture.tempDirFixture.findOrCreateDir("$name/src")
        val dependency = PsiTestUtil.addModule(project, JavaModuleType.getModuleType(), name, sourceRoot)

        ModuleRootModificationUtil.setSdkInherited(dependency)
        attachLibraries(dependency)
        ModuleRootModificationUtil.addDependency(module, dependency, DependencyScope.COMPILE, exported)

        IndexingTestUtil.waitUntilIndexesAreReady(project)
        return dependency
    }

    /**
     * Creates a module named [name] that depends on the main [module], mirroring a Gradle test
     * source-set module (`foo.test` depends on `foo.main`). The new module gets the same
     * [libraries] and inherits the project SDK.
     *
     * @return the created module, to be passed to [addFileToModule].
     */
    protected fun addDependentModule(name: String): Module {
        val sourceRoot = myFixture.tempDirFixture.findOrCreateDir("$name/src")
        val dependent = PsiTestUtil.addModule(project, JavaModuleType.getModuleType(), name, sourceRoot)

        ModuleRootModificationUtil.setSdkInherited(dependent)
        attachLibraries(dependent)
        ModuleRootModificationUtil.addDependency(dependent, module, DependencyScope.COMPILE, false)

        IndexingTestUtil.waitUntilIndexesAreReady(project)
        return dependent
    }

    /**
     * Creates a module named [name] with no dependency edge to or from the main [module], mirroring a second
     * application next to the first one in the same build. The new module gets the same [libraries] and inherits the
     * project SDK.
     *
     * @return the created module, to be passed to [addFileToModule].
     */
    protected fun addStandaloneModule(name: String): Module {
        val sourceRoot = myFixture.tempDirFixture.findOrCreateDir("$name/src")
        val standalone = PsiTestUtil.addModule(project, JavaModuleType.getModuleType(), name, sourceRoot)

        ModuleRootModificationUtil.setSdkInherited(standalone)
        attachLibraries(standalone)

        IndexingTestUtil.waitUntilIndexesAreReady(project)
        return standalone
    }

    /**
     * Writes [text] to [relativePath] inside the source root of [module] and returns the created
     * [PsiFile]. [relativePath] is relative to that source root, e.g. `com/example/Bean.kt`.
     */
    protected fun addFileToModule(module: Module, relativePath: String, text: String): PsiFile {
        val sourceRoot = sourceRootOf(module)
        val file = createFile(sourceRoot, relativePath, text)

        IndexingTestUtil.waitUntilIndexesAreReady(project)
        return PsiManager.getInstance(project).findFile(file)
            ?: error("No PSI for '$relativePath' in module '${module.name}'")
    }

    /**
     * Writes [text] to [relativePath] inside a **test** source root of [module], creating that root on first use.
     * Mirrors `src/test/resources`, which is on the classpath of the tests but not of the running application — the
     * distinction anything calling [com.intellij.openapi.roots.TestSourcesFilter] depends on, and which a fixture
     * with a single production source root cannot express.
     */
    protected fun addTestSourceFileToModule(module: Module, relativePath: String, text: String): PsiFile {
        val file = createFile(testSourceRootOf(module), relativePath, text)

        IndexingTestUtil.waitUntilIndexesAreReady(project)
        return PsiManager.getInstance(project).findFile(file)
            ?: error("No PSI for test-source '$relativePath' in module '${module.name}'")
    }

    private fun testSourceRootOf(module: Module): VirtualFile {
        ModuleRootManager.getInstance(module).getSourceRoots(JavaSourceRootType.TEST_SOURCE)
            .firstOrNull()
            ?.let { return it }

        val testRoot = myFixture.tempDirFixture.findOrCreateDir("${module.name}/testSrc")
        PsiTestUtil.addSourceRoot(module, testRoot, true)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        return testRoot
    }

    private fun createFile(sourceRoot: VirtualFile, relativePath: String, text: String): VirtualFile =
        WriteAction.computeAndWait<VirtualFile, Throwable> {
            val directoryPath = relativePath.substringBeforeLast('/', "")
            val directory = if (directoryPath.isEmpty()) {
                sourceRoot
            } else {
                VfsUtil.createDirectoryIfMissing(sourceRoot, directoryPath)
            }
            val file = directory.createChildData(this, relativePath.substringAfterLast('/'))
            VfsUtil.saveText(file, text)
            file
        }

    private fun sourceRootOf(module: Module): VirtualFile =
        ModuleRootManager.getInstance(module).sourceRoots.firstOrNull()
            ?: error("Module '${module.name}' has no source root")

    protected fun addLibraries(
        target: Module,
        libraries: List<TestLibrary>,
        scope: DependencyScope = DependencyScope.COMPILE,
        exported: Boolean = false,
    ) {
        if (libraries.isEmpty()) return

        ModuleRootModificationUtil.updateModel(target) { model ->
            libraries.forEach {
                addFromMaven(model, it.mavenCoordinates, it.includeTransitiveDependencies, scope, exported)
            }
        }
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    private fun attachLibraries(module: Module) {
        if (libraries.isEmpty()) return

        ModuleRootModificationUtil.updateModel(module) { model ->
            libraries.forEach {
                addFromMaven(model, it.mavenCoordinates, it.includeTransitiveDependencies, withSources = it.withSources)
            }
        }
    }
}
