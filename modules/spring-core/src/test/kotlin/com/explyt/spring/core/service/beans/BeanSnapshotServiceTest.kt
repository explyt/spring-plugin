/*
 * Copyright (c) 2026 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.service.beans

import com.explyt.spring.core.externalsystem.model.BeanSearch
import com.explyt.spring.core.externalsystem.model.SpringBeanData
import com.explyt.spring.core.externalsystem.model.SpringBeanType
import com.explyt.spring.core.externalsystem.setting.NativeProjectSettings
import com.explyt.spring.core.externalsystem.setting.NativeSettings
import com.explyt.spring.core.externalsystem.utils.Constants.SYSTEM_ID
import com.explyt.spring.core.service.PackageScanService
import com.explyt.spring.core.service.SpringSearchServiceFacade
import com.explyt.spring.core.tracker.ModificationTrackerManager
import com.explyt.spring.test.ExplytKotlinLightTestCase
import com.explyt.spring.test.TestLibrary
import com.explyt.util.ExplytAnnotationUtil.getStringMemberValues
import com.intellij.openapi.externalSystem.model.DataNode
import com.intellij.openapi.externalSystem.model.ProjectKeys
import com.intellij.openapi.externalSystem.model.internal.InternalExternalProjectInfo
import com.intellij.openapi.externalSystem.model.project.ProjectData
import com.intellij.openapi.externalSystem.service.project.manage.ExternalProjectsDataStorage
import com.intellij.openapi.externalSystem.util.ExternalSystemApiUtil
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiMethod
import com.intellij.psi.search.GlobalSearchScope

/**
 * The snapshot must come from **one** chosen model.
 *
 * Two loaded applications declare beans of the same type, so a reader that merges their roots and filters
 * afterwards returns an answer that looks correct and names the wrong application's bean. These tests pin the
 * isolation at the boundary the query actually crosses: the facade.
 */
class BeanSnapshotServiceTest : ExplytKotlinLightTestCase() {

    override val libraries: Array<TestLibrary> = arrayOf(TestLibrary.springBootAutoConfigure_3_1_1)

    private val linkedPaths = mutableListOf<String>()

    override fun tearDown() {
        try {
            val settings = ExternalSystemApiUtil.getSettings(project, SYSTEM_ID)
            linkedPaths.forEach { settings.unlinkExternalProject(it) }
            linkedPaths.clear()
        } finally {
            super.tearDown()
        }
    }

    fun testNativeSnapshotAnswersFromTheSelectedRootOnly() {
        val appA = applicationClass("AppA", "com.explyt.demo.a")
        val appB = applicationClass("AppB", "com.explyt.demo.b")
        installNativeRoot(appA, "clockA")
        installNativeRoot(appB, "clockB")
        assertEquals(
            "Precondition: both roots must be loaded, otherwise isolation is proven vacuously",
            2, NativeBeanSnapshotReader(project).contexts().size
        )

        val snapshot = SpringSearchServiceFacade.getInstance(project)
            .getBeanSnapshot(appA, BeanSourcePreference.NATIVE)

        assertEquals(listOf("clockA"), snapshot.records.map { it.name })
        assertEquals(true, snapshot.records.single().primary)
        assertEquals(BeanModelSource.NATIVE_SNAPSHOT, snapshot.selection.source)
    }

