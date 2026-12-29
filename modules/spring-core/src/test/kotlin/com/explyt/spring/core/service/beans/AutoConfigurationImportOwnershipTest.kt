/*
 * Copyright (c) 2026 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.service.beans


import com.explyt.spring.test.ExplytMultiModuleTestCase
import com.explyt.spring.test.TestLibrary
import com.explyt.spring.core.service.PackageScanService
import com.explyt.spring.core.service.SpringSearchServiceFacade

import com.intellij.psi.JavaPsiFacade

import com.intellij.psi.search.GlobalSearchScope

class AutoConfigurationImportOwnershipTest : ExplytMultiModuleTestCase() {

    override val libraries: Array<TestLibrary> = arrayOf(TestLibrary.springBootAutoConfigure_3_1_1)

    fun testImportedConfigurationFromUnrelatedSiblingIsNotRegisteredForApplication() {
        val application = addFileToModule(
            module,
            "com/explyt/app/App.kt",
            """
            package com.explyt.app

            import org.springframework.boot.autoconfigure.SpringBootApplication

            @SpringBootApplication
            class App
            """.trimIndent()
        )
        val sibling = addStandaloneModule("sibling")
        addFileToModule(
            sibling,
            "com/explyt/sibling/SiblingConfiguration.java",
            """
            package com.explyt.sibling;

            import org.springframework.context.annotation.Bean;
            import org.springframework.context.annotation.Configuration;

            @Configuration
            public class SiblingConfiguration {
                @Bean
                public SiblingBean siblingBean() { return new SiblingBean(); }
            }

            class SiblingBean {}
            """.trimIndent()
        )
        addFileToModule(
            sibling,
            "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports",
            "com.explyt.sibling.SiblingConfiguration\n"
        )

        val applicationClass = JavaPsiFacade.getInstance(project)
            .findClass("com.explyt.app.App", GlobalSearchScope.projectScope(project))
        assertNotNull("Application source must resolve", applicationClass)
        assertTrue("Sibling configuration must resolve", JavaPsiFacade.getInstance(project)
            .findClass("com.explyt.sibling.SiblingConfiguration", GlobalSearchScope.projectScope(project)) != null)

        val records = SpringSearchServiceFacade.getInstance(project)
            .getBeanSnapshot(applicationClass!!, BeanSourcePreference.STATIC)
            .records

        assertFalse(
            "An unrelated sibling import must not become an application bean: ${records.map { it.name }}",
            records.any { it.name == "siblingBean" }
        )
    }

    fun testPlainConfigurationImportIsRegisteredForApplication() {
        val application = addFileToModule(
            module,
            "com/explyt/app/App.kt",
            """
            package com.explyt.app

            import org.springframework.boot.autoconfigure.SpringBootApplication

            @SpringBootApplication
            class App
            """.trimIndent()
        )
        addFileToModule(
            module,
            "com/explyt/autoconfig/PlainConfiguration.java",
            """
            package com.explyt.autoconfig;

            import org.springframework.context.annotation.Bean;
            import org.springframework.context.annotation.Configuration;

            @Configuration
            public class PlainConfiguration {
                @Bean
                public PlainImportedBean plainImportedBean() { return new PlainImportedBean(); }
            }

            class PlainImportedBean {}
            """.trimIndent()
        )
        val imports = addFileToModule(
            module,
            "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports",
            "com.explyt.autoconfig.PlainConfiguration\n"
        )
        val configuration = JavaPsiFacade.getInstance(project)
            .findClass("com.explyt.autoconfig.PlainConfiguration", GlobalSearchScope.projectScope(project))

assertTrue("Import candidate must be present", imports.text.contains("com.explyt.autoconfig.PlainConfiguration"))
        assertNotNull("Plain configuration must resolve", configuration)
assertTrue("Plain configuration must be active in application scope", configuration!!.hasAnnotation("org.springframework.context.annotation.Configuration"))
        assertTrue(
            "Boot-valid plain import must be registered: ${PackageScanService.getInstance(project).getAllPackages().importQualified}",
            configuration.qualifiedName in PackageScanService.getInstance(project).getAllPackages().importQualified
        )

        val records = SpringSearchServiceFacade.getInstance(project)
            .getBeanSnapshot(JavaPsiFacade.getInstance(project).findClass("com.explyt.app.App", GlobalSearchScope.projectScope(project)) ?: error("Application must resolve"), BeanSourcePreference.STATIC)
            .records

        assertTrue(
            "A plain configuration import must contribute its active bean: ${records.map { it.name }}",
            records.any { it.name == "plainImportedBean" }
        )
    }

    fun testMetaAnnotatedConfigurationImportIsRegisteredForApplication() {
        val application = addFileToModule(
            module,
            "com/explyt/app/App.kt",
            """
            package com.explyt.app

            import org.springframework.boot.autoconfigure.SpringBootApplication

            @SpringBootApplication
            class App
            """.trimIndent()
        )
        addFileToModule(
            module,
            "com/explyt/autoconfig/MetaConfiguration.java",
            """
            package com.explyt.autoconfig;

            import java.lang.annotation.ElementType;
            import java.lang.annotation.Retention;
            import java.lang.annotation.RetentionPolicy;
            import java.lang.annotation.Target;
            import org.springframework.context.annotation.Bean;
            import org.springframework.context.annotation.Configuration;

            @Configuration
            @Target(ElementType.TYPE)
            @Retention(RetentionPolicy.RUNTIME)
            @interface ImportedConfiguration {}

            @ImportedConfiguration
            public class MetaConfiguration {
                @Bean
                public MetaImportedBean metaImportedBean() { return new MetaImportedBean(); }
            }

            class MetaImportedBean {}
            """.trimIndent()
        )
        val imports = addFileToModule(
            module,
            "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports",
            "com.explyt.autoconfig.MetaConfiguration\n"
        )
        val configuration = JavaPsiFacade.getInstance(project)
            .findClass("com.explyt.autoconfig.MetaConfiguration", GlobalSearchScope.projectScope(project))

assertTrue("Import candidate must be present", imports.text.contains("com.explyt.autoconfig.MetaConfiguration"))
        assertNotNull("Meta-annotated configuration must resolve", configuration)
assertTrue("Meta-annotated configuration must be active in application scope", configuration!!.hasAnnotation("com.explyt.autoconfig.ImportedConfiguration"))
        assertTrue(
            "Boot-valid meta-annotated import must be registered: ${PackageScanService.getInstance(project).getAllPackages().importQualified}",
            configuration.qualifiedName in PackageScanService.getInstance(project).getAllPackages().importQualified
        )

        val records = SpringSearchServiceFacade.getInstance(project)
            .getBeanSnapshot(JavaPsiFacade.getInstance(project).findClass("com.explyt.app.App", GlobalSearchScope.projectScope(project)) ?: error("Application must resolve"), BeanSourcePreference.STATIC)
            .records

        assertTrue(
            "A meta-annotated configuration import must contribute its active bean: ${records.map { it.name }}",
            records.any { it.name == "metaImportedBean" }
        )
    }
}
