/*
 * Copyright (c) 2024 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.inspections

import com.explyt.inspection.SpringBaseUastLocalInspectionTool
import com.explyt.spring.core.JavaEeClasses
import com.explyt.spring.core.SpringCoreBundle
import com.explyt.spring.core.SpringCoreClasses
import com.explyt.spring.core.inspections.quickfix.AddQualifierQuickFix
import com.explyt.spring.core.service.InheritedAutowired
import com.explyt.spring.core.service.PsiBean
import com.explyt.spring.core.service.SpringBeanOwner
import com.explyt.spring.core.service.SpringSearchService
import com.explyt.spring.core.service.SpringSearchServiceFacade
import com.explyt.spring.core.util.SpringCoreUtil
import com.explyt.spring.core.util.SpringCoreUtil.getArrayType
import com.explyt.spring.core.util.SpringCoreUtil.getQualifierAnnotation
import com.explyt.spring.core.util.SpringCoreUtil.resolveBeanName
import com.explyt.spring.core.util.SpringCoreUtil.resolveBeanPsiClass
import com.explyt.spring.core.util.SpringCoreUtil.targetClass
import com.explyt.util.ExplytPsiUtil
import com.explyt.util.ExplytPsiUtil.getMetaAnnotation
import com.explyt.util.ExplytPsiUtil.isMetaAnnotatedBy
import com.explyt.util.ExplytPsiUtil.isOptional
import com.explyt.util.ExplytPsiUtil.resolvedPsiClass
import com.explyt.util.ExplytPsiUtil.returnPsiType
import com.explyt.util.ExplytPsiUtil.toSourcePsi
import com.intellij.codeInsight.AnnotationUtil
import com.intellij.codeInspection.InspectionManager
import com.intellij.codeInspection.ProblemDescriptor
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.psi.*
import com.intellij.psi.util.MethodSignatureUtil
import com.intellij.util.applyIf
import org.jetbrains.uast.UClass
import org.jetbrains.uast.UField


class SpringBeanIncorrectAutowiringInspection : SpringBaseUastLocalInspectionTool() {

    override fun checkField(
        uField: UField,
        manager: InspectionManager,
        isOnTheFly: Boolean
    ): Array<out ProblemDescriptor> {
        if (SpringCoreUtil.isExplytDebug(manager.project)) return ProblemDescriptor.EMPTY_ARRAY

        val field = uField.javaPsi as? PsiField ?: return ProblemDescriptor.EMPTY_ARRAY
        val module = ModuleUtilCore.findModuleForPsiElement(field) ?: return ProblemDescriptor.EMPTY_ARRAY
        if (!field.isMetaAnnotatedBy(SpringCoreClasses.AUTOWIRED)) return ProblemDescriptor.EMPTY_ARRAY

        val arrayType = uField.returnPsiType?.getArrayType()
        if (arrayType != null) {
            val isArrayBeanExist = SpringSearchServiceFacade.getInstance(manager.project)
                .searchArrayComponentPsiClassesByBeanMethods(module).asSequence()
                .mapNotNull { it.factoryMethod?.returnType }
                .any { arrayType.isAssignableFrom(it) }
            if (isArrayBeanExist) return emptyArray()
        }

        val psiClass = field.containingClass ?: return emptyArray()
        val managed = isBeanExist(module, psiClass)
        val declaration = if (SpringSearchServiceFacade.isExternalProjectExist(module.project)) null
        else InheritedAutowired.declaration(field)
        if (declaration != null && (!managed || InheritedAutowired.usesOwnerTypeParameter(field, declaration))) {
            getInheritedProblem(field, declaration, manager, isOnTheFly, module)?.let { return it }
        }
        return if (managed) getProblemAutowired(module, field, manager, isOnTheFly) else ProblemDescriptor.EMPTY_ARRAY
    }

    override fun checkClass(
        uClass: UClass,
        manager: InspectionManager,
        isOnTheFly: Boolean
    ): Array<out ProblemDescriptor> {
        if (SpringCoreUtil.isExplytDebug(manager.project)) return ProblemDescriptor.EMPTY_ARRAY

        val aClass = uClass.javaPsi
        val module = ModuleUtilCore.findModuleForPsiElement(aClass) ?: return ProblemDescriptor.EMPTY_ARRAY
        val staticModel = !SpringSearchServiceFacade.isExternalProjectExist(module.project)
        if (!SpringCoreUtil.isSpringBeanCandidateClass(aClass)) {
            return if (staticModel && canInspectPrivateGenericBase(aClass)) {
                checkPrivateGenericBase(aClass, module, manager, isOnTheFly)
            } else ProblemDescriptor.EMPTY_ARRAY
        }

        if (isBeanExist(module, aClass)) return checkManagedClass(aClass, module, staticModel, manager, isOnTheFly)
        val managedBySubclass = staticModel &&
                InheritedAutowired.declaresInjectionMembers(aClass) && InheritedAutowired.hasManagedSubclass(module, aClass)
        if (!managedBySubclass) return getProblemByClassWithoutComponent(aClass, manager, isOnTheFly)
        return getProblemByClassWithoutComponent(aClass, manager, isOnTheFly) { it is PsiMethod && it.isConstructor } +
                checkClassManagedBySubclass(aClass, manager, isOnTheFly)
    }

    private fun checkManagedClass(
        aClass: PsiClass,
        module: Module,
        staticModel: Boolean,
        manager: InspectionManager,
        isOnTheFly: Boolean,
    ): Array<ProblemDescriptor> {
        var problems = getProblemConstructors(aClass, module, manager, isOnTheFly)
        for ((method, descriptorElement) in getAutowiredMethodsToInspect(aClass)) {
            val params = method.parameterList.parameters
            for (parameter in params) {
                val declaration = if (staticModel) InheritedAutowired.declaration(parameter) else null
                if (declaration != null && InheritedAutowired.usesOwnerTypeParameter(parameter, declaration)) {
                    if (method.containingClass != aClass && isSourceDeclaration(method)) continue
                    if (method.containingClass == aClass) {
                        getInheritedProblem(parameter, declaration, manager, isOnTheFly, module)?.let { problems += it; continue }
                    }
                }
                problems += getProblemAutowired(module, parameter, manager, isOnTheFly, descriptorElement)
            }
            problems += getProblemByMethodWithoutParams(method, params, manager, isOnTheFly, descriptorElement)
        }
        return problems
    }

    private fun checkClassManagedBySubclass(
        aClass: PsiClass,
        manager: InspectionManager,
        isOnTheFly: Boolean,
    ): Array<ProblemDescriptor> {
        var problems = emptyArray<ProblemDescriptor>()
        for ((method, descriptorElement) in getAutowiredMethodsToInspect(aClass)) {
            if (method.containingClass != aClass || method.isConstructor) continue
            val params = method.parameterList.parameters
            for (parameter in params) {
                val declaration = InheritedAutowired.declaration(parameter) ?: continue
                problems += getInheritedProblem(parameter, declaration, manager, isOnTheFly).orEmpty()
            }
            problems += getProblemByMethodWithoutParams(method, params, manager, isOnTheFly, descriptorElement)
        }
        return problems
    }



    private fun canInspectPrivateGenericBase(owner: PsiClass): Boolean =
        owner.isValid && owner.hasModifierProperty(PsiModifier.PRIVATE) &&
                owner.qualifiedName != null && owner.typeParameters.isNotEmpty()

    private fun checkPrivateGenericBase(
        owner: PsiClass,
        module: Module,
        manager: InspectionManager,
        isOnTheFly: Boolean,
    ): Array<ProblemDescriptor> = owner.methods.asSequence()
        .flatMap { it.parameterList.parameters.asSequence() }
        .flatMap { parameter ->
            val declaration = InheritedAutowired.declaration(parameter)
            if (declaration == null || !InheritedAutowired.usesOwnerTypeParameter(parameter, declaration)) emptySequence()
            else getInheritedProblem(parameter, declaration, manager, isOnTheFly, module).orEmpty().asSequence()
        }.toList().toTypedArray()

    private fun isSourceDeclaration(method: PsiMethod): Boolean {
        val owner = method.containingClass ?: return false
        if (!SpringCoreUtil.isSpringBeanCandidateClass(owner) && !canInspectPrivateGenericBase(owner)) return false
        if (ModuleUtilCore.findModuleForPsiElement(owner) == null) return false
        val file = method.navigationElement.containingFile?.virtualFile ?: return false
        return ProjectFileIndex.getInstance(method.project).isInSourceContent(file)
    }

    private fun getInheritedProblem(
        variable: PsiVariable,
        declaration: PsiMember,
        manager: InspectionManager,
        isOnTheFly: Boolean,
        module: Module? = ModuleUtilCore.findModuleForPsiElement(variable),
    ): Array<ProblemDescriptor>? {
        val bindings = module?.let { InheritedAutowired.bindings(it, variable, declaration) }.orEmpty()
        if (bindings.isEmpty()) return null
        val relevant = if (ExplytPsiUtil.isTestFiles(variable)) bindings else bindings.filterNot { it.testSource }
        if (relevant.isEmpty() || declaration.isAutowiredByRequiredTrue() == false) return emptyArray()
        if (relevant.any { it.type == null || it.type.isOptional || it.candidates(variable).isNotEmpty() }) return emptyArray()
        val anchor = getIdentifyingElement(variable) ?: return emptyArray()
        val types = relevant.mapNotNull { it.type?.presentableText }.toSortedSet()
        val key = if (types.size > 1) "explyt.spring.inspection.bean.autowired.types.none"
        else "explyt.spring.inspection.bean.autowired.type.none"
        return arrayOf(manager.createProblemDescriptor(
            anchor, SpringCoreBundle.message(key, types.joinToString("', '")),
            isOnTheFly, emptyArray(), ProblemHighlightType.GENERIC_ERROR,
        ))
    }

    private fun getAutowiredMethodsToInspect(aClass: PsiClass): List<AutowiredMethodToInspect> {
        val currentClassProblemElement = getIdentifyingElement(aClass) ?: return aClass.methods
            .filter { it.isInjectOrAutowiredByRequiredTrue() }
            .map { AutowiredMethodToInspect(it, null) }
        val processedSignatures = MethodSignatureUtil.createErasedMethodSignatureSet()
        val result = mutableListOf<AutowiredMethodToInspect>()
        // A malformed or transiently inconsistent PSI hierarchy may be cyclic: stop as soon as a class repeats.
        val visitedClasses = mutableSetOf<PsiClass>()
        var currentClass: PsiClass? = aClass

        while (currentClass != null && visitedClasses.add(currentClass)) {
            ProgressManager.checkCanceled()
            currentClass.methods.forEach { method ->
                if (!method.isInjectOrAutowiredByRequiredTrue()) return@forEach

                val signature = method.getSignature(PsiSubstitutor.EMPTY)
                if (!processedSignatures.add(signature)) return@forEach

                val descriptorElement = if (currentClass == aClass) null else currentClassProblemElement
                result += AutowiredMethodToInspect(method, descriptorElement)
            }
            currentClass = currentClass.superClass
        }

        return result
    }

    private data class AutowiredMethodToInspect(
        val method: PsiMethod,
        val descriptorElement: PsiElement?
    )

    private fun getProblemConstructors(
        aClass: PsiClass,
        module: Module,
        manager: InspectionManager,
        isOnTheFly: Boolean
    ): Array<ProblemDescriptor> {
        var problems = emptyArray<ProblemDescriptor>()

        val uniqueConstructors = aClass.constructors.distinctBy { it.text }

        if (uniqueConstructors.size > 1) {
            if (isConfigPropertyWithEmptyConstructor(aClass, uniqueConstructors)) return problems

            val psiBean = SpringSearchServiceFacade.getInstance(aClass.project).getAllActiveBeans(module)
                .find { it.psiClass.qualifiedName == aClass.qualifiedName }
            if (psiBean != null && psiBean.psiClass != psiBean.psiMember) {
                return emptyArray()
            }

            val autowiredConstructors = uniqueConstructors
                .filter { it.isMetaAnnotatedBy(SpringCoreClasses.AUTOWIRED) || it.isMetaAnnotatedBy(JavaEeClasses.INJECT.allFqns) }

            if (autowiredConstructors.isEmpty() && uniqueConstructors.isNotEmpty()) {

                if (aClass.nameIdentifier != null) {
                    val psiElement = getIdentifyingElement(aClass)?.navigationElement ?: return problems
                    problems += manager.createProblemDescriptor(
                        psiElement,
                        SpringCoreBundle.message("explyt.spring.inspection.constructor.without.autowiring"),
                        isOnTheFly,
                        emptyArray(),
                        ProblemHighlightType.GENERIC_ERROR
                    )
                }
            } else if (autowiredConstructors.size > 1) {
                autowiredConstructors
                    .mapNotNull { getIdentifyingElement(it)?.navigationElement }
                    .forEach {
                        problems += manager.createProblemDescriptor(
                            it,
                            SpringCoreBundle.message("explyt.spring.inspection.constructor.multiple.autowiring"),
                            isOnTheFly,
                            emptyArray(),
                            ProblemHighlightType.GENERIC_ERROR
                        )
                    }
            }
        }
        return problems
    }

    private fun isConfigPropertyWithEmptyConstructor(aClass: PsiClass, uniqueConstructors: List<PsiMethod>): Boolean {
        return aClass.isMetaAnnotatedBy(SpringCoreClasses.CONFIGURATION_PROPERTIES)
                && uniqueConstructors.any { it.parameterList.isEmpty }
    }

    private fun PsiType.isMultipleBean(module: Module): Boolean {
        return SpringSearchService.getInstance(module.project).run { isMultipleBean(module) }
    }

    private fun getProblemAutowired(
        module: Module,
        element: PsiJvmModifiersOwner,
        manager: InspectionManager,
        isOnTheFly: Boolean,
        descriptorElement: PsiElement? = null
    ): Array<ProblemDescriptor> {
        if (element !is PsiVariable) return ProblemDescriptor.EMPTY_ARRAY

        val psiType = element.type
        val nameClass =
            (psiType.resolveBeanPsiClass ?: psiType.resolvedPsiClass)?.name ?: return ProblemDescriptor.EMPTY_ARRAY
        val originalProblemElement = getIdentifyingElement(element) ?: return ProblemDescriptor.EMPTY_ARRAY
        val problemElement = descriptorElement ?: originalProblemElement

        val springSearchService = SpringSearchServiceFacade.getInstance(module.project)
        val beanCandidates = springSearchService.findActiveBeans(
            module, element.name ?: "", element.language, psiType, element.getQualifierAnnotation(), element
        )
        val beanDeclarations = beanCandidates.map { it.psiMember }

        if (psiType.isOptional || element.isAutowiredByRequiredTrue() == false) {
            if (beanDeclarations.size > 1) {
                val actualPsiType = psiType.applyIf(psiType.isOptional) {
                    (psiType as PsiClassType).parameters.firstOrNull() ?: PsiTypes.nullType()
                }
                if (!actualPsiType.isMultipleBean(module)) {
                    return arrayOf(
                        manager.createProblemDescriptor(
                            problemElement,
                            getWarningMessageInheritor(
                                module, beanCandidates,
                                SpringCoreBundle.message(
                                    "explyt.spring.inspection.bean.autowired.optional.too-many",
                                    nameClass
                                )
                            ),
                            isOnTheFly,
                            emptyArray(),
                            ProblemHighlightType.WARNING
                        )
                    )
                }
            }
            return ProblemDescriptor.EMPTY_ARRAY
        }

        if (beanDeclarations.isEmpty()) {
            return arrayOf(
                manager.createProblemDescriptor(
                    problemElement,
                    getMessageTypeNone(psiType, nameClass),
                    isOnTheFly, emptyArray(), ProblemHighlightType.GENERIC_ERROR
                )
            )
        }

        if (beanDeclarations.size == 1
            || beanDeclarations.count { it.isMetaAnnotatedBy(SpringCoreClasses.PRIMARY) } == 1
        ) {
            return ProblemDescriptor.EMPTY_ARRAY
        }

        if (SpringCoreClasses.QUALIFIERS.any { element.isMetaAnnotatedBy(it) }) {
            return getProblemQualifier(module, element, manager, isOnTheFly, descriptorElement)
        }
        var problems = emptyArray<ProblemDescriptor>()
        if (beanDeclarations.isEmpty() || !psiType.isMultipleBean(module)) {
            if (!ExplytPsiUtil.isTestFiles(element)) {
                val message = getWarningMessageInheritor(
                    module, beanCandidates,
                    SpringCoreBundle.message("explyt.spring.inspection.bean.autowired.too-many", nameClass)
                )
                problems += if (descriptorElement == null) {
                    manager.createProblemDescriptor(
                        problemElement,
                        message,
                        AddQualifierQuickFix(SpringCoreClasses.QUALIFIER, originalProblemElement),
                        ProblemHighlightType.GENERIC_ERROR, isOnTheFly
                    )
                } else {
                    manager.createProblemDescriptor(
                        problemElement,
                        message,
                        isOnTheFly,
                        emptyArray(),
                        ProblemHighlightType.GENERIC_ERROR
                    )
                }
            }
        }

        return problems
    }

    private fun getProblemQualifier(
        module: Module,
        element: PsiVariable,
        manager: InspectionManager,
        isOnTheFly: Boolean,
        descriptorElement: PsiElement? = null
    ): Array<ProblemDescriptor> {
        if (element.isAutowiredByRequiredTrue() == false) return ProblemDescriptor.EMPTY_ARRAY
        if (element.type.resolvedPsiClass == null) return ProblemDescriptor.EMPTY_ARRAY

        val qualifier = element.getQualifierAnnotation() ?: return ProblemDescriptor.EMPTY_ARRAY
        val beanDeclarations = SpringSearchServiceFacade.getInstance(module.project)
            .findActiveBeanDeclarations(module, element.name ?: "", element.language, element.type, qualifier, element)

        if (beanDeclarations.isNotEmpty()) {
            return ProblemDescriptor.EMPTY_ARRAY
        }


        return arrayOf(
            manager.createProblemDescriptor(
                descriptorElement ?: qualifier,
                SpringCoreBundle.message(
                    "explyt.spring.inspection.bean.class.unknown.qualifier.bean",
                    qualifier.text
                ),
                isOnTheFly,
                emptyArray(),
                ProblemHighlightType.GENERIC_ERROR
            )
        )

    }

    private fun isBeanExist(module: Module, psiClass: PsiClass): Boolean {
        if (!psiClass.isValid) return false
        if (SpringCoreUtil.isComponentCandidate(psiClass)) return true
        return SpringBeanOwner.isProcessedBySpring(module, psiClass)
    }

    private fun getProblemByMethodWithoutParams(
        method: PsiMethod,
        params: Array<out PsiParameter>,
        manager: InspectionManager,
        isOnTheFly: Boolean,
        descriptorElement: PsiElement? = null
    ): Array<ProblemDescriptor> {
        var problems = emptyArray<ProblemDescriptor>()
        val identifier = descriptorElement ?: getIdentifyingElement(method)
        if (method.isAutowiredByRequiredTrue() == true && params.isEmpty() && identifier != null) {
            problems += manager.createProblemDescriptor(
                identifier,
                SpringCoreBundle.message("explyt.spring.inspection.method.without.autowiring"),
                isOnTheFly,
                emptyArray(),
                ProblemHighlightType.GENERIC_ERROR
            )
        }
        return problems
    }

    private fun getProblemByClassWithoutComponent(
        aClass: PsiClass,
        manager: InspectionManager,
        isOnTheFly: Boolean,
        reported: (PsiMember) -> Boolean = { true },
    ): Array<ProblemDescriptor> {
        var problems = emptyArray<ProblemDescriptor>()

        val fields = aClass.fields
            .filter { reported(it) && it.isInjectOrAutowiredByRequiredTrue() }
            .map { it as PsiNameIdentifierOwner }.toSet()
        val methods = aClass.methods
            .filter { reported(it) && it.isInjectOrAutowiredByRequiredTrue() }
            .map { it as PsiNameIdentifierOwner }.toSet()
        val elements = fields + methods

        if (elements.isNotEmpty() && (aClass.nameIdentifier != null)) {
            elements.map {
                val identifier = getIdentifyingElement(it) ?: return@map
                problems += manager.createProblemDescriptor(
                    identifier,
                    SpringCoreBundle.message("explyt.spring.inspection.class.without.component"),
                    isOnTheFly,
                    emptyArray(),
                    ProblemHighlightType.GENERIC_ERROR
                )
            }
        }
        return problems
    }

    private fun getWarningMessageInheritor(
        module: Module,
        beanCandidates: List<PsiBean>,
        errorText: String
    ): String {
        val beansByMember = beanCandidates.groupBy { it.psiMember }
        val message = StringBuilder()
        message.append("<html><table><tr><td>")
        message.append(errorText)
        message.append("</td></tr><tr><td><table><tr><td valign='top'> Beans: </td><td>")
        beanCandidates.map { bean ->
            val member = bean.psiMember
            val names = if (beansByMember.getValue(member).size > 1) setOf(bean.name) else member.resolveBeanName(module)
            "$names {@link ${member.targetClass?.name}${(member as? PsiMethod)?.name?.let { "#$it" } ?: ""}}"
        }.sorted().joinTo(message, " <br>")
        message.append("</td></tr></table></td></tr></table></html>")
        return message.toString()
    }

    private fun checkBeans(beanDeclarations: List<PsiMember>): Boolean {
        when {
            beanDeclarations.size == 1 -> return true
            beanDeclarations.count { it.isMetaAnnotatedBy(SpringCoreClasses.PRIMARY) } == 1 -> return true
        }
        return false
    }

    private fun PsiModifierListOwner.isInjectOrAutowiredByRequiredTrue(): Boolean {
        if (isAutowiredByRequiredTrue() == true) {
            return true
        }
        if (isMetaAnnotatedBy(SpringCoreClasses.LOAD_BALANCED)) {
            return false
        }
        return isMetaAnnotatedBy(SpringCoreClasses.QUALIFIERS) || isMetaAnnotatedBy(SpringCoreClasses.BOOTSTRAP_WITH)
    }

    private fun PsiModifierListOwner.isAutowiredByRequiredTrue(): Boolean? {
        if (isMetaAnnotatedBy(SpringCoreClasses.AUTOWIRED)) {
            return getMetaAnnotation(SpringCoreClasses.AUTOWIRED)?.let {
                AnnotationUtil.getBooleanAttributeValue(it, "required")
            }
        }
        return null
    }

    private fun getMessageTypeNone(psiType: PsiType, className: String): String {
        if (psiType.presentableText != className) {
            return SpringCoreBundle.message(
                "explyt.spring.inspection.bean.autowired.type.none.or",
                className,
                psiType.presentableText
            )
        }
        return SpringCoreBundle.message("explyt.spring.inspection.bean.autowired.type.none", psiType.presentableText)
    }

    private fun getIdentifyingElement(namedElement: PsiNameIdentifierOwner): PsiElement? {
        return (namedElement.toSourcePsi() as? PsiNameIdentifierOwner)?.identifyingElement
    }

}