    fun testStaticSnapshotRefreshesWhenImportsResourceChangesWithoutGlobalInvalidation() {
        val application = applicationClass("App", "com.explyt.demo.app")
        myFixture.addFileToProject(
            "com/explyt/demo/autoconfig/FirstAutoConfiguration.java",
            """
            package com.explyt.demo.autoconfig;

            import org.springframework.boot.autoconfigure.AutoConfiguration;
            import org.springframework.context.annotation.Bean;

            @AutoConfiguration
            public class FirstAutoConfiguration {
                @Bean
                public FirstImportedBean firstImportedBean() { return new FirstImportedBean(); }
            }

            class FirstImportedBean {}
            """.trimIndent()
        )
        myFixture.addFileToProject(
            "com/explyt/demo/autoconfig/SecondAutoConfiguration.java",
            """
            package com.explyt.demo.autoconfig;

            import org.springframework.boot.autoconfigure.AutoConfiguration;
            import org.springframework.context.annotation.Bean;

            @AutoConfiguration
            public class SecondAutoConfiguration {
                @Bean
                public SecondImportedBean secondImportedBean() { return new SecondImportedBean(); }
            }

            class SecondImportedBean {}
            """.trimIndent()
        )
        val imports = myFixture.addFileToProject(
            "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports",
            "com.explyt.demo.autoconfig.FirstAutoConfiguration\n"
        )
        val firstClass = JavaPsiFacade.getInstance(project)
            .findClass("com.explyt.demo.autoconfig.FirstAutoConfiguration", GlobalSearchScope.projectScope(project))
        val secondClass = JavaPsiFacade.getInstance(project)
            .findClass("com.explyt.demo.autoconfig.SecondAutoConfiguration", GlobalSearchScope.projectScope(project))
        assertNotNull("Precondition: first import class must resolve", firstClass)
        assertNotNull("Precondition: second import class must resolve", secondClass)
        assertTrue("Precondition: imports resource must contain first class", imports.text.contains("FirstAutoConfiguration"))

        val packageScanService = PackageScanService.getInstance(project)
        val before = packageScanService.getAllPackages()
        assertTrue("Precondition: first import must be registered", "com.explyt.demo.autoconfig.FirstAutoConfiguration" in before.importQualified)
        assertFalse("Precondition: second import must not be registered", "com.explyt.demo.autoconfig.SecondAutoConfiguration" in before.importQualified)
        assertTrue("Precondition: first bean must be in the initial static model", staticSnapshot(application).records.any { it.name == "firstImportedBean" })

        val document = FileDocumentManager.getInstance().getDocument(imports.virtualFile)
        assertNotNull("Precondition: imports resource must have a document", document)
        WriteCommandAction.runWriteCommandAction(project) {
            document!!.setText("com.explyt.demo.autoconfig.SecondAutoConfiguration\n")
            PsiDocumentManager.getInstance(project).commitDocument(document)
            FileDocumentManager.getInstance().saveDocument(document)
        }

        assertEquals("com.explyt.demo.autoconfig.SecondAutoConfiguration\n", imports.text)
        val after = packageScanService.getAllPackages()
        assertTrue("Added import must be visible without invalidateAll()", "com.explyt.demo.autoconfig.SecondAutoConfiguration" in after.importQualified)
        assertFalse("Removed import must disappear without invalidateAll()", "com.explyt.demo.autoconfig.FirstAutoConfiguration" in after.importQualified)
        val afterRecords = staticSnapshot(application).records.map { it.name }
        assertTrue("Added import must update the static model: $afterRecords", "secondImportedBean" in afterRecords)
        assertFalse("Removed import must update the static model: $afterRecords", "firstImportedBean" in afterRecords)
    }

    fun testStaticSnapshotParsesBootCompatibleTrailingImportsComments() {
        val application = applicationClass("App", "com.explyt.demo.app")
        myFixture.addFileToProject(
            "com/explyt/demo/autoconfig/CommentedAutoConfiguration.java",
            """
            package com.explyt.demo.autoconfig;

            import org.springframework.boot.autoconfigure.AutoConfiguration;
            import org.springframework.context.annotation.Bean;

            @AutoConfiguration
            public class CommentedAutoConfiguration {
                @Bean
                public CommentedImportedBean commentedImportedBean() { return new CommentedImportedBean(); }
            }

            class CommentedImportedBean {}
            """.trimIndent()
        )
        val imports = myFixture.addFileToProject(
            "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports",
            "com.explyt.demo.autoconfig.CommentedAutoConfiguration # Boot comment\n"
        )
        val configuration = JavaPsiFacade.getInstance(project)
            .findClass("com.explyt.demo.autoconfig.CommentedAutoConfiguration", GlobalSearchScope.projectScope(project))
        assertNotNull("Precondition: commented import class must resolve", configuration)
        assertTrue("Precondition: imports resource must preserve trailing comment", imports.text.contains(" # Boot comment"))

        val imported = PackageScanService.getInstance(project).getAllPackages().importQualified
        assertTrue("Boot-compatible trailing comment must not hide the import: $imported", "com.explyt.demo.autoconfig.CommentedAutoConfiguration" in imported)
        assertTrue("Commented import must contribute to the static model", staticSnapshot(application).records.any { it.name == "commentedImportedBean" })
    }

