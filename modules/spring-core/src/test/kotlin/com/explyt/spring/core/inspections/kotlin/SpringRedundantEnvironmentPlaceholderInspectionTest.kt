/*
 * Copyright (c) 2026 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.inspections.kotlin

import com.explyt.spring.core.util.PropertyUtil
import com.explyt.spring.test.ExplytInspectionKotlinTestCase
import com.explyt.spring.test.TestLibrary
import com.intellij.analysis.AnalysisScope
import com.intellij.codeInspection.InspectionEngine
import com.intellij.codeInspection.InspectionManager
import com.intellij.codeInspection.LocalInspectionEP
import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemDescriptor
import com.intellij.codeInspection.ProblemDescriptorBase
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ex.GlobalInspectionContextImpl
import com.intellij.codeInspection.ex.LocalInspectionToolWrapper
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.profile.codeInspection.InspectionProjectProfileManager
import com.intellij.psi.PsiDocumentManager
import com.intellij.testFramework.PlatformTestUtil
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

abstract class RedundantEnvironmentPlaceholderInspectionTestCase : ExplytInspectionKotlinTestCase() {
    override val libraries: Array<TestLibrary> = arrayOf(TestLibrary.springContext_6_0_7, TestLibrary.springBoot_3_1_1)

    protected abstract val fileName: String
    protected abstract fun configuration(vararg entries: Pair<String, String>): String
    private lateinit var tool: LocalInspectionTool

    override fun setUp() {
        super.setUp()
        val extension = LocalInspectionEP.LOCAL_INSPECTION.extensionList.singleOrNull { it.shortName == SHORT_NAME }
        assertNotNull("inspection $SHORT_NAME is registered", extension)
        tool = extension!!.instantiateTool() as LocalInspectionTool
        assertEquals("inspection defaults to weak warning", "WEAK WARNING", tool.defaultLevel.severity.name)
        myFixture.enableInspections(tool)
    }

    fun testOnlyPlaceholderSyntaxIsGreyAndDefaultIsNotHighlighted() {
        configure("explyt.server.host" to placeholder("EXPLYT_SERVER_HOST", "0.0.0.0"))
        assertHighlighted("\${EXPLYT_SERVER_HOST:", "}")
    }

    fun testEditorQuickFixReplacesPlaceholderWithDefault() {
        assertEditorFix("0.0.0.0")
    }

    fun testEmptyDefaultQuickFixLeavesAnEmptyValue() {
        assertEditorFix("")
    }

    fun testEditorlessFixReplacesPlaceholderWithDefault() {
        configure("explyt.server.host" to placeholder("EXPLYT_SERVER_HOST", "0.0.0.0"))
        val problems = assertHighlighted("\${EXPLYT_SERVER_HOST:", "}")
        val problem = problems.firstOrNull { !it.fixes.isNullOrEmpty() }
        assertNotNull("a redundant placeholder with a literal default has a batch fix", problem)
        val fixes = problem!!.fixes!!
        assertEquals(1, fixes.size)
        WriteCommandAction.runWriteCommandAction(project) {
            fixes.single().applyFix(project, problem)
        }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        myFixture.checkResult(configuration("explyt.server.host" to "0.0.0.0"))
    }

    fun testMixedTextIsNotReported() {
        assertNegative("explyt.db.url", "jdbc:h2:\${EXPLYT_DB_URL}/db")
    }

    fun testMultiplePlaceholdersAreNotReported() {
        assertNegative("explyt.server.host", "\${EXPLYT_SERVER_HOST}-\${EXPLYT_OTHER_HOST}")
    }

    fun testDifferentEnvironmentVariableIsNotReported() {
        assertNegative("explyt.server.host", placeholder("OTHER_HOST", "0.0.0.0"))
    }

    fun testParentKeyEnvironmentVariableIsNotReported() {
        assertNegative("explyt.server.host", placeholder("EXPLYT_SERVER", "x"))
    }

    fun testKebabKeyUsesEnvironmentFormWithoutHyphens() {
        assertEquals("EXPLYT_SERVER_MAXSIZE", PropertyUtil.toSystemEnvironmentForm("explyt.server.max-size"))
        configure("explyt.server.max-size" to placeholder("EXPLYT_SERVER_MAXSIZE", "16"))
        assertHighlighted("\${EXPLYT_SERVER_MAXSIZE:", "}")
    }

    fun testLegacyUnderscoreInPlaceOfRemovedHyphenIsReportedAndFixed() {
        configure("explyt.server.max-size" to placeholder("EXPLYT_SERVER_MAX_SIZE", "16"))
        val problems = assertHighlighted("\${EXPLYT_SERVER_MAX_SIZE:", "}")
        val problem = problems.firstOrNull { !it.fixes.isNullOrEmpty() }
        assertNotNull("a legacy placeholder with a literal default has a batch fix", problem)
        val fixes = problem!!.fixes!!
        assertEquals(1, fixes.size)
        WriteCommandAction.runWriteCommandAction(project) {
            fixes.single().applyFix(project, problem)
        }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        myFixture.checkResult(configuration("explyt.server.max-size" to "16"))
    }

    fun testLegacyHyphenToUnderscoreNameIsReportedAndFixed() {
        configure("explyt.server.read-timeout" to placeholder("EXPLYT_SERVER_READ_TIMEOUT", "16"))
        val problems = assertHighlighted("\${EXPLYT_SERVER_READ_TIMEOUT:", "}")
        val problem = problems.firstOrNull { !it.fixes.isNullOrEmpty() }
        assertNotNull("a legacy placeholder with a literal default has a batch fix", problem)
        val fixes = problem!!.fixes!!
        assertEquals(1, fixes.size)
        WriteCommandAction.runWriteCommandAction(project) {
            fixes.single().applyFix(project, problem)
        }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        myFixture.checkResult(configuration("explyt.server.read-timeout" to "16"))
    }

    fun testCodeCleanupReplacesLegacyHyphenToUnderscorePlaceholder() {
        configure("explyt.server.read-timeout" to placeholder("EXPLYT_SERVER_READ_TIMEOUT", "16"))
        assertHighlighted("\${EXPLYT_SERVER_READ_TIMEOUT:", "}")
        runCodeCleanup()
        myFixture.checkResult(configuration("explyt.server.read-timeout" to "16"))
    }

    fun testLegacyUnderscoreKeySegmentIsReportedAndFixed() {
        configure("explyt.server.read_timeout" to placeholder("EXPLYT_SERVER_READ_TIMEOUT", "16"))
        val problems = assertHighlighted("\${EXPLYT_SERVER_READ_TIMEOUT:", "}")
        val problem = problems.firstOrNull { !it.fixes.isNullOrEmpty() }
        assertNotNull("a legacy placeholder with a literal default has a batch fix", problem)
        val fixes = problem!!.fixes!!
        assertEquals(1, fixes.size)
        WriteCommandAction.runWriteCommandAction(project) {
            fixes.single().applyFix(project, problem)
        }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        myFixture.checkResult(configuration("explyt.server.read_timeout" to "16"))
    }

    fun testDoubleHyphenLegacyAliasIsNotReported() {
        configure(
            "explyt.server.read--timeout" to placeholder("EXPLYT_SERVER_READ__TIMEOUT", "16"),
            "explyt.server.max-size" to placeholder("EXPLYT_SERVER_MAX_SIZE", "32"),
        )
        assertHighlighted("\${EXPLYT_SERVER_MAX_SIZE:", "}")
    }

    fun testCodeCleanupPreservesDoubleHyphenLegacyAlias() {
        val unsafe = "explyt.server.read--timeout" to placeholder("EXPLYT_SERVER_READ__TIMEOUT", "16")
        configure(unsafe, "explyt.server.max-size" to placeholder("EXPLYT_SERVER_MAX_SIZE", "32"))

        runCodeCleanup()

        myFixture.checkResult(configuration(unsafe, "explyt.server.max-size" to "32"))
    }

    fun testUnrelatedShortenedLegacyAliasIsNotReported() {
        configure(
            "explyt.server.read-timeout" to placeholder("EXPLYT_READ_TIMEOUT", "30s"),
            "explyt.server.max-size" to placeholder("EXPLYT_SERVER_MAX_SIZE", "16"),
        )
        assertHighlighted("\${EXPLYT_SERVER_MAX_SIZE:", "}")
    }

    fun testCamelCaseLegacyNameEqualsCanonicalAndIsReportedOnce() {
        assertEquals("EXPLYT_READTIMEOUT", PropertyUtil.toSystemEnvironmentForm("explyt.readTimeout"))
        configure("explyt.readTimeout" to placeholder("EXPLYT_READTIMEOUT", "30s"))
        assertHighlighted("\${EXPLYT_READTIMEOUT:", "}")
    }

    fun testPlaceholderWithoutDefaultIsGreyButHasNoFix() {
        configure("explyt.server.host" to "\${EXPLYT_SERVER_HOST}")
        assertNoFix(assertHighlighted("\${EXPLYT_SERVER_HOST}"))
    }

    fun testNestedPlaceholderDefaultHasNoFix() {
        configure("explyt.server.host" to placeholder("EXPLYT_SERVER_HOST", "\${explyt.fallback}"))
        assertNoFix(assertHighlighted("\${EXPLYT_SERVER_HOST:", "}"))
    }

    fun testSpelDefaultHasNoFix() {
        configure("explyt.value" to placeholder("EXPLYT_VALUE", "#{null}"))
        assertNoFix(assertHighlighted("\${EXPLYT_VALUE:", "}"))
    }

    fun testCloudPlatformActivationKeyIsNotReported() {
        assertNegative(
            "spring.config.activate.on-cloud-platform",
            placeholder("SPRING_CONFIG_ACTIVATE_ONCLOUDPLATFORM", "kubernetes"),
        )
    }

    fun testBootstrapKeysAreNotReported() {
        configure(
            "spring.config.import" to placeholder("SPRING_CONFIG_IMPORT", "classpath:x.properties"),
            "spring.config.activate.on-profile" to placeholder("SPRING_CONFIG_ACTIVATE_ONPROFILE", "dev"),
            "spring.profiles.active" to placeholder("SPRING_PROFILES_ACTIVE", "dev"),
            "spring.profiles.include" to placeholder("SPRING_PROFILES_INCLUDE", "dev"),
            "spring.profiles.group.explyt" to placeholder("SPRING_PROFILES_GROUP_EXPLYT", "dev"),
            "spring.config.name" to placeholder("SPRING_CONFIG_NAME", "explyt"),
            "spring.config.location" to placeholder("SPRING_CONFIG_LOCATION", "classpath:/explyt/"),
            "spring.config.additional-location" to placeholder("SPRING_CONFIG_ADDITIONALLOCATION", "classpath:/explyt/"),
            "explyt.value" to placeholder("EXPLYT_VALUE", "localhost"),
        )
        assertHighlighted("\${EXPLYT_VALUE:", "}")
    }

    fun testProfileConfigurationIsInspectedAndFixed() {
        assertEditorFix("0.0.0.0", fileName.replace("application", "application-dev"))
    }

    fun testRegistrationAllowsCodeCleanupAndCleanupAppliesFix() {
        configure("explyt.server.host" to placeholder("EXPLYT_SERVER_HOST", "0.0.0.0"))
        assertHighlighted("\${EXPLYT_SERVER_HOST:", "}")
        runCodeCleanup()
        myFixture.checkResult(configuration("explyt.server.host" to "0.0.0.0"))
    }

    protected fun runCodeCleanup() {
        val profile = InspectionProjectProfileManager.getInstance(project).currentProfile
        val wrapper = profile.getInspectionTool(SHORT_NAME, project)
        assertNotNull("registered inspection is in the active profile", wrapper)
        assertTrue("inspection is registered with cleanupTool=true", wrapper!!.isCleanupTool)
        val context = InspectionManager.getInstance(project).createNewGlobalContext(false) as GlobalInspectionContextImpl
        val finished = AtomicBoolean()
        try {
            context.codeCleanup(AnalysisScope(myFixture.file), profile, null, { finished.set(true) }, true) { true }
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            assertTrue("Code Cleanup completed", finished.get())
            PsiDocumentManager.getInstance(project).commitAllDocuments()
        } finally {
            context.cleanup()
        }
    }

    private fun assertEditorFix(default: String, name: String = fileName) {
        val original = configuration("explyt.server.host" to placeholder("EXPLYT_SERVER_HOST", default))
        myFixture.configureByText(name, original)
        assertHighlighted("\${EXPLYT_SERVER_HOST:", "}")
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf("\${") + 3)
        val fixes = myFixture.getAllQuickFixes()
        assertEquals("one fix is offered for a literal default", 1, fixes.size)
        myFixture.launchAction(fixes.single())
        myFixture.checkResult(original.replace(placeholder("EXPLYT_SERVER_HOST", default), default))
    }

    private fun assertNegative(key: String, value: String) {
        configure(key to value, "explyt.control.host" to placeholder("EXPLYT_CONTROL_HOST", "control"))
        assertHighlighted("\${EXPLYT_CONTROL_HOST:", "}")
    }

    protected fun configure(vararg entries: Pair<String, String>) {
        myFixture.configureByText(fileName, configuration(*entries))
    }

    protected fun assertHighlighted(vararg expected: String): List<ProblemDescriptor> {
        val file = myFixture.file
        val problems = InspectionEngine.inspectEx(
            listOf(LocalInspectionToolWrapper(tool)), file, file.textRange, file.textRange,
            true, false, true, EmptyProgressIndicator()
        ) { _, _ -> true }.values.flatten().sortedBy { (it as ProblemDescriptorBase).textRange!!.startOffset }
        assertEquals("exact redundant placeholder ranges", expected.toList(), problems.map {
            file.text.substring((it as ProblemDescriptorBase).textRange!!.startOffset, it.textRange!!.endOffset)
        })
        problems.forEach { assertEquals(ProblemHighlightType.LIKE_UNUSED_SYMBOL, it.highlightType) }
        return problems
    }

    private fun assertNoFix(problems: List<ProblemDescriptor>) {
        assertTrue("unsafe placeholders have no descriptor fixes", problems.all { it.fixes.isNullOrEmpty() })
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf("\${") + 3)
        assertEquals("unsafe placeholders have no editor fixes", emptyList<Any>(), myFixture.getAllQuickFixes())
    }

    protected fun assertDefaultsAreHighlightedWithoutFixes(vararg defaults: String) {
        val cases = defaults.mapIndexed { index, default ->
            val variable = "EXPLYT_VALUE$index"
            val placeholder = placeholder(variable, default)
            val value = if (fileName.endsWith(".yml") && (default.startsWith(' ') || ": " in default)) {
                "'$placeholder'"
            } else {
                placeholder
            }
            Triple(variable, default, "explyt.value$index" to value)
        }
        configure(*cases.map { it.third }.toTypedArray())
        val ranges = cases.flatMap { (variable) -> listOf("\${$variable:", "}") }
        val problems = assertHighlighted(*ranges.toTypedArray())
        val fixableDefaults = cases.zip(problems.chunked(2)).mapNotNull { (case, descriptors) ->
            case.second.takeIf { descriptors.any { !it.fixes.isNullOrEmpty() } }
        }
        assertEquals("value-changing defaults must not offer fixes", emptyList<String>(), fixableDefaults)
        assertNoFix(problems)
    }

    protected fun placeholder(variable: String, default: String): String = "\${$variable:$default}"

    private companion object {
        const val SHORT_NAME = "SpringRedundantEnvironmentPlaceholderInspection"
    }
}

class SpringRedundantEnvironmentPlaceholderYamlInspectionTest : RedundantEnvironmentPlaceholderInspectionTestCase() {
    override val fileName = "application.yml"

    fun testLegacyDurationDefaultIsHighlightedWithoutFix() {
        configure("explyt.server.read-timeout" to placeholder("EXPLYT_SERVER_READ_TIMEOUT", "30s"))
        val problems = assertHighlighted("\${EXPLYT_SERVER_READ_TIMEOUT:", "}")
        assertTrue(
            "a duration-like default is not allow-listed for YAML fixes",
            problems.all { it.fixes.isNullOrEmpty() },
        )
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf("\${") + 3)
        assertEquals(
            "a duration-like default has no editor fix",
            emptyList<Any>(),
            myFixture.getAllQuickFixes(),
        )
    }

    fun testQuotedYamlDefaultsAreHighlightedWithoutFixes() {
        assertDefaultsAreHighlightedWithoutFixes("'a b'", "\"x\"")
    }

    fun testYamlDefaultsThatReparseDifferentlyAreHighlightedWithoutFixes() {
        assertDefaultsAreHighlightedWithoutFixes(
            "~", "null", "true", "yes", "on", "1e3", "0x10", "- a", "a: b", "# c",
            " leading", "trailing ", "[a]", "{a}", "*a", "&a", "!x", "|", ">", "%", "@", "`",
        )
    }

    fun testLoneYamlIndicatorsAreHighlightedWithoutFixes() {
        val defaults = listOf("-", "?", ":")
        val entries = defaults.mapIndexed { index, default ->
            "explyt.value$index" to placeholder("EXPLYT_VALUE$index", default)
        }
        configure(*entries.toTypedArray(), "explyt.control" to placeholder("EXPLYT_CONTROL", "localhost"))
        val ranges = defaults.indices.flatMap { listOf("\${EXPLYT_VALUE$it:", "}") }
        val problems = assertHighlighted(*ranges.toTypedArray(), "\${EXPLYT_CONTROL:", "}")
        assertEquals("same-file control has a fix", 1, problems.takeLast(2).sumOf { it.fixes.orEmpty().size })
        val fixable = defaults.zip(problems.dropLast(2).chunked(2)).mapNotNull { (default, descriptors) ->
            default.takeIf { descriptors.any { !it.fixes.isNullOrEmpty() } }
        }
        assertEquals("lone YAML indicators must not offer fixes", emptyList<String>(), fixable)
    }

    fun testCodeCleanupKeepsTheFixForAnUnquotedDecimalPort() {
        myFixture.configureByText(
            fileName,
            "explyt.port: \${EXPLYT_PORT:8080}\nexplyt.host: \${EXPLYT_HOST:localhost}",
        )
        assertHighlighted("\${EXPLYT_PORT:", "}", "\${EXPLYT_HOST:", "}")

        runCodeCleanup()

        myFixture.checkResult("explyt.port: 8080\nexplyt.host: localhost")
    }

    fun testYamlDefaultsOutsideAllowListStayGreyWithoutFixes() {
        val defaults = listOf(
            "-:", "-x", "a:b", "classpath:x.yml", "a b", "a#b", "@x", "ü", "a,b", "a=b", "a%b",
            "+x", "+1", "+1.5", "+.inf", "+.Inf", "+.INF",
        )
        assertYamlDefaultFixes(defaults, emptyList())
    }

    fun testYamlBooleanAndNullDefaultsStayGreyWithoutFixesRegardlessOfCase() {
        val defaults = listOf("TrUe", "FALSE", "YES", "No", "oN", "Off", "NuLl", "~")
        assertYamlDefaultFixes(defaults, emptyList())
    }

    fun testAllowListedYamlDefaultsKeepTheirFixes() {
        val defaults = listOf("0.0.0.0", "localhost", "8080", "1.5", "/tmp/x", "user@host", "a-b", "a_b", "a+b", "v1.2.3")
        assertYamlDefaultFixes(defaults, defaults)
    }

    fun testCodeCleanupPreservesDashColonYamlDefault() {
        val unsafeLine = "explyt.value: \${EXPLYT_VALUE:-:}"
        myFixture.configureByText(fileName, "$unsafeLine\nexplyt.control: \${EXPLYT_CONTROL:localhost}")
        assertHighlighted("\${EXPLYT_VALUE:", "}", "\${EXPLYT_CONTROL:", "}")

        runCodeCleanup()

        assertEquals(
            "Code Cleanup must keep the dash-colon placeholder while fixing the control",
            "$unsafeLine\nexplyt.control: localhost",
            myFixture.editor.document.text,
        )
    }

    fun testCodeCleanupPreservesLeadingPlusYamlDefault() {
        val unsafeLine = "explyt.value: \${EXPLYT_VALUE:+1}"
        myFixture.configureByText(fileName, "$unsafeLine\nexplyt.control: \${EXPLYT_CONTROL:a+b}")
        assertHighlighted("\${EXPLYT_VALUE:", "}", "\${EXPLYT_CONTROL:", "}")

        runCodeCleanup()

        assertEquals(
            "Code Cleanup must keep the leading-plus placeholder while fixing the control",
            "$unsafeLine\nexplyt.control: a+b",
            myFixture.editor.document.text,
        )
    }

    private fun assertYamlDefaultFixes(defaults: List<String>, expectedFixable: List<String>) {
        val entries = defaults.mapIndexed { index, default ->
            val value = placeholder("EXPLYT_VALUE$index", default)
            "explyt.value$index" to if ('#' in default) "'$value'" else value
        }
        configure(*entries.toTypedArray(), "explyt.control" to placeholder("EXPLYT_CONTROL", "control"))
        val ranges = defaults.indices.flatMap { listOf("\${EXPLYT_VALUE$it:", "}") }
        val problems = assertHighlighted(*ranges.toTypedArray(), "\${EXPLYT_CONTROL:", "}")
        assertEquals("same-file control has a fix", 1, problems.takeLast(2).sumOf { it.fixes.orEmpty().size })
        val fixable = defaults.zip(problems.dropLast(2).chunked(2)).mapNotNull { (default, descriptors) ->
            default.takeIf { descriptors.any { !it.fixes.isNullOrEmpty() } }
        }
        assertEquals("YAML defaults that offer a fix", expectedFixable, fixable)
    }

    fun testCodeCleanupStillReplacesSafeYamlDefaults() {
        val defaults = listOf("0.0.0.0", "8080", "localhost", "/tmp/x")
        configure(*defaults.mapIndexed { index, default ->
            "explyt.value$index" to placeholder("EXPLYT_VALUE$index", default)
        }.toTypedArray())
        assertHighlighted(*defaults.indices.flatMap { listOf("\${EXPLYT_VALUE$it:", "}") }.toTypedArray())

        runCodeCleanup()

        myFixture.checkResult(configuration(*defaults.mapIndexed { index, default ->
            "explyt.value$index" to default
        }.toTypedArray()))
    }

    override fun configuration(vararg entries: Pair<String, String>): String =
        render(entries.map { (key, value) -> key.split('.') to value }, 0)

    private fun render(entries: List<Pair<List<String>, String>>, depth: Int): String =
        entries.groupBy { it.first.first() }.entries.joinToString("\n") { (segment, children) ->
            val prefix = "  ".repeat(depth) + segment + ":"
            if (children.singleOrNull()?.first?.size == 1) {
                prefix + " " + children.single().second
            } else {
                prefix + "\n" + render(children.map { (key, value) -> key.drop(1) to value }, depth + 1)
            }
        }
}

class SpringRedundantEnvironmentPlaceholderPropertiesInspectionTest : RedundantEnvironmentPlaceholderInspectionTestCase() {
    override val fileName = "application.properties"

    fun testPropertiesDefaultsWithBackslashesAreHighlightedWithoutFixes() {
        assertDefaultsAreHighlightedWithoutFixes("x\\", "x\\\\", "x\\ty", "x\\:y")
    }

    fun testEqualsDefaultAfterWhitespaceSeparatorIsHighlightedWithoutFix() {
        assertSeparatorDefaultHasNoFix("explyt.value \${EXPLYT_VALUE:=x}")
    }

    fun testColonDefaultAfterEqualsSeparatorIsHighlightedWithoutFix() {
        assertSeparatorDefaultHasNoFix("explyt.value=\${EXPLYT_VALUE::x}")
    }

    fun testCodeCleanupLeavesPropertiesWithLeadingSeparatorDefaultsUnchanged() {
        val unsafeLines = "explyt.value \${EXPLYT_VALUE:=x}\nexplyt.other=\${EXPLYT_OTHER::x}"
        myFixture.configureByText(fileName, "$unsafeLines\nexplyt.control=\${EXPLYT_CONTROL:localhost}")
        assertHighlighted("\${EXPLYT_VALUE:", "}", "\${EXPLYT_OTHER:", "}", "\${EXPLYT_CONTROL:", "}")

        runCodeCleanup()

        assertEquals(
            "Code Cleanup must preserve both separator-default lines while fixing the control",
            "$unsafeLines\nexplyt.control=localhost",
            myFixture.editor.document.text,
        )
    }

    private fun assertSeparatorDefaultHasNoFix(line: String) {
        myFixture.configureByText(fileName, "$line\nexplyt.control=\${EXPLYT_CONTROL:localhost}")
        val problems = assertHighlighted("\${EXPLYT_VALUE:", "}", "\${EXPLYT_CONTROL:", "}")
        assertEquals("same-file control has a fix", 1, problems.takeLast(2).sumOf { it.fixes.orEmpty().size })
        assertEquals("leading separator default must not offer a fix: $line", 0, problems.take(2).sumOf { it.fixes.orEmpty().size })
    }

    fun testCodeCleanupPreservesEscapedPropertyAndFollowingLine() {
        val escaped = placeholder("EXPLYT_VALUE", "x\\\\")
        configure(
            "explyt.value" to escaped,
            "explyt.other" to "keep",
            "explyt.control" to placeholder("EXPLYT_CONTROL", "localhost"),
        )
        assertHighlighted("\${EXPLYT_VALUE:", "}", "\${EXPLYT_CONTROL:", "}")

        runCodeCleanup()

        assertEquals(
            "Code Cleanup must keep the escaped placeholder and the following property unchanged",
            "explyt.value=$escaped\nexplyt.other=keep\nexplyt.control=localhost",
            myFixture.editor.document.text,
        )
    }

    override fun configuration(vararg entries: Pair<String, String>): String =
        entries.joinToString("\n") { (key, value) -> "$key=$value" }
}

class SpringRedundantEnvironmentPlaceholderEnvironmentFormTest {
    @Test
    fun testFullKeyEnvironmentForms() {
        assertEquals("EXPLYT_SERVER_HOST", PropertyUtil.toSystemEnvironmentForm("explyt.server.host"))
        assertEquals("EXPLYT_SERVER", PropertyUtil.toSystemEnvironmentForm("explyt.server"))
        assertEquals("EXPLYT_SERVER_MAXSIZE", PropertyUtil.toSystemEnvironmentForm("explyt.server.max-size"))
        assertEquals("EXPLYT_CONTROL_HOST", PropertyUtil.toSystemEnvironmentForm("explyt.control.host"))
        assertEquals("EXPLYT_DB_URL", PropertyUtil.toSystemEnvironmentForm("explyt.db.url"))
    }
}
