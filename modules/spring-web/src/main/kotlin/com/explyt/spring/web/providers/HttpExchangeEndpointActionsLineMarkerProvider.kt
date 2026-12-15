/*
 * Copyright (c) 2024 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.web.providers

import com.explyt.spring.core.SpringIcons
import com.explyt.spring.core.service.MetaAnnotationsHolder
import com.explyt.spring.web.SpringWebBundle
import com.explyt.spring.web.SpringWebClasses
import com.explyt.spring.web.editor.openapi.OpenApiUtils
import com.explyt.spring.web.inspections.quickfix.AddEndpointToOpenApiIntention.EndpointInfo
import com.explyt.spring.web.util.HandlerSignature
import com.explyt.spring.web.util.HttpExchanges
import com.explyt.spring.web.util.HttpExchanges.Mapped
import com.explyt.spring.web.util.SpringWebUtil
import com.explyt.util.ExplytPsiUtil.isMetaAnnotatedBy
import com.explyt.util.ExplytUastUtil.getCommentText
import com.explyt.util.lowercaseFirstChar
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProviderDescriptor
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import org.jetbrains.uast.UMethod
import org.jetbrains.uast.getUParentForIdentifier

class HttpExchangeEndpointActionsLineMarkerProvider : LineMarkerProviderDescriptor() {

    override fun getName(): String? = null
    override fun getLineMarkerInfo(element: PsiElement) = null

    override fun collectSlowLineMarkers(
        elements: MutableList<out PsiElement>,
        result: MutableCollection<in LineMarkerInfo<*>>
    ) {
        result += elements.mapNotNull { getLineMarkerFor(it) }
    }

    private fun getLineMarkerFor(psiElement: PsiElement): LineMarkerInfo<PsiElement>? {
        ProgressManager.checkCanceled()

        val uMethod = getUParentForIdentifier(psiElement) as? UMethod ?: return null
        val route = httpExchangeRoute(uMethod, psiElement) ?: return null
        if (OpenApiUtils.isAbsolutePath(route.path) || OpenApiUtils.isAbsolutePath(route.prefix)) return null
        val endpointElement = httpExchangeEndpoint(uMethod, psiElement, route, "${route.prefix}/${route.path}")

        return LineMarkerInfo(
            psiElement,
            psiElement.textRange,
            SpringIcons.ReadAccess,
            { SpringWebBundle.message("explyt.spring.web.gutter.endpoint.actions.tooltip") },
            EndpointIconGutterHandler(endpointElement),
            GutterIconRenderer.Alignment.RIGHT,
            { SpringWebBundle.message("explyt.spring.web.gutter.endpoint.actions.icon.accessible") }
        )
    }

}

internal data class HttpExchangeRoute(
    val path: String,
    val prefix: String,
    val methods: List<String>,
    val tag: String
)

internal fun httpExchangeRoute(method: UMethod, anchor: PsiElement, forPreview: Boolean = false): HttpExchangeRoute? {
    val psiMethod = method.javaPsi
    val module = ModuleUtilCore.findModuleForPsiElement(anchor) ?: return null
    if (!psiMethod.isMetaAnnotatedBy(SpringWebClasses.HTTP_EXCHANGE)) return null
    val psiClass = psiMethod.containingClass ?: return null
    val className = psiClass.name ?: return null
    val exchangeMah = MetaAnnotationsHolder.of(module, SpringWebClasses.HTTP_EXCHANGE)
    val exchange = HttpExchanges.exchangeOf(psiMethod, exchangeMah) as? Mapped ?: return null
    val typeExchange = HttpExchanges.exchangeOf(psiClass, exchangeMah) as? Mapped ?: return null
    if (forPreview && (exchange.urls.isEmpty() || typeExchange.urls.isEmpty())) return null
    val methods = if (forPreview) {
        exchange.methods.filter(String::isNotBlank).ifEmpty { typeExchange.methods.filter(String::isNotBlank) }
    } else exchange.methods
    return HttpExchangeRoute(
        exchange.urls.firstOrNull().orEmpty(),
        typeExchange.urls.firstOrNull().orEmpty(),
        methods,
        className.lowercaseFirstChar()
    )
}

internal fun httpExchangeEndpoint(
    uMethod: UMethod, anchor: PsiElement, route: HttpExchangeRoute, path: String
): EndpointInfo {
    val psiMethod = uMethod.javaPsi
    val description = uMethod.comments.firstOrNull()?.getCommentText() ?: ""
    val returnTypeFqn = SpringWebUtil.getTypeFqn(HandlerSignature.declaredReturnType(psiMethod), psiMethod.language)
    return EndpointInfo(
        SpringWebUtil.simplifyUrl(path),
        route.methods,
        anchor,
        uMethod.name,
        route.tag,
        description,
        returnTypeFqn,
        SpringWebUtil.collectPathVariables(psiMethod),
        SpringWebUtil.collectRequestParameters(psiMethod),
        SpringWebUtil.getRequestBodyInfo(psiMethod),
        SpringWebUtil.collectRequestHeaders(psiMethod)
    )
}
