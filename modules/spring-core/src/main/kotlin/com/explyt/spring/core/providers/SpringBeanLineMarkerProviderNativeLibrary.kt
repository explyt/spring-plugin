/*
 * Copyright (c) 2024 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.providers

import com.explyt.plugin.PluginIds
import com.explyt.spring.core.JavaEeClasses
import com.explyt.spring.core.SpringCoreBundle
import com.explyt.spring.core.SpringCoreClasses
import com.explyt.spring.core.SpringIcons
import com.explyt.spring.core.providers.SpringBeanLineMarkerProvider.Companion.isAutowiredFieldExpression
import com.explyt.spring.core.providers.SpringBeanLineMarkerProvider.Companion.isAutowiredMethodExpression
import com.explyt.spring.core.service.*
import com.explyt.spring.core.statistic.StatisticActionId
import com.explyt.spring.core.statistic.StatisticService
import com.explyt.spring.core.util.InjectionConstructors
import com.explyt.spring.core.util.InjectionPointOwners
import com.explyt.spring.core.util.SpringCoreUtil.getQualifierAnnotation
import com.explyt.spring.core.util.SpringCoreUtil.isCandidate
import com.explyt.spring.core.util.SpringCoreUtil.isComponentCandidate
import com.explyt.spring.core.util.SpringCoreUtil.isSpringBeanCandidateClass
import com.explyt.util.ExplytKotlinUtil.mapToSet
import com.explyt.util.ExplytPsiUtil.allSupers
import com.explyt.util.ExplytPsiUtil.isAnnotatedBy
import com.explyt.util.ExplytPsiUtil.isMetaAnnotatedBy
import com.explyt.util.ModuleUtil
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerProvider
import com.intellij.codeInsight.navigation.NavigationGutterIconBuilder
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.NotNullLazyValue
import com.intellij.psi.*
import org.jetbrains.uast.*
import java.util.function.Supplier

class SpringBeanLineMarkerProviderNativeLibrary : RelatedItemLineMarkerProvider() {

    override fun collectSlowLineMarkers(
        elements: MutableList<out PsiElement>,
        result: MutableCollection<in LineMarkerInfo<*>>
    ) {
        if (PluginIds.SPRING_JB.isEnabledWithUltimate()) return
        if (elements.firstOrNull()?.let(::isLibraryElement) != true) return
        super.collectSlowLineMarkers(elements, result)
    }

    override fun collectNavigationMarkers(
        element: PsiElement,
        result: MutableCollection<in RelatedItemLineMarkerInfo<*>>
    ) {
        if (PluginIds.SPRING_JB.isEnabledWithUltimate() || !isLibraryElement(element)) return
        val uClass = getUParentForIdentifier(element) as? UClass ?: return
        val psiClass = uClass.javaPsi
        if (!isSpringBeanCandidateClass(psiClass)) return
        val isComponentCandidate = isComponentCandidate(psiClass)
        val project = element.project
        val nativeSearchService = NativeSearchService.getInstance(project)
        val nativeBeans = nativeSearchService.getAllProjectNodesLibraryBeans()
        val useNative = nativeBeans.isNotEmpty() || SpringSearchServiceFacade.isExternalProjectExist(project)
        val staticModule = if (useNative) null else ModuleUtil.findModuleOrLibraryOwner(psiClass)
        val springSearchService = SpringSearchService.getInstance(project)
        val libraryBeans = staticModule?.let(springSearchService::searchLibraryBeans) ?: nativeBeans
        if (libraryBeans.isEmpty()) {
            val beanSupplier = { springSearchService.getAllActiveBeans().toList() }
            if (AbstractComponentLineMarker.isAbstractComponent(psiClass)) {
                addAbstractComponent(uClass, result, beanSupplier.invoke())
            } else if (isComponentCandidate) {
                addContextBean(uClass, false, result, element, beanSupplier)
            }
            processMethods(uClass, result, beanSupplier)
            processFields(uClass, result, beanSupplier)
            return
        }
        val contextBean = psiClass.qualifiedName?.let { targetQualifiedName ->
            libraryBeans.find { isContextClass(it, targetQualifiedName) }
        }

        if (contextBean?.psiMember is PsiMethod) {
            addMethodBeanDeclaration(contextBean, result, element)
        }

        if (contextBean == null && !isComponentCandidate) return

        val injectionCandidates = Supplier {
            if (staticModule == null) libraryBeans else (springSearchService.getAllActiveBeans() + libraryBeans).toList()
        }
        if (contextBean == null && AbstractComponentLineMarker.isAbstractComponent(psiClass)) {
            val implementationCandidates = if (useNative) libraryBeans + nativeSearchService.getProjectBeans()
            else injectionCandidates.get()
            addAbstractComponent(uClass, result, implementationCandidates)
        } else {
            addContextBean(uClass, contextBean == null, result, element) { libraryBeans }
        }

        if (psiClass.isMetaAnnotatedBy(SpringCoreClasses.CONFIGURATION_PROPERTIES)) return
        processLibraryMethods(uClass, result, libraryBeans, injectionCandidates, useNative)
        processFields(uClass, result, injectionCandidates)
    }

    private fun isLibraryElement(element: PsiElement): Boolean {
        val file = element.containingFile?.originalFile?.virtualFile ?: return false
        return ProjectFileIndex.getInstance(element.project).isInLibrary(file)
    }

    private fun isContextClass(bean: PsiBean, targetQualifiedName: String): Boolean {
        return bean.psiClass.qualifiedName == targetQualifiedName ||
            (bean.isMember() && bean.psiMember.containingClass?.qualifiedName == targetQualifiedName)
    }

    private fun processFields(
        uClass: UClass,
        result: MutableCollection<in RelatedItemLineMarkerInfo<*>>,
        supplier: Supplier<List<PsiBean>>
    ) {
        val fields = uClass.fields.takeIf { it.isNotEmpty() } ?: return
        for (uField in fields) {
            val psiField = uField.javaPsi as? PsiField ?: continue
            if (!isAutowiredFieldExpression(psiField)) continue

            val sourcePsi = uField.uastAnchor?.sourcePsi ?: continue
            val builder = NavigationGutterIconBuilder.create(
                SpringIcons.SpringBeanDependencies,
                SpringCoreBundle.message("explyt.spring.gutter.group.bean")
            )
                .setAlignment(GutterIconRenderer.Alignment.LEFT)
                .setTargets(NotNullLazyValue.lazy { getBeanDeclarations(uField, supplier.get()) })
                .setTooltipText(SpringCoreBundle.message("explyt.spring.gutter.tooltip.title.choose.bean.candidate"))
                .setPopupTitle(SpringCoreBundle.message("explyt.spring.gutter.popup.title.choose.bean.candidate"))
                .setEmptyPopupText(SpringCoreBundle.message("explyt.spring.gutter.notfound.title.choose.bean.candidate"))
            result.add(builder.createLineMarkerInfo(sourcePsi))
        }
    }

    private fun processLibraryMethods(
        uClass: UClass,
        result: MutableCollection<in RelatedItemLineMarkerInfo<*>>,
        libraryBeans: List<PsiBean>,
        injectionCandidates: Supplier<List<PsiBean>>,
        useNative: Boolean
    ) {
        val beanMethodNames = libraryBeans.asSequence()
            .filter { it.psiMember is PsiMethod && it.psiMember.containingClass?.qualifiedName == uClass.qualifiedName }
            .mapToSet { (it.psiMember as PsiMethod).name }
        for (method in uClass.methods) {
            val psiElement = method.uastAnchor?.sourcePsi ?: continue
            if (method.isConstructor || isAutowiredMethodExpression(method.javaPsi)) {
                checkMethodParameters(method, result, injectionCandidates)
                if (useNative && beanMethodNames.isEmpty()) return
                continue
            }

            if (!method.javaPsi.isMetaAnnotatedBy(SpringCoreClasses.BEAN)) continue
            if (method.name in beanMethodNames) {
                val builder = NavigationGutterIconBuilder.create(
                    SpringIcons.SpringBean,
                    SpringCoreBundle.message("explyt.spring.gutter.group.bean")
                )
                    .setAlignment(GutterIconRenderer.Alignment.LEFT)
                    .setTargets(NotNullLazyValue.lazy { findFieldsAndMethodsWithAutowired(null, method, libraryBeans) })
                    .setTooltipText(SpringCoreBundle.message("explyt.spring.gutter.tooltip.title.choose.autowired.candidate"))
                    .setPopupTitle(SpringCoreBundle.message("explyt.spring.gutter.popup.title.choose.autowired.candidate"))
                    .setEmptyPopupText(SpringCoreBundle.message("explyt.spring.gutter.notfound.title.choose.autowired.candidate"))
                    .setTargetRenderer { SpringBeanLineMarkerProvider().getTargetRender() }
                result.add(builder.createLineMarkerInfo(psiElement))
                checkMethodParameters(method, result, injectionCandidates)
            }
        }
    }

    private fun processMethods(
        uClass: UClass,
        result: MutableCollection<in RelatedItemLineMarkerInfo<*>>,
        beanSupplier: Supplier<List<PsiBean>>
    ) {

        for (method in uClass.methods) {
            val psiElement = method.uastAnchor?.sourcePsi ?: continue
            if (method.isConstructor || isAutowiredMethodExpression(method.javaPsi)) {
                checkMethodParameters(method, result, beanSupplier)
                continue
            }

            if (!method.javaPsi.isMetaAnnotatedBy(SpringCoreClasses.BEAN)) continue

            val builder = NavigationGutterIconBuilder.create(
                SpringIcons.SpringBean,
                SpringCoreBundle.message("explyt.spring.gutter.group.bean")
            )
                .setAlignment(GutterIconRenderer.Alignment.LEFT)
                .setTargets(NotNullLazyValue.lazy {
                    findFieldsAndMethodsWithAutowired(null, method, beanSupplier.get())
                })
                .setTooltipText(SpringCoreBundle.message("explyt.spring.gutter.tooltip.title.choose.autowired.candidate"))
                .setPopupTitle(SpringCoreBundle.message("explyt.spring.gutter.popup.title.choose.autowired.candidate"))
                .setEmptyPopupText(SpringCoreBundle.message("explyt.spring.gutter.notfound.title.choose.autowired.candidate"))
                .setTargetRenderer { SpringBeanLineMarkerProvider().getTargetRender() }
            result.add(builder.createLineMarkerInfo(psiElement))
            checkMethodParameters(method, result, beanSupplier)
        }
    }


    private fun checkMethodParameters(
        method: UMethod,
        result: MutableCollection<in RelatedItemLineMarkerInfo<*>>,
        beanSupplier: Supplier<List<PsiBean>>
    ) {
        val uastParameters = method.uastParameters.takeIf { it.isNotEmpty() } ?: return

        for (uParameter in uastParameters) {
            val sourcePsi = uParameter.uastAnchor?.sourcePsi ?: continue
            val builder = NavigationGutterIconBuilder.create(
                SpringIcons.SpringBeanDependencies,
                SpringCoreBundle.message("explyt.spring.gutter.group.bean")
            )
                .setAlignment(GutterIconRenderer.Alignment.LEFT)
                .setTargets(NotNullLazyValue.lazy { getBeanDeclarations(uParameter, beanSupplier.get()) })
                .setTooltipText(SpringCoreBundle.message("explyt.spring.gutter.tooltip.title.choose.bean.candidate"))
                .setPopupTitle(SpringCoreBundle.message("explyt.spring.gutter.popup.title.choose.bean.candidate"))
                .setEmptyPopupText(SpringCoreBundle.message("explyt.spring.gutter.notfound.title.choose.bean.candidate"))
            result.add(builder.createLineMarkerInfo(sourcePsi))
        }
    }

    private fun addAbstractComponent(
        uClass: UClass,
        result: MutableCollection<in RelatedItemLineMarkerInfo<*>>,
        beans: List<PsiBean>
    ) {
        val sourcePsi = uClass.uastAnchor?.sourcePsi ?: return
        result.add(AbstractComponentLineMarker.create(sourcePsi, uClass.javaPsi, beans) {
            findInjectionPoints(uClass, null, beans)
        })
    }

    private fun addContextBean(
        uClass: UClass,
        isComponentCandidate: Boolean,
        result: MutableCollection<in RelatedItemLineMarkerInfo<*>>,
        element: PsiElement,
        beanSupplier: Supplier<List<PsiBean>>
    ) {
        val icon = if (isComponentCandidate) SpringIcons.springBeanInactive else SpringIcons.SpringBean
        val text = if (isComponentCandidate)
            SpringCoreBundle.message("explyt.spring.gutter.tooltip.title.choose.autowired.candidate.innactive") else
            SpringCoreBundle.message("explyt.spring.gutter.tooltip.title.choose.autowired.candidate")
        val builder = NavigationGutterIconBuilder.create(
            icon,
            SpringCoreBundle.message("explyt.spring.gutter.group.bean")
        )
            .setAlignment(GutterIconRenderer.Alignment.LEFT)
            .setTargets(NotNullLazyValue.lazy { findFieldsAndMethodsWithAutowired(uClass, null, beanSupplier.get()) })
            .setTooltipText(text)
            .setPopupTitle(SpringCoreBundle.message("explyt.spring.gutter.popup.title.choose.autowired.candidate"))
            .setEmptyPopupText(SpringCoreBundle.message("explyt.spring.gutter.notfound.title"))
            .setTargetRenderer { SpringBeanLineMarkerProvider().getTargetRender() }
        result.add(builder.createLineMarkerInfo(element))
    }

    private fun addMethodBeanDeclaration(
        contextBean: PsiBean,
        result: MutableCollection<in RelatedItemLineMarkerInfo<*>>,
        element: PsiElement
    ) {
        val builder = NavigationGutterIconBuilder.create(
            SpringIcons.SpringBeanDependencies,
            SpringCoreBundle.message("explyt.spring.gutter.group.bean")
        )
            .setAlignment(GutterIconRenderer.Alignment.LEFT)
            .setTargets(listOf(contextBean.psiMember))
            .setTooltipText(SpringCoreBundle.message("explyt.spring.gutter.tooltip.title.choose.bean.candidate"))
            .setPopupTitle(SpringCoreBundle.message("explyt.spring.gutter.popup.title.choose.bean.candidate"))
            .setEmptyPopupText(SpringCoreBundle.message("explyt.spring.gutter.notfound.title.choose.bean.candidate"))
        result.add(builder.createLineMarkerInfo(element))
    }


    private fun findFieldsAndMethodsWithAutowired(
        uClass: UClass?, uMethod: UMethod?, libraryBeans: List<PsiBean>
    ): Collection<PsiElement> {
        StatisticService.getInstance().addActionUsage(StatisticActionId.GUTTER_BEAN_LIBRARY_USAGE)
        return findInjectionPoints(uClass, uMethod, libraryBeans)
    }

    private fun findInjectionPoints(
        uClass: UClass?, uMethod: UMethod?, libraryBeans: List<PsiBean>
    ): Collection<PsiElement> {
        val isArrayType = uMethod?.returnType is PsiArrayType
        val uElement = getUElement(uClass, uMethod)

        val targetClass = SpringSearchUtils.getBeanClass(uElement, isArrayType) ?: return emptyList()
        val targetClasses = targetClass.allSupers()
        val targetType = if (uElement is UMethod) uElement.returnType else null
        val project = targetClass.project

        val allAutowiredAnnotationsNames =
            JavaEeClasses.INJECT.allFqns + JavaEeClasses.RESOURCE.allFqns + SpringCoreClasses.AUTOWIRED

        val nativeSearchService = NativeSearchService.getInstance(project)
        val projectBeans = nativeSearchService.getProjectBeans()
        val allBeans = if (projectBeans.isNotEmpty()) libraryBeans + projectBeans
        else SpringSearchService.getInstance(project).getAllActiveBeans()

        val beanClasses = allBeans.mapTo(HashSet()) { it.psiClass }
        val owners = InjectionPointOwners.of(beanClasses.asSequence())
        val componentClasses = allBeans.asSequence()
            .filter { it.psiMember is PsiClass }
            .mapTo(HashSet()) { it.psiClass }

        val allFieldsWithAutowired = owners.asSequence()
            .mapNotNull { owner -> owner.toUElementOfType<UClass>()?.fields }
            .flatMap { field ->
                field.asSequence()
                    .filter { it.isAnnotatedBy(allAutowiredAnnotationsNames) }
                    .filter { it.isCandidate(targetType, targetClasses, targetClass) }
                    .mapNotNull { it.navigationElement.toUElement() as? UVariable }
            }.toSet()

        val allParametersWithAutowired = mutableSetOf<UVariable>()
        owners.forEach { owner ->
            val methods = owner.toUElementOfType<UClass>()?.methods ?: return@forEach
            val injectionConstructors =
                InjectionConstructors.of(owner) { it.isAnnotatedBy(allAutowiredAnnotationsNames) }
            allParametersWithAutowired.addAll(
                methods.asSequence()
                    .filter {
                        if (it.isConstructor) owner in beanClasses
                                && (owner in componentClasses || it.isAnnotatedBy(allAutowiredAnnotationsNames))
                                && it.javaPsi in injectionConstructors
                        else it.isAnnotatedBy(allAutowiredAnnotationsNames)
                                || it.isAnnotatedBy(SpringCoreClasses.BEAN)
                    }
                    .flatMap { it.parameterList.parameters.asSequence() }
                    .filter { it.isCandidate(targetType, targetClass, targetClasses) }
                    .map { it.navigationElement.toUElement() as? UVariable }
                    .filterNotNull().toSet())
        }

        return allFieldsWithAutowired + allParametersWithAutowired
    }

    private fun getUElement(uClass: UClass?, uMethod: UMethod?): UElement {
        return uClass ?: uMethod ?: throw RuntimeException("No uElement")
    }

    private fun getBeanDeclarations(uVariable: UVariable, libraryBeans: List<PsiBean>): Collection<PsiElement> {
        StatisticService.getInstance().addActionUsage(StatisticActionId.GUTTER_BEAN_LIBRARY_DECLARATION)
        val sourcePsi = uVariable.sourcePsi ?: return emptyList()
        val language = sourcePsi.language
        val beanPsiType = uVariable.type
        val beanName = uVariable.name ?: return emptyList()
        val qualifierAnnotation = (sourcePsi as? PsiModifierListOwner)?.getQualifierAnnotation()
        return NativeSearchService.getInstance(sourcePsi.project).findActiveBeanDeclarations(
            libraryBeans, beanName, language, beanPsiType, qualifierAnnotation
        )
    }

}
