/*
 * Copyright (c) 2026 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.web.builder.openapi

import com.explyt.spring.test.ExplytKotlinLightTestCase
import com.explyt.spring.test.TestLibrary
import com.explyt.spring.web.inspections.quickfix.AddEndpointToOpenApiIntention.EndpointInfo
import com.explyt.spring.web.providers.EndpointRunLineMarkerProvider
import com.explyt.spring.web.providers.RunInSwaggerAction
import com.explyt.spring.web.util.OpenApiFileUtil
import com.explyt.spring.web.util.SpringWebUtil
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import com.intellij.json.JsonFileType
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiMethod
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.uast.UMethod
import org.jetbrains.uast.toUElement
import org.jetbrains.yaml.YAMLFileType
import org.jetbrains.yaml.YAMLLanguage
import org.jetbrains.yaml.psi.YAMLFile
import org.jetbrains.yaml.psi.YAMLMapping

class OpenApiAnyMethodDocumentTest : ExplytKotlinLightTestCase() {

    override val libraries: Array<TestLibrary> = arrayOf(
        TestLibrary.springContext_6_0_7,
        TestLibrary.springWeb_6_0_7,
    )

    fun testGeneratedDocumentGivesAJavaRouteThatAnswersEveryMethodSevenOperations() {
        addJavaController()

        val endpoint = projectEndpointInfo("com.example.JavaAnyController", "any")

        assertEquals(mapOf("/x" to SPRINGDOC_OPERATIONS), yamlDocumentOperations(endpoint))
        assertEquals(mapOf("/x" to SPRINGDOC_OPERATIONS), jsonDocumentOperations(endpoint))
    }

    fun testGeneratedDocumentGivesAKotlinRouteThatAnswersEveryMethodSevenOperations() {
        addKotlinController()

        val endpoint = projectEndpointInfo("com.example.KotlinAnyController", "any")

        assertEquals(mapOf("/x" to SPRINGDOC_OPERATIONS), yamlDocumentOperations(endpoint))
        assertEquals(mapOf("/x" to SPRINGDOC_OPERATIONS), jsonDocumentOperations(endpoint))
    }

    fun testGeneratedDocumentKeepsTheListedOperationOfAGetMapping() {
        addJavaController()

        val endpoint = endpointInfoOf("com.example.JavaAnyController", "y")
        assertEquals(listOf("GET"), endpoint.requestMethods)

        assertEquals(mapOf("/y" to listOf("get")), yamlDocumentOperations(endpoint))
        assertEquals(mapOf("/y" to listOf("get")), jsonDocumentOperations(endpoint))
    }

    fun testRunInSwaggerOpensOneDocumentWithSevenOperationsForAJavaRoute() {
        addJavaController()
        val method = methodOf("com.example.JavaAnyController", "any")

        val endpoint = runInSwaggerEndpoint(method.nameIdentifier!!)

        assertEquals(mapOf("/x" to SPRINGDOC_OPERATIONS), yamlDocumentOperations(endpoint))
    }

    fun testRunInSwaggerOpensOneDocumentWithSevenOperationsForAKotlinRoute() {
        addKotlinController()
        val method = methodOf("com.example.KotlinAnyController", "any")

        val endpoint = runInSwaggerEndpoint((method.navigationElement as KtNamedFunction).nameIdentifier!!)

        assertEquals(mapOf("/x" to SPRINGDOC_OPERATIONS), yamlDocumentOperations(endpoint))
    }

    fun testRunInSwaggerKeepsTheListedOperationOfAGetMapping() {
        addJavaController()
        val method = methodOf("com.example.JavaAnyController", "y")

        val endpoint = runInSwaggerEndpoint(method.nameIdentifier!!, expectedMethods = listOf("GET"), expectedPath = "/y")

        assertEquals(mapOf("/y" to listOf("get")), yamlDocumentOperations(endpoint))
    }

    fun testYamlDocumentGivesEachVerbOnceWhenAJavaAnyMethodRouteSharesItsPathWithAGetMapping() {
        addJavaSharedPathController()

        val operations = yamlOperations(sharedPathEndpoints("com.example.JavaSharedPathController"))

        assertEquals(setOf("/x"), operations.keys)
        assertEachVerbOnceWithGetFromTheListedHandler(operations.getValue("/x"))
    }

    fun testJsonDocumentGivesEachVerbOnceWhenAJavaAnyMethodRouteSharesItsPathWithAGetMapping() {
        addJavaSharedPathController()

        val operations = strictJsonOperations(sharedPathEndpoints("com.example.JavaSharedPathController"))

        assertEquals(setOf("/x"), operations.keys)
        assertEachVerbOnceWithGetFromTheListedHandler(operations.getValue("/x"))
    }

    fun testYamlDocumentGivesEachVerbOnceWhenAKotlinAnyMethodRouteSharesItsPathWithAGetMapping() {
        addKotlinSharedPathController()

        val operations = yamlOperations(sharedPathEndpoints("com.example.KotlinSharedPathController"))

        assertEquals(setOf("/x"), operations.keys)
        assertEachVerbOnceWithGetFromTheListedHandler(operations.getValue("/x"))
    }

    fun testJsonDocumentGivesEachVerbOnceWhenAKotlinAnyMethodRouteSharesItsPathWithAGetMapping() {
        addKotlinSharedPathController()

        val operations = strictJsonOperations(sharedPathEndpoints("com.example.KotlinSharedPathController"))

        assertEquals(setOf("/x"), operations.keys)
        assertEachVerbOnceWithGetFromTheListedHandler(operations.getValue("/x"))
    }

    fun testDocumentKeepsOneOperationPerListedVerbWhenGetAndPostMappingsShareAPath() {
        addJavaGetAndPostController()
        val get = endpointInfoOf("com.example.JavaGetAndPostController", "read")
        val post = endpointInfoOf("com.example.JavaGetAndPostController", "write")
        assertEquals("/x", get.path)
        assertEquals("/x", post.path)
        assertEquals(listOf("GET"), get.requestMethods)
        assertEquals(listOf("POST"), post.requestMethods)

        val expected = mapOf("/x" to listOf("get" to "read", "post" to "write"))
        assertEquals(expected, yamlOperations(listOf(get, post)))
        assertEquals(expected, strictJsonOperations(listOf(get, post)))
    }

    fun testPreviewFormatsPreserveGetAndPostOnTheSamePath() {
        addJavaGetAndPostController()
        val endpoints = listOf("read", "write").map { endpointInfoOf("com.example.JavaGetAndPostController", it) }
        val yaml = previewDocument(endpoints)
        val json = strictMapper(ObjectMapper()).readTree(
            endpoints.fold(OpenApiBuilderFactory.getOpenApiFileBuilder(JsonFileType.INSTANCE)
                .addServer(OpenApiFileUtil.DEFAULT_SERVER)) { builder, endpoint -> builder.addEndpoint(endpoint) }.toString()
        )
        for (document in listOf(yaml, json)) {
            assertEquals(setOf("/x"), document.path("paths").fieldNames().asSequence().toSet())
            val path = document.at("/paths/~1x")
            assertEquals(setOf("get", "post"), path.fieldNames().asSequence().toSet())
            assertEquals("read", path.at("/get/operationId").asText())
            assertEquals("write", path.at("/post/operationId").asText())
            assertEquals(OpenApiFileUtil.DEFAULT_SERVER, document.at("/servers/0/url").asText())
        }
        assertEquals(yaml, json)
    }

    fun testPreviewPreservesEscapedDescription() {
        addJavaGetAndPostController()
        val description = "Quoted \"value\" and C:\\temp # literal\nsecond line"
        val endpoint = endpointInfoOf("com.example.JavaGetAndPostController", "read").copy(description = description)

        assertEquals(description, previewDocument(listOf(endpoint)).at("/paths/~1x/get/description").asText())
    }

    fun testPreviewPreservesOptionalResponsePayloadType() {
        myFixture.addFileToProject(
            "com/example/OptionalController.java", """
            package com.example;
            import java.util.Optional;
            import org.springframework.web.bind.annotation.GetMapping;
            import org.springframework.web.bind.annotation.RestController;
            @RestController
            public class OptionalController {
                @GetMapping(path = "/name", produces = "application/json")
                public Optional<String> name() { return Optional.of("sample"); }
            }
            """.trimIndent()
        )
        val endpoint = endpointInfoOf("com.example.OptionalController", "name")
        val document = previewDocument(listOf(endpoint))

        assertEquals("string", responseSchema(document, "name").path("type").asText())
    }

    fun testPreviewIncludesNestedJavaObjectFields() {
        addJavaSchemaController()
        val endpoint = endpointInfoOf("com.example.SchemaController", "nested")
        val document = previewDocument(listOf(endpoint))
        val nested = resolveSchema(document, responseSchema(document, "nested")).at("/properties/address")

        assertEquals("string", resolveSchema(document, nested).at("/properties/city/type").asText())
    }

    fun testPreviewSubstitutesInheritedGenericFieldInKotlinDto() {
        myFixture.addFileToProject(
            "com/example/KotlinSchemaController.kt", """
            package com.example
            import org.springframework.web.bind.annotation.GetMapping
            import org.springframework.web.bind.annotation.RestController
            open class Envelope<T>(val payload: T)
            class StringEnvelope : Envelope<String>("sample")
            @RestController
            class KotlinSchemaController {
                @GetMapping("/generic", produces = ["application/json"])
                fun generic(): StringEnvelope = StringEnvelope()
            }
            """.trimIndent()
        )
        val endpoint = endpointInfoOf("com.example.KotlinSchemaController", "generic")
        val document = previewDocument(listOf(endpoint))

        assertEquals("string", resolveSchema(document, responseSchema(document, "generic"))
            .at("/properties/payload/type").asText())
    }

    fun testPreviewKeepsDistinctReferencesForRecursiveAndSameNamedDtos() {
        addJavaSchemaController()
        myFixture.addFileToProject("other/Node.java", "package other; public class Node { public int count; }")
        val endpoints = listOf("recursive", "other").map { endpointInfoOf("com.example.SchemaController", it) }
        val document = previewDocument(endpoints)
        val node = responseSchema(document, "recursive")
        val other = responseSchema(document, "other")
        val nodeRef = node.path("${'$'}ref").asText()
        val otherRef = other.path("${'$'}ref").asText()
        assertTrue("Expected two distinct component refs, got '$nodeRef' and '$otherRef'",
            nodeRef.startsWith("#/components/schemas/") && otherRef.startsWith("#/components/schemas/") && nodeRef != otherRef)
        assertEquals(nodeRef, resolveSchema(document, node).at("/properties/next/${'$'}ref").asText())
        assertEquals("integer", resolveSchema(document, other).at("/properties/count/type").asText())
    }

    fun testPreviewParameterSchemas() {
        val document = typedDocument("search")
        val parameters = document.at("/paths/~1search/get/parameters").associateBy { it.path("name").asText() }
        assertEquals(setOf("count", "names", "mode"), parameters.keys)
        assertEquals("integer", parameters.getValue("count").at("/schema/type").asText())
        assertEquals("array", parameters.getValue("names").at("/schema/type").asText())
        assertEquals("string", parameters.getValue("names").at("/schema/items/type").asText())
        assertEquals(listOf("ON", "OFF"), parameters.getValue("mode").at("/schema/enum").map { it.asText() })
    }

    fun testPreviewMapCollectionResponse() {
        val schema = responseSchema(typedDocument("groups"), "groups")
        assertEquals("object", schema.path("type").asText())
        assertEquals("array", schema.at("/additionalProperties/type").asText())
        assertEquals("integer", schema.at("/additionalProperties/items/type").asText())
    }

    fun testPreviewVoidResponsesHaveNoBody() {
        val document = typedDocument("empty", "wrapped")
        for (name in listOf("empty", "wrapped")) {
            val responses = document.at("/paths/~1$name/get/responses")
            assertEquals(1, responses.size())
            assertFalse("Unexpected content for $name: $responses", responses.single().has("content"))
        }
    }

    private fun typedDocument(vararg methods: String): JsonNode {
        myFixture.addFileToProject("com/example/TypedController.java", """
            package com.example;
            import java.util.List;
            import java.util.Map;
            import org.springframework.http.ResponseEntity;
            import org.springframework.web.bind.annotation.*;
            enum Mode { ON, OFF }
            @RestController
            public class TypedController {
                @GetMapping("/search") public String search(@RequestParam int count,
                    @RequestParam List<String> names, @RequestParam Mode mode) { return ""; }
                @GetMapping("/groups") public Map<String, List<Integer>> groups() { return null; }
                @GetMapping("/empty") public void empty() {}
                @GetMapping("/wrapped") public ResponseEntity<Void> wrapped() { return null; }
            }
        """.trimIndent())
        val endpoints = methods.map { endpointInfoOf("com.example.TypedController", it) }
        val json = OpenApiBuilderFactory.getOpenApiFileBuilder(JsonFileType.INSTANCE)
            .addServer(OpenApiFileUtil.DEFAULT_SERVER)
        endpoints.forEach { json.addEndpoint(it) }
        val yaml = previewDocument(endpoints)
        assertEquals(yaml, strictMapper(ObjectMapper()).readTree(json.toString()))
        return yaml
    }

    private fun addJavaSchemaController() {
        myFixture.addFileToProject(
            "com/example/SchemaController.java", """
            package com.example;
            import org.springframework.web.bind.annotation.GetMapping;
            import org.springframework.web.bind.annotation.RestController;
            @RestController
            public class SchemaController {
                @GetMapping(path = "/nested", produces = "application/json")
                public Customer nested() { return null; }
                @GetMapping(path = "/recursive", produces = "application/json")
                public Node recursive() { return null; }
                @GetMapping(path = "/other", produces = "application/json")
                public other.Node other() { return null; }
            }
            class Customer { public Address address; }
            class Address { public String city; }
            class Node { public Node next; }
            """.trimIndent()
        )
    }

    private fun previewDocument(endpoints: List<EndpointInfo>): JsonNode {
        val preview = OpenApiFileUtil.INSTANCE
        val buildContent = OpenApiFileUtil::class.java.getDeclaredMethod(
            "buildContent", List::class.java, List::class.java, List::class.java
        ).apply { isAccessible = true }
        val text = buildContent.invoke(preview, endpoints, emptyList<String>(), emptyList<String>()) as String
        return strictMapper(ObjectMapper(YAMLFactory())).readTree(text)
    }

    private fun strictMapper(mapper: ObjectMapper): ObjectMapper =
        mapper.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)

    private fun responseSchema(document: JsonNode, path: String): JsonNode =
        document.at("/paths/~1$path/get/responses/200/content/application~1json/schema").also {
            assertTrue("Missing JSON response schema for /$path in $document", it.isObject)
        }

    private fun resolveSchema(document: JsonNode, schema: JsonNode): JsonNode {
        val reference = schema.path("${'$'}ref").asText()
        return if (reference.startsWith("#/")) document.at(reference.removePrefix("#")) else schema
    }

    private fun sharedPathEndpoints(className: String): List<EndpointInfo> {
        val any = endpointInfoOf(className, "any")
        val listed = endpointInfoOf(className, "listed")
        assertEquals("Precondition: the any-method handler path", "/x", any.path)
        assertEquals("Precondition: the listed handler path", "/x", listed.path)
        assertEquals("Precondition: the any-method handler declares no method", emptyList<String>(), any.requestMethods)
        assertEquals("Precondition: the listed handler declares GET", listOf("GET"), listed.requestMethods)
        return listOf(any, listed)
    }

    private fun assertEachVerbOnceWithGetFromTheListedHandler(operations: List<Pair<String, String?>>) {
        assertEquals(
            "Each springdoc verb must appear exactly once under /x: $operations",
            SPRINGDOC_OPERATIONS.associateWith { 1 },
            operations.groupingBy { it.first }.eachCount(),
        )
        val handlerByVerb = operations.toMap()
        assertEquals("GET dispatches to the @GetMapping handler", "listed", handlerByVerb["get"])
        SPRINGDOC_OPERATIONS.filter { it != "get" }.forEach { verb ->
            assertEquals("$verb belongs to the any-method handler", "any", handlerByVerb[verb])
        }
    }

    private fun yamlOperations(endpoints: List<EndpointInfo>): Map<String, List<Pair<String, String?>>> {
        val text = endpoints.fold(
            OpenApiBuilderFactory.getOpenApiFileBuilder(YAMLFileType.YML).addServer(OpenApiFileUtil.DEFAULT_SERVER)
        ) { builder, endpoint -> builder.addEndpoint(endpoint) }.toString()
        val file = PsiFileFactory.getInstance(project).createFileFromText("check.yaml", YAMLLanguage.INSTANCE, text) as YAMLFile
        assertFalse("The generated document must be valid YAML:\n$text", PsiTreeUtil.hasErrorElements(file))
        val paths = (file.documents.single().topLevelValue as YAMLMapping).getKeyValueByKey("paths")!!.value as YAMLMapping
        return paths.keyValues.associate { pathItem ->
            pathItem.keyText to (pathItem.value as? YAMLMapping)?.keyValues?.map { operation ->
                operation.keyText to (operation.value as? YAMLMapping)?.getKeyValueByKey("operationId")?.valueText
            }.orEmpty()
        }
    }

    private fun strictJsonOperations(endpoints: List<EndpointInfo>): Map<String, List<Pair<String, String?>>> {
        val text = endpoints.fold(
            OpenApiBuilderFactory.getOpenApiFileBuilder(JsonFileType.INSTANCE).addServer(OpenApiFileUtil.DEFAULT_SERVER)
        ) { builder, endpoint -> builder.addEndpoint(endpoint) }.toString()
        val paths = ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).readTree(text)["paths"]
        return paths.fieldNames().asSequence().associateWith { path ->
            paths[path].fieldNames().asSequence().map { verb -> verb to paths[path][verb]["operationId"]?.asText() }.toList()
        }
    }

    private fun projectEndpointInfo(className: String, methodName: String): EndpointInfo {
        val endpoint = endpointInfoOf(className, methodName)
        assertEquals("/x", endpoint.path)
        assertEquals("Precondition: the mapping declares no method", emptyList<String>(), endpoint.requestMethods)
        return endpoint
    }

    private fun endpointInfoOf(className: String, methodName: String): EndpointInfo {
        val method = methodOf(className, methodName).toUElement() as UMethod
        return SpringWebUtil.getEndpointInfo(method) ?: error("$className.$methodName is not an endpoint")
    }

    private fun runInSwaggerEndpoint(
        identifier: PsiElement,
        expectedMethods: List<String> = emptyList(),
        expectedPath: String = "/x",
    ): EndpointInfo {
        val action = EndpointRunLineMarkerProvider().getInfo(identifier)?.actions
            ?.filterIsInstance<RunInSwaggerAction>()?.single()
            ?: error("No Run in Swagger action on ${identifier.text}")
        val endpoint = action.endpoints().single()
        assertEquals(expectedPath, endpoint.path)
        assertEquals("Precondition: the declared methods of ${identifier.text}", expectedMethods, endpoint.requestMethods)
        return endpoint
    }

    private fun yamlDocumentOperations(endpoint: EndpointInfo): Map<String, List<String>> {
        val text = OpenApiBuilderFactory.getOpenApiFileBuilder(YAMLFileType.YML)
            .addServer(OpenApiFileUtil.DEFAULT_SERVER)
            .addEndpoint(endpoint)
            .toString()
        val file = PsiFileFactory.getInstance(project).createFileFromText("check.yaml", YAMLLanguage.INSTANCE, text) as YAMLFile
        assertFalse("The generated document must be valid YAML:\n$text", PsiTreeUtil.hasErrorElements(file))
        val paths = (file.documents.single().topLevelValue as YAMLMapping).getKeyValueByKey("paths")!!.value as YAMLMapping
        return paths.keyValues.associate { pathItem ->
            pathItem.keyText to (pathItem.value as? YAMLMapping)?.keyValues?.mapNotNull { it.keyText }.orEmpty()
        }
    }

    private fun jsonDocumentOperations(endpoint: EndpointInfo): Map<String, List<String>> {
        val text = OpenApiBuilderFactory.getOpenApiFileBuilder(JsonFileType.INSTANCE)
            .addServer(OpenApiFileUtil.DEFAULT_SERVER)
            .addEndpoint(endpoint)
            .toString()
        val paths = ObjectMapper().readTree(text)["paths"]
        return paths.fieldNames().asSequence().associateWith { paths[it].fieldNames().asSequence().toList() }
    }

    private fun methodOf(className: String, methodName: String): PsiMethod =
        JavaPsiFacade.getInstance(project).findClass(className, GlobalSearchScope.allScope(project))
            ?.findMethodsByName(methodName, false)?.single()
            ?: error("$className.$methodName is not in the fixture")

    private fun addJavaController() {
        myFixture.addFileToProject(
            "com/example/JavaAnyController.java", """
            package com.example;

            import org.springframework.web.bind.annotation.GetMapping;
            import org.springframework.web.bind.annotation.RequestMapping;
            import org.springframework.web.bind.annotation.RestController;

            @RestController
            public class JavaAnyController {
                @RequestMapping("/x")
                public String any() { return "any"; }

                @GetMapping("/y")
                public String y() { return "y"; }
            }
            """.trimIndent()
        )
    }

    private fun addJavaSharedPathController() {
        myFixture.addFileToProject(
            "com/example/JavaSharedPathController.java", """
            package com.example;

            import org.springframework.web.bind.annotation.GetMapping;
            import org.springframework.web.bind.annotation.RequestMapping;
            import org.springframework.web.bind.annotation.RestController;

            @RestController
            public class JavaSharedPathController {
                @RequestMapping("/x")
                public String any() { return "any"; }

                @GetMapping("/x")
                public String listed() { return "listed"; }
            }
            """.trimIndent()
        )
    }

    private fun addKotlinSharedPathController() {
        myFixture.addFileToProject(
            "com/example/KotlinSharedPathController.kt", """
            package com.example

            import org.springframework.web.bind.annotation.GetMapping
            import org.springframework.web.bind.annotation.RequestMapping
            import org.springframework.web.bind.annotation.RestController

            @RestController
            class KotlinSharedPathController {
                @RequestMapping("/x")
                fun any(): String = "any"

                @GetMapping("/x")
                fun listed(): String = "listed"
            }
            """.trimIndent()
        )
    }

    private fun addJavaGetAndPostController() {
        myFixture.addFileToProject(
            "com/example/JavaGetAndPostController.java", """
            package com.example;

            import org.springframework.web.bind.annotation.GetMapping;
            import org.springframework.web.bind.annotation.PostMapping;
            import org.springframework.web.bind.annotation.RestController;

            @RestController
            public class JavaGetAndPostController {
                @GetMapping("/x")
                public String read() { return "read"; }

                @PostMapping("/x")
                public String write() { return "write"; }
            }
            """.trimIndent()
        )
    }

    private fun addKotlinController() {
        myFixture.addFileToProject(
            "com/example/KotlinAnyController.kt", """
            package com.example

            import org.springframework.web.bind.annotation.RequestMapping
            import org.springframework.web.bind.annotation.RestController

            @RestController
            class KotlinAnyController {
                @RequestMapping("/x")
                fun any(): String = "any"
            }
            """.trimIndent()
        )
    }
}

private val SPRINGDOC_OPERATIONS = listOf("get", "post", "put", "patch", "delete", "options", "head")
