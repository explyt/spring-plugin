/*
 * Copyright (c) 2024 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.util

import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.GlobalSearchScopeUtil
import com.intellij.psi.search.ProjectScope
import org.jetbrains.kotlin.idea.base.projectStructure.hasKotlinJvmRuntime
import org.jetbrains.kotlin.idea.base.util.allScope
import org.jetbrains.kotlin.idea.base.util.projectScope

object ModuleUtil {

    fun findModuleForPsiElement(elements: List<PsiElement>): Module? {
        return elements.firstOrNull()
            ?.let { ModuleUtilCore.findModuleForPsiElement(it) }
    }

    fun findByPsiElement(psiElement: PsiElement): Module? {
        return ModuleUtilCore.findModuleForPsiElement(psiElement)
            ?: psiElement.containingFile?.originalFile?.let { ModuleUtilCore.findModuleForPsiElement(it) }
    }

    fun findModuleOrLibraryOwner(psiElement: PsiElement): Module? {
        return ModuleUtilCore.findModuleForPsiElement(psiElement)
            ?: psiElement.containingFile?.originalFile?.let { ModuleUtilCore.findModuleForPsiElement(it) }
    }

    fun getSourceRootFile(psiElement: PsiElement): VirtualFile? {
        val vf = psiElement.containingFile.virtualFile ?: return null
        val module = ModuleUtilCore.findModuleForPsiElement(psiElement) ?: return null

        return ModuleRootManager.getInstance(module)
            .contentEntries.asSequence()
            .flatMap { contentEntry ->
                contentEntry.sourceFolders.asSequence().mapNotNull { it.file }
            }.filter {
                VfsUtil.isAncestor(it, vf, false)
            }.firstOrNull()
    }

    fun getContentRootFile(psiElement: PsiElement): VirtualFile? {
        return psiElement.project.guessProjectDir()
    }

    fun getOnlyLibrarySearchScope(project: Project): GlobalSearchScope {
        return GlobalSearchScopeUtil.toGlobalSearchScope(
            project.allScope().intersectWith(GlobalSearchScope.notScope(project.projectScope())),
            project
        )
    }

    fun getOnlyLibrarySearchScope(module: Module): GlobalSearchScope {
        return GlobalSearchScopeUtil.toGlobalSearchScope(
            module.moduleWithLibrariesScope.intersectWith(GlobalSearchScope.notScope(module.moduleScope)),
            module.project
        )
    }

    fun getRuntimeLibrarySearchScope(module: Module): GlobalSearchScope =
        module.getModuleRuntimeScope(true).intersectWith(ProjectScope.getLibrariesScope(module.project))

    fun isKotlinModule(module: Module): Boolean {
        val scope = module.getModuleWithDependenciesAndLibrariesScope(false)
        return scope.hasKotlinJvmRuntime(module.project)
    }
}