/*
 * Copyright (c) 2024 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.service

import com.explyt.base.LibraryClassCache
import com.explyt.spring.core.JavaEeClasses
import com.explyt.spring.core.SpringCoreClasses
import com.explyt.spring.core.properties.references.ActuatorEndpointKeys
import com.explyt.spring.core.runconfiguration.SpringToolRunConfigurationsSettingsState
import com.explyt.spring.core.service.SpringSearchService.Companion.getInstance
import com.explyt.spring.core.service.beans.discoverer.AdditionalBeansDiscoverer
import com.explyt.spring.core.service.conditional.*
import com.explyt.spring.core.tracker.ModificationTrackerManager
import com.explyt.spring.core.util.BeanFactoryMethods
import com.explyt.spring.core.util.GlobalSearchScopeTestAware
import com.explyt.spring.core.util.RegisteredBeanNames
import com.explyt.spring.core.util.SpringCoreUtil
import com.explyt.spring.core.util.SpringCoreUtil.beanPsiType
import com.explyt.spring.core.util.SpringCoreUtil.filterByBeanPsiType
import com.explyt.spring.core.util.SpringCoreUtil.filterByExactMatch
import com.explyt.spring.core.util.SpringCoreUtil.getQualifierAnnotation
import com.explyt.spring.core.util.SpringCoreUtil.isComponentCandidate
import com.explyt.spring.core.util.SpringCoreUtil.matchesWildcardType
import com.explyt.spring.core.util.SpringCoreUtil.possibleMultipleBean
import com.explyt.spring.core.util.SpringCoreUtil.resolveBeanName
import com.explyt.spring.core.util.SpringCoreUtil.resolveExplicitBeanName
import com.explyt.util.CacheKeyStore
import com.explyt.util.ExplytPsiUtil.allSupers
import com.explyt.util.ExplytPsiUtil.isEqualOrInheritor
import com.explyt.util.ExplytPsiUtil.isGeneric
import com.explyt.util.ExplytPsiUtil.isMetaAnnotatedBy
import com.explyt.util.ExplytPsiUtil.isNonStatic
import com.explyt.util.ExplytPsiUtil.isPublic
import com.explyt.util.ExplytPsiUtil.resolvedDeepPsiClass
import com.explyt.util.ExplytPsiUtil.resolvedPsiClass
import com.explyt.util.ExplytPsiUtil.returnPsiClass
import com.explyt.util.ModuleUtil
import com.intellij.codeInsight.AnnotationUtil
import com.intellij.codeInsight.MetaAnnotationUtil
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.RuntimeExceptionWithAttachments
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.modules
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.psi.*
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.SearchScope
import com.intellij.psi.search.searches.AnnotatedElementsSearch
import com.intellij.psi.search.searches.ClassInheritorsSearch
import com.intellij.psi.search.searches.MethodReferencesSearch
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.serviceContainer.AlreadyDisposedException
import com.intellij.uast.UastModificationTracker
import com.jetbrains.rd.util.getOrCreate
import org.jetbrains.annotations.VisibleForTesting
import org.jetbrains.uast.*
import java.util.concurrent.ConcurrentHashMap

@Service(Service.Level.PROJECT)
class SpringSearchService(private val project: Project) {

    private val cachedValuesManager: CachedValuesManager = CachedValuesManager.getManager(project)
    private val mutexSearchBeans = ConcurrentHashMap<String, String>()
    private val mutexConditionalOn = ConcurrentHashMap<String, String>()

    private fun searchAllBeanClasses(module: Module): Set<PsiBean> {
        try {
            val allPsiClassesAnnotatedByComponent = getBeanPsiClassesAnnotatedByComponent(module)
            val methodsAnnotatedByBeanReturnTypes = searchComponentPsiClassesByBeanMethods(module)
            val staticBeans = getStaticBeans(module)
            return allPsiClassesAnnotatedByComponent + methodsAnnotatedByBeanReturnTypes + staticBeans
        } catch (e: AlreadyDisposedException) {
            return emptySet()
        }
    }

    fun getStaticBeans(module: Module): Set<PsiBean> {
        synchronized(getMutexString(MutexType.SEARCH, module)) {
            return cachedValuesManager.getCachedValue(module) {
                CachedValueProvider.Result(
                    AdditionalBeansDiscoverer.EP_NAME.getExtensions(project).asSequence()
                        .filter { it.accepts(module) }
                        .flatMapTo(mutableSetOf()) { it.discoverBeans(module) },
                    ModificationTrackerManager.getInstance(project).getLibraryTracker()
                )
            }
        }
    }

    @Deprecated("Don use directly. Use SpringSearchServiceFacade")
    fun getAllBeansClassesConsideringContext(project: Project): FoundBeans {
        return cachedValuesManager.getCachedValue(project) {
            CachedValueProvider.Result(
                doGetAllBeansClassesConsideringContext(project),
                ModificationTrackerManager.getInstance(project).getUastModelAndLibraryTracker()
            )
        }
    }

    fun searchAnnotatedClasses(annotation: PsiClass, module: Module): List<PsiClass> {
        return AnnotatedElementsSearch.searchPsiClasses(annotation, module.moduleWithDependenciesScope)
            .filter { !it.isAnnotationType }
    }

    private fun doGetAllBeansClassesConsideringContext(project: Project): FoundBeans {
        val active = mutableSetOf<PsiBean>()
        val excluded = mutableSetOf<PsiBean>()
        for (module in project.modules) {
            val (foundActive, foundExcluded) = getAllBeansClasses(module)
            excluded += foundExcluded
            for (psiBean in foundActive) {
                val uBeanMember = psiBean.psiMember.toUElement()
                if (uBeanMember == null) {
                    active += psiBean
                    continue
                }
                if (isInSpringContext(uBeanMember, module)) {
                    active += psiBean
                } else {
                    excluded += psiBean
                }
            }
        }

        return FoundBeans(active, excluded)
    }

    fun getProjectBeans(): Set<PsiBean> {
        return cachedValuesManager.getCachedValue(project) {
            CachedValueProvider.Result(
                project.modules
                    .filter { SpringCoreUtil.isSpringModule(it) }
                    .flatMapTo(mutableSetOf()) { getProjectBeans(it) },
                ModificationTrackerManager.getInstance(project).getUastModelAndLibraryTracker()
            )
        }
    }

    fun getAllActiveBeans(): Set<PsiBean> {
        return project.modules
            .filter { SpringCoreUtil.isSpringModule(it) }
            .flatMapTo(mutableSetOf()) { searchAllBeanLight(it) }
    }

    private fun getAllBeansClasses(module: Module): FoundBeans {
        synchronized(getMutexString(MutexType.CONDITIONAL_ON, module)) {
            return cachedValuesManager.getCachedValue(module) {
                CachedValueProvider.Result(
                    filterByConditionals(module, searchAllBeanLight(module)).withProfileInactive(module),
                    ModificationTrackerManager.getInstance(project).getUastModelAndLibraryTracker()
                )
            }
        }
    }

    private fun FoundBeans.withProfileInactive(module: Module): FoundBeans {
        val conditionallyExcluded = excluded.mapTo(mutableSetOf()) { it.psiMember }
        val profileInactive = profileInactiveCarriers(module)
            .filterKeys { it !in active && it.psiMember !in conditionallyExcluded }
        if (profileInactive.isEmpty()) return this
        val profileVerdicts = profileInactive.values.toSet().associateWith { profileVerdictOf(it, module) }
        return FoundBeans(
            active,
            excluded + profileInactive.keys,
            verdicts + profileInactive.mapValues { (_, carrier) -> profileVerdicts.getValue(carrier) }
        )
    }

    private fun profileInactiveCarriers(module: Module): Map<PsiBean, PsiMember> {
        val factories = beanFactories(module)
        val factoryBeans = factories.profileInactive.asSequence()
            .filter { (factory, _) -> factory !in factories.active }
            .flatMap { (factory, inactive) ->
                methodBeansOf(factory, inactive.effectiveFactory) { it.resolvedPsiClass }.map { it to inactive.carrier }
            }
            .filter { (bean, _) -> SpringCoreUtil.isSpringBeanCandidateClass(bean.psiClass) }
        return componentBeanSplit(module).profileInactive + factoryBeans
    }

    private fun profileVerdictOf(carrier: PsiMember, module: Module): ConditionVerdict.Inactive {
        val expressions = ProfilesService.getInstance(project)
            .profileExpressionsOf(carrier, getMetaAnnotations(module, SpringCoreClasses.PROFILE))
        return ConditionVerdict.Inactive(
            ConditionEvidence(
                annotationFqn = SpringCoreClasses.PROFILE,
                carrierFqn = carrier.conditionCarrierFqn,
                detail = "no active profile matches " + expressions.joinToString(" or ") { "'$it'" },
                reason = ConditionReason.NOT_MATCHED
            )
        )
    }

    @Deprecated("Used only in SpringBeanLineMarkerProvider. Use SpringSearchServiceFacade")
    fun searchAllBeanLight(module: Module): Set<PsiBean> {
        synchronized(getMutexString(MutexType.SEARCH, module)) {
            return cachedValuesManager.getCachedValue(module) {
                CachedValueProvider.Result(
                    searchAllBeanClasses(module),
                    ModificationTrackerManager.getInstance(project).getUastModelAndLibraryTracker()
                )
            }
        }
    }

    @Deprecated("Don use directly. Use SpringSearchServiceFacade")
    fun getExcludedBeansClasses(module: Module): Set<PsiBean> {
        return getAllBeansClasses(module).excluded
    }

    @Deprecated("Don use directly. Use SpringSearchServiceFacade")
    fun getActiveBeansClasses(module: Module): Set<PsiBean> {
        return getAllBeansClasses(module).active
    }

    @Deprecated("Don use directly. Use SpringSearchServiceFacade")
    fun getAllBeanByNames(module: Module): Map<String, List<PsiBean>> {
        return cachedValuesManager.getCachedValue(module) {
            CachedValueProvider.Result(
                getActiveBeansClasses(module).groupBy { it.name },
                ModificationTrackerManager.getInstance(project).getUastModelAndLibraryTracker()
            )
        }
    }

    @Deprecated("Don use directly. Use SpringSearchServiceFacade")
    fun getAllBeanByNamesLight(module: Module): Map<String, List<PsiBean>> {
        return cachedValuesManager.getCachedValue(module) {
            CachedValueProvider.Result(
                searchAllBeanLight(module).groupBy { it.name },
                ModificationTrackerManager.getInstance(project).getUastModelAndLibraryTracker()
            )
        }
    }

    @VisibleForTesting
    fun getAllActiveBeans(module: Module): Set<PsiClass> {
        synchronized(getMutexString(MutexType.CONDITIONAL_ON, module)) {
            return cachedValuesManager.getCachedValue(module) {
                CachedValueProvider.Result(
                    SpringSearchUtils.getPsiClasses(getActiveBeansClasses(module)),
                    ModificationTrackerManager.getInstance(project).getUastModelAndLibraryTracker()
                )
            }
        }
    }

    @Deprecated("Don use directly. Use SpringSearchServiceFacade")
    fun getAllActiveBeansLight(module: Module): Set<PsiClass> {
        synchronized(getMutexString(MutexType.SEARCH, module)) {
            return cachedValuesManager.getCachedValue(module) {
                CachedValueProvider.Result(
                    searchAllBeanLight(module).mapTo(mutableSetOf()) { it.psiClass },
                    ModificationTrackerManager.getInstance(project).getUastModelAndLibraryTracker()
                )
            }
        }
    }

    @Deprecated("Don use directly. Use SpringSearchServiceFacade")
    fun isInSpringContext(uBeanElement: UElement, module: Module): Boolean {
        try {
            if (uBeanElement is UMethod && uBeanElement.returnType is PsiArrayType) {
                val deepArrayPsiClass = uBeanElement.returnType?.resolvedDeepPsiClass ?: return false
                return searchArrayComponentPsiClassesByBeanMethods(module)
                    .map { it.psiClass }.contains(deepArrayPsiClass)
            }
            return SpringSearchUtils.getBeanClass(uBeanElement) in getAllActiveBeans(module)
        } catch (e: AlreadyDisposedException) {
            return false
        }
    }

    @Deprecated("Don use directly. Use SpringSearchServiceFacade")
    fun getBeanPsiClassesAnnotatedByComponent(module: Module): Set<PsiBean> = componentBeanSplit(module).active

    private fun componentBeanSplit(module: Module): ProfileSplit {
        try {
            synchronized(getMutexString(MutexType.SEARCH, module)) {
                return cachedValuesManager.getCachedValue(module) {
                    val modulePackagesHolder = PackageScanService.getInstance(module.project).getAllPackages()
                    val registrations = PackageScanService.getInstance(module.project).getBeanRegistrations()
                    CachedValueProvider.Result(
                        componentBeanSplit(module, modulePackagesHolder, registrations),
                        ModificationTrackerManager.getInstance(project).getUastModelAndLibraryTracker()
                    )
                }
            }
        } catch (e: AlreadyDisposedException) {
            return ProfileSplit.EMPTY
        }
    }

    private fun componentBeanSplitWithTests(module: Module): ProfileSplit {
        try {
            synchronized(getMutexString(MutexType.SEARCH, module)) {
                return cachedValuesManager.getCachedValue(module) {
                    val modulePackagesHolder = PackageScanService.getInstance(module.project).getAllPackagesWithTests()
                    val registrations = PackageScanService.getInstance(module.project).getBeanRegistrationsWithTests()
                    CachedValueProvider.Result(
                        componentBeanSplit(module, modulePackagesHolder, registrations),
                        ModificationTrackerManager.getInstance(project).getUastModelAndLibraryTracker()
                    )
                }
            }
        } catch (e: AlreadyDisposedException) {
            return ProfileSplit.EMPTY
        }
    }

    private fun componentBeanSplit(
        module: Module, modulePackagesHolder: RootDataHolder, registrations: BeanRegistrations
    ): ProfileSplit {
        val scope = GlobalSearchScope.moduleWithDependenciesScope(module)
        val annotationPsiClasses = projectScanAnnotations(module, modulePackagesHolder)
        val allModuleWithDependenciesBeans = filterBeansByPackage(
            searchBeanPsiClassesByAnnotations(module, annotationPsiClasses, scope),
            modulePackagesHolder, module
        )
        val extraComponents = getExtraComponents(module, modulePackagesHolder)
        val moduleWithDependenciesBeans = allModuleWithDependenciesBeans + extraComponents
        val moduleLibraryBeans = scannedLibraryBeans(module, modulePackagesHolder)
        val scannedBeans = moduleWithDependenciesBeans + moduleLibraryBeans
        val scannedClasses = (scannedBeans.active + scannedBeans.profileInactive.keys)
            .mapTo(mutableSetOf()) { it.psiClass }
        val importedPsiBeans = getImportedBeans(registrations, module, scannedClasses)
        val registrars = importOnlyRegistrars(registrations, module, scannedBeans)
        val enabledScannedBeans = enabledPropertiesBeansOfScanned(modulePackagesHolder, module, scannedClasses)
        val importedSplit = ProfileSplit(
            importedPsiBeans + enabledScannedBeans.keys,
            registrars = registrars,
            beanRegistrars = enabledScannedBeans
        )
        return scannedBeans + importedSplit
    }

    /**
     * The active beans a test context of [module] can hold: the production model widened by the scan roots and
     * registrations declared in test sources. Equal to [getActiveBeansClasses] while test sources declare none.
     */
    fun getActiveBeansClassesWithTests(module: Module): Set<PsiBean> = foundBeansWithTests(module).active

    /**
     * [foundBeans] of a test context of [module]: the same conditional and profile filtering over the beans the
     * scan roots and registrations declared in test sources add. Equal to [foundBeans] while test sources declare none.
     */
    fun foundBeansWithTests(module: Module): FoundBeans {
        val packageScanService = PackageScanService.getInstance(project)
        if (packageScanService.getAllPackagesWithTests() == packageScanService.getAllPackages()) {
            return foundBeans(module)
        }
        synchronized(getMutexString(MutexType.CONDITIONAL_ON, module)) {
            return cachedValuesManager.getCachedValue(module) {
                val components = componentBeanSplitWithTests(module).active
                val beans = components + searchComponentPsiClassesByBeanMethods(components) + getStaticBeans(module)
                CachedValueProvider.Result(
                    filterByConditionals(module, beans).withProfileInactive(module),
                    ModificationTrackerManager.getInstance(project).getUastModelAndLibraryTracker()
                )
            }
        }
    }

    fun getInjectionPointOwnerBeans(module: Module): Set<PsiBean> =
        getActiveBeansClasses(module) + getDependentBeanPsiClassesAnnotatedByComponent(module)

    fun getInjectionPointComponentBeans(module: Module): Set<PsiBean> =
        getBeanPsiClassesAnnotatedByComponent(module) + getDependentBeanPsiClassesAnnotatedByComponent(module)

    @Deprecated("Don use directly. Use SpringSearchServiceFacade")
    fun getDependentBeanPsiClassesAnnotatedByComponent(module: Module): Set<PsiBean> {
        try {
            return cachedValuesManager.getCachedValue(module) {
                val scope = GlobalSearchScope.moduleWithDependentsScope(module)
                val modulePackagesHolder = PackageScanService.getInstance(module.project).getAllPackages()
                val annotationPsiClasses = projectScanAnnotations(module, modulePackagesHolder)
                val dependentBeans = filterBeansByPackage(
                    searchBeanPsiClassesByAnnotations(module, annotationPsiClasses, scope),
                    modulePackagesHolder, module
                ).active

                CachedValueProvider.Result(
                    filterByConditionals(module, dependentBeans).active,
                    ModificationTrackerManager.getInstance(project).getUastModelAndLibraryTracker()
                )
            }
        } catch (e: AlreadyDisposedException) {
            return emptySet()
        }
    }

    private fun getImportedBeans(
        registrations: BeanRegistrations, module: Module, scannedClasses: Set<PsiClass>
    ): Set<PsiBean> {
        val importPsiClasses = registrations.registrarsByRegistered.keys
            .mapNotNull { findImportClass(it, module) }
        return getImportedBeans(importPsiClasses, module) { psiClass ->
            when {
                psiClass in scannedClasses -> psiClass.resolveBeanName(module)
                psiClass.qualifiedName in registrations.enabledPropertiesQualified ->
                    RegisteredBeanNames.enabledProperties(psiClass, configurationPropertiesPrefixOf(psiClass, module))
                else -> RegisteredBeanNames.imported(psiClass, psiClass.resolveExplicitBeanName(module))
            }
        }
    }

    private fun configurationPropertiesPrefixOf(psiClass: PsiClass, module: Module): String? =
        getMetaAnnotations(module, SpringCoreClasses.CONFIGURATION_PROPERTIES)
            .getAnnotationMemberValues(psiClass, setOf("prefix", "value"))
            .firstNotNullOfOrNull { AnnotationUtil.getStringAttributeValue(it) }

    private fun importOnlyRegistrars(
        registrations: BeanRegistrations, module: Module, scannedBeans: ProfileSplit
    ): Map<PsiClass, List<PsiClass>> {
        val scannedClasses = (scannedBeans.active + scannedBeans.profileInactive.keys).mapTo(mutableSetOf()) { it.psiClass }
        fun classOf(qualifiedName: String) = findImportClass(qualifiedName, module)
        return registrations.registrarsByRegistered.entries
            .mapNotNull { (imported, importers) -> classOf(imported)?.let { it to importers.mapNotNull(::classOf) } }
            .filter { (imported, importers) -> imported !in scannedClasses && importers.isNotEmpty() }
            .toMap()
    }

    private fun enabledPropertiesBeansOfScanned(
        modulePackagesHolder: RootDataHolder, module: Module, scannedClasses: Set<PsiClass>
    ): Map<PsiBean, List<PsiClass>> =
        modulePackagesHolder.importersByImported.entries.asSequence()
            .filter { (imported, _) -> imported in modulePackagesHolder.enabledPropertiesImportedQualified }
            .mapNotNull { (imported, importers) ->
                val psiClass = findImportClass(imported, module)
                    ?.takeIf { it in scannedClasses && it.isMetaAnnotatedBy(SpringCoreClasses.COMPONENT) }
                    ?: return@mapNotNull null
                val prefix = configurationPropertiesPrefixOf(psiClass, module)
                val beanName = RegisteredBeanNames.enabledProperties(psiClass, prefix) ?: return@mapNotNull null
                val enablers = importers.mapNotNull { findImportClass(it, module) }.ifEmpty { return@mapNotNull null }
                PsiBean(beanName, psiClass, psiClass.getQualifierAnnotation(), psiClass) to enablers
            }
            .toMap()

    private fun findImportClass(qualifiedName: String, module: Module): PsiClass? =
        JavaPsiFacade.getInstance(project).findClass(
            qualifiedName, GlobalSearchScope.moduleWithDependenciesAndLibrariesScope(module)
        )

    private fun getImportedBeans(
        importPsiClasses: List<PsiClass>,
        module: Module,
        beanNameOf: (PsiClass) -> String? = { it.resolveBeanName(module) },
    ): Set<PsiBean> {
        val result = mutableSetOf<PsiBean>()
        for (psiClass in importPsiClasses) {
            val beanName = beanNameOf(psiClass) ?: continue
            result += PsiBean(beanName, psiClass, psiClass.getQualifierAnnotation(), psiClass)
            result += getMethodBeans(psiClass).map {
                val beanName = it.resolveBeanName(module).firstOrNull() ?: it.name
                PsiBean(beanName, psiClass, it.getQualifierAnnotation(), it)
            }
        }
        return result
    }

    fun searchTestBeanClasses(psiClass: PsiClass): Set<PsiBean> {
        val module = ModuleUtilCore.findModuleForPsiElement(psiClass) ?: return emptySet()
        val allTestClasses = psiClass.allSupers()
        val psiClassesTestContext = allTestClasses
            .mapNotNull { it.toUElement() as? UClass }
            .flatMap { PackageScanService.getInstance(project).getAllImportClasses(it) }

        val importedBeans = getImportedBeans(psiClassesTestContext, module)
        return importedBeans
    }

    private fun projectScanAnnotations(module: Module, rootDataHolder: RootDataHolder): Collection<PsiClass> {
        val componentAnnotations = SpringSearchUtils.getComponentClassAnnotations(module)
        if (!rootDataHolder.isEmpty()) return componentAnnotations
        return componentAnnotations + SpringSearchUtils.getConfigurationPropertiesAnnotations(module)
    }

    private fun filterBeansByPackage(
        beanComponents: ProfileSplit, rootDataHolder: RootDataHolder, module: Module
    ): ProfileSplit {
        if (rootDataHolder.isEmpty()) return beanComponents
        val packages = rootDataHolder.getPackages(module)
        if (packages.isEmpty()) return ProfileSplit.EMPTY
        return beanComponents.filter { checkBeanByPackage(packages, rootDataHolder, it) }
    }

    private fun scannedLibraryBeans(module: Module, rootDataHolder: RootDataHolder): ProfileSplit {
        val libraryBeans = searchBeanPsiClassesByComponentAnnotationLibraryScopeCached(module)
        val registeredWithoutScan = libraryBeans.filter { it.isRegisteredWithoutScan() }
        val stereotypes = libraryBeans.filter { !it.isRegisteredWithoutScan() }
        return registeredWithoutScan + filterBeansByPackage(stereotypes, rootDataHolder, module)
    }

    private fun PsiBean.isRegisteredWithoutScan(): Boolean =
        psiClass.isMetaAnnotatedBy(SpringCoreClasses.CONFIGURATION_PROPERTIES)
                || psiClass.isMetaAnnotatedBy(SpringCoreClasses.CONFIGURATION)

    private fun checkBeanByPackage(packages: Set<String>, rootDataHolder: RootDataHolder, bean: PsiBean): Boolean {
        if (bean.psiClass.qualifiedName?.let { rootDataHolder.isRootComponent(it) } == true) {
            return true
        }
        val qualifiedName = bean.psiClass.qualifiedName ?: return false
        return packages.any { qualifiedName.startsWith(it) }
    }

    @Deprecated("Don use directly. Use SpringSearchServiceFacade")
    fun getComponentBeanPsiMethods(module: Module): Set<PsiMethod> = getComponentBeanFactories(module).keys

    @Deprecated("Don use directly. Use SpringSearchServiceFacade")
    fun getComponentBeanFactoryMethods(module: Module): Map<PsiMethod, PsiMethod> = getComponentBeanFactories(module)

    @Deprecated("Don use directly. Use SpringSearchServiceFacade")
    fun getActiveGenericBeanFactoryMethods(module: Module): Map<PsiMethod, PsiMethod> {
        val genericFactories = getComponentBeanFactories(module)
            .filterValues { it.returnType?.resolvedPsiClass is PsiTypeParameter }
        if (genericFactories.isEmpty() || !SpringToolRunConfigurationsSettingsState.getInstance().isBeanFilterEnabled) {
            return genericFactories
        }
        val foundBeans = getAllBeansClasses(module)
        val excludedCarriers: Set<PsiMember?> = foundBeans.excludedByCondition.mapTo(HashSet()) { it.psiMember }
        val strategies = conditionStrategies(module)
        return genericFactories.filter { (factory, effectiveFactory) ->
            (factory.containingClass as PsiMember?) !in excludedCarriers
                    && (effectiveFactory.containingClass as PsiMember?) !in excludedCarriers
                    && strategies.asSequence()
                .map { it.verdictOf(factory, foundBeans.active) }
                .combined() !is ConditionVerdict.Inactive
        }
    }

    private fun getComponentBeanFactories(module: Module): Map<PsiMethod, PsiMethod> = beanFactories(module).active

    private fun beanFactories(module: Module): BeanFactories {
        return cachedValuesManager.getCachedValue(module) {
            val factories = LinkedHashMap<PsiMethod, PsiMethod>()
            val profileInactive = LinkedHashMap<PsiMethod, ProfileInactiveFactory>()
            val components = componentBeanSplit(module)
            components.active
                .asSequence()
                .map { it.psiClass }
                .filter { it.isValid }
                .forEach { configuration ->
                    getMethodBeans(configuration).forEach { factory ->
                        when (profileGateOf(factory)) {
                            ProfileGate.ACTIVE -> factories.getOrPut(factory) { effectiveFactory(configuration, factory) }
                            ProfileGate.INACTIVE -> profileInactive.getOrPut(factory) {
                                ProfileInactiveFactory(effectiveFactory(configuration, factory), factory)
                            }

                            ProfileGate.HIDDEN -> Unit
                        }
                    }
                }
            components.profileInactive
                .filterKeys { it.psiClass.isValid }
                .forEach { (bean, carrier) ->
                    getMethodBeans(bean.psiClass).forEach { factory ->
                        profileInactive.getOrPut(factory) {
                            ProfileInactiveFactory(effectiveFactory(bean.psiClass, factory), carrier)
                        }
                    }
                }
            CachedValueProvider.Result(
                BeanFactories(factories, profileInactive),
                ModificationTrackerManager.getInstance(project).getUastModelAndLibraryTracker()
            )
        }
    }

    private class BeanFactories(
        val active: Map<PsiMethod, PsiMethod>,
        val profileInactive: Map<PsiMethod, ProfileInactiveFactory>
    )

    private class ProfileInactiveFactory(val effectiveFactory: PsiMethod, val carrier: PsiMember)

    private class ProfileSplit(
        val active: Set<PsiBean>,
        val profileInactive: Map<PsiBean, PsiMember> = emptyMap(),
        val registrars: Map<PsiClass, List<PsiClass>> = emptyMap(),
        val beanRegistrars: Map<PsiBean, List<PsiClass>> = emptyMap()
    ) {
        operator fun plus(other: ProfileSplit) = ProfileSplit(
            active + other.active,
            profileInactive + other.profileInactive,
            registrars + other.registrars,
            beanRegistrars + other.beanRegistrars
        )

        fun filter(predicate: (PsiBean) -> Boolean) = ProfileSplit(
            active.filterTo(mutableSetOf(), predicate),
            profileInactive.filterKeys(predicate),
            registrars,
            beanRegistrars.filterKeys(predicate)
        )

        companion object {
            val EMPTY = ProfileSplit(emptySet())
        }
    }

    private enum class ProfileGate { ACTIVE, INACTIVE, HIDDEN }

    private fun profileGateOf(psiMember: PsiMember): ProfileGate = when {
        isActive(psiMember) -> ProfileGate.ACTIVE
        profileModule(psiMember) != null -> ProfileGate.INACTIVE
        else -> ProfileGate.HIDDEN
    }

    private fun Sequence<PsiBean>.splitByProfile(carrierOf: (PsiBean) -> PsiMember): ProfileSplit {
        val active = mutableSetOf<PsiBean>()
        val profileInactive = mutableMapOf<PsiBean, PsiMember>()
        forEach { bean ->
            val carrier = carrierOf(bean)
            when (profileGateOf(carrier)) {
                ProfileGate.ACTIVE -> active += bean
                ProfileGate.INACTIVE -> profileInactive[bean] = carrier
                ProfileGate.HIDDEN -> Unit
            }
        }
        return ProfileSplit(active, profileInactive)
    }

    private fun effectiveFactory(configuration: PsiClass, factory: PsiMethod): PsiMethod =
        BeanFactoryMethods.overrideIn(configuration, factory) ?: factory

    private fun methodBeansOf(
        factory: PsiMethod, effectiveFactory: PsiMethod, beanClassOf: (PsiType) -> PsiClass?
    ): Sequence<PsiBean> {
        val beanClass = effectiveFactory.returnType?.let(beanClassOf) ?: return emptySequence()
        val factoryOverride = effectiveFactory.takeUnless { it == factory }
        return factory.resolveBeanName.asSequence()
            .map { PsiBean(it, beanClass, factory.getQualifierAnnotation(), factory, factoryOverride = factoryOverride) }
    }

    private fun getMethodBeans(psiClass: PsiClass): Sequence<PsiMethod> {
        return BeanFactoryMethods.of(psiClass)
    }

    fun profileActivation(psiMember: PsiMember): ProfileActivation {
        if (!psiMember.isMetaAnnotatedBy(SpringCoreClasses.PROFILE)) return ProfileActivation.ACTIVE
        val module = profileModule(psiMember) ?: return ProfileActivation.UNDECIDED
        return ProfilesService.getInstance(project)
            .activationOf(psiMember, getMetaAnnotations(module, SpringCoreClasses.PROFILE))
    }

    private fun isActive(psiMember: PsiMember): Boolean {
        if (!psiMember.isMetaAnnotatedBy(SpringCoreClasses.PROFILE)) return true
        if (profileModule(psiMember) == null) return false
        return profileActivation(psiMember) != ProfileActivation.INACTIVE
    }

    private fun profileModule(psiMember: PsiMember): Module? =
        ModuleUtilCore.findModuleForPsiElement(psiMember)
            ?: psiMember.containingFile?.let { file ->
                val virtualFile = file.virtualFile ?: return@let null
                ProjectFileIndex.getInstance(project).getModuleForFile(virtualFile)
            }

    private fun searchComponentPsiClassesByBeanMethods(module: Module): Set<PsiBean> {
        return getComponentBeanFactories(module).asSequence()
            .flatMap { (factory, effectiveFactory) -> methodBeansOf(factory, effectiveFactory) { it.resolvedPsiClass } }
            .filter { SpringCoreUtil.isSpringBeanCandidateClass(it.psiClass) }
            .toSet()
    }

    private fun searchComponentPsiClassesByBeanMethods(psiBeans: Collection<PsiBean>): Set<PsiBean> {
        return psiBeans.asSequence()
            .map { it.psiClass }
            .filter { it.isValid }
            .flatMap { configuration ->
                BeanFactoryMethods.of(configuration)
                    .filter { isActive(it) }
                    .flatMap { factory ->
                        methodBeansOf(factory, effectiveFactory(configuration, factory)) { it.resolvedPsiClass }
                    }
            }
            .filter { SpringCoreUtil.isSpringBeanCandidateClass(it.psiClass) }
            .toSet()
    }

    fun searchArrayComponentPsiClassesByBeanMethods(module: Module): Set<PsiBean> {
        return getComponentBeanFactories(module).asSequence()
            .filter { (factory, effectiveFactory) ->
                factory.returnType is PsiArrayType || effectiveFactory.returnType is PsiArrayType
            }
            .flatMap { (factory, effectiveFactory) ->
                methodBeansOf(factory, effectiveFactory) { it.resolvedDeepPsiClass }
            }
            .filter { it.factoryMethod?.returnType is PsiArrayType }
            .filter { SpringCoreUtil.isSpringBeanCandidateClass(it.psiClass) }
            .toSet()
    }

    /**
     * Whether [psiClass] satisfies the preconditions every `AnnotatedElementsSearch` executor asserts, so that
     * passing it to the search cannot fail the pass.
     *
     * The executors state the contract but each signals a violation differently, and none of them return
     * quietly: the Java one throws `IllegalArgumentException("Annotation type should be passed …")` and
     * `IllegalArgumentException("FQN is null for …")`, while the Groovy one uses bare `assert` and produces a
     * message-less `AssertionError`. The annotation set arrives from a cached
     * `getComponentClassAnnotations`, so an entry invalidated by an edit reaches the search with a null
     * qualified name and takes down the whole bean search with it.
     */
    internal fun isSearchableAnnotationType(psiClass: PsiClass): Boolean =
        psiClass.isValid && psiClass.isAnnotationType && psiClass.qualifiedName != null

    private fun searchBeanPsiClassesByAnnotations(
        module: Module, annotationPsiClasses: Collection<PsiClass>, scope: SearchScope
    ): ProfileSplit {
        try {
            val componentOwners = AdditionalBeansDiscoverer.EP_NAME.getExtensions(project).filter { it.accepts(module) }
            return annotationPsiClasses.asSequence()
                .filter { isSearchableAnnotationType(it) }
                .flatMap { AnnotatedElementsSearch.searchPsiClasses(it, scope) }
                .filter { it.isValid }
                .filter { SpringCoreUtil.isSpringBeanCandidateClass(it) }
                .filter { SpringCoreUtil.isCandidateComponent(it) }
                .filterNot { psiClass -> componentOwners.any { it.ownsComponent(module, psiClass) } }
                .map { PsiBean(it.resolveBeanName(module), it, it.getQualifierAnnotation(), it) }
                .splitByProfile { it.psiClass }
        } catch (e: RuntimeExceptionWithAttachments) {
            // PSI/document/stub can be transiently out of sync during editing ("file text mismatch").
            // Abort this pass via cancellation so the cached value is recomputed once PSI is
            // consistent again, instead of caching a partial result or logging a crash (issue #232).
            if (e.userMessage != FILE_TEXT_MISMATCH_MESSAGE) throw e
            throw ProcessCanceledException(e)
        } catch (e: PsiInvalidElementAccessException) {
            // A search executor can dereference an element that was invalidated while the query ran —
            // `ExternalAnnotatedElementsSearcher` asks a candidate for its containing file. Abort the pass so
            // the cached value is recomputed against consistent PSI instead of failing every caller.
            throw ProcessCanceledException(e)
        }
    }

    private fun searchBeanPsiClassesByComponentAnnotationLibraryScopeCached(module: Module): ProfileSplit {
        return cachedValuesManager.getCachedValue(module) {
            CachedValueProvider.Result(
                searchBeanPsiClassesByAnnotations(
                    module,
                    SpringSearchUtils.getRuntimeBeanClassAnnotations(module),
                    ModuleUtil.getRuntimeLibrarySearchScope(module)
                ),
                ModificationTrackerManager.getInstance(project).getLibraryTracker()
            )
        }
    }

    // warning: such methods are not pure!! Do not check twice!
    fun <T> Sequence<T>.isEmpty() = this.firstOrNull() == null
    fun <T> Sequence<T>.isNotEmpty() = !isEmpty()

    fun PsiType.isMultipleBean(module: Module): Boolean {
        if (!possibleMultipleBean()) return false
        val beanPsiType = beanPsiType ?: return true
        val methodsPsiBeans = getComponentBeanFactories(module).values

        val byExactMatch = methodsPsiBeans.filterByExactMatch(this)
        if (byExactMatch.isEmpty()) return true

        val byTypeBeanMethods = methodsPsiBeans.filterByBeanPsiType(beanPsiType)
        if (byTypeBeanMethods.isNotEmpty()) return true

        val byTypeComponents = getPsiClassesByComponents(module, this, beanPsiType)
        return byTypeComponents.isNotEmpty()
    }

    private fun getPsiClassesByComponents(
        module: Module,
        sourcePsiType: PsiType,
        beanPsiType: PsiType,
    ): Sequence<PsiClass> {
        val beanPsiClass = beanPsiType.resolvedPsiClass
        val componentPsiBeans = getBeanPsiClassesAnnotatedByComponent(module)
        val byTypeComponents = componentPsiBeans.asSequence()
            .map { it.psiClass }
            .filter {
                beanPsiClass != null && it.isEqualOrInheritor(beanPsiClass)
                        || beanPsiType is PsiWildcardType && it.matchesWildcardType(beanPsiType)
            }
            .filter { !it.isGeneric(sourcePsiType) }
        return byTypeComponents
    }

    private fun filterByConditionals(module: Module, foundBeans: Set<PsiBean>): FoundBeans {
        try {
            if (!SpringToolRunConfigurationsSettingsState.getInstance().isBeanFilterEnabled) {
                return FoundBeans(foundBeans, emptySet())
            }
            val pass = ConditionPass(foundBeans, conditionStrategies(module))

            val beansGroupByClass = foundBeans.asSequence()
                .flatMap { getRootPsiClasses(it).map { clazz -> Pair(clazz, it) } }
                .groupBy({ it.first }, { it.second })
            beansGroupByClass.forEach { (key, value) -> pass.check(key, value) }
            pass.active.filter { it.psiClass != it.psiMember }
                .forEach { pass.check(it.psiMember, listOf(it)) }
            val registrarVerdicts = registrarVerdictsByBean(foundBeans, componentBeanSplit(module), pass)
            pass.exclude(registrarVerdicts.filterValues { it is ConditionVerdict.Inactive }.keys)

            val verdicts = conditionVerdictsByBean(foundBeans, pass.carrierVerdicts, registrarVerdicts)
            return FoundBeans(pass.active, pass.excluded, verdicts)
        } catch (e: AlreadyDisposedException) {
            return FoundBeans(foundBeans, emptySet())
        }
    }

    private fun getRootPsiClasses(it: PsiBean): List<PsiClass> {
        val psiClass = if (it.psiMember !is PsiClass) it.psiMember.containingClass ?: it.psiClass else it.psiClass
        return getRootListPsiClass(psiClass)
    }

    private fun getRootListPsiClass(it: PsiClass): List<PsiClass> {
        val rootClasses = mutableListOf(it)
        var rootClass: PsiClass? = it
        var depthCount = 0
        while (rootClass?.containingClass != null && depthCount < 10) {
            rootClass = rootClass.containingClass
            rootClasses.add(rootClass!!)
            depthCount++
        }
        return rootClasses
    }

    data class FoundBeans(
        val active: Set<PsiBean>,
        val excluded: Set<PsiBean>,
        val verdicts: Map<PsiBean, ConditionVerdict> = emptyMap()
    ) {
        val excludedByCondition: Set<PsiBean> by lazy {
            excluded.filterNotTo(mutableSetOf()) { verdicts[it].isProfileInactive }
        }

        private val ConditionVerdict?.isProfileInactive: Boolean
            get() = (this as? ConditionVerdict.Inactive)?.condition?.annotationFqn == SpringCoreClasses.PROFILE
    }

    fun conditionVerdictOf(bean: PsiBean, module: Module): ConditionVerdict? =
        getAllBeansClasses(module).verdicts[bean]

    fun conditionVerdicts(module: Module): Map<PsiBean, ConditionVerdict> =
        getAllBeansClasses(module).verdicts

    fun foundBeans(module: Module): FoundBeans = getAllBeansClasses(module)



    fun conditionVerdictOf(member: PsiMember, module: Module): ConditionVerdict? =
        getAllBeansClasses(module).verdicts
            .filterKeys { it.psiMember == member }.values.distinct()
            .takeIf { it.isNotEmpty() }
            ?.asSequence()?.combined()

    private fun conditionStrategies(module: Module): List<ConditionStrategy> {
        val supported = listOf(
            ConditionalOnClassStrategy(module),
            ConditionalOnMissingClassStrategy(module),
            ConditionalOnBeanStrategy(module),
            ConditionalOnMissingBeanStrategy(module),
            ConditionalOnPropertyStrategy(module),
            OnWebApplicationConditionStrategy(module),
            OnNotWebApplicationConditionStrategy(module),
            ProfileConditionStrategy(module)
        )
        return supported + UnsupportedConditionStrategy(module, supported)
    }

    private fun conditionVerdictsByBean(
        beans: Set<PsiBean>,
        carrierVerdicts: Map<PsiMember, ConditionVerdict>,
        registrarVerdicts: Map<PsiBean, ConditionVerdict>
    ): Map<PsiBean, ConditionVerdict> =
        beans.associateWith { bean ->
            val ownVerdicts = conditionCarriersOf(bean).mapNotNull { carrierVerdicts[it] }
            (ownVerdicts + listOfNotNull(registrarVerdicts[bean])).combined()
        }

    private fun registrarVerdictOf(registrar: PsiClass, pass: ConditionPass): ConditionVerdict =
        getRootListPsiClass(registrar).asReversed().asSequence().map(pass::verdictOf).combined()

    private fun registrarVerdictsByBean(
        beans: Set<PsiBean>, split: ProfileSplit, pass: ConditionPass
    ): Map<PsiBean, ConditionVerdict> {
        if (split.registrars.isEmpty() && split.beanRegistrars.isEmpty()) return emptyMap()
        return beans.asSequence()
            .mapNotNull { bean ->
                val registrarGroups = split.beanRegistrars[bean]?.let(::listOf)
                    ?: getRootPsiClasses(bean).mapNotNull { split.registrars[it] }
                if (registrarGroups.isEmpty()) return@mapNotNull null
                bean to registrarGroups.asSequence()
                    .map { group -> group.asSequence().map { registrarVerdictOf(it, pass) }.anyActive() }
                    .combined()
            }
            .toMap()
    }

    private fun conditionCarriersOf(bean: PsiBean): Sequence<PsiMember> {
        val classes: Sequence<PsiMember> = getRootPsiClasses(bean).asReversed().asSequence()
        return if (bean.psiClass != bean.psiMember) classes + bean.psiMember else classes
    }

    private class ConditionPass(foundBeans: Set<PsiBean>, private val strategies: List<ConditionStrategy>) {
        val active: MutableSet<PsiBean> = foundBeans.toMutableSet()
        val excluded: MutableSet<PsiBean> = mutableSetOf()
        val carrierVerdicts: MutableMap<PsiMember, ConditionVerdict> = mutableMapOf()

        fun check(carrier: PsiMember, dependants: Collection<PsiBean>) {
            ProgressManager.checkCanceled()
            if (dependants.all { excluded.contains(it) }) return

            if (verdictOf(carrier) is ConditionVerdict.Inactive) exclude(dependants)
        }

        fun verdictOf(carrier: PsiMember): ConditionVerdict = carrierVerdicts.getOrPut(carrier) {
            strategies.asSequence().map { it.verdictOf(carrier, active) }.combined()
        }

        fun exclude(dependants: Collection<PsiBean>) {
            excluded.addAll(dependants)
            active.removeAll(dependants.toSet())
        }
    }

    //utils!!! - many usages
    fun getMetaAnnotations(module: Module, annotationFqn: String): MetaAnnotationsHolder {
        val key = CacheKeyStore.getInstance(module.project).getKey<MetaAnnotationsHolder>(annotationFqn)

        return cachedValuesManager.getCachedValue(module, key, {
            CachedValueProvider.Result(
                MetaAnnotationsHolder.of(module, annotationFqn),
                ModificationTrackerManager.getInstance(project).getUastModelAndLibraryTracker()
            )
        }, false)
    }

    private fun isBean(uClass: UClass): Boolean {
        if (AnnotationUtil.isAnnotated(uClass.javaPsi, SpringCoreClasses.COMPONENT, AnnotationUtil.CHECK_HIERARCHY)) {
            return true
        }
        val psiElement = uClass.sourcePsi ?: return false
        val module = ModuleUtilCore.findModuleForPsiElement(psiElement) ?: return false

        return isComponentCandidate(uClass.javaPsi) || getAllActiveBeans(module).contains(uClass.javaPsi)
    }

    //@Deprecated("1 usages")
    fun getBeanMethods(uClass: UClass?): MethodsInfoHolder {
        uClass ?: return MethodsInfoHolder(emptySet())
        return CachedValuesManager.getManager(project).getCachedValue(uClass) {
            CachedValueProvider.Result(
                getBeanMethodsInner(uClass), UastModificationTracker.getInstance(project)
            )
        }
    }

    private fun getBeanMethodsInner(uClass: UClass?): MethodsInfoHolder {
        uClass ?: return MethodsInfoHolder(emptySet())
        val isAopClass = AnnotationUtil.isAnnotated(
            uClass.javaPsi, SpringCoreClasses.AOP_ANNOTATION, AnnotationUtil.CHECK_HIERARCHY
        )
        if (isAopClass || isBean(uClass)) {
            val psiMethods = uClass.methods.asSequence()
                .filter { isPublicAopMethod(it, isAopClass) }
                .mapTo(mutableSetOf()) { it.javaPsi }
            return MethodsInfoHolder(psiMethods)
        }
        return MethodsInfoHolder(emptySet())
    }

    private fun isPublicAopMethod(it: UMethod, isAopClass: Boolean): Boolean {
        return if (isAopClass) it.isPublic && it.isNonStatic else
            it.isPublic && it.isNonStatic && AnnotationUtil.isAnnotated(
                it.javaPsi,
                SpringCoreClasses.AOP_ANNOTATION,
                AnnotationUtil.CHECK_HIERARCHY
            )
    }

    private fun getExtraComponents(module: Module, modulePackagesHolder: RootDataHolder): ProfileSplit {
        return AdditionalBeansDiscoverer.EP_NAME.getExtensions(project).asSequence()
            .flatMap { getFilteredExtraBeans(it, module, modulePackagesHolder) }
            .splitByProfile { it.psiClass }
    }

    private fun getFilteredExtraBeans(
        discoverer: AdditionalBeansDiscoverer, module: Module, rootDataHolder: RootDataHolder
    ): Collection<PsiBean> {
        val extraComponents = discoverer.getExtraComponents(module)
        if (rootDataHolder.isEmpty()) return extraComponents
        return extraComponents.filterTo(mutableSetOf()) { discoverer.additionalFilterBeans(module, it, rootDataHolder) }
    }

    private fun getMutexString(mutexType: MutexType, module: Module): String {
        return when (mutexType) {
            MutexType.SEARCH -> mutexSearchBeans.getOrCreate("search:" + module.name) { "search:" + module.name }
            MutexType.SEARCH_FOR_NATIVE -> mutexSearchBeans
                .getOrCreate("searchNative:" + module.name) { "searchNative:" + module.name }

            MutexType.CONDITIONAL_ON -> mutexConditionalOn
                .getOrCreate("conditionalOn:" + module.name) { "conditionalOn:" + module.name }
        }
    }

    fun getProjectBeans(module: Module): Set<PsiBean> {
        val scope = GlobalSearchScope.moduleWithDependenciesScope(module)
        val modulePackagesHolder = PackageScanService.getInstance(module.project).getAllPackages()
        val annotationPsiClasses = projectScanAnnotations(module, modulePackagesHolder)
        val allModuleWithDependenciesBeans = filterBeansByPackage(
            searchBeanPsiClassesByAnnotations(module, annotationPsiClasses, scope),
            modulePackagesHolder, module
        ).active
        val extraComponents = getExtraComponents(module, modulePackagesHolder).active
        val moduleWithDependenciesBeans = allModuleWithDependenciesBeans + extraComponents
        val importedPsiBeans = getImportedBeans(
            PackageScanService.getInstance(module.project).getBeanRegistrations(),
            module, moduleWithDependenciesBeans.mapTo(mutableSetOf()) { it.psiClass }
        )

        val psiBeans = moduleWithDependenciesBeans + importedPsiBeans
        val methodsPsiBeans = searchComponentPsiClassesByBeanMethods(psiBeans)

        return psiBeans + methodsPsiBeans
    }

    fun isBeanCacheable(uClass: UClass?): Boolean {
        uClass ?: return false
        return CachedValuesManager.getManager(project).getCachedValue(uClass) {
            CachedValueProvider.Result(isBean(uClass), uClass)
        }
    }

    fun searchLibraryBeans(module: Module): List<PsiBean> {
        synchronized(getMutexString(MutexType.SEARCH, module)) {
            return cachedValuesManager.getCachedValue(module) {
                val beans = searchBeanPsiClassesByComponentAnnotationLibraryScopeCached(module).active
                val psiMethods = beans.asSequence()
                    .map { it.psiClass }
                    .filter { it.isValid }
                    .flatMap { getMethodBeans(it) }
                    .filter { isActive(it) }
                    .toSet()
                val extractBeanMethods = extractMethodBeans(psiMethods)

                val value = beans + extractBeanMethods
                CachedValueProvider.Result(
                    value.toList(), ModificationTrackerManager.getInstance(project).getLibraryTracker()
                )
            }
        }
    }

    private fun extractMethodBeans(psiMethods: Collection<PsiMethod>): Set<PsiBean> {
        return psiMethods.asSequence()
            .flatMap { method ->
                method.returnType?.resolvedPsiClass?.let { psiClass ->
                    method.resolveBeanName.asSequence()
                        .map { PsiBean(it, psiClass, method.getQualifierAnnotation(), method) }
                } ?: emptySequence()
            }
            .filter { SpringCoreUtil.isSpringBeanCandidateClass(it.psiClass) }
            .toSet()
    }

    companion object {
        // User message of com.intellij.psi.PsiConsistencyAssertions#assertNoFileTextMismatch.
        private const val FILE_TEXT_MISMATCH_MESSAGE = "File text mismatch"

        fun getInstance(project: Project): SpringSearchService = project.service()
    }
}

