package com.github.tpluscode.wtr

import com.intellij.execution.testframework.sm.runner.SMTestProxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Path

class WtrFailedTestFilesTest {
    @Rule
    @JvmField
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `extracts and deduplicates paths from source location hints`() {
        val root = temporaryFolder.newFolder("project").toPath()
        val firstFile = root.resolve("test/first.test.js").apply { parent.toFile().mkdirs(); toFile().writeText("") }
        val secondFile = root.resolve("test/second.test.js").apply { toFile().writeText("") }

        val files = WtrFailedTestFiles.fromLocationUrls(
            listOf("${firstFile.toUri()}:17", "${firstFile.toUri()}:42", "${secondFile.toUri()}:3:2"),
            root,
        )

        assertEquals(listOf("test/first.test.js", "test/second.test.js"), files)
    }

    @Test
    fun `rejects unresolved or out of working directory failures`() {
        val root = temporaryFolder.newFolder("project").toPath()
        val testFile = root.resolve("test.test.js").apply { toFile().writeText("") }
        val outsideFile = temporaryFolder.root.toPath().resolve("outside.test.js").apply { toFile().writeText("") }

        assertNull(WtrFailedTestFiles.fromLocationUrls(listOf(null), root))
        assertNull(WtrFailedTestFiles.fromLocationUrls(listOf("https://example.test/test.js"), root))
        assertEquals(listOf("test.test.js"), WtrFailedTestFiles.fromLocationUrls(listOf(testFile.toUri().toString()), root))
        assertNull(WtrFailedTestFiles.fromLocationUrls(listOf(root.resolve("missing.test.js").toUri().toString()), root))
        assertNull(WtrFailedTestFiles.fromLocationUrls(listOf("${outsideFile.toUri()}:1"), root))
    }

    @Test
    fun `rejects empty failure selections`() {
        assertNull(WtrFailedTestFiles.fromLocationUrls(emptyList(), Path.of(".")))
    }

    @Test
    fun `failed suite containers are reduced to files from failed descendants`() {
        val root = temporaryFolder.newFolder("project").toPath()
        val testFile = root.resolve("test.test.js").apply { toFile().writeText("") }
        val failedSuite = SMTestProxy("failed suite", true, null)
        val fileSuite = SMTestProxy("test.test.js", true, testFile.toUri().toString())
        val failedTest = SMTestProxy("failed test", false, null).apply { setTestFailed("Failure", null, false) }
        failedSuite.addChild(fileSuite)
        fileSuite.addChild(failedTest)

        assertEquals(
            listOf("test.test.js"),
            WtrFailedTestFiles.fromFailedTests(listOf(failedSuite, fileSuite, failedTest), root),
        )
    }

    @Test
    fun `rejects independently failed tests without a file in their ancestry`() {
        val root = temporaryFolder.newFolder("project").toPath()
        val unresolvedTest = SMTestProxy("failed test", false, null).apply { setTestFailed("Failure", null, false) }

        assertNull(WtrFailedTestFiles.fromFailedTests(listOf(unresolvedTest), root))
    }
}