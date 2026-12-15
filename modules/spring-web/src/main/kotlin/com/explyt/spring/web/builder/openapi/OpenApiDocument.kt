/*
 * Copyright (c) 2026 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.web.builder.openapi

import com.explyt.spring.web.inspections.quickfix.AddEndpointToOpenApiIntention.EndpointInfo
import com.explyt.spring.web.loader.EndpointVerbs
import com.explyt.spring.web.util.SpringWebUtil.PathArgumentInfo
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator
import com.intellij.openapi.progress.ProgressManager

internal enum class OpenApiDocumentFormat {
    JSON, YAML
}

internal class OpenApiDocument private constructor(private val value: Map<String, Any>) {
    fun serialize(format: OpenApiDocumentFormat): String = when (format) {
        OpenApiDocumentFormat.JSON -> jsonWriter.writeValueAsString(value)
        OpenApiDocumentFormat.YAML -> yamlWriter.writeValueAsString(value)
    }

    companion object {
        private val jsonWriter by lazy { ObjectMapper().writerWithDefaultPrettyPrinter() }
        private val yamlWriter by lazy {
            ObjectMapper(
                YAMLFactory.builder()
                    .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
                    .enable(YAMLGenerator.Feature.INDENT_ARRAYS_WITH_INDICATOR)
                    .build()
            ).writer()
        }

        fun assemble(endpoints: Collection<EndpointInfo>, servers: Collection<String>): OpenApiDocument {
            val schemas = OpenApiDocumentSchemas()
            val paths = endpoints.groupBy { it.path }.mapValues { (_, handlers) ->
                val listedVerbs = handlers.flatMap { it.requestMethods }
                buildMap {
                    for (handler in handlers) {
                        ProgressManager.checkCanceled()
                        for (verb in EndpointVerbs.openApiMethodsOf(handler.requestMethods, listedVerbs)) {
                            val key = verb.lowercase()
                            if (key !in this) put(key, operation(handler, schemas))
                        }
                    }
                }
            }
            return OpenApiDocument(buildMap {
                put("openapi", "3.1.0")
                put("info", mapOf("version" to "1.0.0", "title" to "API"))
                if (servers.isNotEmpty()) put("servers", servers.map { mapOf("url" to it) })
                put("paths", paths)
                if (schemas.components.isNotEmpty()) put("components", mapOf("schemas" to schemas.components))
            })
        }

        private fun operation(endpoint: EndpointInfo, schemas: OpenApiDocumentSchemas): Map<String, Any> = buildMap {
            put("tags", listOf(endpoint.tag))
            put("operationId", endpoint.methodName)
            put("description", endpoint.description.ifBlank { endpoint.methodName })
            val parameters = buildList {
                for (parameter in endpoint.pathVariables) add(schemas.parameter("path", parameter))
                for (parameter in endpoint.requestParameters) add(schemas.parameter("query", parameter))
                for (parameter in endpoint.requestHeaders) add(schemas.parameter("header", parameter))
            }
            if (parameters.isNotEmpty()) put("parameters", parameters)
            endpoint.requestBodyInfo?.let { body ->
                put("requestBody", mapOf(
                    "description" to body.name,
                    "required" to body.isRequired,
                    "content" to content(endpoint.consumes, schemas.schema(body.typeFqn, endpoint.psiElement))
                ))
            }
            val response = buildMap<String, Any> {
                put("description", "Ok")
                when (endpoint.returnTypeFqn) {
                    "void", "java.lang.Void", "kotlin.Unit" -> Unit
                    else -> put("content", content(endpoint.produces, schemas.schema(endpoint.returnTypeFqn, endpoint.psiElement)))
                }
            }
            put("responses", mapOf("200" to response))
        }

        private fun OpenApiDocumentSchemas.parameter(position: String, parameter: PathArgumentInfo): Map<String, Any> = mapOf(
            "name" to parameter.name,
            "in" to position,
            "description" to parameter.name,
            "required" to (position == "path" || parameter.isRequired),
            "schema" to buildMap {
                putAll(schema(parameter.typeFqn, parameter.psiElement))
                parameter.defaultValue?.takeIf { it.isNotBlank() }?.let { put("default", it) }
            }
        )

        private fun content(mediaTypes: Collection<String>, schema: Map<String, Any>): Map<String, Any> =
            mediaTypes.ifEmpty { listOf("application/json") }.associateWith { mapOf("schema" to schema) }
    }
}
