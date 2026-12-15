/*
 * Copyright (c) 2024 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.core.inspections.kotlin

import com.explyt.spring.core.inspections.PsiFileReferenceInspection
import com.explyt.spring.test.ExplytInspectionKotlinTestCase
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
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.test.TestMetadata

class PsiFileReferenceInspectionTest : ExplytInspectionKotlinTestCase() {
    override val libraries: Array<TestLibrary> = arrayOf(
        TestLibrary.springContext_6_0_7,
        TestLibrary.springTest_6_0_7
    )

    @TestMetadata("fileResource")
    fun testFileResource() = doTest(PsiFileReferenceInspection())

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
        val file = myFixture.configureByText(
            "PatternResourceConsumer.kt",
            """
            import org.springframework.beans.factory.annotation.Value
            import org.springframework.core.io.Resource

            class PatternResourceConsumer {
                @Value("$location")
                lateinit var resource: Resource
            }
            """.trimIndent()
        ) as KtFile
        return (file.declarations.single() as KtClass).getProperties().single().annotationEntries.single()
    }
}
