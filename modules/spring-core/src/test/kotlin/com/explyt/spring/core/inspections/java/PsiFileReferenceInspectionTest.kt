/*
 * Copyright (c) 2024 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.inspections.java

import com.explyt.spring.core.inspections.PsiFileReferenceInspection
import com.explyt.spring.core.inspections.utils.ResourceFileInspectionUtil
import com.explyt.spring.test.ExplytInspectionJavaTestCase
import com.intellij.lang.properties.PropertiesFileType
import com.explyt.spring.test.TestLibrary
import com.intellij.codeInsight.daemon.quickFix.CreateFilePathFix
import com.intellij.codeInspection.InspectionManager
import com.intellij.codeInspection.ProblemDescriptor
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.psi.PsiElement
import com.intellij.testFramework.PsiTestUtil
import org.jetbrains.kotlin.test.TestMetadata

class PsiFileReferenceInspectionTest : ExplytInspectionJavaTestCase() {
    override val libraries: Array<TestLibrary> = arrayOf(
        TestLibrary.springContext_6_0_7,
        TestLibrary.springTest_6_0_7
    )

    @TestMetadata("fileResource")
    fun testFileResource() = doTest(PsiFileReferenceInspection())

    fun testMissingClasspathFileCreationRemainsAvailableInBatchMode() {
        val bean = myFixture.addClass(
            """
            public class ResourceConsumer {
                @org.springframework.beans.factory.annotation.Value("classpath:explyt-missing.properties")
                private org.springframework.core.io.Resource resource;
            }
            """.trimIndent()
        )
        val annotation = bean.fields.single().annotations.single()
        val holder = ProblemsHolder(InspectionManager.getInstance(project), bean.containingFile, true)
        annotation.accept(PsiFileReferenceInspection().buildVisitor(holder, true))
        assertEquals("Expected the missing classpath file diagnostic", 1, holder.results.size)
        val fixes = holder.results.single().fixes.orEmpty().filterIsInstance<CreateFilePathFix>()
        assertEquals("Expected the create-file fix", 1, fixes.size)
        assertTrue("PsiFileReferenceInspection creation fix must remain available in batch mode", fixes.single().availableInBatchMode())
    }

    fun testInvalidClasspathPathDoesNotThrow() {
        val location = "classpath:templates/invalid\u0000.xml"
        val annotation = resourceAnnotation("classpath:templates/missing.xml")
        assertSame(module, ModuleUtilCore.findModuleForPsiElement(annotation))
        val problems = ResourceFileInspectionUtil.getPathProblemsClasspath(
            PropertiesFileType.INSTANCE, location, annotation, InspectionManager.getInstance(project), true
        )
        assertTrue(problems.flatMap { it.fixes.orEmpty().toList() }.none { it is CreateFilePathFix })
    }

    fun testClasspathWildcardDoesNotOfferCreateFile() {
        assertNoCreateFileFix("classpath:templates/*.xml")
    }

    fun testClasspathStarWildcardDoesNotOfferCreateFile() {
        assertNoCreateFileFix("classpath*:templates/*.xml")
    }

    fun testQuestionMarkWildcardDoesNotOfferCreateFile() {
        assertNoCreateFileFix("classpath:templates/template?.xml")
    }

    fun testMissingLiteralResourceOffersCreateFile() {
        assertMissingLiteralResourceOffersCreateFile("classpath:templates/missing.xml")
    }

    fun testMissingClasspathStarLiteralResourceOffersCreateFile() {
        assertMissingLiteralResourceOffersCreateFile("classpath*:templates/missing.xml")
    }

    private fun assertMissingLiteralResourceOffersCreateFile(location: String) {
        val problem = inspectResource(location).single()
        assertEquals("Cannot resolve file 'missing.xml'", problem.descriptionTemplate)
        assertEquals(1, problem.fixes.orEmpty().filterIsInstance<CreateFilePathFix>().size)
    }

    fun testExistingLiteralResourceIsNotFlagged() {
        assertExistingLiteralResourceIsNotFlagged("classpath:templates/existing.xml")
    }

    fun testExistingClasspathStarLiteralResourceIsNotFlagged() {
        assertExistingLiteralResourceIsNotFlagged("classpath*:templates/existing.xml")
    }

    private fun assertExistingLiteralResourceIsNotFlagged(location: String) {
        val directory = FileUtil.createTempDirectory("inspection-resources", null).canonicalFile
        VfsRootAccess.allowRootAccess(testRootDisposable, directory.path)
        try {
            val resource = directory.resolve("templates/existing.xml")
            assertTrue(resource.parentFile.mkdir())
            resource.writeText("<template/>")
            val root = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByIoFile(directory))
            PsiTestUtil.addSourceRoot(module, root)
            assertTrue("Existing resource must not be flagged: $location", inspectResource(location).isEmpty())
        } finally {
            ModuleRootModificationUtil.updateModel(module) { model ->
                model.contentEntries.find { it.file?.path == directory.path }?.let(model::removeContentEntry)
            }
            FileUtil.delete(directory)
        }
    }

    private fun assertNoCreateFileFix(location: String) {
        val fixes = inspectResource(location).flatMap { it.fixes.orEmpty().toList() }
        assertTrue("Must not offer Create File for $location", fixes.none { it is CreateFilePathFix })
    }

    private fun inspectResource(location: String): List<ProblemDescriptor> {
        val annotation = resourceAnnotation(location)
        val file = annotation.containingFile
        val inspection = PsiFileReferenceInspection()
        assertSame(module, ModuleUtilCore.findModuleForPsiElement(annotation))
        assertTrue("Spring resource inspection must be applicable", inspection.isAvailableForFile(file))
        val holder = ProblemsHolder(InspectionManager.getInstance(project), file, true)
        annotation.accept(inspection.buildVisitor(holder, true))
        return holder.results
    }

    private fun resourceAnnotation(location: String): PsiElement {
        val bean = myFixture.addClass(
            """
            public class PatternResourceConsumer {
                @org.springframework.beans.factory.annotation.Value("$location")
                private org.springframework.core.io.Resource resource;
            }
            """.trimIndent()
        )
        return bean.fields.single().annotations.single()
    }
}
