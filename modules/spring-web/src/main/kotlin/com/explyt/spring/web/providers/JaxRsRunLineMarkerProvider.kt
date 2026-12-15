/*
 * Copyright (c) 2024 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.web.providers

import com.explyt.spring.core.util.SpringCoreUtil.isMapWithStringKey
import com.explyt.spring.web.SpringWebBundle
import com.explyt.spring.web.WebEeClasses
import com.explyt.spring.web.editor.openapi.OpenApiUtils
import com.explyt.spring.web.inspections.quickfix.AddEndpointToOpenApiIntention.EndpointInfo
import com.explyt.spring.web.editor.openapi.OpenApiUtils.getServerFromPath
import com.explyt.spring.web.editor.openapi.OpenApiUtils.isAbsolutePath
import com.explyt.spring.web.service.SpringWebEndpointsSearcher
import com.explyt.spring.web.util.HandlerSignature
import com.explyt.spring.web.util.OpenApiFileUtil.Companion.DEFAULT_SERVER
import com.explyt.spring.web.util.SpringWebUtil
import com.explyt.spring.web.util.SpringWebUtil.PathArgumentInfo
import com.explyt.spring.web.util.SpringWebUtil.getTypeFqn
import com.explyt.spring.web.util.SpringWebUtil.simplifyUrl
import com.explyt.util.ExplytPsiUtil.isMetaAnnotatedBy
import com.explyt.util.ExplytPsiUtil.isOptional
import com.intellij.codeInsight.AnnotationUtil
import com.intellij.execution.lineMarker.RunLineMarkerContributor
import com.intellij.icons.AllIcons
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiParameter
import com.intellij.psi.SmartPointerManager
import org.jetbrains.uast.UClass
import org.jetbrains.uast.UMethod
import org.jetbrains.uast.getContainingUClass
import org.jetbrains.uast.getUParentForIdentifier

class JaxRsRunLineMarkerProvider : RunLineMarkerContributor() {

    override fun getInfo(psiElement: PsiElement): Info? {
        if (!OpenApiUtils.isPreviewEditorAvailable()) return null
        val uParent = getUParentForIdentifier(psiElement) ?: return null
        when (uParent) {
            is UMethod -> {
                val method = uParent.javaPsi
                if (!isResourceMethod(method)) return null
                val module = ModuleUtilCore.findModuleForPsiElement(method) ?: return null
                val path = SpringWebUtil.getJaxRsPaths(method, module).firstOrNull() ?: return null
                val absolutePath = if (isAbsolutePath(path)) path
                else getAbsoluteClassPath(getClassPrefix(uParent.getContainingUClass()?.javaPsi, module), path)
                if (absolutePath != null && getServerFromPath(absolutePath) == null) return null
            }
            is UClass -> {
                if (!uParent.javaPsi.isMetaAnnotatedBy(WebEeClasses.JAX_RS_PATH.allFqns)) return null
                ModuleUtilCore.findModuleForPsiElement(uParent.javaPsi) ?: return null
            }
            else -> return null
        }

        val pointer = SmartPointerManager.createPointer(psiElement)
        return Info(
            AllIcons.RunConfigurations.TestState.Run,
            arrayOf(RunInSwaggerAction {
                when (val current = pointer.element?.takeIf { it.isValid }?.let(::getUParentForIdentifier)) {
                    is UMethod -> resolvePreview(current)
                    is UClass -> resolvePreview(current)
                    else -> null
                }
            }),
            { SpringWebBundle.message("explyt.web.run.linemarker.swagger.title") }
        )
    }

    private fun isResourceMethod(method: PsiMethod): Boolean =
        method.isMetaAnnotatedBy(WebEeClasses.JAX_RS_PATH.allFqns)
            || method.isMetaAnnotatedBy(WebEeClasses.JAX_RS_HTTP_METHOD.allFqns)

    private fun resolvePreview(uMethod: UMethod): Pair<List<EndpointInfo>, List<String>>? {
        val psiMethod = uMethod.javaPsi
        if (!isResourceMethod(psiMethod)) return null
        val module = ModuleUtilCore.findModuleForPsiElement(psiMethod) ?: return null
        val fullPath = SpringWebUtil.getJaxRsPaths(psiMethod, module).asSequence()
            .map { if (isAbsolutePath(it)) it else getFullPath(it, module, uMethod) }
            .firstOrNull() ?: return null

        val serverPart = getServerFromPath(fullPath) ?: return null
        val server = if (serverPart.startsWith('/')) serverPart.substring(1) else serverPart
        val apiPart = if (serverPart.length == fullPath.length) "/" else fullPath.substring(serverPart.length)
        val endpointInfo = JaxRsEndpointActionsLineMarkerProvider
            .getEndpointInfo(apiPart, uMethod, module) ?: return null

        return listOf(endpointInfo) to listOf(server)
    }

    private fun getFullPath(path: String, module: Module, uMethod: UMethod): String {
        val prefix = getClassPrefix(uMethod.getContainingUClass()?.javaPsi, module).orEmpty()
        getAbsoluteClassPath(prefix, path)?.let { return it }
        val applicationPath = SpringWebEndpointsSearcher.getInstance(module.project).getJaxRsApplicationPath(module)
        val simplifyUrl = simplifyUrl("$applicationPath/$prefix/$path")
        val fullPath = if (simplifyUrl.startsWith('/')) simplifyUrl.substring(1) else simplifyUrl
        return "$DEFAULT_SERVER/$fullPath"
    }

    private fun getAbsoluteClassPath(prefix: String?, path: String): String? =
        prefix?.takeIf(::isAbsolutePath)?.let { simplifyUrl("$it/$path") }

    private fun getClassPrefix(javaPsiClass: PsiClass?, module: Module): String? {
        val pathTargetClass = WebEeClasses.JAX_RS_PATH.getTargetClass(module)
        return if (javaPsiClass != null && javaPsiClass.isMetaAnnotatedBy(pathTargetClass)) {
            SpringWebUtil.getJaxRsPaths(javaPsiClass, module).firstOrNull()
        } else null
    }

    private fun resolvePreview(uClass: UClass): Pair<List<EndpointInfo>, List<String>>? {
        val psiClass = uClass.javaPsi
        if (!psiClass.isMetaAnnotatedBy(WebEeClasses.JAX_RS_PATH.allFqns)) return null

        val module = ModuleUtilCore.findModuleForPsiElement(psiClass) ?: return null

        val jaxRsPaths = SpringWebUtil.getJaxRsPaths(psiClass, module)
        val servers = jaxRsPaths.filter { isAbsolutePath(it) }

        val endpointInfos = uClass.methods
            .mapNotNull { JaxRsEndpointActionsLineMarkerProvider.getEndpointInfo(it) }

        return endpointInfos.takeIf { it.isNotEmpty() }?.let { it to servers }
    }

    companion object {
        const val VALUE = "value"

        fun getRequestBodyInfo(psiMethod: PsiMethod, requestMethods: List<String>): PathArgumentInfo? {
            if (requestMethods.size == 1 && requestMethods[0].lowercase() == "get") return null
            val bodyParams = HandlerSignature.requestParameters(psiMethod).filter { it.isUnannotated() }

            for (param in bodyParams) {
                val paramType = param.type
                val isMap = paramType.isMapWithStringKey()
                val isOptional = !isMap && paramType.isOptional
                val typeFqn = getTypeFqn(paramType, psiMethod.language)

                return PathArgumentInfo(
                    param.name,
                    param,
                    !isOptional,
                    isMap,
                    typeFqn
                )
            }
            return null
        }

        /**
         * Whether a parameter carries no binding annotation. A Kotlin parameter always carries the nullability
         * annotation its light method synthesizes, which says nothing about how the request binds it.
         */
        private fun PsiParameter.isUnannotated(): Boolean =
            annotations.all { it.qualifiedName in NULLABILITY_ANNOTATIONS }

        private val NULLABILITY_ANNOTATIONS = setOf(AnnotationUtil.NOT_NULL, AnnotationUtil.NULLABLE)
    }

}
