/*
 * Copyright (c) 2024 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.web.providers

import com.explyt.spring.web.editor.openapi.OpenApiUtils
import com.explyt.spring.web.editor.openapi.OpenApiUtils.getServerFromPath
import com.explyt.spring.web.editor.openapi.OpenApiUtils.isAbsolutePath
import com.explyt.spring.web.inspections.quickfix.AddEndpointToOpenApiIntention.EndpointInfo
import com.explyt.spring.web.util.HandlerSignature
import com.explyt.spring.web.util.OpenApiFileUtil.Companion.DEFAULT_SERVER
import com.explyt.spring.web.util.SpringWebUtil
import com.explyt.spring.web.util.SpringWebUtil.collectRetrofitArgumentInfos
import com.explyt.spring.web.util.SpringWebUtil.getRetrofitHttpMethod
import com.explyt.spring.web.util.SpringWebUtil.getTypeFqn
import com.explyt.spring.web.util.SpringWebUtil.removeParams
import com.explyt.spring.web.util.SpringWebUtil.simplifyUrl
import com.explyt.util.ExplytUastUtil.getCommentText
import com.intellij.execution.lineMarker.RunLineMarkerContributor
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.psi.SmartPointerManager
import org.jetbrains.uast.UMethod
import org.jetbrains.uast.getUParentForIdentifier

class RetrofitRunLineMarkerProvider : RunLineMarkerContributor() {

    override fun getInfo(psiElement: PsiElement): Info? {
        if (!OpenApiUtils.isPreviewEditorAvailable()) return null
        if (!SpringWebUtil.isSpringWebProject(psiElement.project)) return null
        val uMethod = getUParentForIdentifier(psiElement) as? UMethod ?: return null
        val method = uMethod.javaPsi
        val module = ModuleUtilCore.findModuleForPsiElement(method) ?: return null
        val (path) = getRetrofitHttpMethod(method, module) ?: return null
        if (isAbsolutePath(path) && getServerFromPath(path) == null) return null

        val pointer = SmartPointerManager.createPointer(psiElement)
        return Info(RunInSwaggerAction { pointer.element?.takeIf { it.isValid }?.let(::resolvePreview) })
    }

    private fun resolvePreview(element: PsiElement): Pair<List<EndpointInfo>, List<String>>? {
        val uMethod = getUParentForIdentifier(element) as? UMethod ?: return null
        val psiMethod = uMethod.javaPsi
        val module = ModuleUtilCore.findModuleForPsiElement(psiMethod) ?: return null

        val (path, requestMethod) = getRetrofitHttpMethod(psiMethod, module) ?: return null
        val fullPath = if (isAbsolutePath(path)) path else "$DEFAULT_SERVER/$path"

        val serverPart = getServerFromPath(fullPath) ?: return null
        val server = if (serverPart.startsWith('/')) serverPart.substring(1) else serverPart
        val apiPart = if (serverPart.length == fullPath.length) "/" else fullPath.substring(serverPart.length)

        val endpointInfo = getMethodEndpointInfo(uMethod, module, apiPart, requestMethod) ?: return null

        return listOf(endpointInfo) to listOf(server)
    }

    private fun getMethodEndpointInfo(
        uMethod: UMethod,
        module: Module,
        apiPath: String,
        requestMethod: String
    ): EndpointInfo? {
        ProgressManager.checkCanceled()

        val psiMethod = uMethod.javaPsi

        val requestMethods = listOf(requestMethod)
        if (requestMethods.isEmpty()) return null

        val fullPath = simplifyUrl(removeParams(apiPath))
        val description = uMethod.comments.firstOrNull()?.getCommentText() ?: ""
        val returnTypeFqn = getTypeFqn(HandlerSignature.declaredReturnType(psiMethod), psiMethod.language)

        val argumentInfos = collectRetrofitArgumentInfos(psiMethod, module)

        return EndpointInfo(
            fullPath,
            requestMethods,
            psiMethod,
            uMethod.name,
            "default",
            description,
            returnTypeFqn,
            argumentInfos.pathParameters,
            argumentInfos.queryParameters,
            null,
            argumentInfos.headerParameters
        )
    }

}