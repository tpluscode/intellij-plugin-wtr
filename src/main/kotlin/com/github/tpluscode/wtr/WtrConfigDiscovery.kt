package com.github.tpluscode.wtr

import java.nio.file.Files
import java.nio.file.Path

internal object WtrConfigDiscovery {
    private val configExtensions = listOf("js", "cjs", "mjs")

    fun findConfig(
        workingDirectory: Path,
        configuredConfigPath: String,
        multipleConfigMessage: String,
    ): Path? {
        if (configuredConfigPath.isNotBlank()) {
            return Path.of(configuredConfigPath).let { if (it.isAbsolute) it else workingDirectory.resolve(it) }
                .toAbsolutePath()
                .normalize()
        }

        val candidates = configExtensions.mapNotNull { extension ->
            workingDirectory.resolve("web-test-runner.config.$extension")
                .takeIf(Files::isRegularFile)
        }
        require(candidates.size <= 1) { multipleConfigMessage }
        return candidates.singleOrNull()
    }
}