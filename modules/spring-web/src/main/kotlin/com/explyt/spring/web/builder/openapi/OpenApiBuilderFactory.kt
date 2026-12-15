/*
 * Copyright (c) 2024 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.web.builder.openapi

import com.explyt.spring.web.inspections.quickfix.AddEndpointToOpenApiIntention.EndpointInfo
import com.intellij.json.JsonFileType
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import org.jetbrains.yaml.YAMLFileType

object OpenApiBuilderFactory {

    fun getOpenApiFileBuilder(type: FileType): OpenApiFileBuilder {
        val format = when (type) {
            is JsonFileType -> OpenApiDocumentFormat.JSON
            is YAMLFileType -> OpenApiDocumentFormat.YAML
            else -> throw UnknownFileTypeException(type)
        }
        return DocumentBuilder(type, format)
    }

    private class DocumentBuilder(private val type: FileType, private val format: OpenApiDocumentFormat) :
        OpenApiFileBuilder() {

        private val endpoints = linkedSetOf<EndpointInfo>()
        private val servers = linkedSetOf<String>()

        override fun addEndpoint(endpoint: EndpointInfo): OpenApiFileBuilder = apply { endpoints.add(endpoint) }

        override fun addServer(serverUrl: String): OpenApiFileBuilder = apply { servers.add(serverUrl) }

        override fun toFile(filename: String, project: Project): PsiFile =
            PsiFileFactory.getInstance(project).createFileFromText("$filename.${type.defaultExtension}", type, toString())

        override fun build() {
            builder.setLength(0)
            builder.append(OpenApiDocument.assemble(endpoints, servers).serialize(format))
        }
    }

    class UnknownFileTypeException(type: FileType) : RuntimeException("${type.name} is not supported")

}