data class MethodsInfoHolder(val beanPublicAnnotatedMethods: Set<PsiMethod>) {
    val beanPublicAnnotatedMethodNames: Set<String> = beanPublicAnnotatedMethods.map { it.name }.toSet()
}

private enum class MutexType {
    SEARCH, CONDITIONAL_ON, SEARCH_FOR_NATIVE,
}

object SpringSearchUtils {
    fun findUAnnotation(module: Module, uAnnotations: List<UAnnotation>, annotationFqn: String): UAnnotation? {
        if (uAnnotations.isEmpty()) return null

        val metaAnnotationsHolder = getInstance(module.project).getMetaAnnotations(module, annotationFqn)
        for (annotation in uAnnotations) {
            val psiAnnotation = annotation.javaPsi ?: continue
            if (metaAnnotationsHolder.contains(psiAnnotation)) {
                return annotation
            }
        }
        return null
    }

    fun searchClassInheritors(psiClass: PsiClass): Set<PsiClass> {
        val project = psiClass.project
        return CachedValuesManager.getManager(project).getCachedValue(psiClass) {
            CachedValueProvider.Result(
                ClassInheritorsSearch.search(psiClass).findAll().filterNotNullTo(mutableSetOf()),
                ModificationTrackerManager.getInstance(project).getUastModelAndLibraryTracker()
            )
        }
    }

