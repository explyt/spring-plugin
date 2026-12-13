/*
 * Copyright (c) 2024 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.providers.java

import com.explyt.spring.core.SpringIcons
import com.explyt.spring.test.ExplytJavaLightTestCase
import com.explyt.spring.test.TestLibrary
import com.explyt.spring.test.util.SpringGutterTestUtil.getAllBeanGuttersByIcon
import com.explyt.spring.test.util.SpringGutterTestUtil.getGutterTargetsStrings
import com.explyt.util.ModuleUtil
import com.intellij.codeInsight.daemon.GutterMark
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiElement
import com.intellij.psi.search.GlobalSearchScope

/**
 * Without an external (native) Spring model, library beans are found by PSI search in the library scope of the
 * module that depends on the library. Uses real Spring sources from the attached `-sources.jar`.
 */
private val BEAN_ICONS = setOf(SpringIcons.SpringBean, SpringIcons.springBeanInactive, SpringIcons.SpringBeanDependencies)

class SpringBeanLineMarkerProviderNativeLibraryTest : ExplytJavaLightTestCase() {
    override val libraries: Array<TestLibrary> = arrayOf(TestLibrary.springContextWithSources_6_0_7)

    fun testBeanMethodGutterInLibraryConfiguration() {
        val sourceClass = librarySourceClass("org.springframework.scheduling.annotation.ProxyAsyncConfiguration")
        val virtualFile = sourceClass.containingFile.virtualFile

        assertTrue(
            "the class must come from library sources",
            ProjectFileIndex.getInstance(project).isInLibrarySource(virtualFile)
        )
        assertNull(
            "library PSI must have no module, otherwise the provider is skipped",
            ModuleUtilCore.findModuleForPsiElement(checkNotNull(sourceClass.nameIdentifier))
        )
        assertNotNull(
            "the module depending on the library must be found, otherwise PSI library search is not used",
            ModuleUtil.findByPsiElement(sourceClass)
        )

        myFixture.configureFromExistingVirtualFile(virtualFile)
        myFixture.doHighlighting()

        val beanMarkerElements = getAllBeanGuttersByIcon(myFixture, SpringIcons.SpringBean)
            .mapNotNull { markerElement(it)?.text }
        assertContainsElements(beanMarkerElements, "asyncAdvisor")
    }

    /**
     * Only the library-bean branch knows that `AsyncAnnotationBeanPostProcessor` is produced by
     * `ProxyAsyncConfiguration.asyncAdvisor()`: the fallback without library beans adds no marker to a plain class.
     */
    fun testBeanClassNavigatesToLibraryFactoryMethod() {
        val sourceClass = librarySourceClass("org.springframework.scheduling.annotation.AsyncAnnotationBeanPostProcessor")

        myFixture.configureFromExistingVirtualFile(sourceClass.containingFile.virtualFile)
        myFixture.doHighlighting()

        val classIdentifier = checkNotNull(sourceClass.nameIdentifier)
        val dependencyGutter = getAllBeanGuttersByIcon(myFixture, SpringIcons.SpringBeanDependencies)
            .single { markerElement(it) == classIdentifier }
        assertEquals(listOf("asyncAdvisor()"), getGutterTargetsStrings(dependencyGutter))
    }

    /**
     * A class found among library beans gets the active bean icon even without `@Component`: `contextBean != null`
     * is what switches `addContextBean` from the inactive to the active icon.
     */
    fun testBeanClassFromLibraryBeanMethodHasActiveBeanGutter() {
        val sourceClass = librarySourceClass("org.springframework.scheduling.annotation.AsyncAnnotationBeanPostProcessor")

        myFixture.configureFromExistingVirtualFile(sourceClass.containingFile.virtualFile)
        myFixture.doHighlighting()

        val classIdentifier = checkNotNull(sourceClass.nameIdentifier)
        val beanGutters = getAllBeanGuttersByIcon(myFixture, SpringIcons.SpringBean)
        assertTrue(beanGutters.any { markerElement(it) == classIdentifier })
        assertTrue(
            "a known library bean must not be shown as inactive",
            myFixture.findAllGutters().none { it.icon == SpringIcons.springBeanInactive }
        )
    }

    /**
     * The class declares no `@Bean` methods, so `processMethodsNative` stops after the constructor and no
     * member of the class gets a bean marker: everything stays on the class identifier.
     */
    fun testBeanClassWithoutBeanMethodsHasMarkersOnlyOnClassIdentifier() {
        val sourceClass = librarySourceClass("org.springframework.scheduling.annotation.AsyncAnnotationBeanPostProcessor")

        myFixture.configureFromExistingVirtualFile(sourceClass.containingFile.virtualFile)
        myFixture.doHighlighting()

        val classIdentifier = checkNotNull(sourceClass.nameIdentifier)
        val beanGutterElements = myFixture.findAllGutters()
            .filter { it.icon in BEAN_ICONS }
            .map { markerElement(it) }
        assertNotEmpty(beanGutterElements)
        assertTrue(
            "unexpected bean markers on members: ${beanGutterElements.filter { it != classIdentifier }.map { it?.text }}",
            beanGutterElements.all { it == classIdentifier }
        )
    }

    /**
     * `ProxyAsyncConfiguration` is itself a component bean (its `psiMember` is the class), so the class gets the
     * active bean icon but no "declared by factory method" marker.
     */
    fun testComponentLibraryClassHasNoFactoryMethodMarker() {
        val sourceClass = librarySourceClass("org.springframework.scheduling.annotation.ProxyAsyncConfiguration")

        myFixture.configureFromExistingVirtualFile(sourceClass.containingFile.virtualFile)
        myFixture.doHighlighting()

        val classIdentifier = checkNotNull(sourceClass.nameIdentifier)
        assertTrue(getAllBeanGuttersByIcon(myFixture, SpringIcons.SpringBean).any { markerElement(it) == classIdentifier })
        assertTrue(
            myFixture.findAllGutters()
                .none { it.icon == SpringIcons.SpringBeanDependencies && markerElement(it) == classIdentifier }
        )
    }

    /**
     * A library class that is neither a known library bean nor a component candidate returns early:
     * `contextBean == null && !isComponentCandidate`.
     */
    fun testNonBeanLibraryClassHasNoBeanGutters() {
        val sourceClass = librarySourceClass("org.springframework.scheduling.annotation.AsyncResult")

        myFixture.configureFromExistingVirtualFile(sourceClass.containingFile.virtualFile)
        myFixture.doHighlighting()

        assertEmpty(myFixture.findAllGutters().filter { it.icon in BEAN_ICONS })
    }

    private fun markerElement(gutter: GutterMark): PsiElement? =
        (gutter as? LineMarkerInfo.LineMarkerGutterIconRenderer<*>)?.lineMarkerInfo?.element

    private fun librarySourceClass(fqn: String): PsiClass {
        val compiledClass = JavaPsiFacade.getInstance(project).findClass(fqn, GlobalSearchScope.allScope(project))
            ?: throw AssertionError("$fqn must be on the classpath")
        return compiledClass.navigationElement as? PsiClass
            ?: throw AssertionError("$fqn must navigate to source PSI; sources jar is not attached")
    }
}
