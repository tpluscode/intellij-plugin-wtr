package com.github.tpluscode.wtr

import com.intellij.util.execution.ParametersListUtil
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator
import java.util.UUID

internal class WtrReporterConfigBridge private constructor(
    val configFile: Path,
    val coverageReportPath: Path?,
    val coverageExpected: Boolean,
    val ideBrowserLauncherToken: String?,
    val ideBrowserLauncherReadyDirectory: Path?,
    val ideBrowserLauncherSourceRootFile: Path?,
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
        private const val MANUAL_SETUP_MESSAGE =
            "The IDE test tree cannot safely wrap this WTR configuration. Add the bundled reporter manually; see the WTR test-tree setup in the README."

        fun create(
            workingDirectory: Path,
            configuredConfigPath: String,
            additionalArguments: String,
            filesOverride: List<String>? = null,
            updateSnapshotsOverride: Boolean? = null,
            watchOverride: Boolean = false,
            debugMode: Boolean = false,
            coverageOverride: Boolean? = null,
        ): WtrReporterConfigBridge {
            val extraArguments = try {
                ParametersListUtil.parse(additionalArguments)
            } catch (exception: IllegalArgumentException) {
                throw IllegalArgumentException("Unable to parse additional arguments: ${exception.message}", exception)
            }
            require(extraArguments.none { it == "--config" || it.startsWith("--config=") }) {
                "$MANUAL_SETUP_MESSAGE Use the dedicated WTR config field instead of --config in additional arguments."
            }

            val userConfig = WtrConfigDiscovery.findConfig(
                workingDirectory,
                configuredConfigPath,
                "$MANUAL_SETUP_MESSAGE Multiple web-test-runner.config files were found. Set the config field explicitly.",
            )
            val temporaryDirectory = Files.createTempDirectory("wtr-ide-reporter-")
            val ideBrowserLauncherToken = if (debugMode) UUID.randomUUID().toString() else null
            try {
                val reporterFile = temporaryDirectory.resolve("reporter.cjs")
                WtrReporterConfigBridge::class.java.getResourceAsStream("/reporter.cjs")?.use { input ->
                    Files.copy(input, reporterFile)
                } ?: throw IllegalStateException("The bundled WTR reporter resource is missing.")
                val coverageReportPath = if (coverageOverride == true) {
                    temporaryDirectory.resolve("coverage/lcov.info")
                } else {
                    null
                }

                val ideBrowserLauncherFile = if (debugMode) {
                    temporaryDirectory.resolve("ide-browser-launcher.mjs").also { launcherFile ->
                        WtrReporterConfigBridge::class.java.getResourceAsStream("/ide-browser-launcher.mjs")?.use { input ->
                            Files.copy(input, launcherFile)
                        } ?: throw IllegalStateException("The bundled WTR IDE browser launcher resource is missing.")
                    }
                } else {
                    null
                }
                val ideBrowserLauncherReadyDirectory = if (debugMode) {
                    temporaryDirectory.resolve("browser-ready").also { Files.createDirectories(it) }
                } else {
                    null
                }
                val ideBrowserLauncherSourceRootFile = ideBrowserLauncherReadyDirectory?.resolve("source-root")
                val ideBrowserSourceMapFiles = if (debugMode) {
                    sourceMapFiles(filesOverride, workingDirectory)
                } else {
                    emptyMap()
                }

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
                        debugMode,
                        ideBrowserLauncherFile,
                        ideBrowserLauncherToken,
                        ideBrowserLauncherReadyDirectory,
                        ideBrowserLauncherSourceRootFile,
                        ideBrowserSourceMapFiles,
                        rootDirOverride(extraArguments),
                        coverageReportPath,
                        coverageOverride,
                    ),
                )
                return WtrReporterConfigBridge(
                    generatedConfig,
                    coverageReportPath,
                    coverageOverride == true,
                    ideBrowserLauncherToken,
                    ideBrowserLauncherReadyDirectory,
                    ideBrowserLauncherSourceRootFile,
                    temporaryDirectory,
                )
            } catch (exception: Exception) {
                deleteDirectory(temporaryDirectory)
                if (exception is IllegalArgumentException) throw exception
                throw IllegalArgumentException("Unable to prepare the IDE test-tree reporter: ${exception.message}", exception)
            }
        }


        private fun generateConfig(
            reporterFile: Path,
            userConfig: Path?,
            workingDirectory: Path,
            filesOverride: List<String>?,
            updateSnapshotsOverride: Boolean?,
            watchOverride: Boolean,
            debugMode: Boolean,
            ideBrowserLauncherFile: Path?,
            ideBrowserLauncherToken: String?,
            ideBrowserLauncherReadyDirectory: Path?,
            ideBrowserLauncherSourceRootFile: Path?,
            ideBrowserSourceMapFiles: Map<String, String>,
            rootDirOverride: String?,
            coverageReportPath: Path?,
            coverageOverride: Boolean?,
        ): String {
            val userConfigImport = userConfig?.let { "const configModule = await import(${jsString(it.toUri().toASCIIString())});" }
                ?: "const configModule = { default: {} };"
            val rerunChecks = if (filesOverride == null) "" else """
                const effectiveRootDir = ${rootDirOverride?.let(::jsString) ?: "config.rootDir ?? '.'"};
                if (path.resolve(${jsString(workingDirectory.toString())}, effectiveRootDir) !== ${jsString(workingDirectory.toString())}) {
                  throw new Error(${jsString(FILE_SCOPE_UNSAFE_MESSAGE)});
                }
            """.trimIndent()
            val fileScopeSetup = filesOverride?.let { files ->
                """
                    const selectedFiles = ${files.joinToString(prefix = "[", postfix = "]") { jsString(it) }};
                    if (selectedFiles.length === 0) {
                      throw new Error(${jsString(FILE_SCOPE_UNSAFE_MESSAGE)});
                    }
                    const normalizedFilePath = file => path.resolve(${jsString(workingDirectory.toString())}, file).split(path.sep).join('/');
                    let scopedFiles = selectedFiles;
                    let scopedGroups = config.groups;
                    if (Array.isArray(config.groups) && config.groups.length > 0) {
                      const requireFromProject = createRequire(new URL(${jsString(workingDirectory.resolve("package.json").toUri().toASCIIString())}));
                      const runnerPath = requireFromProject.resolve('@web/test-runner');
                      const requireFromRunner = createRequire(runnerPath);
                      const corePath = requireFromRunner.resolve('@web/test-runner-core');
                      const requireFromCore = createRequire(corePath);
                      const globbyModule = requireFromCore('globby');
                      const globby = globbyModule.default ?? globbyModule;
                      if (typeof globby !== 'function') {
                        throw new Error(${jsString(FILE_SCOPE_UNSAFE_MESSAGE)});
                      }
                      const resolveSelectedFiles = async filePatterns => {
                        const patterns = typeof filePatterns === 'string' ? [filePatterns] : filePatterns;
                        if (!Array.isArray(patterns) || patterns.length === 0 || patterns.some(pattern => typeof pattern !== 'string')) {
                          return [];
                        }
                        const matches = await globby(patterns, {
                          cwd: ${jsString(workingDirectory.toString())},
                          onlyFiles: true,
                        });
                        const matchedPaths = new Set(matches.map(normalizedFilePath));
                        return selectedFiles.filter(file => matchedPaths.has(normalizedFilePath(file)));
                      };
                      const groups = [];
                      for (const group of config.groups) {
                        const groupFiles = await resolveSelectedFiles(group?.files);
                        if (groupFiles.length > 0) groups.push({ ...group, files: groupFiles });
                      }
                      const hasDefaultFiles = (typeof config.files === 'string' && config.files.length > 0) ||
                        (Array.isArray(config.files) && config.files.length > 0);
                      const defaultFiles = hasDefaultFiles ? await resolveSelectedFiles(config.files) : [];
                      const matchedFiles = new Set([...groups.flatMap(group => group.files), ...defaultFiles].map(normalizedFilePath));
                      if (selectedFiles.length === 0 || selectedFiles.some(file => !matchedFiles.has(normalizedFilePath(file)))) {
                        throw new Error(${jsString(FILE_SCOPE_UNSAFE_MESSAGE)});
                      }
                      if (groups.length === 0 && defaultFiles.length === 0) {
                        throw new Error(${jsString(FILE_SCOPE_UNSAFE_MESSAGE)});
                      }
                      scopedFiles = defaultFiles.length > 0 ? defaultFiles : undefined;
                      scopedGroups = groups;
                    }
                """.trimIndent()
            }.orEmpty()
            val filesConfig = filesOverride?.let {
                if (debugMode) listOf("files: scopedFiles") else listOf("files: scopedFiles", "groups: scopedGroups")
            }
            val snapshotsConfig = updateSnapshotsOverride?.let { "updateSnapshots: $it" }
            val watchConfig = "watch: $watchOverride"
            val coverageConfig = coverageOverride?.let { "coverage: $it" }
            val debugTargetCheck = if (debugMode) DEBUG_TARGET_CHECK else ""
            val ideBrowserLauncherImport = ideBrowserLauncherFile?.let {
                "import createIdeBrowserLauncher from ${jsString(it.toUri().toASCIIString())};"
            }.orEmpty()
            val ideBrowserSourceRootImport = if (ideBrowserLauncherSourceRootFile != null) {
                "import { readFile, writeFile } from 'node:fs/promises';"
            } else {
                ""
            }
            val ideBrowserSourceRootSetup = ideBrowserLauncherSourceRootFile?.let { sourceRootFile ->
                val rootDirExpression = rootDirOverride?.let(::jsString) ?: "config.rootDir ?? '.'"
                """
                    await writeFile(${jsString(sourceRootFile.toString())}, path.resolve(${jsString(workingDirectory.toString())}, $rootDirExpression));
                """.trimIndent()
            }.orEmpty()
            val ideBrowserSourceMapSetup = if (ideBrowserSourceMapFiles.isEmpty()) {
                ""
            } else {
                val sourceFiles = ideBrowserSourceMapFiles.entries.joinToString(",\n") {
                    "[${jsString(it.key)}, ${jsString(it.value)}]"
                }
                """
                    const ideBrowserSourceMapFiles = new Map([
                      $sourceFiles
                    ]);
                    const ideBrowserSourceMapPlugin = {
                      name: 'wtr-ide-original-source',
                      async transform(context) {
                        const sourceFile = ideBrowserSourceMapFiles.get(context.path);
                        if (!sourceFile || typeof context.body !== 'string') return;
                        let originalSource;
                        try {
                          originalSource = await readFile(new URL(sourceFile), 'utf8');
                        } catch {
                          return;
                        }
                        if (context.body !== originalSource) return;
                        const sourceLines = originalSource.split(/\r\n|\r|\n/);
                        if (sourceLines[sourceLines.length - 1] === '') sourceLines.pop();
                        const sourceMap = {
                          version: 3,
                          file: context.path,
                          sources: [sourceFile],
                          sourcesContent: [originalSource],
                          names: [],
                          mappings: sourceLines.map((_, index) => index === 0 ? 'AAAA' : 'AACA').join(';'),
                        };
                        const sourceMapUrl = Buffer.from(JSON.stringify(sourceMap)).toString('base64');
                        const separator = originalSource.endsWith('\n') || originalSource.endsWith('\r') ? '' : '\n';
                        return {
                          body: originalSource + separator + '//# sourceMappingURL=data:application/json;base64,' + sourceMapUrl,
                        };
                      },
                    };
                """.trimIndent()
            }
            val ideBrowserSourceMapConfig = if (ideBrowserSourceMapFiles.isEmpty()) {
                null
            } else {
                "plugins: [...(config.plugins ?? []), ideBrowserSourceMapPlugin]"
            }
            val ideBrowserLauncherSetup = if (debugMode) {
                """
                    if (config.browsers != null && (!Array.isArray(config.browsers) || config.browsers.length > 0)) {
                      throw new Error('The IDE browser launcher cannot replace configured WTR browsers. Remove config.browsers for this Debug run.');
                    }
                    if (config.testRunnerHtml != null) {
                      throw new Error('The IDE browser launcher does not support a custom testRunnerHtml.');
                    }
                    const ideBrowserLauncher = createIdeBrowserLauncher({
                      token: ${jsString(checkNotNull(ideBrowserLauncherToken))},
                      readyDirectory: ${jsString(checkNotNull(ideBrowserLauncherReadyDirectory).toString())},
                      startupTimeoutMs: 60000,
                    });
                    const maxBrowserStartTimeout = 2147483647;
                    const ideDebugBrowserStartTimeout = value => {
                      const duration = Number(value ?? 30000);
                      return Number.isFinite(duration)
                        ? Math.min(maxBrowserStartTimeout, Math.max(duration, 120000))
                        : 120000;
                    };
                """.trimIndent()
            } else {
                ""
            }
            val ideBrowserGroupsSetup = if (debugMode) {
                """
                    const { groups: _groups, ...configWithoutGroups } = config;
                    config = configWithoutGroups;
                """.trimIndent()
            } else {
                ""
            }
            val ideBrowserLauncherConfig = if (debugMode) {
                "browsers: [ideBrowserLauncher], browserStartTimeout: ideDebugBrowserStartTimeout(config.browserStartTimeout ?? 30000)"
            } else {
                null
            }
            val configProperties = (filesConfig.orEmpty() + listOfNotNull(
                snapshotsConfig,
                watchConfig,
                coverageConfig,
                ideBrowserLauncherConfig,
                ideBrowserSourceMapConfig,
                "reporters",
            )).joinToString(", ")
            return """
                import createTeamCityReporter from ${jsString(reporterFile.toUri().toASCIIString())};
                $ideBrowserLauncherImport
                $ideBrowserSourceRootImport
                import { createRequire } from 'node:module';
                import path from 'node:path';
                import { pathToFileURL } from 'node:url';

                $userConfigImport
                let config = configModule.default;
                if (!config || typeof config !== 'object' || Array.isArray(config) || typeof config === 'function') {
                  throw new Error('$MANUAL_SETUP_MESSAGE');
                }
                $ideBrowserGroupsSetup
                $rerunChecks
                $debugTargetCheck
                $ideBrowserSourceRootSetup
                $ideBrowserSourceMapSetup
                $ideBrowserLauncherSetup
                if ((config.groups !== undefined && config.groups !== null && !Array.isArray(config.groups)) ||
                    (Array.isArray(config.groups) && config.groups.some(group => group?.reporters !== undefined))) {
                  throw new Error('$MANUAL_SETUP_MESSAGE');
                }
                $fileScopeSetup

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
                const ideReporter = reporters.find(reporter => reporter?.[marker]);
                if (ideReporter) {
                  if (${coverageReportPath != null}) {
                    if (typeof ideReporter.setCoverageReportPath !== 'function') {
                      throw new Error('The configured IDE reporter cannot write the IDE coverage report. Update its bundled reporter version.');
                    }
                    ideReporter.setCoverageReportPath(${coverageReportPath?.let { jsString(it.toString()) }});
                  }
                } else {
                  reporters.push(createTeamCityReporter({
                    coverageReportPath: ${coverageReportPath?.let { jsString(it.toString()) } ?: "null"},
                  }));
                }
                export default { ...config, $configProperties, rootDir: config.rootDir ?? ${jsString(workingDirectory.toString())} };
            """.trimIndent()
        }

        private fun jsString(value: String): String =
            "\"${value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r")}\""

        private fun sourceMapFiles(files: List<String>?, workingDirectory: Path): Map<String, String> {
            val normalizedWorkingDirectory = workingDirectory.toAbsolutePath().normalize()
            return files.orEmpty().mapNotNull { filePattern ->
                val path = runCatching { Path.of(filePattern) }.getOrNull() ?: return@mapNotNull null
                val sourceFile = (if (path.isAbsolute) path else normalizedWorkingDirectory.resolve(path))
                    .toAbsolutePath()
                    .normalize()
                    .takeIf { it.startsWith(normalizedWorkingDirectory) && Files.isRegularFile(it) }
                    ?: return@mapNotNull null
                val extension = sourceFile.fileName?.toString()?.substringAfterLast('.', "")?.lowercase()
                if (extension != "js" && extension != "mjs") return@mapNotNull null
                val relativePath = normalizedWorkingDirectory.relativize(sourceFile)
                val remotePath = URI(
                    null,
                    null,
                    "/${relativePath.toString().replace(java.io.File.separatorChar, '/')}",
                    null,
                ).rawPath
                remotePath to sourceFile.toUri().toASCIIString()
            }.toMap()
        }

        private fun rootDirOverride(arguments: List<String>): String? {
            var rootDir: String? = null
            var index = 0
            while (index < arguments.size) {
                val argument = arguments[index]
                if (argument == "--") break
                when {
                    argument == "--root-dir" -> {
                        arguments.getOrNull(index + 1)?.let { value ->
                            rootDir = value
                            index++
                        }
                    }
                    argument.startsWith("--root-dir=") -> rootDir = argument.substringAfter('=')
                }
                index++
            }
            return rootDir
        }

        private const val FILE_SCOPE_UNSAFE_MESSAGE =
            "The file-scoped WTR run cannot safely narrow this configuration. Ensure every selected file matches a configured group or default files pattern, and set rootDir to the run working directory."

        private val DEBUG_TARGET_CHECK = """
            const cliEsbuildTargets = [];
            const processArguments = process.argv;
            for (let index = 1; index < processArguments.length; index += 1) {
              const argument = processArguments[index];
              if (argument === '--esbuild-target' && processArguments[index + 1] && !processArguments[index + 1].startsWith('-')) {
                cliEsbuildTargets.push(processArguments[index + 1]);
                index += 1;
              } else if (argument.startsWith('--esbuild-target=')) {
                cliEsbuildTargets.push(argument.slice('--esbuild-target='.length));
              }
            }
            const reportedEsbuildTargets = [];
            const addEsbuildTarget = (source, target) => {
              const values = typeof target === 'string'
                ? target.split(',').map(value => value.trim()).filter(Boolean)
                : Array.isArray(target) && target.length > 0 && target.every(value => typeof value === 'string')
                  ? target.flatMap(value => value.split(',').map(item => item.trim()).filter(Boolean))
                  : [];
              if (values.length > 0 && values.some(value => value.toLowerCase() !== 'esnext')) {
                reportedEsbuildTargets.push(source + ': ' + values.join(', '));
              }
            };
            if (cliEsbuildTargets.length > 0) {
              cliEsbuildTargets.forEach(target => addEsbuildTarget('--esbuild-target', target));
            } else if (config.esbuildTarget !== undefined && config.esbuildTarget !== null) {
              addEsbuildTarget('esbuildTarget', config.esbuildTarget);
            }
            if (Array.isArray(config.plugins)) {
              for (const plugin of config.plugins) {
                if (plugin?.name === 'esbuild' && plugin.esbuildConfig?.target !== undefined) {
                  addEsbuildTarget('@web/dev-server-esbuild', plugin.esbuildConfig.target);
                }
              }
            }
            if (reportedEsbuildTargets.length > 0) {
              console.warn(
                'WTR_IDE_DEBUG_WARNING: ' + reportedEsbuildTargets.join('; ') +
                ' may transform JavaScript and shift breakpoint lines. Set the applicable target to \'esnext\' to avoid syntax transforms; TypeScript/JSX transforms may still apply.',
              );
            }
        """.trimIndent()

        private fun deleteDirectory(directory: Path) {
            runCatching {
                Files.walk(directory).use { paths ->
                    paths.sorted(Comparator.reverseOrder()).forEach { path -> Files.deleteIfExists(path) }
                }
            }
        }
    }
}