    fun getBeansPsiMethodsCheckMultipleBean(
        possibleMultipleBeanPsiType: PsiType,
        allBeansPsiMethods: Set<PsiMethod>,
        beanPsiType: PsiType
    ): Collection<PsiMethod> {
        val isMultipleBean = possibleMultipleBeanPsiType.possibleMultipleBean()

        val byExactMatch = allBeansPsiMethods.filterByExactMatch(possibleMultipleBeanPsiType).toSet()
        val byTypeBeanMethods = allBeansPsiMethods.filterByBeanPsiType(beanPsiType).toSet()

        if (isMultipleBean && byExactMatch.isNotEmpty() && byTypeBeanMethods.isEmpty()) {
            // Check if multiple bean has exact type match
            return byExactMatch
        }
        return byTypeBeanMethods
    }

    fun getBeanClass(uBeanElement: UElement, isArray: Boolean = false): PsiClass? {
        if (isArray) {
            return (uBeanElement as? UMethod)?.returnType?.resolvedDeepPsiClass
        }
        return when (uBeanElement) {
            is UMethod -> uBeanElement.returnPsiClass
            is UClass -> uBeanElement.javaPsi
            else -> null
        }
    }

    fun searchReferenceByMethod(
        module: Module,
        method: PsiMethod,
        scope: SearchScope = GlobalSearchScope.moduleWithDependenciesAndLibrariesScope(module)
    ): Collection<PsiReference> {
        return MethodReferencesSearch.search(method, GlobalSearchScopeTestAware.getScope(module, scope), true)
            .findAll()
    }

