/*
 * Copyright (c) 2024 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.providers

import com.explyt.plugin.PluginIds
import com.explyt.spring.core.*
import com.explyt.spring.core.SpringCoreClasses.MOCK_BEANS_ANNOTATIONS
import com.explyt.spring.core.service.InheritedAutowired
import com.explyt.spring.core.service.SpringBeanOwner
import com.explyt.spring.core.service.SpringSearchService
import com.explyt.spring.core.service.SpringSearchServiceFacade
import com.explyt.spring.core.service.SpringSearchUtils
import com.explyt.spring.core.statistic.StatisticActionId
import com.explyt.spring.core.statistic.StatisticService
import com.explyt.spring.core.util.InjectionConstructors
import com.explyt.spring.core.util.InjectionPointOwners
import com.explyt.spring.core.util.SpringCoreUtil
import com.explyt.spring.core.util.SpringCoreUtil.getArrayType
import com.explyt.spring.core.util.SpringCoreUtil.getQualifierAnnotation
import com.explyt.spring.core.util.SpringCoreUtil.isCandidate
import com.explyt.spring.core.util.SpringCoreUtil.isComponentCandidate
import com.explyt.util.ExplytAnnotationUtil.getMetaAnnotationMemberValues
import com.explyt.util.ExplytPsiUtil.allSupers
import com.explyt.util.ExplytPsiUtil.isAbstract
import com.explyt.util.ExplytPsiUtil.isAnnotatedBy
import com.explyt.util.ExplytPsiUtil.isFinal
import com.explyt.util.ExplytPsiUtil.isMetaAnnotatedBy
import com.explyt.util.ExplytPsiUtil.isPrivate
import com.intellij.codeInsight.AnnotationUtil
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerProvider
import com.intellij.codeInsight.navigation.NavigationGutterIconBuilder
import com.intellij.codeInsight.navigation.fileStatusAttributes
import com.intellij.codeInsight.navigation.impl.PsiTargetPresentationRenderer
import com.intellij.ide.util.ModuleRendererFactory
import com.intellij.ide.util.PlatformModuleRendererFactory
import com.intellij.navigation.ItemPresentation
import com.intellij.navigation.NavigationItem
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.util.Iconable
import com.intellij.openapi.util.NotNullLazyValue
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.VfsPresentationUtil
import com.intellij.platform.backend.presentation.TargetPresentation
import com.intellij.psi.*
import com.intellij.util.TextWithIcon
import org.jetbrains.kotlin.idea.base.psi.getLineNumber
import org.jetbrains.uast.*
import java.util.regex.Pattern

class SpringBeanLineMarkerProvider : RelatedItemLineMarkerProvider() {
    override fun collectSlowLineMarkers(
        elements: MutableList<out PsiElement>,
        result: MutableCollection<in LineMarkerInfo<*>>
    ) {
        if (PluginIds.SPRING_JB.isEnabledWithUltimate()) return
        val module = getModule(elements)
        if (module == null) {
            SpringBeanLineMarkerProviderNativeLibrary().collectSlowLineMarkers(elements, result)
        } else if (isExternalProjectExist(elements)) {
            SpringBeanLineMarkerProviderNative().collectSlowLineMarkers(elements, result)
        } else {
            super.collectSlowLineMarkers(elements, result)
        }
    }

    private fun isExternalProjectExist(elements: MutableList<out PsiElement>): Boolean {
        val project = elements.firstOrNull()?.project ?: return false
        return SpringSearchServiceFacade.isExternalProjectExist(project)
    }

    private fun getModule(elements: MutableList<out PsiElement>): Module? {
        return elements.firstOrNull()
            ?.let { ModuleUtilCore.findModuleForPsiElement(it) }
    }

    override fun collectNavigationMarkers(
        element: PsiElement,
        result: MutableCollection<in RelatedItemLineMarkerInfo<*>>
    ) {
        // Also reached directly by RelatedItemLineMarkerGotoAdapter (Navigate | Related Symbol), bypassing
        // collectSlowLineMarkers, so the JetBrains Spring suppression has to be repeated here.
        if (PluginIds.SPRING_JB.isEnabledWithUltimate()) return
        val processor = getLineMarkerElementProcessor(element) ?: return

        if (processor.isAbstractComponent()) {
            result.add(processor.createAbstractComponentMarker())
        } else if (processor.isComponentClassOrBeanMethod()) {
            val builder = NavigationGutterIconBuilder.create(
                getComponentIcon(processor),
                SpringCoreBundle.message("explyt.spring.gutter.group.bean")
            )
                .setAlignment(GutterIconRenderer.Alignment.LEFT)
                .setTargets(NotNullLazyValue.lazy { processor.findFieldsAndMethodsWithAutowired() })
                .setTooltipText(getTooltipMessage(processor))
                .setPopupTitle(SpringCoreBundle.message("explyt.spring.gutter.popup.title.choose.autowired.candidate"))
                .setEmptyPopupText(SpringCoreBundle.message("explyt.spring.gutter.notfound.title"))
                .setTargetRenderer { getTargetRender() }
            result.add(builder.createLineMarkerInfo(element))
        } else if (processor.isClassForBeanMethod()) {
            val builder = NavigationGutterIconBuilder.create(
                SpringIcons.SpringBeanDependencies,
                SpringCoreBundle.message("explyt.spring.gutter.group.bean")
            )
                .setAlignment(GutterIconRenderer.Alignment.LEFT)
                .setTargets(NotNullLazyValue.lazy { processor.findBeanDeclarations() })
                .setTooltipText(SpringCoreBundle.message("explyt.spring.gutter.tooltip.title.choose.bean.candidate"))
                .setPopupTitle(SpringCoreBundle.message("explyt.spring.gutter.popup.title.choose.bean.candidate"))
                .setEmptyPopupText(SpringCoreBundle.message("explyt.spring.gutter.notfound.title.choose.bean.candidate"))
            result.add(builder.createLineMarkerInfo(element))
        } else if (processor.isFieldOrAutowiredParameter()) {
            val builder = NavigationGutterIconBuilder.create(
                SpringIcons.SpringBeanDependencies,
                SpringCoreBundle.message("explyt.spring.gutter.group.bean")
            )
                .setAlignment(GutterIconRenderer.Alignment.LEFT)
                .setTargets(NotNullLazyValue.lazy { processor.getBeanDeclarations() })
                .setTooltipText(SpringCoreBundle.message("explyt.spring.gutter.tooltip.title.choose.bean.candidate"))
                .setPopupTitle(SpringCoreBundle.message("explyt.spring.gutter.popup.title.choose.bean.candidate"))
                .setEmptyPopupText(SpringCoreBundle.message("explyt.spring.gutter.notfound.title.choose.bean.candidate"))

            result.add(builder.createLineMarkerInfo(element))
        }
    }

    private fun getLineMarkerElementProcessor(element: PsiElement): LineMarkerElementProcessor? {
        val module = ModuleUtilCore.findModuleForPsiElement(element) ?: return null
        val uParent = getUParentForIdentifier(element) ?: return null
        if (uParent is UClass || uParent is UMethod || uParent is UField || uParent is UParameter) {
            return LineMarkerElementProcessor(element, module, uParent)
        }
        return null
    }

    private fun getTooltipMessage(processor: LineMarkerElementProcessor) =
        if (processor.inSpringContextClass == true)
            SpringCoreBundle.message("explyt.spring.gutter.tooltip.title.choose.autowired.candidate")
        else
            SpringCoreBundle.message("explyt.spring.gutter.tooltip.title.choose.autowired.candidate.innactive")

    private fun getComponentIcon(processor: LineMarkerElementProcessor) =
        if (processor.inSpringContextClass == true)
            SpringIcons.SpringBean else SpringIcons.springBeanInactive


    class LineMarkerElementProcessor(
        private val element: PsiElement,
        private val module: Module,
        private val uParent: UElement,
    ) {
        private val springSearchService = SpringSearchService.getInstance(module.project)

        var inSpringContextClass: Boolean? = null

        fun isAbstractComponent(): Boolean =
            uParent is UClass && AbstractComponentLineMarker.isAbstractComponent(uParent.javaPsi)

        fun createAbstractComponentMarker(): RelatedItemLineMarkerInfo<PsiElement> {
            val uClass = uParent as UClass
            val facade = SpringSearchServiceFacade.getInstance(module.project)
            return AbstractComponentLineMarker.create(
                element,
                uClass.javaPsi,
                facade.getAllActiveBeans(module),
                facade.getActiveGenericBeanFactoryMethods(module)
            ) {
                facade.findInjectionPoints(uClass, null, module)
            }
        }

        fun isComponentClassOrBeanMethod(): Boolean {
            var result = false
            if (uParent is UClass && SpringCoreUtil.isSpringBeanCandidateClass(uParent.javaPsi)) {
                result = isComponentCandidate(uParent.javaPsi) && !dependsOnIncorrectBean(uParent.javaPsi)
                if (!result && hasSpringInterfaces(uParent)) {
                    result = springSearchService.isInSpringContext(uParent, module)
                }
            }
            if (uParent is UMethod) {
                result = isBeanMethodExpression(uParent.javaPsi)
                        && !dependsOnIncorrectBean(uParent.javaPsi)
                        && !dependsOnIncorrectBean(uParent.javaPsi.containingClass)
            }
            if (result) {
                inSpringContextClass = springSearchService.isInSpringContext(uParent, module)
            }
            return result
        }

        private fun hasSpringInterfaces(uParent: UClass): Boolean {
            val interfaces = uParent.javaPsi.interfaces.takeIf { it.isNotEmpty() } ?: return false
            return interfaces.any { it.qualifiedName?.startsWith(SpringProperties.BASE_SPRING_PACKAGE) == true }
        }

        fun isClassForBeanMethod(): Boolean {
            if (uParent is UClass && SpringCoreUtil.isSpringBeanCandidateClass(uParent.javaPsi)) {
                val targetClass = SpringSearchUtils.getBeanClass(uParent) ?: return false
                val allBeans = springSearchService.searchAllBeanLight(module)
                return allBeans.any { it.psiClass == targetClass && it.psiClass != it.psiMember }
            }
            return false
        }

        private fun dependsOnIncorrectBean(member: PsiMember?): Boolean {
            val beanNames = springSearchService.getAllBeanByNamesLight(module)

            return member?.getMetaAnnotationMemberValues(SpringCoreClasses.DEPENDS_ON)
                ?.any {
                    !beanNames.contains(
                        AnnotationUtil.getStringAttributeValue(it)
                    )
                } ?: false
        }

        private fun isBeanMethodExpression(javaPsi: PsiMethod): Boolean {
            return javaPsi.isMetaAnnotatedBy(SpringCoreClasses.BEAN)
        }

        fun isFieldOrAutowiredParameter(): Boolean {
            if (uParent is UField) {
                val psiField = uParent.javaPsi as? PsiField ?: return false
                if (!springSearchService.isBeanCacheable(uParent.getContainingUClass())
                    && !isInheritedAutowiredField(psiField)
                    && !hasContextualAutowiredOwner(psiField)
                ) return false

                val isLombok = isLombokAnnotatedClassFieldExpression(psiField)
                if (isLombok && psiField.hasInitializer()) return false
                return (isAutowiredFieldExpression(psiField) || isLombok)
                        && !dependsOnIncorrectBean(psiField.containingClass)
            }

            if (uParent is UParameter) {
                val parameter = uParent.javaPsi as? PsiParameter
                val declaration = parameter?.let { contextualAutowiredDeclaration(it) } as? PsiMethod
                val owner = declaration?.containingClass
                if (parameter != null && declaration != null && owner != null && InheritedAutowired.hasManagedSubclass(module, owner)) {
                    return !owner.isMetaAnnotatedBy(SpringCoreClasses.CONFIGURATION_PROPERTIES)
                            && !parameter.isMetaAnnotatedBy(SpringCoreClasses.VALUE)
                            && !dependsOnIncorrectBean(owner)
                            && InheritedAutowired.isUsedByManagedSubclass(module, declaration)
                }
                if (!springSearchService.isBeanCacheable(uParent.getContainingUClass())) return false
                val uMethod = (uParent.uastParent as? UMethod)?.takeIf { filterMethod(it) } ?: return false
                val javaPsiClass = uMethod.getContainingUClass()?.javaPsi ?: return false
                if (javaPsiClass.isMetaAnnotatedBy(SpringCoreClasses.CONFIGURATION_PROPERTIES)) return false
                if ((uParent.javaPsi as? PsiModifierListOwner)?.isMetaAnnotatedBy(SpringCoreClasses.VALUE) == true) {
                    return false
                }
                val psiMethod = uMethod.javaPsi
                return ((uMethod.isConstructor && isComponent(uMethod))
                        || isAutowiredMethodExpression(psiMethod)
                        || isBeanMethodExpression(psiMethod)
                        ) && !dependsOnIncorrectBean(javaPsiClass)
            }
            return false
        }

        private fun isInheritedAutowiredField(field: PsiField): Boolean {
            val owner = field.containingClass ?: return false
            return !field.hasModifierProperty(PsiModifier.STATIC)
                    && field.isMetaAnnotatedBy(SpringCoreClasses.AUTOWIRED)
                    && !SpringSearchServiceFacade.isExternalProjectExist(module.project)
                    && SpringBeanOwner.isInActiveBeanTypeHierarchy(module, owner)
        }

        private fun hasContextualAutowiredOwner(variable: PsiVariable): Boolean {
            val declaration = contextualAutowiredDeclaration(variable) ?: return false
            val owner = declaration.containingClass ?: return false
            return InheritedAutowired.hasManagedSubclass(module, owner)
        }

        private fun contextualAutowiredDeclaration(variable: PsiVariable): PsiMember? {
            val declaration = InheritedAutowired.declaration(variable) ?: return null
            return declaration.takeIf {
                InheritedAutowired.usesOwnerTypeParameter(variable, it) &&
                        !SpringSearchServiceFacade.isExternalProjectExist(module.project)
            }
        }

        private fun filterMethod(it: UMethod): Boolean {
            if (it.isPrivate) return false
            if (it.isAbstract) return false
            if (it.isConstructor) return true
            return it.uAnnotations.isNotEmpty()
        }

        fun getBeanDeclarations(): Collection<PsiElement> {
            StatisticService.getInstance().addActionUsage(StatisticActionId.GUTTER_BEAN_DECLARATION)
            val uField = element.toUElement()?.getParentOfType(UVariable::class.java) ?: return emptyList()
            val variable = uField.javaPsi as? PsiVariable
            if (variable != null) {
                val declaration = contextualAutowiredDeclaration(variable)
                if (declaration != null) {
                    return InheritedAutowired.bindings(module, variable, declaration).asSequence()
                        .flatMap { it.candidates(variable) }
                        .map { it.psiMember }.distinct().toList()
                }
            }
            val beanPsiType = uField.type
            val beanName = uField.name ?: return emptyList()
            val qualifierAnnotation = uField.getQualifierAnnotation()

            val activeBean = SpringSearchServiceFacade.getInstance(module.project).findActiveBeanDeclarations(
                module, beanName, element.language, beanPsiType, qualifierAnnotation, element
            )
            if (activeBean.isNotEmpty()) {
                return activeBean
            }
            val arrayType = beanPsiType.getArrayType()
            if (arrayType != null) {
                val arrayBeans = getArrayBeans(arrayType)
                if (arrayBeans.isNotEmpty()) return arrayBeans
            }
            return emptyList()
        }

        private fun getArrayBeans(arrayPsiType: PsiArrayType): List<PsiMember> {
            return springSearchService.searchArrayComponentPsiClassesByBeanMethods(module).asSequence()
                .filter {
                    it.psiMember is PsiMethod && it.psiMember.returnType != null
                            && arrayPsiType.isAssignableFrom(it.psiMember.returnType!!)
                }
                .map { it.psiMember }.toList()
        }

        private fun findTargetType(): PsiType? {
            return if (uParent is UMethod) uParent.returnType else null
        }

        private fun isComponent(uMethod: UMethod): Boolean {
            val uClass = uMethod.getContainingUClass() ?: return false
            if (!SpringCoreUtil.isSpringBeanCandidateClass(uClass.javaPsi)) return false
            if (isComponentCandidate(uClass.javaPsi)) {
                return true
            }
            return springSearchService.isInSpringContext(uParent, module)
        }

        fun findFieldsAndMethodsWithAutowired(): Collection<PsiElement> {
            StatisticService.getInstance().addActionUsage(StatisticActionId.GUTTER_BEAN_USAGE)
            val isArrayType = uParent is UMethod && uParent.returnType is PsiArrayType
            val targetClass = SpringSearchUtils.getBeanClass(uParent, isArrayType) ?: return emptyList()
            val targetClasses = targetClass.allSupers()
            val targetType = findTargetType()

            val allAutowiredAnnotations = SpringSearchUtils.getAutowiredFieldAnnotations(module)
            val allAutowiredAnnotationsNames = allAutowiredAnnotations.mapNotNull { it.qualifiedName }

            val allBeans = springSearchService.getInjectionPointOwnerBeans(module)

            val beanClasses = allBeans.mapTo(HashSet()) { it.psiClass }
            val owners = InjectionPointOwners.of(beanClasses.asSequence())
            val componentClasses = springSearchService.getInjectionPointComponentBeans(module)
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

            val allByType = allFieldsWithAutowired + allParametersWithAutowired
            val filteredByName = allByType.filter {
                val beanName = it.name ?: return@filter true
                val beanPsiType = it.type

                val resolvedBeanTargets = SpringSearchServiceFacade.getInstance(module.project)
                    .findActiveBeanDeclarations(
                        module, beanName, it.language, beanPsiType, it.getQualifierAnnotation()
                    )
                return@filter uParent.javaPsi in resolvedBeanTargets
            }

            return filteredByName.ifEmpty {
                allByType
            }
        }

        fun findBeanDeclarations(): List<PsiElement> {
            if (uParent is UClass) {
                val targetClass = SpringSearchUtils.getBeanClass(uParent) ?: return emptyList()
                return springSearchService.getActiveBeansClasses(module).asSequence()
                    .filter { it.psiClass == targetClass && it.psiClass != it.psiMember }
                    .map { it.psiMember }
                    .toList()
            }
            return emptyList()
        }
    }

    fun getTargetRender(): PsiTargetPresentationRenderer<PsiElement> {
        return object : PsiTargetPresentationRenderer<PsiElement>() {

            override fun getPresentation(element: PsiElement): TargetPresentation {
                val project = element.project
                val file = element.containingFile?.virtualFile
                val itemPresentation = (element as? NavigationItem)?.presentation
                val presentableText: String = itemPresentation?.presentableText
                    ?: (element as? PsiNamedElement)?.name
                    ?: element.text
                    ?: run { element.toString() }

                val moduleTextWithIcon = getModuleTextWithIcon(element)
                val containerText = itemPresentation?.getContainerText() ?: getOptionContainerText(file, element)
                return TargetPresentation
                    .builder(presentableText)
                    .backgroundColor(file?.let { VfsPresentationUtil.getFileBackgroundColor(project, file) })
                    .icon(element.getIcon(Iconable.ICON_FLAG_VISIBILITY or Iconable.ICON_FLAG_READ_STATUS))
                    .containerText(containerText, file?.let { fileStatusAttributes(project, file) })
                    .locationText(moduleTextWithIcon?.text, moduleTextWithIcon?.icon)
                    .presentation()
            }
        }
    }

    private fun getOptionContainerText(file: VirtualFile?, element: PsiElement): String {
        val uElement = if (element is UElement) element else element.toUElement()
        val methodName = uElement?.getParentOfType<UMethod>()?.let { getElementPresentationName(it, file) }
        return methodName ?: (file?.name + ":" + element.getLineNumber())
    }

    private fun getElementPresentationName(it: UMethod, file: VirtualFile?): String {
        val className = it.javaPsi.containingClass?.name ?: file?.name
        return if (className == null) it.name else (className + "#" + it.name)
    }

    private fun ItemPresentation.getContainerText(): String? {
        val locationString = locationString ?: return null
        val matcher = CONTAINER_PATTERN.matcher(locationString)
        return if (matcher.matches()) matcher.group(2) else locationString
    }

    companion object {
        private val CONTAINER_PATTERN = Pattern.compile("(\\(in |\\()?([^)]*)(\\))?")

        fun getModuleTextWithIcon(value: Any?): TextWithIcon? {
            val factory = ModuleRendererFactory.findInstance(value)
            if (factory is PlatformModuleRendererFactory) {
                return null
            }
            return factory.getModuleTextWithIcon(value)
        }

        fun isLombokAnnotatedClassFieldExpression(psiField: PsiField): Boolean {
            return psiField.containingClass?.let {
                it.isMetaAnnotatedBy(LombokClasses.ALL_ARGS_CONSTRUCTOR)
                        || it.isMetaAnnotatedBy(LombokClasses.REQUIRED_ARGS_CONSTRUCTOR) && psiField.isFinal
            } == true
        }

        fun isAutowiredFieldExpression(javaPsi: PsiField): Boolean {
            return javaPsi.isMetaAnnotatedBy(SpringCoreClasses.AUTOWIRED)
                    || javaPsi.isAnnotatedBy(JavaEeClasses.INJECT.allFqns)
                    || javaPsi.isAnnotatedBy(JavaEeClasses.RESOURCE.allFqns)
                    || javaPsi.isAnnotatedBy(MOCK_BEANS_ANNOTATIONS)
        }

        fun isAutowiredMethodExpression(javaPsi: PsiMethod): Boolean {
            return javaPsi.isMetaAnnotatedBy(SpringCoreClasses.AUTOWIRED)
                    || javaPsi.isAnnotatedBy(JavaEeClasses.INJECT.allFqns)
                    || javaPsi.isAnnotatedBy(JavaEeClasses.RESOURCE.allFqns)
        }
    }
}
