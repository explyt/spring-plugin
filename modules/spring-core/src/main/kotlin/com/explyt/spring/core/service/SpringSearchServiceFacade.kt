/*
 * Copyright (c) 2024 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.service

import com.explyt.spring.core.SpringCoreClasses
import com.explyt.spring.core.service.NativeSearchService.Companion.getLoadedProjects
import com.explyt.spring.core.service.NativeSearchService.Companion.isActiveDiPredicate
import com.explyt.spring.core.service.beans.BeanSnapshotService
import com.explyt.spring.core.service.beans.BeanSourcePreference
import com.explyt.spring.core.service.beans.ScopedBeanSnapshot
import com.explyt.spring.core.statistic.StatisticActionId
import com.explyt.spring.core.statistic.StatisticService
import com.explyt.spring.core.tracker.ModificationTrackerManager
import com.explyt.spring.core.util.InjectionConstructors
import com.explyt.spring.core.util.InjectionPointOwners
import com.explyt.spring.core.util.SpringCoreUtil
import com.explyt.spring.core.util.SpringCoreUtil.getQualifierAnnotation
import com.explyt.spring.core.util.SpringCoreUtil.hasComponentAnnotation
import com.explyt.spring.core.util.SpringCoreUtil.isCandidate
import com.explyt.util.ExplytPsiUtil
import com.explyt.util.ExplytPsiUtil.allSupers
import com.explyt.util.ExplytPsiUtil.isAnnotatedBy
import com.explyt.util.ExplytPsiUtil.resolvedPsiClass
import com.intellij.lang.Language
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.roots.TestSourcesFilter
import com.intellij.psi.*
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import org.jetbrains.uast.*

@Service(Service.Level.PROJECT)
class SpringSearchServiceFacade(private val project: Project) {
    private val springSearchService = SpringSearchService.getInstance(project)
    private val nativeSearchService = NativeSearchService.getInstance(project)

    fun getAllBeansClassesConsideringContext(project: Project): SpringSearchService.FoundBeans {
        return springSearchService.getAllBeansClassesConsideringContext(project)
    }

    /**
     * The beans of one explicitly chosen model, for callers that must not depend on the selected editor.
     *
     * Separate from [getAllActiveBeans] on purpose: that one answers the editor-driven question "what is in
     * context here", and its native branch merges every loaded root. A query that names its application needs the
     * opposite guarantee - one root, chosen before any bean is read - so it gets its own entry point rather than a
     * changed meaning for the existing callers.
     *
     * Must run under a read action.
     */
    fun getBeanSnapshot(
        application: PsiClass,
        source: BeanSourcePreference = BeanSourcePreference.AUTO,
        contextId: String? = null,
        injectionFile: PsiFile? = null
    ): ScopedBeanSnapshot = BeanSnapshotService(project).read(application, source, contextId, injectionFile)

    fun getAllActiveBeans(module: Module, isNative: Boolean = false): Set<PsiBean> {
        return if (isNative || isExternalProjectExist(project)) {
            nativeSearchService.getAllActiveBeans()
        } else {
            // The source path caches beans too, so it can hand out a bean whose PSI was invalidated by an edit just
            // like the native path can. Filter it here as well: callers dereference `psiClass` without a guard.
            nativeSearchService.filterValidBeans(springSearchService.getActiveBeansClasses(module))
        }
    }

    fun getInjectionPointOwnerBeans(module: Module, isNative: Boolean = false): Set<PsiBean> {
        return if (isNative || isExternalProjectExist(project)) {
            nativeSearchService.getAllActiveBeans()
        } else {
            nativeSearchService.filterValidBeans(springSearchService.getInjectionPointOwnerBeans(module))
        }
    }

    fun getAllActiveBeansLight(module: Module): Set<PsiClass> {
        return if (isExternalProjectExist(project)) {
            nativeSearchService.getAllBeanClasses()
        } else {
            springSearchService.getAllActiveBeansLight(module)
        }
    }

    fun searchLibraryBeans(module: Module?): List<PsiBean> {
        return if (module == null || isExternalProjectExist(project)) {
            nativeSearchService.getAllProjectNodesLibraryBeans()
        } else {
            springSearchService.searchLibraryBeans(module)
        }
    }

    fun getComponentBeanFactoryMethods(module: Module): Map<PsiMethod, PsiMethod> {
        return if (isExternalProjectExist(project)) {
            nativeSearchService.getBeanPsiMethods().associateWith { it }
        } else {
            springSearchService.getComponentBeanFactoryMethods(module)
        }
    }

    fun getActiveGenericBeanFactoryMethods(module: Module): Map<PsiMethod, PsiMethod> {
        return if (isExternalProjectExist(project)) {
            nativeSearchService.getBeanPsiMethods()
                .filter { it.returnType?.resolvedPsiClass is PsiTypeParameter }
                .associateWith { it }
        } else {
            springSearchService.getActiveGenericBeanFactoryMethods(module)
        }
    }

    fun searchArrayComponentPsiClassesByBeanMethods(module: Module): Set<PsiBean> {
        return if (isExternalProjectExist(project)) {
            nativeSearchService.searchArrayPsiClassesByBeanMethods()
        } else {
            springSearchService.searchArrayComponentPsiClassesByBeanMethods(module)
        }
    }

    fun getAllBeanByNames(module: Module): Map<String, List<PsiBean>> {
        return if (isExternalProjectExist(project)) {
            nativeSearchService.getAllBeanByNames()
        } else {
            springSearchService.getAllBeanByNames(module)
        }
    }

    fun getExcludedBeansClasses(module: Module): Set<PsiBean> {
        return if (isExternalProjectExist(project)) {
            emptySet()
        } else {
            springSearchService.getExcludedBeansClasses(module)
        }
    }

    fun getBeansExcludedByCondition(module: Module): Set<PsiBean> {
        return if (isExternalProjectExist(project)) {
            emptySet()
        } else {
            springSearchService.foundBeans(module).excludedByCondition
        }
    }

    fun findActiveBeanDeclarations(
        module: Module,
        byBeanName: String,
        language: Language,
        byBeanPsiType: PsiType? = null,
        qualifier: PsiAnnotation? = null,
        psiElement: PsiElement? = null
    ): List<PsiMember> =
        findActiveBeans(module, byBeanName, language, byBeanPsiType, qualifier, psiElement)
            .map { it.psiMember }.distinct()

    internal fun findStaticInjectionCandidates(
        module: Module,
        testSource: Boolean,
        language: Language,
        type: PsiType,
        qualifier: PsiAnnotation?,
    ): List<PsiBean> {
        val active = if (testSource) springSearchService.getActiveBeansClassesWithTests(module)
        else springSearchService.getActiveBeansClasses(module)
        val beans = nativeSearchService.filterValidBeans(active)
            .filter { testSource || !ExplytPsiUtil.isTestFiles(it.psiMember) }
        return nativeSearchService.findActiveBeans(
            beans, "", language, type, qualifier, module, selectSingleCandidate = false
        ).filter { testSource || !ExplytPsiUtil.isTestFiles(it.psiMember) }
    }

    fun findActiveBeans(
        module: Module,
        byBeanName: String,
        language: Language,
        byBeanPsiType: PsiType? = null,
        qualifier: PsiAnnotation? = null,
        psiElement: PsiElement? = null
    ): List<PsiBean> {
        return if (isExternalProjectExist(project)) {
            val beans = nativeSearchService.getAllActiveBeans()
            nativeSearchService.findActiveBeans(beans, byBeanName, language, byBeanPsiType, qualifier)
        } else {
            val isTestSource = ExplytPsiUtil.isTestFiles(psiElement)
            val activeBeans = if (isTestSource) springSearchService.getActiveBeansClassesWithTests(module)
            else springSearchService.getActiveBeansClasses(module)
            val beans = nativeSearchService.filterValidBeans(activeBeans)
            nativeSearchService.findActiveBeans(
                beans, byBeanName, language, byBeanPsiType, qualifier, module
            ).filter { filterBeanByTest(it.psiMember, psiElement, isTestSource) }
        }
    }

    fun findFieldsAndMethodsWithAutowired(
        uClass: UClass?, uMethod: UMethod?, module: Module, isNative: Boolean = false
    ): Collection<PsiElement> {
        StatisticService.getInstance().addActionUsage(StatisticActionId.GUTTER_BEAN_USAGE)
        return findInjectionPoints(uClass, uMethod, module, isNative)
    }

    fun findInjectionPoints(
        uClass: UClass?, uMethod: UMethod?, module: Module, isNative: Boolean = false
    ): Collection<PsiElement> {
        val isArrayType = uMethod?.returnType is PsiArrayType
        val uElement = uClass ?: uMethod ?: throw RuntimeException("No uElement")
        val targetType = if (uElement is UMethod) uElement.returnType else null

        val targetClass = SpringSearchUtils.getBeanClass(uElement, isArrayType) ?: return emptyList()
        val targetClasses = targetClass.allSupers()

        val allAutowiredAnnotations = SpringSearchUtils.getAutowiredFieldAnnotations(module)
        val allAutowiredAnnotationsNames = allAutowiredAnnotations.mapNotNull { it.qualifiedName }

        val allBeans = getInjectionPointOwnerBeans(module, isNative)

        val beanClasses = allBeans.mapTo(HashSet()) { it.psiClass }
        val owners = InjectionPointOwners.of(beanClasses.asSequence())
        val componentBeans = if (isNative || isExternalProjectExist(project))
            nativeSearchService.getBeanPsiClassesAnnotatedByComponent()
        else springSearchService.getInjectionPointComponentBeans(module)
        val componentClasses = componentBeans.mapTo(HashSet()) { it.psiClass }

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
            val injectionConstructors = InjectionConstructors.of(owner) { it.isAnnotatedBy(allAutowiredAnnotationsNames) }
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
            val allActiveBeans = nativeSearchService.getAllActiveBeans()
            val resolvedBeanTargets = nativeSearchService.findActiveBeanDeclarations(
                allActiveBeans, beanName, it.language, beanPsiType, it.getQualifierAnnotation()
            )
            return@filter uElement.javaPsi in resolvedBeanTargets
        }

        return filteredByName.ifEmpty {
            allByType
        }
    }

    private fun filterBeanByTest(member: PsiMember, psiElement: PsiElement?, testSource: Boolean): Boolean {
        if (testSource || psiElement == null) return true
        val virtualFile = member.containingFile?.virtualFile ?: return true
        return !TestSourcesFilter.isTestSources(virtualFile, member.project)
    }

    companion object {
        fun getInstance(project: Project): SpringSearchServiceFacade = project.service()

        fun isExternalProjectExist(project: Project): Boolean {
            if (SpringCoreUtil.isExplytDebug(project)) return true

            if (isUnitTest(project)) return false
            return CachedValuesManager.getManager(project).getCachedValue(project) {
                CachedValueProvider.Result(
                    isExternalProjectExistInternal(project),
                    ModificationTrackerManager.getInstance(project).getExternalSystemTracker()
                )
            }
        }

        fun isUnitTest(project: Project): Boolean {
            val file = FileEditorManager.getInstance(project).selectedEditor?.file ?: return false
            val fileIndex = ProjectRootManager.getInstance(project).fileIndex
            return fileIndex.isInTestSourceContent(file)
        }

        private fun isExternalProjectExistInternal(project: Project): Boolean {
            return getLoadedProjects(project).any { isActiveDiPredicate(it) }
        }
    }

    //todo split test & production beans
    private fun getAllActiveBeansWithTests(psiElement: PsiElement): Set<PsiBean> {
        val module = ModuleUtilCore.findModuleForPsiElement(psiElement) ?: return emptySet()
        val activeBeansClasses = springSearchService.getActiveBeansClasses(module)
        val springTestClass = getSpringTestClass(psiElement)
        if (springTestClass != null) {
            val testBeanClasses = springSearchService.searchTestBeanClasses(springTestClass)
            return testBeanClasses + activeBeansClasses
        }
        return activeBeansClasses
    }

    private fun getSpringTestClass(psiElement: PsiElement): PsiClass? {
        val virtualFile = psiElement.containingFile?.virtualFile ?: return null
        if (!ProjectRootManager.getInstance(project).fileIndex.isInTestSourceContent(virtualFile)) return null
        val uClass = psiElement.toUElement()?.getContainingUClass() ?: return null
        return if (uClass.javaPsi.allSupers().any { it.hasComponentAnnotation() }) uClass.javaPsi else null
    }
}