    fun testStaticSnapshotIncludesProjectAutoConfigurationBeans() {
        val application = applicationClass("App", "com.explyt.demo.app")
        val imports = myFixture.addFileToProject(
            "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports",
            "com.explyt.demo.autoconfig.ProjectAutoConfiguration\n"
        )
        myFixture.addFileToProject("application.properties", "feature.noop=false")

        val autoConfiguration = myFixture.addFileToProject(
            "com/explyt/demo/autoconfig/ProjectAutoConfiguration.java",
            """
            package com.explyt.demo.autoconfig;

            import org.springframework.boot.autoconfigure.AutoConfiguration;
            import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
            import org.springframework.context.annotation.Bean;

            @AutoConfiguration
            public class ProjectAutoConfiguration {
                @Bean
                public ActiveProjectBean activeProjectBean() { return new ActiveProjectBean(); }

                @Bean
                @ConditionalOnProperty(name = "feature.noop", havingValue = "true")
                public NoOpBean noOpBean() { return new NoOpBean(); }
            }

            class ActiveProjectBean {}
            class NoOpBean {}
            """.trimIndent()
        )
        val outsideScan = myFixture.addFileToProject(
            "com/explyt/demo/outside/OutsideComponent.java",
            """
            package com.explyt.demo.outside;

            @org.springframework.stereotype.Component
            public class OutsideComponent {}
            """.trimIndent()
        )
        val autoConfigurationClass = JavaPsiFacade.getInstance(project)
            .findClass("com.explyt.demo.autoconfig.ProjectAutoConfiguration", GlobalSearchScope.projectScope(project))
        val outsideScanClass = JavaPsiFacade.getInstance(project)
            .findClass("com.explyt.demo.outside.OutsideComponent", GlobalSearchScope.projectScope(project))


        assertTrue("Precondition: imports must register auto-configuration", imports.text.contains("ProjectAutoConfiguration"))
        assertNotNull("Precondition: auto-configuration must resolve", autoConfigurationClass)
        assertTrue("Precondition: annotation must resolve", autoConfigurationClass!!.hasAnnotation("org.springframework.boot.autoconfigure.AutoConfiguration"))
        assertNotNull("Precondition: outside component must resolve", outsideScanClass)

        assertTrue("Precondition: outside component is a stereotype", outsideScan.text.contains("@org.springframework.stereotype.Component"))
        assertEquals("Precondition: application package", "com.explyt.demo.app", application.qualifiedName!!.substringBeforeLast('.'))

        ModificationTrackerManager.getInstance(project).invalidateAll()
        val snapshot = staticSnapshot(application)
        val active = snapshot.records.map { it.name }.toSet()
        val inactive = snapshot.inactiveRecords.associateBy { it.name }

        assertTrue("Active project @Bean must be present, got $active", "activeProjectBean" in active)
        assertEquals("Inactive conditional bean must have a verdict", BeanConditionState.INACTIVE, inactive["noOpBean"]?.condition?.state)
        assertTrue("Outside-scan stereotype must be absent, got $active", "outsideComponent" !in active)


    }


    /**
     * A `@Bean` whose type belongs to the JDK still has a declaration in the project.
     *
     * Deriving the module from the bean *type* loses it - `java.time.Clock` is not in any module - so the record
     * is anchored on the factory method instead.
     */
    fun testStaticSnapshotKeepsTheFactoryOfALibraryTypedBean() {
        val application = applicationClass("App", "com.explyt.demo")
        myFixture.addFileToProject(
            "com/explyt/demo/TimeConfig.java",
            """
            package com.explyt.demo;

            import org.springframework.context.annotation.Bean;
            import org.springframework.context.annotation.Configuration;
            import java.time.Clock;

            @Configuration
            public class TimeConfig {
                @Bean(name = {"systemClock", "utcClock"})
                public Clock systemClock() { return Clock.systemUTC(); }
            }
            """.trimIndent()
        )

        val snapshot = SpringSearchServiceFacade.getInstance(project)
            .getBeanSnapshot(application, BeanSourcePreference.STATIC)
        val clock = snapshot.records.singleOrNull { "systemClock" in it.knownNames }

        assertNotNull("The @Bean Clock must be in the static snapshot, got ${snapshot.records.map { it.name }}", clock)
        assertEquals("java.time.Clock", clock!!.typeName)
        assertEquals("systemClock", (clock.declaration as PsiMethod).name)
        assertEquals(BeanKind.BEAN_METHOD, clock.kind)
        assertEquals(
            "The declaring module comes from the factory, not from the JDK type",
            module.name, clock.declarationModule
        )
        assertTrue("Both declared names must be known", clock.knownNames.containsAll(setOf("systemClock", "utcClock")))
        assertEquals(BeanModelSource.STATIC, snapshot.selection.source)
        assertTrue(
            "A static answer must say it is a module estimate",
            BeanContextSelector.STATIC_CONTEXT_APPROXIMATE in snapshot.selection.limitations
        )
    }

