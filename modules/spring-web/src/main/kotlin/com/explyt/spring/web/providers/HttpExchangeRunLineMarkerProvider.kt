/*
 * Copyright (c) 2026 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.web.providers

import com.explyt.spring.web.editor.openapi.OpenApiUtils
import com.explyt.spring.web.editor.openapi.OpenApiUtils.getServerFromPath
import com.explyt.spring.web.editor.openapi.OpenApiUtils.isAbsolutePath
import com.explyt.spring.web.inspections.quickfix.AddEndpointToOpenApiIntention.EndpointInfo
import com.explyt.spring.web.util.OpenApiFileUtil.Companion.DEFAULT_SERVER
import com.intellij.execution.lineMarker.RunLineMarkerContributor
import com.intellij.psi.PsiElement
import com.intellij.psi.SmartPointerManager
import org.jetbrains.uast.UMethod
import org.jetbrains.uast.getUParentForIdentifier

class HttpExchangeRunLineMarkerProvider : RunLineMarkerContributor() {
    override fun getInfo(psiElement: PsiElement): Info? {
        if (!OpenApiUtils.isPreviewEditorAvailable()) return null
        val method = getUParentForIdentifier(psiElement) as? UMethod ?: return null
        val route = httpExchangeRoute(method, psiElement, forPreview = true) ?: return null
        if (getServerFromPath(previewPath(route)) == null) return null

        val pointer = SmartPointerManager.createPointer(psiElement)
        return Info(RunInSwaggerAction { pointer.element?.takeIf { it.isValid }?.let(::resolvePreview) })
    }

    private fun resolvePreview(anchor: PsiElement): Pair<List<EndpointInfo>, List<String>>? {
        val method = getUParentForIdentifier(anchor) as? UMethod ?: return null
        val route = httpExchangeRoute(method, anchor, forPreview = true) ?: return null
        val fullPath = previewPath(route)
        val server = getServerFromPath(fullPath) ?: return null
        val path = fullPath.substring(server.length).ifEmpty { "/" }
        val endpoint = httpExchangeEndpoint(method, anchor, route, path).copy(
            hasExplicitServer = isAbsolutePath(route.path) || isAbsolutePath(route.prefix)
        )
        return listOf(endpoint) to listOf(server.removePrefix("/"))
    }

    private fun previewPath(route: HttpExchangeRoute): String = when {
        isAbsolutePath(route.path) -> route.path
        isAbsolutePath(route.prefix) -> "${route.prefix.trimEnd('/')}/${route.path.trimStart('/')}"
        else -> "$DEFAULT_SERVER/${route.prefix}/${route.path}"
    }
}
