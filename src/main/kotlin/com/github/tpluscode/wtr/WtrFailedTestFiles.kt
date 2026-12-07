package com.github.tpluscode.wtr

import com.intellij.execution.testframework.sm.runner.SMTestProxy
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path

internal object WtrFailedTestFiles {
    fun fromFailedTests(failedTests: List<SMTestProxy>, workingDirectory: Path): List<String>? {
        if (failedTests.isEmpty()) return null

        val failedLeaves = failedTests.filterNot { failedTest ->
            failedTests.any { candidate -> candidate !== failedTest && isDescendantOf(candidate, failedTest) }
        }
        val locationUrls = failedLeaves.map(::nearestFileLocationUrl)
        return fromLocationUrls(locationUrls, workingDirectory)
    }

    fun fromLocationUrls(locationUrls: List<String?>, workingDirectory: Path): List<String>? {
        if (locationUrls.isEmpty() || locationUrls.any { it.isNullOrBlank() }) return null

        val root = workingDirectory.toAbsolutePath().normalize()
        val files = linkedSetOf<String>()
        for (locationUrl in locationUrls) {
            val uri = runCatching { URI(locationUrl) }.getOrNull() ?: return null
            if (uri.scheme != "file") return null

            val sourcePath = uri.path?.replace(Regex("(?::\\d+){1,2}$"), "")?.takeIf(String::isNotBlank) ?: return null
            val file = runCatching { Path.of(sourcePath).toAbsolutePath().normalize() }.getOrNull() ?: return null
            if (!file.startsWith(root) || !Files.isRegularFile(file)) return null

            val relativePath = root.relativize(file).toString().replace('\\', '/')
            if (relativePath.isBlank() || relativePath == "." || relativePath.startsWith("../")) return null
            files.add(relativePath)
        }
        return files.takeIf { it.isNotEmpty() }?.toList()
    }

    private fun isDescendantOf(test: SMTestProxy, ancestor: SMTestProxy): Boolean =
        generateSequence(test.parent) { it.parent }.any { it === ancestor }

    private fun nearestFileLocationUrl(test: SMTestProxy): String? =
        generateSequence(test) { it.parent }
            .mapNotNull { it.locationUrl }
            .firstOrNull { locationUrl -> runCatching { URI(locationUrl).scheme == "file" }.getOrDefault(false) }
}