    /**
     * Compact enumeration must not pay for declaration evidence nobody asked for.
     *
     * The bean here is deliberately an active one: a `@Profile`-gated bean never reaches the snapshot at all, so
     * it could not tell a lazy read apart from a record the active model filtered out.
     */
    fun testEnumerationDoesNotExpandDeclarationEvidence() {
        val application = applicationClass("App", "com.explyt.demo")
        myFixture.addFileToProject(
            "com/explyt/demo/QualifiedConfig.java",
            """
            package com.explyt.demo;

            import org.springframework.beans.factory.annotation.Qualifier;
            import org.springframework.context.annotation.Bean;
            import org.springframework.context.annotation.Configuration;
            import java.time.Clock;

            @Configuration
            public class QualifiedConfig {
                @Bean
                @Qualifier("utc")
                public Clock utcClock() { return Clock.systemUTC(); }
            }
            """.trimIndent()
        )

        val snapshot = SpringSearchServiceFacade.getInstance(project)
            .getBeanSnapshot(application, BeanSourcePreference.STATIC)
        val clock = snapshot.records.singleOrNull { it.name == "utcClock" }
        assertNotNull("Precondition: the bean must be enumerated at all", clock)

        assertNull("Enumeration must not read conditions", clock!!.details.conditions)
        assertNull("Enumeration must not read qualifiers", clock.details.qualifiers)

        val details = BeanDetailsReader.read(clock)
        assertEquals(
            listOf("org.springframework.beans.factory.annotation.Qualifier"),
            details.qualifiers?.map { it.annotationClass }
        )
        assertEquals("utc", details.qualifiers?.single()?.attributes?.get("value"))
    }

    /**
     * `@Primary` is read from the declaration: the active model builds its beans without it, and a record that
     * reported every bean as non-primary made a plain `@Primary` pair ambiguous.
     */
    fun testStaticSnapshotReadsPrimaryFromTheDeclaration() {
        val application = applicationClass("App", "com.explyt.demo")
        addClockConfig(
            """
            @Bean @Primary
            public Clock utcClock() { return Clock.systemUTC(); }

            @Bean
            public Clock fixedClock() { return Clock.systemUTC(); }
            """
        )

        val records = staticSnapshot(application).records.filter { it.typeName == "java.time.Clock" }

        assertEquals(
            "Precondition: both clocks must be enumerated",
            setOf("utcClock", "fixedClock"), records.map { it.name }.toSet()
        )
        assertEquals(true, records.single { it.name == "utcClock" }.primary)
        assertEquals(false, records.single { it.name == "fixedClock" }.primary)
        assertEquals(true, records.single { it.name == "utcClock" }.details.primary)
    }

    /**
     * The positional `@Bean({"a", "b"})` form reaches the model once per name, but it is one bean: two records
     * sharing an id would make a type lookup answer `MULTIPLE` for a single declaration.
     */
    fun testPositionalBeanNamesAreOneRecord() {
        val application = applicationClass("App", "com.explyt.demo")
        addClockConfig(
            """
            @Bean({"systemClock", "utcClock"})
            public Clock systemClock() { return Clock.systemUTC(); }
            """
        )

        val clocks = staticSnapshot(application).records.filter { it.typeName == "java.time.Clock" }

        assertEquals("One declaration must be one record, got ${clocks.map { it.name }}", 1, clocks.size)
        assertEquals("systemClock", clocks.single().name)
        assertEquals(setOf("systemClock", "utcClock"), clocks.single().knownNames)
    }

