/*
 * Copyright (c) 2024 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.providers.java

import com.explyt.spring.core.SpringCoreClasses
import com.explyt.spring.core.SpringIcons
import com.explyt.spring.core.externalsystem.model.SpringBeanData
import com.explyt.spring.core.externalsystem.model.SpringBeanType
import com.explyt.spring.core.externalsystem.utils.Constants.SYSTEM_ID
import com.explyt.spring.core.providers.SpringBeanLineMarkerProviderNativeLibrary
import com.explyt.spring.core.service.NativeSearchService
import com.explyt.spring.core.tracker.ModificationTrackerManager
import com.explyt.spring.core.util.SpringCoreUtil
import com.explyt.spring.test.ExplytJavaLightTestCase
import com.explyt.spring.test.TestLibrary
import com.explyt.spring.test.util.TestCompiledLibrary
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo
import com.intellij.openapi.externalSystem.model.DataNode
import com.intellij.openapi.externalSystem.model.ProjectKeys
import com.intellij.openapi.externalSystem.model.internal.InternalExternalProjectInfo
import com.intellij.openapi.externalSystem.model.project.ProjectData
import com.intellij.openapi.externalSystem.service.project.manage.ExternalProjectsManagerImpl
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiJavaFile
import com.intellij.psi.PsiMethod

class SpringBeanLineMarkerProviderNativeLibraryTest : ExplytJavaLightTestCase() {
    override val libraries: Array<TestLibrary> = arrayOf(TestLibrary.springContext_6_0_7)

    fun testPlainBeanClassNavigatesToFactoryMethodFromClassIdentifier() {
        withLibraryBeans("derivedBean") { file ->
            assertFactoryNavigation(file.classes.single { it.name == "DerivedBean" }, "derivedBean")
        }
    }

    fun testFactoryContainingClassNavigatesToFactoryMethodFromClassIdentifier() {
        withLibraryBeans("derivedBean") { file ->
            assertFactoryNavigation(file.classes.single { it.name == "LibraryConfiguration" }, "derivedBean")
        }
    }

    fun testUnregisteredSuperclassHasNoActiveOrDependencyMarker() {
        withLibraryBeans("derivedBean") { file ->
            val baseClass = file.classes.single { it.name == "BaseBean" }
            val markers = collectClassMarkers(baseClass).mapNotNull { it.createGutterRenderer()?.icon }
            val beanMarkers = markers.mapNotNull {
                when (it) {
                    SpringIcons.SpringBean -> "active"
                    SpringIcons.SpringBeanDependencies -> "dependency"
                    else -> null
                }
            }
            assertEquals("An unregistered superclass must not be marked as a native bean", emptyList<String>(), beanMarkers)
        }
    }

    fun testExactBaseFactoryWinsOverEarlierSubclassFactory() {
        withLibraryBeans("derivedBean", "baseBean") { file ->
            assertFactoryNavigation(file.classes.single { it.name == "BaseBean" }, "baseBean")
        }
    }

    private fun assertFactoryNavigation(psiClass: PsiClass, factoryName: String) {
        val identifier = checkNotNull(psiClass.nameIdentifier)
        val markers = collectClassMarkers(psiClass)
        val activeMarker = markers.single {
            it.createGutterRenderer()?.icon == SpringIcons.SpringBean &&
                (it.element === identifier || it.element === psiClass)
        }
        val dependencyMarker = markers.single { it.createGutterRenderer()?.icon == SpringIcons.SpringBeanDependencies }
        assertSame(identifier, activeMarker.element)
        assertSame(identifier, dependencyMarker.element)
        assertEquals(
            "The dependency marker must navigate to the correct factory",
            listOf("nativelibrary.LibraryConfiguration.$factoryName"),
            dependencyMarker.createGotoRelatedItems().map {
                val method = it.element as PsiMethod
                "${method.containingClass?.qualifiedName}.${method.name}"
            }
        )
    }

    private fun collectClassMarkers(psiClass: PsiClass): List<RelatedItemLineMarkerInfo<*>> {
        val markers = mutableListOf<RelatedItemLineMarkerInfo<*>>()
        SpringBeanLineMarkerProviderNativeLibrary()
            .collectNavigationMarkers(listOf(checkNotNull(psiClass.nameIdentifier)), markers, false)
        return markers
    }

    private fun withLibraryBeans(vararg factoryNames: String, assertions: (PsiJavaFile) -> Unit) {
        val relativePath = "nativelibrary/LibraryConfiguration.java"
        val library = TestCompiledLibrary.attach(
            myFixture.module, testRootDisposable, "native-library-markers",
            mapOf(relativePath to """
                package nativelibrary;

                import ${SpringCoreClasses.BEAN};
                import ${SpringCoreClasses.CONFIGURATION};

                @Configuration
                public class LibraryConfiguration {
                    @Bean
                    public DerivedBean derivedBean() { return new DerivedBean(); }

                    @Bean
                    public BaseBean baseBean() { return new BaseBean(); }
                }

                class BaseBean {}
                class DerivedBean extends BaseBean {}
            """.trimIndent())
        )
        val file = library.attachSources(myFixture.module, relativePath) as PsiJavaFile
        assertTrue("The marker input must be attached library source", ProjectFileIndex.getInstance(project).isInLibrarySource(file.virtualFile))
        val configurationClass = file.classes.single { it.name == "LibraryConfiguration" }
        val baseClass = file.classes.single { it.name == "BaseBean" }
        val derivedClass = file.classes.single { it.name == "DerivedBean" }
        assertTrue("BaseBean must be eligible for a marker", SpringCoreUtil.isSpringBeanCandidateClass(baseClass))
        assertFalse("BaseBean must not independently qualify as a component", SpringCoreUtil.isComponentCandidate(baseClass))
        assertEquals(baseClass.qualifiedName, derivedClass.superClass?.qualifiedName)

        val projectPath = file.virtualFile.parent.path
        val projectNode = DataNode(
            ProjectKeys.PROJECT, ProjectData(SYSTEM_ID, "Native library marker test", projectPath, projectPath), null
        )
        val factoryMethods = factoryNames.map { configurationClass.findMethodsByName(it, false).single() }
        val productNames = factoryNames.map {
            when (it) {
                "derivedBean" -> derivedClass.qualifiedName
                "baseBean" -> baseClass.qualifiedName
                else -> error("Unknown fixture factory: $it")
            }
        }
        factoryMethods.zip(productNames).forEach { (factoryMethod, productName) ->
            projectNode.createChild(
                SpringBeanData.KEY,
                SpringBeanData(
                    beanName = factoryMethod.name,
                    className = checkNotNull(configurationClass.qualifiedName),
                    scope = "singleton",
                    methodName = factoryMethod.name,
                    methodType = productName,
                    type = SpringBeanType.METHOD,
                    primary = false,
                    rootBean = true,
                    projectBean = false
                )
            )
        }

        val externalProjects = ExternalProjectsManagerImpl.getInstance(project)
        val tracker = ModificationTrackerManager.getInstance(project).getExternalSystemTracker()
        try {
            externalProjects.updateExternalProjectData(InternalExternalProjectInfo(SYSTEM_ID, projectPath, projectNode))
            tracker.incModificationCount()

            val libraryBeans = NativeSearchService.getInstance(project).getAllProjectNodesLibraryBeans()
            assertEquals("Resolved factory order", factoryNames.toList(), libraryBeans.map { (it.psiMember as PsiMethod).name })
            assertEquals("Resolved product types in factory order", productNames, libraryBeans.map { it.psiClass.qualifiedName })
            assertions(file)
        } finally {
            externalProjects.forgetExternalProjectData(SYSTEM_ID, projectPath)
            tracker.incModificationCount()
        }
    }
}