    fun getComponentClassAnnotations(module: Module): Collection<PsiClass> {
        val project = module.project
        return CachedValuesManager.getManager(project).getCachedValue(module) {
            CachedValueProvider.Result(
                run {
                    val annotations =
                        MetaAnnotationUtil.getAnnotationTypesWithChildren(module, SpringCoreClasses.COMPONENT, false)
                            .toMutableSet()
                    annotations += LibraryClassCache.searchForLibraryClasses(module, JavaEeClasses.RESOURCE.allFqns)
                    return@run annotations
                }.toSet(),
                ModificationTrackerManager.getInstance(project).getUastAnnotationAndLibraryTracker()
            )
        }
    }

    fun getRuntimeBeanClassAnnotations(module: Module): Collection<PsiClass> {
        val runtimeScope = module.getModuleRuntimeScope(true)
        val runtimeAnnotations = listOf(SpringCoreClasses.COMPONENT, SpringCoreClasses.CONFIGURATION_PROPERTIES)
            .mapNotNull { JavaPsiFacade.getInstance(module.project).findClass(it, runtimeScope) }
            .flatMap { ActuatorEndpointKeys.annotationWithChildren(it, runtimeScope) }
        return (getComponentClassAnnotations(module) + getConfigurationPropertiesAnnotations(module) + runtimeAnnotations)
            .distinctBy { it.qualifiedName }
    }

