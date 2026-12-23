package com.github.tpluscode.wtr

import com.intellij.util.execution.ParametersListUtil
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

data class WtrCommandLine(
    val nodeExecutable: String,
    val workingDirectory: Path,
    val arguments: List<String>,
    val environmentVariables: Map<String, String> = emptyMap(),
    val watchOverride: Boolean = false,
    val coverageOverride: Boolean? = null,
    val filePatterns: List<String> = emptyList(),
)

enum class WtrBrowserSelection(private val label: String) {
    INHERIT("Use WTR configuration"),
    PUPPETEER("Puppeteer"),
    PLAYWRIGHT_CHROMIUM("Playwright — Chromium"),
    PLAYWRIGHT_FIREFOX("Playwright — Firefox"),
    PLAYWRIGHT_WEBKIT("Playwright — WebKit");

    override fun toString(): String = label
}

object WtrCommandLineBuilder {
    const val DEFAULT_RUNNER_PATH = "node_modules/@web/test-runner/dist/bin.js"

    private val browserFlags = setOf("--playwright", "--puppeteer", "--browsers")

    fun build(
        options: WtrOptions,
        projectBasePath: String?,
        resolvedNodeExecutable: String? = null,
        configPathOverride: Path? = null,
        filesOverride: List<String>? = null,
        forceIdeBrowserDebugging: Boolean = false,
        ideCoverageEnabled: Boolean = false,
        allowMissingRunner: Boolean = false,
    ): WtrCommandLine {
        val projectDirectory = projectBasePath
            ?.takeIf(String::isNotBlank)
            ?.let(Paths::get)
            ?.toAbsolutePath()
            ?.normalize()
            ?: throw IllegalArgumentException("The project must have a base directory.")

        val workingDirectory = resolvePath(projectDirectory, options.workingDirectory.ifBlank { "." })
        require(Files.isDirectory(workingDirectory)) {
            "Working directory does not exist: $workingDirectory"
        }

        val runnerScript = try {
            WtrRunnerDiscovery.resolve(projectDirectory, workingDirectory, options.runnerScript)
        } catch (exception: WtrRunnerNotFoundException) {
            if (!allowMissingRunner) throw exception
            workingDirectory.resolve(DEFAULT_RUNNER_PATH).normalize()
        }

        val nodeExecutable = resolveNodeExecutable(resolvedNodeExecutable ?: options.nodeInterpreter, workingDirectory)
        val configPath = options.configPath.trim().takeIf(String::isNotEmpty)?.let {
            resolvePath(workingDirectory, it).also { path ->
                require(Files.isRegularFile(path)) { "WTR config file does not exist: $path" }
            }
        }
        val filePatterns = filesOverride ?: parseArguments(options.files, "test file patterns")
        val extraArguments = parseArguments(options.additionalArguments, "additional arguments")
        val browserSelection = parseBrowserSelection(options.browserSelection)
        val ideBrowserDebugging = forceIdeBrowserDebugging
        val watchOverride = options.watchEnabled && !ideBrowserDebugging
        val coverageOverride = true.takeIf { ideCoverageEnabled }

        require(extraArguments.none { it.isOption("--manual") }) {
            "The IDE test tree cannot be combined with WTR --manual mode. Remove it from additional arguments."
        }
        validateNoConflict(extraArguments, "--config", configPath != null || configPathOverride != null)
        validateNoConflict(extraArguments, "--group", options.group.isNotBlank())
        validateNoConflict(extraArguments, "--files", filePatterns.isNotEmpty())
        require(extraArguments.none { it.isOption("--update-snapshots") }) {
            "Use the Update snapshots checkbox instead of setting --update-snapshots in additional arguments."
        }
        require(extraArguments.none { it.isOption("--watch") || it.isOption("--no-watch") }) {
            "Use the Watch checkbox instead of setting --watch or --no-watch in additional arguments."
        }
        if (coverageOverride != null) {
            require(extraArguments.none { it.isOption("--coverage") }) {
                "Do not set --coverage in additional arguments when using the IDE's Run with Coverage action."
            }
        }
        if (browserSelection != WtrBrowserSelection.INHERIT) {
            require(extraArguments.none { argument -> browserFlags.any { flag -> argument.isOption(flag) } }) {
                "Additional arguments cannot set a browser launcher when a browser is selected above."
            }
        }
        if (ideBrowserDebugging) {
            require(options.group.isBlank()) {
                "The IDE browser launcher does not support WTR groups. Clear the group option."
            }
            require(browserSelection == WtrBrowserSelection.INHERIT) {
                "The IDE browser launcher cannot be combined with a selected browser. Set Browser to Use WTR configuration."
            }
            require(extraArguments.none { argument -> browserFlags.any { flag -> argument.isOption(flag) } }) {
                "The IDE browser launcher cannot be combined with browser launcher arguments."
            }
            require(extraArguments.none { it.isOption("--group") }) {
                "The IDE browser launcher does not support WTR groups. Clear the group option."
            }
        }

        val arguments = buildList {
            add(runnerScript.toString())
            val effectiveConfigPath = configPathOverride ?: configPath
            if (configPathOverride == null || filesOverride == null) addAll(filePatterns)
            if (effectiveConfigPath != null) {
                add("--config")
                add(effectiveConfigPath.toString())
            }
            options.group.trim().takeIf(String::isNotEmpty)?.let {
                add("--group")
                add(it)
            }
            if (options.updateSnapshots) add("--update-snapshots")
            when (browserSelection) {
                WtrBrowserSelection.INHERIT -> Unit
                WtrBrowserSelection.PUPPETEER -> add("--puppeteer")
                WtrBrowserSelection.PLAYWRIGHT_CHROMIUM,
                WtrBrowserSelection.PLAYWRIGHT_FIREFOX,
                WtrBrowserSelection.PLAYWRIGHT_WEBKIT,
                -> {
                    add("--playwright")
                    add("--browsers")
                    add(browserSelection.playwrightBrowser())
                }
            }
            addAll(extraArguments)
        }

        val environmentVariables = options.nodeOptions.takeIf(String::isNotEmpty)
            ?.let { mapOf("NODE_OPTIONS" to it) }
            .orEmpty()

        return WtrCommandLine(
            nodeExecutable,
            workingDirectory,
            arguments,
            environmentVariables,
            watchOverride,
            coverageOverride,
            filePatterns,
        )
    }

