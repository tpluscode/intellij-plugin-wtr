package com.github.tpluscode.wtr

import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

internal class WtrRunnerNotFoundException(projectRoot: Path) : IllegalArgumentException(
    "Could not find @web/test-runner under $projectRoot. Install it in node_modules or set the WTR entry script explicitly.",
)

internal object WtrRunnerDiscovery {
    private const val MAX_DEPTH = 12
    private val ignoredDirectories = setOf(".git", ".idea", ".gradle", "build", "coverage")

    fun resolve(projectDirectory: Path, workingDirectory: Path, configuredPath: String): Path {
        val configured = configuredPath.trim()
        if (configured.isNotEmpty() && configured != WtrCommandLineBuilder.DEFAULT_RUNNER_PATH) {
            val path = Path.of(configured).let { if (it.isAbsolute) it else workingDirectory.resolve(it) }
                .toAbsolutePath()
                .normalize()
            require(Files.isRegularFile(path)) { "Web Test Runner entry script does not exist: $path" }
            return path
        }

        val projectRoot = projectDirectory.toAbsolutePath().normalize()
        val workingRoot = workingDirectory.toAbsolutePath().normalize()
        return discover(projectRoot, workingRoot).firstOrNull() ?: throw WtrRunnerNotFoundException(projectRoot)
    }

    fun discover(projectDirectory: Path, workingDirectory: Path): List<Path> {
        val projectRoot = projectDirectory.toAbsolutePath().normalize()
        val workingRoot = workingDirectory.toAbsolutePath().normalize()
        val candidates = linkedSetOf<Path>()
        val roots = listOf(projectRoot, workingRoot).distinct().filter(Files::isDirectory)
        val searchRoots = roots.filter { candidate ->
            roots.none { other -> other != candidate && candidate.startsWith(other) }
        }
        var ancestor = workingRoot
        while (true) {
            addRunnerAtNodeModules(ancestor.resolve("node_modules"), candidates)
            ancestor = ancestor.parent ?: break
        }
        searchRoots.forEach { searchRoot ->
            addRunnerAtNodeModules(searchRoot.resolve("node_modules"), candidates)
            try {
                Files.walkFileTree(searchRoot, setOf(), MAX_DEPTH, object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if (dir.fileName?.toString() == "node_modules") {
                            addRunnerAtNodeModules(dir, candidates)
                            return FileVisitResult.SKIP_SUBTREE
                        }
                        if (dir != searchRoot && dir.fileName?.toString() in ignoredDirectories) {
                            return FileVisitResult.SKIP_SUBTREE
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if (file.fileName?.toString() == "node_modules" && Files.isDirectory(file)) {
                            addRunnerAtNodeModules(file, candidates)
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(file: Path, exception: IOException): FileVisitResult =
                        FileVisitResult.SKIP_SUBTREE
                })
            } catch (_: IOException) {
                // Other readable package locations may still contain the project installation.
            }
        }
        return candidates.sortedWith(
            compareBy<Path> { installationRoot(it).distanceTo(workingRoot) }
                .thenBy { if (workingRoot.startsWith(installationRoot(it))) 0 else 1 }
                .thenBy(Path::toString),
        )
    }

    private fun installationRoot(runner: Path): Path = runner.parent?.parent?.parent?.parent?.parent ?: runner.parent

    private fun Path?.distanceTo(other: Path): Int {
        if (this == null) return Int.MAX_VALUE
        val commonComponents = (0 until minOf(nameCount, other.nameCount))
            .takeWhile { getName(it) == other.getName(it) }
            .count()
        return nameCount + other.nameCount - 2 * commonComponents
    }

    private fun addRunnerAtNodeModules(nodeModules: Path, candidates: MutableSet<Path>) {
        val runner = nodeModules.resolve(WtrCommandLineBuilder.DEFAULT_RUNNER_PATH.removePrefix("node_modules/"))
        if (Files.isRegularFile(runner)) candidates.add(runner.toAbsolutePath().normalize())
    }
}