    fun getConfigurationPropertiesAnnotations(module: Module): Collection<PsiClass> {
        val project = module.project
        return CachedValuesManager.getManager(project).getCachedValue(module) {
            CachedValueProvider.Result(
                MetaAnnotationUtil
                    .getAnnotationTypesWithChildren(module, SpringCoreClasses.CONFIGURATION_PROPERTIES, false)
                    .toSet(),
                ModificationTrackerManager.getInstance(project).getUastAnnotationAndLibraryTracker()
            )
        }
    }

    fun getAllReferencesToElement(element: PsiElement): Set<PsiReference> =
        ReferencesSearch.search(element).toSet()

    /**
     * Finds references to [element], also looking into the modules the containing module depends on.
     *
     * [getAllReferencesToElement] relies on the default `ReferencesSearch` scope, which the platform
     * intersects with the element's *use scope*. For a configuration file that use scope is the
     * owning module plus its dependents, which deliberately excludes the modules the owner depends
     * on. A property consumed only from a dependency module therefore looks unused (issue #276).
     *
     * Spring resolves placeholders against the whole application classpath, so both directions of
     * the module graph matter: the dependents scope keeps the previous behaviour, and the
     * dependencies scope adds the modules the configuration file's module depends on. Libraries are
     * excluded on purpose - placeholder usages live in project sources, and this runs on-the-fly.
     *
     * The result is cached on [PsiModificationTracker.MODIFICATION_COUNT] rather than the narrower
     * UAST model tracker used by [getAllReferencesToElement]: `MyUastPsiTreeChangeAdapter` only
     * bumps that tracker for annotations whose owner is a class, field or non-variable method, so
     * editing a placeholder in a **constructor parameter** `@Value` - the most common Spring style -
     * would leave a stale result and keep reporting a warning the edit just fixed.
     *
     * Not covered by a test: the heavy fixture's word index does not pick up in-place document
     * edits, so a reference search after such an edit returns nothing regardless of caching.
     */
    fun getAllReferencesToElementWithDependencies(element: PsiElement): Set<PsiReference> {
        val project = element.project
        val module = ModuleUtilCore.findModuleForPsiElement(element)
            ?: return getAllReferencesToElement(element)

        val key = CacheKeyStore.getInstance(project)
            .getKey<Set<PsiReference>>("ExplytAllReferencesToElementWithDependencies")
        return CachedValuesManager.getManager(project).getCachedValue(element, key, {
            // Deliberately not routed through GlobalSearchScopeTestAware: that helper widens the
            // scope to allScope() under unit tests, which would make the cross-module regression
            // test pass without exercising the production scope.
            val scope = GlobalSearchScope.moduleWithDependenciesScope(module)
                .uniteWith(GlobalSearchScope.moduleWithDependentsScope(module))
            CachedValueProvider.Result(
                ReferencesSearch.search(element, scope, true).toSet(),
                PsiModificationTracker.MODIFICATION_COUNT
            )
        }, false)
    }

