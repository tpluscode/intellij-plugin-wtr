package com.github.tpluscode.wtr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WtrCommandLineBuilderTest {
    @Rule
    @JvmField
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `defaults to disabling watch when optional overrides are empty`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val options = optionsWithRunner(projectDirectory)

        val command = WtrCommandLineBuilder.build(options, projectDirectory.absolutePath)

        assertEquals("node", command.nodeExecutable)
        assertEquals(projectDirectory.toPath(), command.workingDirectory)
        assertEquals(listOf(File(projectDirectory, WtrCommandLineBuilder.DEFAULT_RUNNER_PATH).absolutePath), command.arguments)
        assertEquals(emptyMap<String, String>(), command.environmentVariables)
        assertEquals(false, command.watchOverride)
    }

    @Test
    fun `command exposes file patterns separately from process arguments`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val options = optionsWithRunner(projectDirectory).apply {
            files = "packages/lit-helpers/test/localizedLiteral.test.js test/**/*.test.js"
        }

        val command = WtrCommandLineBuilder.build(options, projectDirectory.absolutePath)

        assertEquals(
            listOf("packages/lit-helpers/test/localizedLiteral.test.js", "test/**/*.test.js"),
            command.filePatterns,
        )
        assertTrue(command.arguments.containsAll(command.filePatterns))
    }

    @Test
    fun `watch checkbox overrides WTR config without adding CLI flags`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val options = optionsWithRunner(projectDirectory)

        options.watchEnabled = true
        val watchCommand = WtrCommandLineBuilder.build(options, projectDirectory.absolutePath)
        options.watchEnabled = false
        val nonWatchCommand = WtrCommandLineBuilder.build(options, projectDirectory.absolutePath)

        assertEquals(true, watchCommand.watchOverride)
        assertEquals(false, nonWatchCommand.watchOverride)
        assertFalse(watchCommand.arguments.contains("--watch"))
        assertFalse(nonWatchCommand.arguments.contains("--no-watch"))
    }

    @Test
    fun `only IDE coverage execution overrides WTR coverage configuration`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val options = optionsWithRunner(projectDirectory)

        val ordinaryRun = WtrCommandLineBuilder.build(options, projectDirectory.absolutePath)
        val ideCoverage = WtrCommandLineBuilder.build(options, projectDirectory.absolutePath, ideCoverageEnabled = true)

        assertEquals(null, ordinaryRun.coverageOverride)
        assertEquals(true, ideCoverage.coverageOverride)
        options.additionalArguments = "--coverage"
        assertEquals(null, WtrCommandLineBuilder.build(options, projectDirectory.absolutePath).coverageOverride)
    }

    @Test
    fun `IDE coverage execution rejects conflicting additional argument`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val options = optionsWithRunner(projectDirectory).apply {
            additionalArguments = "--coverage=false"
        }

        assertThrows(IllegalArgumentException::class.java) {
            WtrCommandLineBuilder.build(options, projectDirectory.absolutePath, ideCoverageEnabled = true)
        }
    }

    @Test
    fun `debug uses the normal WTR session instead of manual mode`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val options = optionsWithRunner(projectDirectory)

        val normalCommand = WtrCommandLineBuilder.build(options, projectDirectory.absolutePath)
        val debugCommand = WtrCommandLineBuilder.build(
            options,
            projectDirectory.absolutePath,
            forceIdeBrowserDebugging = true,
        )

        assertFalse(normalCommand.arguments.contains("--manual"))
        assertFalse(debugCommand.arguments.contains("--manual"))
    }

    @Test
    fun `debug mode disables watch without changing saved options`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val options = optionsWithRunner(projectDirectory).apply {
            watchEnabled = true
        }

        val command = WtrCommandLineBuilder.build(
            options,
            projectDirectory.absolutePath,
            forceIdeBrowserDebugging = true,
        )

        assertEquals(false, command.watchOverride)
        assertEquals(true, options.watchEnabled)
    }

    @Test
    fun `IDE browser debugging uses normal WTR mode and disables watch`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val options = optionsWithRunner(projectDirectory).apply { watchEnabled = true }

        val command = WtrCommandLineBuilder.build(
            options,
            projectDirectory.absolutePath,
            forceIdeBrowserDebugging = true,
        )

        assertFalse(command.arguments.contains("--manual"))
        assertEquals(false, command.watchOverride)
        assertEquals(true, options.watchEnabled)
    }

    @Test
    fun `IDE browser debugging rejects browser selections and conflicting arguments`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val selectedBrowser = optionsWithRunner(projectDirectory).apply {
            browserSelection = WtrBrowserSelection.PUPPETEER.name
        }
        assertThrows(IllegalArgumentException::class.java) {
            WtrCommandLineBuilder.build(
                selectedBrowser,
                projectDirectory.absolutePath,
                forceIdeBrowserDebugging = true,
            )
        }

        val selectedGroup = optionsWithRunner(projectDirectory).apply { group = "browser-tests" }
        assertThrows(IllegalArgumentException::class.java) {
            WtrCommandLineBuilder.build(
                selectedGroup,
                projectDirectory.absolutePath,
                forceIdeBrowserDebugging = true,
            )
        }

        listOf("--manual", "--puppeteer", "--playwright", "--browsers chromium").forEach { argument ->
            val conflictingArguments = optionsWithRunner(projectDirectory).apply {
                additionalArguments = argument
            }
            assertThrows(IllegalArgumentException::class.java) {
                WtrCommandLineBuilder.build(
                    conflictingArguments,
                    projectDirectory.absolutePath,
                    forceIdeBrowserDebugging = true,
                )
            }
        }
    }

    @Test
    fun `rejects WTR manual mode arguments`() {
        val projectDirectory = temporaryFolder.newFolder("project")

        listOf("--manual", "--manual=false").forEach { argument ->
            val duplicateManual = optionsWithRunner(projectDirectory).apply {
                additionalArguments = argument
            }
            assertThrows(IllegalArgumentException::class.java) {
                WtrCommandLineBuilder.build(duplicateManual, projectDirectory.absolutePath)
            }
        }
    }


    @Test
    fun `rejects conflicting watch flags whether checkbox is selected or not`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        listOf("--watch", "--watch=false", "--no-watch").forEach { flag ->
            listOf(false, true).forEach { watchEnabled ->
                val options = optionsWithRunner(projectDirectory).apply {
                    this.watchEnabled = watchEnabled
                    additionalArguments = flag
                }

                assertThrows(IllegalArgumentException::class.java) {
                    WtrCommandLineBuilder.build(options, projectDirectory.absolutePath)
                }
            }
        }
    }

    @Test
    fun `passes NODE_OPTIONS unchanged only when configured`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val options = optionsWithRunner(projectDirectory).apply {
            nodeOptions = " --max-old-space-size=4096 --trace-warnings "
        }

        val command = WtrCommandLineBuilder.build(options, projectDirectory.absolutePath)

        assertEquals(mapOf("NODE_OPTIONS" to options.nodeOptions), command.environmentVariables)
    }

    @Test
    fun `uses temporary config override while preserving configured config validation`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val configuredConfig = File(projectDirectory, "wtr.config.mjs").apply { writeText("export default {}") }
        val temporaryConfig = File(projectDirectory, "temporary-config.mjs")
        val options = optionsWithRunner(projectDirectory).apply {
            configPath = configuredConfig.name
        }

        val command = WtrCommandLineBuilder.build(options, projectDirectory.absolutePath, configPathOverride = temporaryConfig.toPath())

        assertEquals(temporaryConfig.absolutePath, command.arguments[command.arguments.indexOf("--config") + 1])
    }

    @Test
    fun `overrides the broad file selection with failed test files`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val options = optionsWithRunner(projectDirectory).apply {
            files = "test/**/*.test.js"
        }

        val command = WtrCommandLineBuilder.build(
            options,
            projectDirectory.absolutePath,
            filesOverride = listOf("test/failing.test.js"),
        )

        assertEquals(
            listOf(File(projectDirectory, WtrCommandLineBuilder.DEFAULT_RUNNER_PATH).absolutePath, "test/failing.test.js"),
            command.arguments,
        )
    }

    @Test
    fun `generated config overrides scoped file arguments while exposing selected paths`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val options = optionsWithRunner(projectDirectory)
        val generatedConfig = File(projectDirectory, "generated-config.mjs")
        val selectedFiles = listOf("packages/a/test/one.test.js")

        val command = WtrCommandLineBuilder.build(
            options,
            projectDirectory.absolutePath,
            configPathOverride = generatedConfig.toPath(),
            filesOverride = selectedFiles,
        )

        assertEquals(
            listOf(
                File(projectDirectory, WtrCommandLineBuilder.DEFAULT_RUNNER_PATH).absolutePath,
                "--config", generatedConfig.absolutePath,
            ),
            command.arguments,
        )
        assertEquals(selectedFiles, command.filePatterns)
    }

    @Test
    fun `legacy gutter grep is ignored for whole-file runs`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val options = optionsWithRunner(projectDirectory).apply {
            files = "example.test.js"
            mochaTestFile = "example.test.js"
            mochaGrep = "^(?:old individual test filter)$"
        }

        val command = WtrCommandLineBuilder.build(options, projectDirectory.absolutePath)

        assertEquals(
            listOf(File(projectDirectory, WtrCommandLineBuilder.DEFAULT_RUNNER_PATH).absolutePath, "example.test.js"),
            command.arguments,
        )
    }

    @Test
    fun `adds snapshot update flag only when selected`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val options = optionsWithRunner(projectDirectory)

        val normalRun = WtrCommandLineBuilder.build(options, projectDirectory.absolutePath)
        options.updateSnapshots = true
        val snapshotRun = WtrCommandLineBuilder.build(options, projectDirectory.absolutePath)

        assertEquals(false, normalRun.arguments.contains("--update-snapshots"))
        assertEquals(true, snapshotRun.arguments.contains("--update-snapshots"))
    }

    @Test
    fun `rejects snapshot update option in additional arguments`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val options = optionsWithRunner(projectDirectory).apply {
            additionalArguments = "--update-snapshots"
        }

        assertThrows(IllegalArgumentException::class.java) {
            WtrCommandLineBuilder.build(options, projectDirectory.absolutePath)
        }
    }

    @Test
    fun `resolves project and working directory paths and adds selected WTR options`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val packageDirectory = File(projectDirectory, "packages/ui").apply { mkdirs() }
        val runner = File(packageDirectory, WtrCommandLineBuilder.DEFAULT_RUNNER_PATH).apply {
            parentFile.mkdirs()
            writeText("")
        }
        val config = File(packageDirectory, "wtr.config.mjs").apply { writeText("export default {}") }
        val options = WtrOptions().apply {
            workingDirectory = "packages/ui"
            configPath = "wtr.config.mjs"
            files = "test/**/*.test.js"
            group = "components"
            browserSelection = WtrBrowserSelection.PLAYWRIGHT_CHROMIUM.name
            additionalArguments = "--node-resolve --concurrency 1"
        }

        val command = WtrCommandLineBuilder.build(options, projectDirectory.absolutePath)

        assertEquals(packageDirectory.toPath(), command.workingDirectory)
        assertEquals(
            listOf(
                runner.absolutePath,
                "test/**/*.test.js",
                "--config", config.absolutePath,
                "--group", "components",
                "--playwright", "--browsers", "chromium",
                "--node-resolve", "--concurrency", "1",
            ),
            command.arguments,
        )
    }

    @Test
    fun `discovers a single WTR installation under a workspace package`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val packageRunner = File(
            projectDirectory,
            "packages/app/${WtrCommandLineBuilder.DEFAULT_RUNNER_PATH}",
        ).apply {
            parentFile.mkdirs()
            writeText("")
        }

        val command = WtrCommandLineBuilder.build(WtrOptions(), projectDirectory.absolutePath)

        assertEquals(packageRunner.absolutePath, command.arguments.single())
    }

    @Test
    fun `prefers project root installation when packages also install WTR`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val rootRunner = File(projectDirectory, WtrCommandLineBuilder.DEFAULT_RUNNER_PATH).apply {
            parentFile.mkdirs()
            writeText("")
        }
        File(projectDirectory, "packages/app/${WtrCommandLineBuilder.DEFAULT_RUNNER_PATH}").apply {
            parentFile.mkdirs()
            writeText("")
        }

        val command = WtrCommandLineBuilder.build(WtrOptions(), projectDirectory.absolutePath)

        assertEquals(rootRunner.absolutePath, command.arguments.single())
    }

    @Test
    fun `runner dropdown candidates are ordered by distance from working directory`() {
        val projectDirectory = temporaryFolder.newFolder("project").toPath()
        val rootRunner = projectDirectory.resolve(WtrCommandLineBuilder.DEFAULT_RUNNER_PATH).toFile().apply {
            parentFile.mkdirs()
            writeText("")
        }
        val workingDirectory = projectDirectory.resolve("packages/app")
        val workingRunner = workingDirectory.resolve(WtrCommandLineBuilder.DEFAULT_RUNNER_PATH).toFile().apply {
            parentFile.mkdirs()
            writeText("")
        }
        val otherRunner = projectDirectory.resolve("packages/docs/${WtrCommandLineBuilder.DEFAULT_RUNNER_PATH}").toFile().apply {
            parentFile.mkdirs()
            writeText("")
        }

        val candidates = WtrRunnerDiscovery.discover(projectDirectory, workingDirectory)

        assertEquals(
            listOf(workingRunner.toPath(), rootRunner.toPath(), otherRunner.toPath()).map { it.toAbsolutePath().normalize() },
            candidates,
        )
    }

    @Test
    fun `runner discovery includes hoisted ancestor installations`() {
        val repositoryRoot = temporaryFolder.newFolder("repository").toPath()
        val projectDirectory = repositoryRoot.resolve("packages/app").toFile().apply { mkdirs() }.toPath()
        val hoistedRunner = repositoryRoot.resolve(WtrCommandLineBuilder.DEFAULT_RUNNER_PATH).toFile().apply {
            parentFile.mkdirs()
            writeText("")
        }

        assertEquals(
            listOf(hoistedRunner.toPath().toAbsolutePath().normalize()),
            WtrRunnerDiscovery.discover(projectDirectory, projectDirectory),
        )
    }

    @Test
    fun `runner discovery returns no dropdown candidates when WTR is not installed`() {
        val projectDirectory = temporaryFolder.newFolder("project").toPath()

        assertTrue(WtrRunnerDiscovery.discover(projectDirectory, projectDirectory).isEmpty())
    }

    @Test
    fun `selects the nearest runner when multiple package installations exist`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val appRunner = File(projectDirectory, "packages/app/${WtrCommandLineBuilder.DEFAULT_RUNNER_PATH}").apply {
            parentFile.mkdirs()
            writeText("")
        }
        File(projectDirectory, "packages/docs/${WtrCommandLineBuilder.DEFAULT_RUNNER_PATH}").apply {
            parentFile.mkdirs()
            writeText("")
        }

        val command = WtrCommandLineBuilder.build(
            WtrOptions().apply { workingDirectory = "packages/app" },
            projectDirectory.absolutePath,
        )

        assertEquals(appRunner.absolutePath, command.arguments.single())
    }

    @Test
    fun `explicit runner script overrides discovered root installation`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        File(projectDirectory, WtrCommandLineBuilder.DEFAULT_RUNNER_PATH).apply {
            parentFile.mkdirs()
            writeText("")
        }
        val explicitRunner = File(projectDirectory, "tools/wtr.js").apply {
            parentFile.mkdirs()
            writeText("")
        }
        val options = WtrOptions().apply { runnerScript = "tools/wtr.js" }

        val command = WtrCommandLineBuilder.build(options, projectDirectory.absolutePath)

        assertEquals(explicitRunner.absolutePath, command.arguments.single())
    }

    @Test
    fun `legacy default runner path remains an auto-discovery setting`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val packageRunner = File(
            projectDirectory,
            "packages/app/${WtrCommandLineBuilder.DEFAULT_RUNNER_PATH}",
        ).apply {
            parentFile.mkdirs()
            writeText("")
        }
        val options = WtrOptions().apply { runnerScript = WtrCommandLineBuilder.DEFAULT_RUNNER_PATH }

        val command = WtrCommandLineBuilder.build(options, projectDirectory.absolutePath)

        assertEquals(packageRunner.absolutePath, command.arguments.single())
    }

    @Test
    fun `rejects missing runner scripts and conflicting structured arguments`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val options = WtrOptions()

        assertThrows(IllegalArgumentException::class.java) {
            WtrCommandLineBuilder.build(options, projectDirectory.absolutePath)
        }

        optionsWithRunner(projectDirectory).apply {
            files = "test/**/*.test.js"
            additionalArguments = "--files another/**/*.test.js"
        }.also { conflictingOptions ->
            assertThrows(IllegalArgumentException::class.java) {
                WtrCommandLineBuilder.build(conflictingOptions, projectDirectory.absolutePath)
            }
        }
    }

    @Test
    fun `missing runner is allowed during configuration validation but fails when starting`() {
        val projectDirectory = temporaryFolder.newFolder("project")
        val options = WtrOptions()

        val validationCommand = WtrCommandLineBuilder.build(
            options,
            projectDirectory.absolutePath,
            allowMissingRunner = true,
        )

        assertEquals(
            File(projectDirectory, WtrCommandLineBuilder.DEFAULT_RUNNER_PATH).absolutePath,
            validationCommand.arguments.single(),
        )
        assertThrows(IllegalArgumentException::class.java) {
            WtrCommandLineBuilder.build(options, projectDirectory.absolutePath)
        }
    }

    private fun optionsWithRunner(projectDirectory: File): WtrOptions {
        File(projectDirectory, WtrCommandLineBuilder.DEFAULT_RUNNER_PATH).apply {
            parentFile.mkdirs()
            writeText("")
        }
        return WtrOptions()
    }
}