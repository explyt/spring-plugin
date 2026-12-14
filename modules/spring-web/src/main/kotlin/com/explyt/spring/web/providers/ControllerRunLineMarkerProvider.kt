/*
 * Copyright (c) 2024 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.web.providers

import com.explyt.spring.core.service.MetaAnnotationsHolder
import com.explyt.spring.web.SpringWebBundle
import com.explyt.spring.web.SpringWebClasses
import com.explyt.spring.web.util.HandlerMethods
import com.explyt.spring.web.editor.openapi.OpenApiUtils
import com.explyt.spring.web.editor.openapi.OpenApiUtils.isAbsolutePath
import com.explyt.spring.web.inspections.quickfix.AddEndpointToOpenApiIntention.EndpointInfo
import com.explyt.spring.web.util.SpringWebUtil
import com.explyt.util.ExplytPsiUtil.isMetaAnnotatedBy
import com.intellij.codeInsight.AnnotationUtil
import com.intellij.execution.lineMarker.RunLineMarkerContributor
import com.intellij.icons.AllIcons
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.psi.PsiElement
import com.intellij.psi.SmartPointerManager
import org.jetbrains.uast.UClass
import org.jetbrains.uast.getUParentForIdentifier

class ControllerRunLineMarkerProvider : RunLineMarkerContributor() {

    override fun getInfo(psiElement: PsiElement): Info? {
        if (!OpenApiUtils.isPreviewEditorAvailable()) return null
        val uClass = getUParentForIdentifier(psiElement) as? UClass ?: return null
        val psiClass = uClass.javaPsi

        if (!SpringWebUtil.isSpringWebProject(psiElement.project)) return null

        if (ModuleUtilCore.findModuleForPsiElement(psiElement) == null) return null
        if (!SpringWebUtil.isRequestHandlerClass(psiClass)) return null

        val pointer = SmartPointerManager.createPointer(psiElement)
        return Info(
            AllIcons.RunConfigurations.TestState.Run,
            arrayOf(RunInSwaggerAction { pointer.element?.takeIf { it.isValid }?.let(::resolvePreview) }),
            { SpringWebBundle.message("explyt.web.run.linemarker.swagger.title") }
        )
    }

    private fun resolvePreview(element: PsiElement): Pair<List<EndpointInfo>, List<String>>? {
        val uClass = getUParentForIdentifier(element) as? UClass ?: return null
        val psiClass = uClass.javaPsi
        val module = ModuleUtilCore.findModuleForPsiElement(element) ?: return null
        if (!SpringWebUtil.isRequestHandlerClass(psiClass)) return null
        val isFeignClient = psiClass.isMetaAnnotatedBy(SpringWebClasses.FEIGN_CLIENT)
        val requestMappingMah = MetaAnnotationsHolder.of(module, SpringWebClasses.REQUEST_MAPPING)

        val prefixes = HandlerMethods.requestMappingPrefixes(psiClass, requestMappingMah)
        val requestMappingServers = prefixes.filter { isAbsolutePath(it) }
        val feignClientServers = if (isFeignClient) {
            val feignClientMah = MetaAnnotationsHolder.of(module, SpringWebClasses.FEIGN_CLIENT)
            feignClientMah.getAnnotationMemberValues(psiClass, setOf("url"))
                .mapNotNull { AnnotationUtil.getStringAttributeValue(it) }
        } else {
            emptyList()
        }

        val prefix = prefixes.firstOrNull { !isAbsolutePath(it) } ?: ""
        val endpointInfos = uClass.methods
            .mapNotNull { SpringWebUtil.getEndpointInfo(it, prefix) }
            .filter { !isAbsolutePath(it.path) }

        return endpointInfos to (requestMappingServers + feignClientServers)
    }

}