    private fun resolveNodeExecutable(value: String, workingDirectory: Path): String {
        val executable = value.trim().ifEmpty { "node" }
        val path = Paths.get(executable)
        if (path.isAbsolute || executable.contains('/') || executable.contains('\\')) {
            val resolved = resolvePath(workingDirectory, executable)
            require(Files.isRegularFile(resolved)) { "Node.js interpreter does not exist: $resolved" }
            return resolved.toString()
        }
        return executable
    }

    private fun resolvePath(base: Path, value: String): Path {
        val path = Paths.get(value)
        return (if (path.isAbsolute) path else base.resolve(path)).toAbsolutePath().normalize()
    }

    private fun parseArguments(value: String, description: String): List<String> = try {
        ParametersListUtil.parse(value)
    } catch (exception: IllegalArgumentException) {
        throw IllegalArgumentException("Unable to parse $description: ${exception.message}", exception)
    }

    private fun validateNoConflict(arguments: List<String>, flag: String, structuredValueSet: Boolean) {
        if (structuredValueSet && arguments.any { it.isOption(flag) }) {
            throw IllegalArgumentException("Specify $flag either in its dedicated field or in additional arguments, not both.")
        }
    }

    private fun parseBrowserSelection(value: String): WtrBrowserSelection = try {
        WtrBrowserSelection.valueOf(value)
    } catch (exception: IllegalArgumentException) {
        throw IllegalArgumentException("Unknown browser selection: $value", exception)
    }


    private fun WtrBrowserSelection.playwrightBrowser(): String = when (this) {
        WtrBrowserSelection.PLAYWRIGHT_CHROMIUM -> "chromium"
        WtrBrowserSelection.PLAYWRIGHT_FIREFOX -> "firefox"
        WtrBrowserSelection.PLAYWRIGHT_WEBKIT -> "webkit"
        else -> error("$this is not a Playwright browser selection")
    }

    private fun String.isOption(flag: String): Boolean = this == flag || startsWith("$flag=")
}