    fun getAutowiredFieldAnnotations(module: Module): Collection<PsiClass> {
        val project = module.project
        return CachedValuesManager.getManager(project).getCachedValue(module) {
            val annotations = MetaAnnotationUtil
                .getAnnotationTypesWithChildren(module, SpringCoreClasses.AUTOWIRED, false)
            val annotationsLib = LibraryClassCache.searchForLibraryClasses(
                module, JavaEeClasses.INJECT.allFqns + JavaEeClasses.RESOURCE.allFqns
            )

            CachedValueProvider.Result(
                annotations + annotationsLib, ModificationTrackerManager.getInstance(project).getLibraryTracker()
            )
        }
    }

    fun findAnnotationClassesByQualifiedName(module: Module, qualifiedName: String): Collection<PsiClass> {
        val project = module.project
        val key = CacheKeyStore.getInstance(project).getKey<Collection<PsiClass>>(
            "SpringAnnotationClassesLoaderByQualifiedNameCache(${qualifiedName})"
        )
        return CachedValuesManager.getManager(project).getCachedValue(module, key, {
            CachedValueProvider.Result(
                run {
                    val annotations =
                        MetaAnnotationUtil.getAnnotationTypesWithChildren(module, qualifiedName, false).toMutableSet()
                    annotations += LibraryClassCache.searchForLibraryClasses(module, listOf(qualifiedName))
                    return@run annotations
                },
                ModificationTrackerManager.getInstance(project).getUastModelAndLibraryTracker()
            )
        }, false)
    }

    fun getPsiClasses(psiBeans: Collection<PsiBean>): MutableSet<PsiClass> {
        val result = HashSet<PsiClass>(psiBeans.size)
        for (bean in psiBeans) {
            result.add(bean.psiClass)
            if (bean.psiMember !is PsiClass) {
                bean.psiMember.containingClass?.let { result.add(it) }
            }
        }
        return result
    }
}