    /**
     * The same query must answer the same way regardless of which tab is focused.
     *
     * An editor-driven stamp would tell a caller paging through results that the model changed when only the UI
     * did, and an editor-driven source would silently switch which application answered.
     */
    fun testTheAnswerDoesNotDependOnTheSelectedEditor() {
        val application = applicationClass("App", "com.explyt.demo")
        val facade = SpringSearchServiceFacade.getInstance(project)
        val other = myFixture.addFileToProject(
            "com/explyt/demo/Unrelated.java",
            "package com.explyt.demo;\n\npublic class Unrelated {}"
        )

        val before = facade.getBeanSnapshot(application, BeanSourcePreference.STATIC)

        myFixture.openFileInEditor(other.virtualFile)
        assertEquals(
            "Precondition: the editor must really have been switched",
            other.virtualFile,
            myFixture.editor.virtualFile
        )

        val after = facade.getBeanSnapshot(application, BeanSourcePreference.STATIC)

        assertEquals("The model stamp must not follow the editor", before.modelStamp, after.modelStamp)
        assertEquals(before.selection.source, after.selection.source)
        assertEquals(before.records.map { it.id }, after.records.map { it.id })
    }

    fun testNativeJavaBeanName() = assertNativeBeanNames(false, listOf("x"))

    fun testNativeJavaBeanAliases() = assertNativeBeanNames(false, listOf("x", "y"))

    fun testNativeKotlinBeanName() = assertNativeBeanNames(true, listOf("x"))

    fun testNativeKotlinBeanAliases() = assertNativeBeanNames(true, listOf("x", "y"))

    fun testNativeJavaComposedBeanAliases() = assertNativeComposedBeanNames(false, listOf("x", "y"))

    fun testNativeKotlinComposedBeanAliases() = assertNativeComposedBeanNames(true, listOf("x", "y"))

    private fun assertNativeComposedBeanNames(kotlin: Boolean, names: List<String>) {
        val values = names.joinToString { "\"$it\"" }
        val source = if (kotlin) {
            """
            package com.explyt.demo
            import org.springframework.boot.autoconfigure.SpringBootApplication
            import org.springframework.context.annotation.Bean
            import org.springframework.core.annotation.AliasFor
            import java.time.Clock
            @Bean
            annotation class MyBean(
                @get:AliasFor(annotation = Bean::class, attribute = "name") val beanName: Array<String> = [],
            )
            @SpringBootApplication
            open class App {
                @MyBean(beanName = [$values])
                open fun foo(): Clock = Clock.systemUTC()
            }
            """.trimIndent()
        } else {
            """
            package com.explyt.demo;
            import org.springframework.boot.autoconfigure.SpringBootApplication;
            import org.springframework.context.annotation.Bean;
            import org.springframework.core.annotation.AliasFor;
            import java.lang.annotation.Retention;
            import java.lang.annotation.RetentionPolicy;
            import java.time.Clock;
            @Bean
            @Retention(RetentionPolicy.RUNTIME)
            @interface MyBean {
                @AliasFor(annotation = Bean.class, attribute = "name") String[] beanName() default {};
            }
            @SpringBootApplication
            public class App {
                @MyBean(beanName = {$values})
                public Clock foo() { return Clock.systemUTC(); }
            }
            """.trimIndent()
        }
        myFixture.addFileToProject("com/explyt/demo/App.${if (kotlin) "kt" else "java"}", source)
        val application = JavaPsiFacade.getInstance(project)
            .findClass("com.explyt.demo.App", GlobalSearchScope.projectScope(project))!!
        val factory = application.findMethodsByName("foo", false).single()
        val annotation = factory.getAnnotation("com.explyt.demo.MyBean")!!
        val composed = JavaPsiFacade.getInstance(project).findClass("com.explyt.demo.MyBean", GlobalSearchScope.projectScope(project))!!
        assertTrue(composed.isAnnotationType)
        assertEquals(
            "org.springframework.context.annotation.Bean",
            composed.getAnnotation("org.springframework.context.annotation.Bean")?.resolveAnnotationType()?.qualifiedName
        )
        assertEquals(names, annotation.getStringMemberValues("beanName"))
        assertTrue(factory.name !in names)
        installNativeRoot(application, names.first(), "foo", "java.time.Clock")
        val snapshot = SpringSearchServiceFacade.getInstance(project)
            .getBeanSnapshot(application, BeanSourcePreference.NATIVE)
        assertEquals(BeanModelSource.NATIVE_SNAPSHOT, snapshot.selection.source)
        assertEquals(1, snapshot.records.size)
        val record = snapshot.records.single()
        assertEquals(names.first(), record.name)
        assertEquals(names, record.knownNames.toList())
        assertEquals(factory, record.declaration)
        assertFalse(NativeBeanSnapshotReader.ALIASES_NOT_EXPORTED in record.limitations)
    }

