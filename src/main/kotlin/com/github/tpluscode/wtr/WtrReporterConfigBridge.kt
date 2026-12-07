package com.github.tpluscode.wtr

import com.intellij.util.execution.ParametersListUtil
import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator

internal class WtrReporterConfigBridge private constructor(
    val configFile: Path,
    private val temporaryDirectory: Path,
) : AutoCloseable {
    override fun close() {
        runCatching {
            Files.walk(temporaryDirectory).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { path -> Files.deleteIfExists(path) }
            }
        }
    }

    companion object {
        private val configExtensions = listOf("js", "cjs", "mjs")
        private const val MANUAL_SETUP_MESSAGE =
            "The IDE test tree cannot safely wrap this WTR configuration. Add the bundled reporter manually; see the WTR test-tree setup in the README."

        fun create(
            workingDirectory: Path,
            configuredConfigPath: String,
            additionalArguments: String,
            filesOverride: List<String>? = null,
            updateSnapshotsOverride: Boolean? = null,
            watchOverride: Boolean = false,
        ): WtrReporterConfigBridge {
            val extraArguments = try {
                ParametersListUtil.parse(additionalArguments)
            } catch (exception: IllegalArgumentException) {
                throw IllegalArgumentException("Unable to parse additional arguments: ${exception.message}", exception)
            }
            require(extraArguments.none { it == "--config" || it.startsWith("--config=") }) {
                "$MANUAL_SETUP_MESSAGE Use the dedicated WTR config field instead of --config in additional arguments."
            }

            val userConfig = findConfig(workingDirectory, configuredConfigPath)
            val temporaryDirectory = Files.createTempDirectory("wtr-ide-reporter-")
            try {
                val reporterFile = temporaryDirectory.resolve("reporter.cjs")
                WtrReporterConfigBridge::class.java.getResourceAsStream("/reporter.cjs")?.use { input ->
                    Files.copy(input, reporterFile)
                } ?: throw IllegalStateException("The bundled WTR reporter resource is missing.")

                val generatedConfig = temporaryDirectory.resolve("web-test-runner.config.mjs")
                Files.writeString(
                    generatedConfig,
                    generateConfig(
                        reporterFile,
                        userConfig,
                        workingDirectory,
                        filesOverride,
                        updateSnapshotsOverride,
                        watchOverride,
                    ),
                )
                return WtrReporterConfigBridge(generatedConfig, temporaryDirectory)
            } catch (exception: Exception) {
                deleteDirectory(temporaryDirectory)
                if (exception is IllegalArgumentException) throw exception
                throw IllegalArgumentException("Unable to prepare the IDE test-tree reporter: ${exception.message}", exception)
            }
        }

        private fun findConfig(workingDirectory: Path, configuredConfigPath: String): Path? {
            if (configuredConfigPath.isNotBlank()) {
                val path = Path.of(configuredConfigPath).let { if (it.isAbsolute) it else workingDirectory.resolve(it) }
                return path.toAbsolutePath().normalize()
            }

            val candidates = configExtensions.mapNotNull { extension ->
                workingDirectory.resolve("web-test-runner.config.$extension")
                    .takeIf(Files::isRegularFile)
            }
            require(candidates.size <= 1) {
                "$MANUAL_SETUP_MESSAGE Multiple web-test-runner.config files were found. Set the config field explicitly."
            }
            return candidates.singleOrNull()
        }

        private fun generateConfig(
            reporterFile: Path,
            userConfig: Path?,
            workingDirectory: Path,
            filesOverride: List<String>?,
            updateSnapshotsOverride: Boolean?,
            watchOverride: Boolean,
        ): String {
            val userConfigImport = userConfig?.let { "const configModule = await import(${jsString(it.toUri().toASCIIString())});" }
                ?: "const configModule = { default: {} };"
            val rerunChecks = if (filesOverride == null) "" else """
                if (config.groups !== undefined && config.groups !== null && (!Array.isArray(config.groups) || config.groups.length > 0)) {
                  throw new Error(${jsString(FILE_SCOPE_UNSAFE_MESSAGE)});
                }
                if (config.rootDir != null && path.resolve(config.rootDir) !== ${jsString(workingDirectory.toString())}) {
                  throw new Error(${jsString(FILE_SCOPE_UNSAFE_MESSAGE)});
                }
            """.trimIndent()
            val filesConfig = filesOverride?.let { files ->
                "files: ${files.joinToString(prefix = "[", postfix = "]") { jsString(it) }}"
            }
            val snapshotsConfig = updateSnapshotsOverride?.let { "updateSnapshots: $it" }
            val watchConfig = "watch: $watchOverride"
            val configProperties = listOfNotNull(filesConfig, snapshotsConfig, watchConfig, "reporters")
                .joinToString(", ")
            return """
                import createTeamCityReporter from ${jsString(reporterFile.toUri().toASCIIString())};
                import { createRequire } from 'node:module';
                import path from 'node:path';
                import { pathToFileURL } from 'node:url';

                $userConfigImport
                const config = configModule.default;
                if (!config || typeof config !== 'object' || Array.isArray(config) || typeof config === 'function') {
                  throw new Error('$MANUAL_SETUP_MESSAGE');
                }
                $rerunChecks
                if (typeof config.groups === 'string' || (Array.isArray(config.groups) && config.groups.some(group => group?.reporters !== undefined))) {
                  throw new Error('$MANUAL_SETUP_MESSAGE');
                }

                let reporters;
                if (config.reporters === undefined || config.reporters === null) {
                  const requireFromProject = createRequire(new URL(${jsString(workingDirectory.resolve("package.json").toUri().toASCIIString())}));
                  const runnerPath = requireFromProject.resolve('@web/test-runner');
                  const runner = await import(pathToFileURL(runnerPath).href);
                  const defaultReporter = runner.defaultReporter ?? runner.default?.defaultReporter;
                  if (typeof defaultReporter !== 'function') {
                    throw new Error('Unable to resolve the WTR default reporter for the IDE test tree. Add reporters explicitly and use the manual setup in the README.');
                  }
                  reporters = [defaultReporter()];
                } else if (Array.isArray(config.reporters)) {
                  reporters = [...config.reporters];
                } else {
                  throw new Error('$MANUAL_SETUP_MESSAGE');
                }

                const marker = Symbol.for('pl.t-code.intellij-plugin-wtr.teamcity-reporter');
                if (!reporters.some(reporter => reporter?.[marker])) reporters.push(createTeamCityReporter());
                export default { ...config, $configProperties, rootDir: config.rootDir ?? ${jsString(workingDirectory.toString())} };
            """.trimIndent()
        }

        private fun jsString(value: String): String =
            "\"${value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r")}\""

        private const val FILE_SCOPE_UNSAFE_MESSAGE =
            "The file-scoped WTR run cannot safely narrow this configuration. Remove configured groups or set rootDir to the run working directory."

        private fun deleteDirectory(directory: Path) {
            runCatching {
                Files.walk(directory).use { paths ->
                    paths.sorted(Comparator.reverseOrder()).forEach { path -> Files.deleteIfExists(path) }
                }
            }
        }
    }
}