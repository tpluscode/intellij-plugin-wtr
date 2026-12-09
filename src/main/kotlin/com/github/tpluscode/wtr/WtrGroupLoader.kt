package com.github.tpluscode.wtr

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

internal object WtrGroupLoader {
    private const val TIMEOUT_SECONDS = 15L
    private const val MAX_OUTPUT_BYTES = 1_048_576
    private const val GROUP_MARKER = "__WTR_GROUPS__"

    fun load(
        nodeExecutable: String,
        workingDirectory: Path,
        configPath: Path?,
        nodeOptions: String,
        runnerPath: Path?,
    ): List<String> {
        if (configPath == null) return emptyList()
        require(Files.isRegularFile(configPath)) { "WTR config file does not exist: $configPath" }

        val script = checkNotNull(javaClass.getResourceAsStream("/wtr-group-discovery.mjs")) {
            "The bundled WTR group-discovery script is missing."
        }.bufferedReader().use { it.readText() }
        val process = try {
            ProcessBuilder(nodeExecutable, "--input-type=module", "--eval", script)
                .directory(workingDirectory.toFile())
                .apply {
                    environment()["WTR_CONFIG_PATH"] = configPath.toAbsolutePath().normalize().toString()
                    if (nodeOptions.isNotBlank()) environment()["NODE_OPTIONS"] = nodeOptions
                    runnerPath?.let { environment()["WTR_RUNNER_PATH"] = it.toAbsolutePath().normalize().toString() }
                }
                .redirectErrorStream(true)
                .start()
        } catch (exception: Exception) {
            throw IllegalArgumentException("Unable to start Node.js to load WTR groups: ${exception.message}", exception)
        }

        val outputFuture = CompletableFuture.supplyAsync { readOutput(process) }
        if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            process.waitFor(1, TimeUnit.SECONDS)
            throw IllegalArgumentException("Timed out loading groups from WTR config: $configPath")
        }
        val output = outputFuture.get(2, TimeUnit.SECONDS)
        require(process.exitValue() == 0) {
            "Unable to load groups from WTR config $configPath: ${output.trim().take(4000)}"
        }

        val encodedGroups = output.lineSequence().lastOrNull { it.startsWith(GROUP_MARKER) }
            ?.removePrefix(GROUP_MARKER)
            ?: throw IllegalArgumentException("Unable to read group names from WTR config $configPath.")
        val decoder = Base64.getUrlDecoder()
        return encodedGroups.split(',').filter(String::isNotEmpty).map { encoded ->
            String(decoder.decode(encoded), StandardCharsets.UTF_8)
        }.distinct()
    }

    private fun readOutput(process: Process): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        process.inputStream.use { input ->
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (output.size() < MAX_OUTPUT_BYTES) {
                    output.write(buffer, 0, minOf(count, MAX_OUTPUT_BYTES - output.size()))
                }
            }
        }
        return output.toString(StandardCharsets.UTF_8)
    }
}