    private fun assertNativeBeanNames(kotlin: Boolean, names: List<String>) {
        val values = names.joinToString { "\"$it\"" }
        val source = if (kotlin) {
            """
            package com.explyt.demo
            import org.springframework.boot.autoconfigure.SpringBootApplication
            import org.springframework.context.annotation.Bean
            import java.time.Clock
            @SpringBootApplication
            open class App {
                @Bean(name = [$values])
                open fun foo(): Clock = Clock.systemUTC()
            }
            """.trimIndent()
        } else {
            """
            package com.explyt.demo;
            import org.springframework.boot.autoconfigure.SpringBootApplication;
            import org.springframework.context.annotation.Bean;
            import java.time.Clock;
            @SpringBootApplication
            public class App {
                @Bean(name = {$values})
                public Clock foo() { return Clock.systemUTC(); }
            }
            """.trimIndent()
        }
        myFixture.addFileToProject("com/explyt/demo/App.${if (kotlin) "kt" else "java"}", source)
        val application = JavaPsiFacade.getInstance(project)
            .findClass("com.explyt.demo.App", GlobalSearchScope.projectScope(project))!!
        val factory = application.findMethodsByName("foo", false).single()
        val annotation = factory.getAnnotation("org.springframework.context.annotation.Bean")!!
        assertEquals("org.springframework.context.annotation.Bean", annotation.resolveAnnotationType()?.qualifiedName)
        assertEquals(names, annotation.getStringMemberValues("name"))
        assertTrue(factory.name !in names)
        installNativeRoot(application, names.first(), "foo", "java.time.Clock")
        val snapshot = SpringSearchServiceFacade.getInstance(project)
            .getBeanSnapshot(application, BeanSourcePreference.NATIVE)
        assertEquals(BeanModelSource.NATIVE_SNAPSHOT, snapshot.selection.source)
        assertEquals(1, snapshot.records.size)
        val record = snapshot.records.single()
        assertEquals(names.first(), record.name)
        assertEquals(names, record.knownNames.toList())
        assertEquals(factory, record.declaration)
        assertFalse(NativeBeanSnapshotReader.ALIASES_NOT_EXPORTED in record.limitations)
    }

    private fun staticSnapshot(application: PsiClass) =
        SpringSearchServiceFacade.getInstance(project).getBeanSnapshot(application, BeanSourcePreference.STATIC)

    private fun addClockConfig(body: String) {
        myFixture.addFileToProject(
            "com/explyt/demo/ClockConfig.java",
            """
            |package com.explyt.demo;
            |
            |import org.springframework.context.annotation.Bean;
            |import org.springframework.context.annotation.Configuration;
            |import org.springframework.context.annotation.Primary;
            |import java.time.Clock;
            |
            |@Configuration
            |public class ClockConfig {
            |${body.trimIndent().prependIndent("    ")}
            |}
            """.trimMargin()
        )
    }

    private fun applicationClass(name: String, packageName: String): PsiClass {
        myFixture.addFileToProject(
            "${packageName.replace('.', '/')}/$name.kt",
            """
            package $packageName

            import org.springframework.boot.autoconfigure.SpringBootApplication

            @SpringBootApplication
            class $name
            """.trimIndent()
        )
        return JavaPsiFacade.getInstance(project)
            .findClass("$packageName.$name", GlobalSearchScope.projectScope(project))
            ?: error("No PSI for $packageName.$name")
    }

    private fun installNativeRoot(application: PsiClass, beanName: String, methodName: String? = null, methodType: String? = null) {
        val path = application.navigationElement.containingFile.virtualFile.canonicalPath!!
        project.getService(NativeSettings::class.java).linkProject(NativeProjectSettings().apply {
            externalProjectPath = path
            qualifiedMainClassName = application.qualifiedName
        })
        linkedPaths += path

        val root = DataNode(ProjectKeys.PROJECT, ProjectData(SYSTEM_ID, application.name!!, project.basePath!!, path), null)
        root.createChild(BeanSearch.KEY, BeanSearch(true, path))
        root.createChild(
            SpringBeanData.KEY,
            SpringBeanData(beanName, if (methodName == null) "java.time.Clock" else application.qualifiedName!!, "singleton", methodName, methodType, SpringBeanType.OTHER, true, true, false)
        )
        ExternalProjectsDataStorage.getInstance(project)
            .update(InternalExternalProjectInfo(SYSTEM_ID, path, root))
        ModificationTrackerManager.getInstance(project).invalidateAll()
    }
}
