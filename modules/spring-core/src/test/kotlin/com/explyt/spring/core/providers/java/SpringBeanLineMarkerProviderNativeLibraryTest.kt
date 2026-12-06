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
import com.explyt.spring.test.ExplytJavaLightTestCase
import com.explyt.spring.test.TestLibrary
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo
import com.intellij.openapi.externalSystem.model.DataNode
import com.intellij.openapi.externalSystem.model.ProjectKeys
import com.intellij.openapi.externalSystem.model.internal.InternalExternalProjectInfo
import com.intellij.openapi.externalSystem.model.project.ProjectData
import com.intellij.openapi.externalSystem.service.project.manage.ExternalProjectsManagerImpl
import com.intellij.psi.PsiJavaFile

class SpringBeanLineMarkerProviderNativeLibraryTest : ExplytJavaLightTestCase() {
    override val libraries: Array<TestLibrary> = arrayOf(TestLibrary.springContext_6_0_7)

    fun testPlainBeanClassNavigatesToFactoryMethodFromClassIdentifier() {
        val file = myFixture.addFileToProject(
            "nativelibrary/LibraryConfiguration.java",
            """
                package nativelibrary;

                import ${SpringCoreClasses.BEAN};
                import ${SpringCoreClasses.CONFIGURATION};

                @Configuration
                public class LibraryConfiguration {
                    @Bean
                    public LibraryBean libraryBean() {
                        return new LibraryBean();
                    }
                }

                class LibraryBean {}
            """.trimIndent()
        ) as PsiJavaFile
        val configurationClass = file.classes.single { it.name == "LibraryConfiguration" }
        val beanClass = file.classes.single { it.name == "LibraryBean" }
        val factoryMethod = configurationClass.findMethodsByName("libraryBean", false).single()
        val beanIdentifier = checkNotNull(beanClass.nameIdentifier)

        val projectPath = file.virtualFile.parent.path
        val projectNode = DataNode(
            ProjectKeys.PROJECT, ProjectData(SYSTEM_ID, "Native library marker test", projectPath, projectPath), null
        )
        projectNode.createChild(
            SpringBeanData.KEY,
            SpringBeanData(
                beanName = factoryMethod.name,
                className = checkNotNull(configurationClass.qualifiedName),
                scope = "singleton",
                methodName = factoryMethod.name,
                methodType = beanClass.qualifiedName,
                type = SpringBeanType.METHOD,
                primary = false,
                rootBean = true,
                projectBean = false
            )
        )

        val externalProjects = ExternalProjectsManagerImpl.getInstance(project)
        val tracker = ModificationTrackerManager.getInstance(project).getExternalSystemTracker()
        try {
            externalProjects.updateExternalProjectData(InternalExternalProjectInfo(SYSTEM_ID, projectPath, projectNode))
            tracker.incModificationCount()

            val libraryBeans = NativeSearchService.getInstance(project).getAllProjectNodesLibraryBeans()
            assertEquals(listOf(beanClass), libraryBeans.map { it.psiClass })
            assertEquals(listOf(factoryMethod), libraryBeans.map { it.psiMember })

            val markers = mutableListOf<RelatedItemLineMarkerInfo<*>>()
            SpringBeanLineMarkerProviderNativeLibrary().collectNavigationMarkers(listOf(beanIdentifier), markers, false)

            val dependencyMarker = markers.single { it.createGutterRenderer()?.icon == SpringIcons.SpringBeanDependencies }
            assertSame(beanIdentifier, dependencyMarker.element)
            assertEquals(listOf(factoryMethod), dependencyMarker.createGotoRelatedItems().map { it.element })
        } finally {
            externalProjects.forgetExternalProjectData(SYSTEM_ID, projectPath)
            tracker.incModificationCount()
        }
    }
}
