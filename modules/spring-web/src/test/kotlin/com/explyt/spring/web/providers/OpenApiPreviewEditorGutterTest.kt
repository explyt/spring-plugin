/*
 * Copyright (c) 2026 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.web.providers

import com.explyt.spring.test.ExplytKotlinLightTestCase
import com.explyt.spring.test.TestLibrary
import com.explyt.spring.web.editor.openapi.OpenApiUtils
import com.explyt.spring.web.service.SpringWebEndpointsSearcher
import com.explyt.spring.web.util.OpenApiFileUtil
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProviders
import com.intellij.execution.lineMarker.RunLineMarkerContributor
import com.intellij.json.psi.JsonFile
import com.intellij.json.psi.JsonProperty
import com.intellij.lang.Language
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.ExtensionTestUtil
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.yaml.psi.YAMLFile
import org.jetbrains.yaml.psi.YAMLKeyValue

class OpenApiPreviewEditorGutterTest : ExplytKotlinLightTestCase() {

    override val libraries: Array<TestLibrary> = arrayOf(TestLibrary.springWebMvc_6_0_7)

    fun testPreviewEditorProviderIsRegisteredWhenJcefIsPresent() {
        assertTrue(
            "spring-web-jcef.xml registers the OpenAPI preview editor provider",
            isPreviewEditorRegistered()
        )
    }

    fun testJavaControllerMethodHasRunInSwaggerGutterWithPreviewEditor() {
        assertTrue(isPreviewEditorRegistered())
        assertTrue(EndpointRunLineMarkerProvider().getInfo(javaControllerMethodName()).hasRunInSwagger())
    }

    fun testJavaControllerMethodHasNoRunInSwaggerGutterWithMalformedAbsolutePath() {
        assertTrue(isPreviewEditorRegistered())
        val provider = EndpointRunLineMarkerProvider()
        val malformed = javaControllerMethodName("http:example")
        assertNull(provider.getInfo(malformed))
    }

    fun testJavaControllerMethodHasRunInSwaggerGutterWithAbsolutePath() {
        assertTrue(isPreviewEditorRegistered())
        val provider = EndpointRunLineMarkerProvider()
        val valid = javaControllerMethodName("https://example.com/pets")
        assertTrue(provider.getInfo(valid).hasRunInSwagger())
    }

    fun testKotlinControllerMethodHasRunInSwaggerGutterWithPreviewEditor() {
        assertTrue(isPreviewEditorRegistered())
        assertTrue(EndpointRunLineMarkerProvider().getInfo(kotlinControllerMethodName()).hasRunInSwagger())
    }

    fun testJaxRsResourceMethodHasRunInSwaggerGutterWithPreviewEditor() {
        assertTrue(isPreviewEditorRegistered())
        assertTrue(JaxRsRunLineMarkerProvider().getInfo(jaxRsResourceMethodName()).hasRunInSwagger())
    }

    fun testYamlOperationHasOpenInUiGutterWithPreviewEditor() {
        assertTrue(isPreviewEditorRegistered())
        assertTrue(YamlRunEndpointLineMarkerProvider().getInfo(yamlOperationKey()).hasOpenInUi())
    }

    fun testJsonOperationHasOpenInUiGutterWithPreviewEditor() {
        assertTrue(isPreviewEditorRegistered())
        assertTrue(JsonRunEndpointLineMarkerProvider().getInfo(jsonOperationKey()).hasOpenInUi())
    }

    fun testJavaControllerMethodHasNoRunInSwaggerGutterWithoutPreviewEditor() {
        val methodName = javaControllerMethodName()
        assertTrue(
            "Precondition: the gutter is shown while the preview editor is registered",
            EndpointRunLineMarkerProvider().getInfo(methodName).hasRunInSwagger()
        )
        maskPreviewEditorProvider()

        assertFalse(
            "Run in Swagger must be hidden without the OpenAPI preview editor",
            EndpointRunLineMarkerProvider().getInfo(methodName).hasRunInSwagger()
        )
    }

    fun testKotlinControllerMethodHasNoRunInSwaggerGutterWithoutPreviewEditor() {
        val methodName = kotlinControllerMethodName()
        assertTrue(
            "Precondition: the gutter is shown while the preview editor is registered",
            EndpointRunLineMarkerProvider().getInfo(methodName).hasRunInSwagger()
        )
        maskPreviewEditorProvider()

        assertFalse(
            "Run in Swagger must be hidden without the OpenAPI preview editor",
            EndpointRunLineMarkerProvider().getInfo(methodName).hasRunInSwagger()
        )
    }

    fun testKotlinControllerClassHasNoRunInSwaggerGutterWithoutPreviewEditor() {
        val className = kotlinControllerClassName()
        assertTrue(
            "Precondition: the gutter is shown while the preview editor is registered",
            ControllerRunLineMarkerProvider().getInfo(className).hasRunInSwagger()
        )
        maskPreviewEditorProvider()

        assertFalse(
            "Run in Swagger must be hidden without the OpenAPI preview editor",
            ControllerRunLineMarkerProvider().getInfo(className).hasRunInSwagger()
        )
    }

    fun testJaxRsResourceMethodHasNoRunInSwaggerGutterWithoutPreviewEditor() {
        val methodName = jaxRsResourceMethodName()
        assertTrue(
            "Precondition: the gutter is shown while the preview editor is registered",
            JaxRsRunLineMarkerProvider().getInfo(methodName).hasRunInSwagger()
        )
        maskPreviewEditorProvider()

        assertFalse(
            "Run in Swagger must be hidden without the OpenAPI preview editor",
            JaxRsRunLineMarkerProvider().getInfo(methodName).hasRunInSwagger()
        )
    }

    fun testYamlOperationHasNoOpenInUiGutterWithoutPreviewEditor() {
        val operationKey = yamlOperationKey()
        assertTrue(
            "Precondition: the gutter is shown while the preview editor is registered",
            YamlRunEndpointLineMarkerProvider().getInfo(operationKey).hasOpenInUi()
        )
        maskPreviewEditorProvider()

        assertFalse(
            "Open in UI must be hidden without the OpenAPI preview editor",
            YamlRunEndpointLineMarkerProvider().getInfo(operationKey).hasOpenInUi()
        )
    }

    fun testJsonOperationHasNoOpenInUiGutterWithoutPreviewEditor() {
        val operationKey = jsonOperationKey()
        assertTrue(
            "Precondition: the gutter is shown while the preview editor is registered",
            JsonRunEndpointLineMarkerProvider().getInfo(operationKey).hasOpenInUi()
        )
        maskPreviewEditorProvider()

        assertFalse(
            "Open in UI must be hidden without the OpenAPI preview editor",
            JsonRunEndpointLineMarkerProvider().getInfo(operationKey).hasOpenInUi()
        )
    }

    fun testRegisteredHttpExchangeSwaggerTracksTheSameActionAfterEdit() {
        val client = addExchangeClient()
        val get = methodAnchor(client, "get")
        val action = registeredSwaggerAction(get)
        assertEquals(listOf("/api/y" to listOf("GET")), routes(action))
        assertEquals(listOf("/api/x" to emptyList<String>()), routes(registeredSwaggerAction(methodAnchor(client, "any"))))

        editMapping(get, "\"/y\"", "\"/updated\"")

        assertEquals(listOf("/api/updated" to listOf("GET")), routes(action))
    }

    fun testRegisteredHttpExchangeNavigationWorksWithoutPreviewEditor() {
        val client = addExchangeClient()
        assertNavigation(methodAnchor(client, "get"), "/api/y", listOf("GET"))
        assertNavigation(methodAnchor(client, "any"), "/api/x", emptyList())
        maskPreviewEditorProvider()
        assertNavigation(methodAnchor(client, "get"), "/api/y", listOf("GET"))
        assertNavigation(methodAnchor(client, "any"), "/api/x", emptyList())
    }

    fun testRegisteredHttpExchangeSwaggerRequiresPreviewEditor() {
        val get = methodAnchor(addExchangeClient(), "get")
        assertEquals(listOf("/api/y" to listOf("GET")), routes(registeredSwaggerAction(get)))

        maskPreviewEditorProvider()

        assertEquals(emptyList<RunInSwaggerAction>(), registeredSwaggerActions(get))
        assertNavigation(get, "/api/y", listOf("GET"))
    }

    fun testRegisteredRetrofitNavigationAndSwaggerWithAndWithoutPreviewEditor() {
        val client = addRetrofitClient()
        val relative = methodAnchor(client, "relative")
        val absolute = methodAnchor(client, "absolute")
        assertNavigation(relative, "/items/{id}", listOf("GET"))
        assertEquals(emptyList<EndpointIconGutterHandler>(), navigationHandlers(absolute))
        assertEquals(listOf("/items/{id}" to listOf("GET")), routes(registeredSwaggerAction(relative)))
        assertEquals(listOf("/v2/items/{id}" to listOf("GET")), routes(registeredSwaggerAction(absolute)))

        maskPreviewEditorProvider()

        assertEquals(emptyList<RunInSwaggerAction>(), registeredSwaggerActions(relative))
        assertEquals(emptyList<RunInSwaggerAction>(), registeredSwaggerActions(absolute))
        assertNavigation(relative, "/items/{id}", listOf("GET"))
    }

    fun testRegisteredRetrofitSwaggerTracksTheSameActionAfterEdit() {
        val relative = methodAnchor(addRetrofitClient(), "relative")
        val action = registeredSwaggerAction(relative)
        assertEquals(listOf("/items/{id}" to listOf("GET")), routes(action))

        editMapping(relative, "\"items/{id}\"", "\"updated/{id}\"")

        assertEquals(listOf("/updated/{id}" to listOf("GET")), routes(action))
    }

    fun testRegisteredJaxRsMethodSwaggerTracksTheSameActionAfterEdit() {
        val method = jaxRsResourceMethodName()
        assertJaxRsApplicationPath()
        val action = registeredSwaggerAction(method)
        assertEquals(listOf("/rest/api/vets" to listOf("GET")), routes(action))

        editMapping(method, "\"/vets\"", "\"/updated\"")

        assertEquals(listOf("/rest/api/updated" to listOf("GET")), routes(action))
    }

    fun testRegisteredJaxRsClassSwaggerTracksTheSameActionAfterEdit() {
        val method = jaxRsResourceMethodName()
        assertJaxRsApplicationPath()
        val action = registeredSwaggerAction(myFixture.findClass("com.example.VetResource").nameIdentifier!!)
        assertEquals(listOf("/rest/api/vets" to listOf("GET")), routes(action))

        editMapping(method, "\"/vets\"", "\"/updated\"")

        assertEquals(listOf("/rest/api/updated" to listOf("GET")), routes(action))
    }

    fun testRegisteredJaxRsMethodRejectsMalformedAbsoluteClassPath() {
        val method = jaxRsResourceMethodName()
        assertEquals(listOf("/rest/api/vets" to listOf("GET")), routes(registeredSwaggerAction(method)))

        editMapping(method, "\"/api\"", "\"http:example\"")

        assertEquals(emptyList<RunInSwaggerAction>(), registeredSwaggerActions(method))
    }

    fun testRegisteredHttpExchangeSwaggerInheritsInterfaceMethod() {
        val client = addExchangeClient()
        val inherited = methodAnchor(client, "any")
        assertEquals(listOf("/api/x" to emptyList<String>()), routes(registeredSwaggerAction(inherited)))

        editMapping(inherited, "@HttpExchange(\"/api\")", "@HttpExchange(url = \"/api\", method = \"POST\")")

        assertEquals(listOf("/api/x" to listOf("POST")), routes(registeredSwaggerAction(inherited)))
        assertEquals(listOf("/api/y" to listOf("GET")), routes(registeredSwaggerAction(methodAnchor(client, "get"))))
        assertNavigation(inherited, "/api/x", emptyList())
    }

    fun testRegisteredHttpExchangeSwaggerRejectsUnreadableMethodUrl() {
        val client = addExchangeClient()
        val method = methodAnchor(client, "get")
        editMapping(method, "@HttpExchange(value = \"/y\", method = \"GET\")", "@HttpExchange(method = \"GET\")")
        assertEquals(listOf("/api" to listOf("GET")), routes(registeredSwaggerAction(method)))

        editMapping(method, "@HttpExchange(method = \"GET\")", "@HttpExchange(value = Missing.URL, method = \"GET\")")

        assertEquals(emptyList<RunInSwaggerAction>(), registeredSwaggerActions(method))
    }

    fun testHttpExchangePreviewWithoutTypeAnnotation() {
        assertExchangePreview("", "/y", "http://localhost:8080")
    }

    fun testHttpExchangePreviewWithoutTypeUrl() {
        assertExchangePreview("@HttpExchange", "/y", "http://localhost:8080")
    }

    fun testHttpExchangePreviewJoinsRelativePrefixOnce() {
        assertExchangePreview("@HttpExchange(\"/api/\")", "/api/y", "http://localhost:8080")
    }

    fun testHttpExchangePreviewUsesAbsolutePrefixServer() {
        assertExchangePreview("@HttpExchange(\"https://example.test:8443/api/\")", "/api/y", "https://example.test:8443")
    }

    fun testHttpExchangePreviewUsesAbsoluteMethodServer() {
        assertExchangePreview("", "/api/y", "https://example.test", "https://example.test/api/y")
    }

    private fun assertExchangePreview(typeMapping: String, path: String, server: String, url: String = "/y") {
        val method = methodAnchor(addExchangeClient(typeMapping, url), "get")
        val action = registeredSwaggerAction(method)
        assertEquals(listOf(path to listOf("GET")), routes(action))
        val resolver = RunInSwaggerAction::class.java.getDeclaredField("resolvePreview").apply { isAccessible = true }
        val preview = (resolver.get(action) as Function0<*>).invoke() as Pair<*, *>
        val endpoints = action.endpoints()
        val util = OpenApiFileUtil.INSTANCE
        val buildContent = OpenApiFileUtil::class.java.getDeclaredMethod(
            "buildContent", List::class.java, List::class.java, List::class.java
        ).apply { isAccessible = true }
        val yaml = buildContent.invoke(util, endpoints, preview.second, util.endpointServersOf(endpoints)) as String
        val document = YAMLMapper().readTree(yaml)
        assertEquals(listOf(path), document.path("paths").fieldNames().asSequence().toList())
        assertEquals(listOf(server), document.path("servers").map { it.path("url").asText() })
        maskPreviewEditorProvider()
        assertTrue(registeredSwaggerActions(method).isEmpty())
        if (server == "http://localhost:8080") assertNavigation(method, path, listOf("GET"))
        else assertTrue(navigationHandlers(method).isEmpty())
    }

    private fun assertJaxRsApplicationPath() {
        assertEquals("/rest", SpringWebEndpointsSearcher.getInstance(project).getJaxRsApplicationPath(module))
    }

    private fun registeredSwaggerActions(anchor: PsiElement): List<RunInSwaggerAction> =
        RunLineMarkerContributor.EXTENSION.allForLanguage(uastLanguage())
            .flatMap { it.getInfo(anchor)?.actions.orEmpty().filterIsInstance<RunInSwaggerAction>() }

    private fun registeredSwaggerAction(anchor: PsiElement): RunInSwaggerAction {
        val actions = registeredSwaggerActions(anchor)
        assertEquals("Registered UAST Run in Swagger actions on ${anchor.text}", 1, actions.size)
        return actions.single()
    }

    private fun navigationHandlers(anchor: PsiElement): List<EndpointIconGutterHandler> {
        val markers = mutableListOf<LineMarkerInfo<*>>()
        LineMarkerProviders.getInstance().allForLanguage(uastLanguage()).forEach {
            it.collectSlowLineMarkers(listOf(anchor), markers)
        }
        return markers.mapNotNull { it.navigationHandler as? EndpointIconGutterHandler }
    }

    private fun assertNavigation(anchor: PsiElement, path: String, methods: List<String>) {
        val handlers = navigationHandlers(anchor)
        assertEquals("Registered endpoint navigation handlers on ${anchor.text}", 1, handlers.size)
        val handler = handlers.single()
        assertEquals(path, handler.endpointInfo.path)
        assertEquals(methods, handler.endpointInfo.requestMethods)
        assertTrue(handler.offersOpenApiDescription)
    }

    private fun uastLanguage(): Language = checkNotNull(Language.findLanguageByID("UAST"))

    private fun routes(action: RunInSwaggerAction): List<Pair<String, List<String>>> =
        action.endpoints().map { it.path to it.requestMethods }

    private fun methodAnchor(owner: PsiClass, name: String): PsiElement =
        owner.findMethodsByName(name, false).single().nameIdentifier!!

    private fun editMapping(anchor: PsiElement, old: String, new: String) {
        val manager = PsiDocumentManager.getInstance(project)
        val document = checkNotNull(manager.getDocument(anchor.containingFile))
        val offset = document.text.indexOf(old)
        assertTrue("Fixture contains $old", offset >= 0)
        WriteCommandAction.runWriteCommandAction(project) { document.replaceString(offset, offset + old.length, new) }
        manager.commitDocument(document)
    }

    private fun addExchangeClient(typeMapping: String = "@HttpExchange(\"/api\")", url: String = "/y"): PsiClass {
        myFixture.addFileToProject(
            "com/example/ExchangeClient.java", """
            package com.example;
            import org.springframework.web.service.annotation.HttpExchange;

            $typeMapping
            public interface ExchangeClient {
                @HttpExchange(value = "$url", method = "GET") String get();
                @HttpExchange("/x") String any();
            }
            """.trimIndent()
        )
        return myFixture.findClass("com.example.ExchangeClient")
    }

    private fun addRetrofitClient(): PsiClass {
        myFixture.addFileToProject(
            "retrofit2/http/GET.java", """
            package retrofit2.http;
            import java.lang.annotation.*;

            @Target(ElementType.METHOD)
            @Retention(RetentionPolicy.RUNTIME)
            public @interface GET { String value() default ""; }
            """.trimIndent()
        )
        myFixture.addFileToProject(
            "com/example/RetrofitClient.java", """
            package com.example;
            import retrofit2.http.GET;

            public interface RetrofitClient {
                @GET("items/{id}") String relative();
                @GET("https://example.test/v2/items/{id}") String absolute();
            }
            """.trimIndent()
        )
        return myFixture.findClass("com.example.RetrofitClient")
    }

    private fun isPreviewEditorRegistered(): Boolean =
        FileEditorProvider.EP_FILE_EDITOR_PROVIDER.extensionList
            .any { it.editorTypeId == OpenApiUtils.OPENAPI_EDITOR_TYPE_ID }

    private fun maskPreviewEditorProvider() {
        assertTrue("Precondition: the preview editor provider is registered before masking", isPreviewEditorRegistered())
        val withoutPreviewEditor = FileEditorProvider.EP_FILE_EDITOR_PROVIDER.extensionList
            .filter { it.editorTypeId != OpenApiUtils.OPENAPI_EDITOR_TYPE_ID }
        ExtensionTestUtil.maskExtensions(FileEditorProvider.EP_FILE_EDITOR_PROVIDER, withoutPreviewEditor, testRootDisposable)
        assertFalse("Precondition: the preview editor provider is masked", isPreviewEditorRegistered())
        assertTrue("Precondition: other editor providers stay registered", withoutPreviewEditor.isNotEmpty())
    }

    private fun RunLineMarkerContributor.Info?.hasRunInSwagger(): Boolean =
        this?.actions.orEmpty().any { it is RunInSwaggerAction }

    private fun RunLineMarkerContributor.Info?.hasOpenInUi(): Boolean =
        this?.actions.orEmpty().any { it.templateText == "Open in UI" }

    private fun javaControllerMethodName(path: String = "/pets"): PsiElement {
        myFixture.addFileToProject(
            "com/example/PetController.java", """
            package com.example;

            import org.springframework.web.bind.annotation.GetMapping;
            import org.springframework.web.bind.annotation.RestController;

            @RestController
            public class PetController {
                @GetMapping("$path")
                public String pets() { return "pets"; }
            }
            """.trimIndent()
        )
        return myFixture.findClass("com.example.PetController")
            .findMethodsByName("pets", false).single().nameIdentifier!!
    }

    private fun kotlinControllerMethodName(): PsiElement {
        addKotlinController()
        val method = myFixture.findClass("com.example.OwnerController").findMethodsByName("owners", false).single()
        return (method.navigationElement as KtNamedFunction).nameIdentifier!!
    }

    private fun kotlinControllerClassName(): PsiElement {
        addKotlinController()
        val controller = myFixture.findClass("com.example.OwnerController")
        return (controller.navigationElement as org.jetbrains.kotlin.psi.KtClass).nameIdentifier!!
    }

    private fun addKotlinController() {
        myFixture.addFileToProject(
            "com/example/OwnerController.kt", """
            package com.example

            import org.springframework.web.bind.annotation.GetMapping
            import org.springframework.web.bind.annotation.RestController

            @RestController
            class OwnerController {
                @GetMapping("/owners")
                fun owners(): String = "owners"
            }
            """.trimIndent()
        )
    }

    private fun jaxRsResourceMethodName(): PsiElement {
        jaxRsAnnotation(
            "HttpMethod",
            "@Target(ElementType.ANNOTATION_TYPE) @Retention(RetentionPolicy.RUNTIME) public @interface HttpMethod { String value(); }"
        )
        jaxRsAnnotation(
            "Path",
            "@Target({ElementType.TYPE, ElementType.METHOD}) @Retention(RetentionPolicy.RUNTIME) public @interface Path { String value(); }"
        )
        jaxRsAnnotation(
            "GET",
            "@Target(ElementType.METHOD) @Retention(RetentionPolicy.RUNTIME) @HttpMethod(\"GET\") public @interface GET {}"
        )
        jaxRsAnnotation(
            "ApplicationPath",
            "@Target(ElementType.TYPE) @Retention(RetentionPolicy.RUNTIME) public @interface ApplicationPath { String value(); }"
        )
        myFixture.addFileToProject("jakarta/ws/rs/core/Application.java", "package jakarta.ws.rs.core; public class Application {}")
        myFixture.addFileToProject(
            "com/example/RestApplication.java", """
            package com.example;
            import jakarta.ws.rs.ApplicationPath;
            import jakarta.ws.rs.core.Application;

            @ApplicationPath("/rest")
            public class RestApplication extends Application {}
            """.trimIndent()
        )
        myFixture.addFileToProject(
            "com/example/VetResource.java", """
            package com.example;

            import jakarta.ws.rs.GET;
            import jakarta.ws.rs.Path;

            @Path("/api")
            public class VetResource {
                @GET
                @Path("/vets")
                public String vets() { return ""; }
            }
            """.trimIndent()
        )
        return myFixture.findClass("com.example.VetResource")
            .findMethodsByName("vets", false).single().nameIdentifier!!
    }

    private fun jaxRsAnnotation(name: String, declaration: String) {
        myFixture.addFileToProject(
            "jakarta/ws/rs/$name.java",
            "package jakarta.ws.rs;\n\nimport java.lang.annotation.*;\n\n$declaration\n"
        )
    }

    private fun yamlOperationKey(): PsiElement {
        val file = myFixture.addFileToProject(
            "openapi.yaml", """
            openapi: "3.0.3"
            info:
              title: "Pets"
              version: "1.0.0"
            paths:
              /pets:
                get:
                  tags:
                    - pets
                  operationId: listPets
            """.trimIndent()
        ) as YAMLFile
        return PsiTreeUtil.findChildrenOfType(file, YAMLKeyValue::class.java)
            .single { it.keyText == "get" }.key!!
    }

    private fun jsonOperationKey(): PsiElement {
        val file = myFixture.addFileToProject(
            "openapi.json", """
            {
              "openapi": "3.0.3",
              "info": { "title": "Pets", "version": "1.0.0" },
              "paths": {
                "/pets": {
                  "get": {
                    "tags": ["pets"],
                    "operationId": "listPets"
                  }
                }
              }
            }
            """.trimIndent()
        ) as JsonFile
        return PsiTreeUtil.findChildrenOfType(file, JsonProperty::class.java)
            .single { it.name == "get" }.nameElement.firstChild
    }
}
