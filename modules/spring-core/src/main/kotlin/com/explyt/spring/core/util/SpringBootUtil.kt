/*
 * Copyright (c) 2024 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.util

import com.explyt.spring.core.util.SpringCoreUtil.SPRING_BOOT_MAVEN
import com.explyt.spring.core.util.SpringCoreUtil.SPRING_CORE_MAVEN
import com.intellij.java.library.JavaLibraryUtil
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.util.Key
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.psi.PsiElement
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.util.text.VersionComparatorUtil


private const val SPRING_BOOT_STARTER_SUFFIX = "-starter"
private const val SPRING_BOOT_MAIN_STARTER = "spring-boot-starter"
private const val SPRING_BOOT_KAFKA = "spring-kafka"
private const val SPRING_BOOT_2_VERSION = "2.0"
private const val SPRING_BOOT_3_VERSION = "3.0"
private const val SPRING_BOOT_3_4_VERSION = "3.4"
private const val SPRING_BOOT_4_VERSION = "4.0"
private val SPRING_CORE_VERSION_KEY = Key.create<CachedValue<String?>>("explyt.spring.core.version")

object SpringBootUtil {

    @RequiresReadLock
    fun getSpringBootVersion(psiElement: PsiElement): String {
        val module = ModuleUtilCore.findModuleForPsiElement(psiElement) ?: return ""
        return getSpringBootVersion(module)
    }

    @RequiresReadLock
    fun getSpringBootVersion(module: Module): String =
        CachedValuesManager.getManager(module.project).getCachedValue(module) {
            val libraryVersion = JavaLibraryUtil.getLibraryVersion(module, SPRING_BOOT_MAVEN) ?: ""
            CachedValueProvider.Result.create(
                libraryVersion,
                ProjectRootManager.getInstance(module.project)
            )
        }

    @RequiresReadLock
    fun isBelowSpringBoot3(module: Module): Boolean {
        val version = getSpringBootVersion(module)
        if (version.isEmpty()) return false
        return VersionComparatorUtil.compare(version, SPRING_BOOT_3_VERSION) < 0
    }

    @RequiresReadLock
    fun getSpringCoreVersion(module: Module): String? =
        CachedValuesManager.getManager(module.project).getCachedValue(module, SPRING_CORE_VERSION_KEY, {
            CachedValueProvider.Result.create(
                JavaLibraryUtil.getLibraryVersion(module, SPRING_CORE_MAVEN),
                ProjectRootManager.getInstance(module.project)
            )
        }, false)

    @RequiresReadLock
    fun getSpringCoreMajorVersion(module: Module): Int? =
        getSpringCoreVersion(module)?.substringBefore('.')?.toIntOrNull()

    @RequiresReadLock
    fun isAtLeastSpringBoot2(psiElement: PsiElement): Boolean {
        val version = getSpringBootVersion(psiElement)
        if (version.isEmpty()) return false
        return VersionComparatorUtil.compare(version, SPRING_BOOT_2_VERSION) >= 0
    }

    /**
     * Returns `true` when the detected Spring Boot version is 3.0 or later.
     * Many Spring Boot 3.0 migration rules (Jakarta EE namespace, configuration-property renames, etc.)
     * only apply to projects running on Spring Boot 3+.
     * Since Spring Boot 3.0 `@ConstructorBinding` is no longer needed at the type level and a single-constructor
     * `@ConfigurationProperties` class is bound through its constructor automatically.
     */
    @RequiresReadLock
    fun isAtLeastSpringBoot3(psiElement: PsiElement): Boolean {
        val version = getSpringBootVersion(psiElement)
        if (version.isEmpty()) return false
        return VersionComparatorUtil.compare(version, SPRING_BOOT_3_VERSION) >= 0
    }

    /**
     * Returns `true` when the detected Spring Boot version is 3.4 or later.
     * Spring Boot 3.4 upgrades to Spring Framework 6.2, which is where the bean-override annotations
     * (`@MockitoBean`, `@MockitoSpyBean`, `@TestBean`) appear and where their Spring Boot predecessors are
     * deprecated for removal, so 3.4 opens the window in which such a migration can already be applied.
     */
    @RequiresReadLock
    fun isAtLeastSpringBoot34(psiElement: PsiElement): Boolean {
        val version = getSpringBootVersion(psiElement)
        if (version.isEmpty()) return false
        return VersionComparatorUtil.compare(version, SPRING_BOOT_3_4_VERSION) >= 0
    }

    /**
     * Returns `true` when the detected Spring Boot version is 4.0 or later.
     */
    @RequiresReadLock
    fun isAtLeastSpringBoot4(psiElement: PsiElement): Boolean {
        val version = getSpringBootVersion(psiElement)
        if (version.isEmpty()) return false
        return VersionComparatorUtil.compare(version, SPRING_BOOT_4_VERSION) >= 0
    }

    @RequiresReadLock
    fun getSpringBootStartersInfo(psiElement: PsiElement): Pair<String?, List<String>>? {
        val module = ModuleUtilCore.findModuleForPsiElement(psiElement) ?: return null
        val entries = ModuleRootManager.getInstance(module).orderEntries()
        val libraries = mutableListOf<String>()
        var buildTool: String? = null
        entries.forEachLibrary {
            val name = it?.name ?: return@forEachLibrary true
            if (buildTool == null) {
                buildTool = getBuildToolName(name)
            }
            if (name.contains(":$SPRING_BOOT_MAIN_STARTER:")) return@forEachLibrary true
            if (name.contains(":$SPRING_BOOT_KAFKA:")) {
                libraries.add(SPRING_BOOT_KAFKA)
            } else if (name.contains(SPRING_BOOT_STARTER_SUFFIX)) {
                val starterArtifactId = name.split(":").reversed()
                    .firstOrNull { part -> part.contains(SPRING_BOOT_STARTER_SUFFIX) }
                starterArtifactId?.let { libraries.add(it) }
            }
            true
        }
        return buildTool to libraries
    }
}

private const val GRADLE = "Gradle"
private const val MAVEN = "Maven"

private fun getBuildToolName(libraryName: String): String? {
    val buildToolPrefix = libraryName.split(":").firstOrNull() ?: return null
    return if (buildToolPrefix.contains(GRADLE, true)) {
        GRADLE
    } else if (buildToolPrefix.contains(MAVEN, true)) {
        MAVEN
    } else null
}
