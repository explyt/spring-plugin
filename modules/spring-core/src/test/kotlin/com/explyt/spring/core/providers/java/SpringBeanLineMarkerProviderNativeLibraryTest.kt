/*
 * Copyright (c) 2024 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.providers.java

import com.explyt.spring.core.SpringCoreBundle
import com.explyt.spring.core.SpringCoreClasses
import com.explyt.spring.core.SpringIcons
import com.explyt.spring.core.providers.AbstractComponentLineMarker
import com.explyt.spring.core.providers.SpringBeanLineMarkerProvider.Companion.isAutowiredMethodExpression
import com.explyt.spring.core.providers.SpringBeanLineMarkerProviderNativeLibrary
import com.explyt.spring.core.service.NativeSearchService
import com.explyt.spring.core.service.SpringSearchService
import com.explyt.spring.core.service.SpringSearchServiceFacade
import com.explyt.spring.core.util.SpringCoreUtil
import com.explyt.spring.test.ExplytJavaLightTestCase
import com.explyt.spring.test.TestLibrary
import com.explyt.spring.test.util.SpringGutterTestUtil.getAllBeanGuttersByIcon
import com.explyt.spring.test.util.SpringGutterTestUtil.getGutterTargetsStrings
import com.explyt.spring.test.util.TestCompiledLibrary
import com.explyt.util.ModuleUtil
import com.intellij.codeInsight.daemon.GutterMark
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiClassType
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiJavaFile
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiMethod
import com.intellij.psi.search.GlobalSearchScope
import org.jetbrains.uast.UClass
import org.jetbrains.uast.toUElementOfType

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

    fun testDirectNavigationDoesNotMarkProjectComponent() {
        val file = myFixture.configureByText("ProjectComponent.java", """
            import org.springframework.stereotype.Component;
            @Component public class ProjectComponent {}
        """.trimIndent()) as PsiJavaFile
        val component = file.classes.single()
        assertSame(myFixture.module, ModuleUtilCore.findModuleForPsiElement(component.nameIdentifier!!))

        val markers = collectClassMarkers(component)
        assertEquals("Unexpected library markers on project component: ${markers.map { it.lineMarkerTooltip }}", 0, markers.size)
    }

    fun testDirectNavigationFindsExactFactoryForAttachedSource() {
        val product = librarySourceClass("org.springframework.scheduling.annotation.AsyncAnnotationBeanPostProcessor")
        val factory = librarySourceClass("org.springframework.scheduling.annotation.ProxyAsyncConfiguration")
            .findMethodsByName("asyncAdvisor", false).single()
        assertTrue(ProjectFileIndex.getInstance(project).isInLibrarySource(product.containingFile.virtualFile))
        assertNull(ModuleUtilCore.findModuleForPsiElement(product.nameIdentifier!!))
        assertSame(myFixture.module, ModuleUtil.findByPsiElement(product))
        assertEquals(product.qualifiedName, factory.returnType?.canonicalText)

        val marker = collectClassMarkers(product).single {
            it.createGutterRenderer()?.icon == SpringIcons.SpringBeanDependencies
        }
        assertSame(product.nameIdentifier, marker.element)
        val target = marker.createGotoRelatedItems().single().element as PsiMethod
        assertTrue(PsiManager.getInstance(project).areElementsEquivalent(factory, target.navigationElement))
    }

    fun testAttachedLibraryComponentFieldNavigatesToApplicationBean() {
        val contractPath = "fixture/Dependency.java"
        val componentPath = "fixture/LibraryComponent.java"
        val library = TestCompiledLibrary.attach(
            myFixture.module, testRootDisposable, "library-injection-markers",
            mapOf(
                contractPath to "package fixture; public interface Dependency {}",
                componentPath to """
                    package fixture;
                    import org.springframework.beans.factory.annotation.Autowired;
                    import org.springframework.stereotype.Component;
                    @Component public class LibraryComponent {
                        @Autowired Dependency dependency;
                    }
                """.trimIndent()
            )
        )
        val source = library.attachSources(myFixture.module, componentPath) as PsiJavaFile
        val component = source.classes.single()
        val field = component.fields.single()
        assertTrue(ProjectFileIndex.getInstance(project).isInLibrarySource(source.virtualFile))
        assertSame(myFixture.module, ModuleUtil.findByPsiElement(component))
        assertEquals("fixture.Dependency", field.type.canonicalText)

        val app = myFixture.configureByText("AppDependency.java", """
            package fixture;
            import org.springframework.stereotype.Component;
            @Component public class AppDependency implements Dependency {}
        """.trimIndent()) as PsiJavaFile
        val appBean = app.classes.single()
        assertEquals("fixture.Dependency", appBean.interfaces.single().qualifiedName)
        assertTrue("Application dependency must be an active bean",
            SpringSearchService.getInstance(project).getAllActiveBeans().any { it.psiClass == appBean })

        val marker = collectClassMarkers(component).single {
            it.element == field.nameIdentifier && it.createGutterRenderer()?.icon == SpringIcons.SpringBeanDependencies
        }
        assertEquals(listOf(appBean), marker.createGotoRelatedItems().map { it.element })
    }

    fun testAttachedLibraryComponentSecondSetterNavigatesToApplicationBean() {
        val component = attachComponentSource("LibraryComponent", """
            package fixture;
            import org.springframework.beans.factory.annotation.Autowired;
            import org.springframework.stereotype.Component;
            @Component public class LibraryComponent {
                public LibraryComponent(Dependency ctor) {}
                @Autowired public void setFirst(Dependency first) {}
                @Autowired public void setSecond(Dependency second) {}
            }
        """.trimIndent(), mapOf("fixture/Dependency.java" to "package fixture; public interface Dependency {}"))
        val app = projectAppComponent("AppDependency", "implements Dependency")
        assertEquals("fixture.Dependency", app.interfaces.single().qualifiedName)
        assertStaticLibraryDiscovery(component, app)

        val methods = checkNotNull(component.toUElementOfType<UClass>()).methods
        assertTrue(methods.none { it.javaPsi.hasAnnotation(SpringCoreClasses.BEAN) })
        val injectionMethods = methods.filter {
            it.uastAnchor?.sourcePsi != null && (it.isConstructor || isAutowiredMethodExpression(it.javaPsi))
        }
        assertEquals(setOf("LibraryComponent", "setFirst", "setSecond"), injectionMethods.map { it.javaPsi.name }.toSet())
        val second = injectionMethods.single { it.javaPsi.name == "setSecond" }
        val preceding = injectionMethods.takeWhile { it != second }
        assertNotEmpty(preceding)
        val anchors = injectionMethods.associateWith {
            val parameter = it.javaPsi.parameterList.parameters.single()
            assertEquals(app.interfaces.single(), (parameter.type as PsiClassType).resolve())
            val anchor = checkNotNull(parameter.nameIdentifier)
            assertEquals(anchor, it.uastParameters.single().uastAnchor?.sourcePsi)
            anchor
        }

        val markers = collectClassMarkers(component)
        assertDependencyTarget(markers, anchors.getValue(preceding.first()), app)
        assertDependencyTarget(markers, anchors.getValue(second), app)
    }

    fun testAbstractLibraryComponentNavigatesToOnlyApplicationImplementation() {
        val component = attachComponentSource("LibraryBase", """
            package fixture;
            import org.springframework.stereotype.Component;
            @Component public abstract class LibraryBase {}
        """.trimIndent())
        val app = projectAppComponent("AppImplementation", "extends LibraryBase")
        assertTrue(app.isInheritor(component, true))
        assertTrue(SpringCoreUtil.isSpringBeanCandidateClass(component))
        assertTrue(SpringCoreUtil.isComponentCandidate(component))
        assertFalse(SpringCoreUtil.isCandidateComponent(component))
        assertTrue(AbstractComponentLineMarker.isAbstractComponent(component))
        assertStaticLibraryDiscovery(component, app)

        val search = SpringSearchService.getInstance(project)
        assertTrue(search.searchLibraryBeans(myFixture.module).none {
            it.psiClass.qualifiedName == component.qualifiedName ||
                (it.psiMember as? PsiMethod)?.containingClass?.qualifiedName == component.qualifiedName
        })
        assertEquals(listOf(app), AbstractComponentLineMarker.implementationsOf(component, search.getAllActiveBeans()))

        val marker = assertDependencyTarget(collectClassMarkers(component), checkNotNull(component.nameIdentifier), app)
        assertEquals(SpringCoreBundle.message("explyt.spring.gutter.abstract.component.tooltip", 1), marker.lineMarkerTooltip)
    }

    private fun attachComponentSource(
        name: String,
        source: String,
        otherSources: Map<String, String> = emptyMap()
    ): PsiClass {
        val path = "fixture/$name.java"
        val library = TestCompiledLibrary.attach(
            myFixture.module, testRootDisposable, "library-member-navigation",
            otherSources + mapOf(
                path to source,
                "fixture/UnrelatedLibraryComponent.java" to """
                    package fixture;
                    import org.springframework.stereotype.Component;
                    @Component public class UnrelatedLibraryComponent {}
                """.trimIndent()
            )
        )
        return (library.attachSources(myFixture.module, path) as PsiJavaFile).classes.single()
    }

    private fun projectAppComponent(name: String, supertype: String): PsiClass =
        (myFixture.configureByText("$name.java", """
            package fixture;
            import org.springframework.stereotype.Component;
            @Component public class $name $supertype {}
        """.trimIndent()) as PsiJavaFile).classes.single()

    private fun assertStaticLibraryDiscovery(component: PsiClass, app: PsiClass) {
        val index = ProjectFileIndex.getInstance(project)
        assertTrue(index.isInLibrarySource(component.containingFile.virtualFile))
        assertFalse(index.isInLibrary(app.containingFile.virtualFile))
        assertSame(myFixture.module, ModuleUtil.findModuleOrLibraryOwner(component))
        assertFalse(SpringSearchServiceFacade.isExternalProjectExist(project))
        val native = NativeSearchService.getInstance(project)
        assertEmpty(native.getAllProjectNodesLibraryBeans())
        assertEmpty(native.getProjectBeans())
        val search = SpringSearchService.getInstance(project)
        val libraryBeans = search.searchLibraryBeans(myFixture.module)
        assertTrue(libraryBeans.any { it.psiClass.qualifiedName == "fixture.UnrelatedLibraryComponent" })
        assertTrue(libraryBeans.none { it.psiClass.qualifiedName == app.qualifiedName })
        assertTrue(search.getAllActiveBeans().any { it.psiClass == app })
    }

    private fun assertDependencyTarget(
        markers: List<RelatedItemLineMarkerInfo<*>>,
        anchor: PsiElement,
        target: PsiClass
    ): RelatedItemLineMarkerInfo<*> {
        val matches = markers.filter {
            it.element == anchor && it.createGutterRenderer()?.icon == SpringIcons.SpringBeanDependencies
        }
        assertEquals("Expected one dependency marker at ${anchor.text}", 1, matches.size)
        val marker = matches.single()
        assertEquals("Expected the exact application target at ${anchor.text}",
            listOf(target), marker.createGotoRelatedItems().map { it.element })
        return marker
    }

    private fun collectClassMarkers(psiClass: PsiClass): List<RelatedItemLineMarkerInfo<*>> = buildList {
        collectDirectLibraryMarkers(checkNotNull(psiClass.nameIdentifier), this)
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

internal fun collectDirectLibraryMarkers(element: PsiElement, markers: MutableCollection<RelatedItemLineMarkerInfo<*>>) {
    SpringBeanLineMarkerProviderNativeLibrary::class.java
        .getDeclaredMethod("collectNavigationMarkers", PsiElement::class.java, MutableCollection::class.java)
        .apply { isAccessible = true }
        .invoke(SpringBeanLineMarkerProviderNativeLibrary(), element, markers)
}
