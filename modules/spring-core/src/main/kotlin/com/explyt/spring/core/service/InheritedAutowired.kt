/*
 * Copyright (c) 2026 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.service

import com.explyt.spring.core.SpringCoreClasses
import com.explyt.spring.core.tracker.ModificationTrackerManager
import com.explyt.spring.core.util.SpringCoreUtil
import com.explyt.spring.core.util.SpringCoreUtil.getQualifierAnnotation
import com.explyt.util.ExplytPsiUtil.isMetaAnnotatedBy
import com.explyt.util.ExplytPsiUtil.isTestFiles
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.roots.ProjectRootModificationTracker
import com.intellij.psi.*
import com.intellij.psi.search.searches.ClassInheritorsSearch
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.MethodSignatureUtil
import com.intellij.psi.util.PsiUtil
import com.intellij.psi.util.TypeConversionUtil

internal object InheritedAutowired {
    data class Binding(val module: Module, val testSource: Boolean, val type: PsiType?) {
        fun candidates(variable: PsiVariable): List<PsiBean> =
            type?.let {
                SpringSearchServiceFacade.getInstance(module.project).findStaticInjectionCandidates(
                    module, testSource, variable.language, it, variable.getQualifierAnnotation()
                )
            }.orEmpty()
    }

    fun declaration(variable: PsiVariable): PsiMember? {
        val member = when (variable) {
            is PsiField -> variable
            is PsiParameter -> variable.declarationScope as? PsiMethod
            else -> null
        }
        return member?.takeIf(::isInjectionMember)
    }

    fun declaresInjectionMembers(owner: PsiClass): Boolean =
        (owner.fields.asSequence() + owner.methods.asSequence()).any(::isInjectionMember)

    private fun isInjectionMember(member: PsiMember): Boolean =
        (member !is PsiMethod || !member.isConstructor && !member.hasModifierProperty(PsiModifier.ABSTRACT))
                && !member.hasModifierProperty(PsiModifier.STATIC)
                && member.isMetaAnnotatedBy(SpringCoreClasses.AUTOWIRED)

    fun usesOwnerTypeParameter(variable: PsiVariable, declaration: PsiMember): Boolean {
        val owner = declaration.containingClass ?: return false
        return variable.type.typeParameters().any { it.owner == owner }
    }

    fun hasManagedSubclass(module: Module, owner: PsiClass): Boolean = contexts(module, owner).any()

    fun isUsedByManagedSubclass(module: Module, method: PsiMethod): Boolean {
        val owner = method.containingClass ?: return false
        return applicableContexts(module, owner, method).any()
    }

    fun bindings(module: Module, variable: PsiVariable, declaration: PsiMember): List<Binding> {
        val owner = declaration.containingClass ?: return emptyList()
        val declaredType = variable.type
        val parameters = declaredType.typeParameters().toList()
        return applicableContexts(module, owner, declaration).map { (contextModule, context) ->
            val resolved = if (parameters.isEmpty()) declaredType.takeIf(::isResolved)
            else if (parameters.any { it.owner != owner }) null
            else if (context.beanClass == owner) TypeConversionUtil.erasure(declaredType)?.takeIf(::isResolved)
            else {
                val substitutor = TypeConversionUtil.getSuperClassSubstitutor(owner, context.beanClass, context.substitutor)
                if (PsiUtil.isRawSubstitutor(owner, substitutor)) TypeConversionUtil.erasure(declaredType)?.takeIf(::isResolved)
                else if (parameters.any { substitutor.substitute(it) == null }) null
                else substitutor.substitute(declaredType)?.takeIf(::isResolved)
            }
            Binding(contextModule, context.testSource, resolved)
        }.distinct().toList()
    }

    private fun applicableContexts(module: Module, owner: PsiClass, declaration: PsiMember) =
        contexts(module, owner).filter { (_, context) ->
            ProgressManager.checkCanceled()
            declaration !is PsiMethod || context.beanClass.usesMethod(declaration)
        }

    private fun contexts(module: Module, owner: PsiClass): Sequence<Pair<Module, ConcreteBean>> {
        if (owner.hasModifierProperty(PsiModifier.FINAL)) return emptySequence()
        val subclassModules = subclassModules(owner)
        if (subclassModules.isEmpty()) return emptySequence()
        return consumingModules(module).asSequence()
            .filter { it in subclassModules && SpringCoreUtil.isSpringModule(it) }
            .flatMap { consumer ->
                ProgressManager.checkCanceled()
                concreteBeans(consumer)[owner].orEmpty().asSequence().map { consumer to it }
            }
    }

    private fun subclassModules(owner: PsiClass): Set<Module> =
        CachedValuesManager.getCachedValue(owner) {
            val ownerModule = ModuleUtilCore.findModuleForPsiElement(owner)
            val modules = ownerModule?.let { scopeModule ->
                val scope = scopeModule.moduleWithDependentsScope.uniteWith(scopeModule.moduleTestsWithDependentsScope)
                (sequenceOf(owner) + ClassInheritorsSearch.search(owner, scope, true).asSequence())
                    .filter { !it.isInterface && !it.hasModifierProperty(PsiModifier.ABSTRACT) }
                    .mapNotNullTo(HashSet()) { ModuleUtilCore.findModuleForPsiElement(it) }
                    .flatMapTo(HashSet()) { ModuleUtilCore.getAllDependentModules(it) + it }
            }.orEmpty()
            CachedValueProvider.Result(
                modules,
                ModificationTrackerManager.getInstance(owner.project).getUastModelAndLibraryTracker(),
                ProjectRootModificationTracker.getInstance(owner.project),
            )
        }

    private fun consumingModules(module: Module): Set<Module> =
        CachedValuesManager.getManager(module.project).getCachedValue(module) {
            CachedValueProvider.Result(
                ModuleUtilCore.getAllDependentModules(module).toSet() + module,
                ProjectRootModificationTracker.getInstance(module.project),
            )
        }

    private fun concreteBeans(module: Module): Map<PsiClass, Set<ConcreteBean>> =
        CachedValuesManager.getManager(module.project).getCachedValue(module) {
            val tracker = ModificationTrackerManager.getInstance(module.project)
            CachedValueProvider.Result(
                collectConcreteBeans(module), tracker.getUastModelAndLibraryTracker(),
                ProjectRootModificationTracker.getInstance(module.project),
            )
        }

    private fun collectConcreteBeans(module: Module): Map<PsiClass, Set<ConcreteBean>> {
        val service = SpringSearchService.getInstance(module.project)
        val production = service.getActiveBeansClasses(module)
        val tests = service.getActiveBeansClassesWithTests(module)
        val owners = HashMap<PsiClass, MutableSet<ConcreteBean>>()
        for (bean in production + tests) {
            ProgressManager.checkCanceled()
            if (!bean.psiMember.isValid) continue
            val factoryType = (bean.factoryMethod?.returnType as? PsiClassType)?.resolveGenerics()
            val beanClass = factoryType?.element ?: bean.psiClass
            if (!beanClass.isValid || beanClass is PsiTypeParameter || beanClass.isInterface ||
                beanClass.hasModifierProperty(PsiModifier.ABSTRACT)
            ) continue
            val concrete = ConcreteBean(beanClass, factoryType?.substitutor ?: PsiSubstitutor.EMPTY,
                bean !in production || isTestFiles(bean.psiMember) || isTestFiles(beanClass))
            owners.getOrPut(beanClass, ::LinkedHashSet).add(concrete)
            val visited = hashSetOf(beanClass)
            var parent = beanClass.superClass
            while (parent != null && parent.qualifiedName != CommonClassNames.JAVA_LANG_OBJECT && visited.add(parent)) {
                ProgressManager.checkCanceled()
                owners.getOrPut(parent, ::LinkedHashSet).add(concrete)
                parent = parent.superClass
            }
        }
        return owners
    }

    private fun PsiClass.usesMethod(method: PsiMethod): Boolean =
        method.hasModifierProperty(PsiModifier.PRIVATE) || findMethodsByName(method.name, true)
            .none { it != method && MethodSignatureUtil.isSuperMethod(method, it) }

    private fun PsiType.typeParameters(): Sequence<PsiTypeParameter> = when (this) {
        is PsiClassType -> sequenceOf(resolve()).filterIsInstance<PsiTypeParameter>() +
            parameters.asSequence().flatMap { it.typeParameters() }
        is PsiArrayType -> componentType.typeParameters()
        is PsiWildcardType -> bound?.typeParameters().orEmpty()
        else -> emptySequence()
    }

    private fun isResolved(type: PsiType): Boolean = when (type) {
        is PsiClassType -> type.resolve()?.let { it !is PsiTypeParameter } == true && type.parameters.all(::isResolved)
        is PsiArrayType -> isResolved(type.componentType)
        is PsiWildcardType -> type.bound?.let(::isResolved) != false
        else -> true
    }

    private data class ConcreteBean(val beanClass: PsiClass, val substitutor: PsiSubstitutor, val testSource: Boolean)
}
