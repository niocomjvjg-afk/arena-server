package com.apktrial.app.data.toolchain

import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

/**
 * Real AAPT2 resource pipeline: `aapt2 compile` for each resource directory and
 * `aapt2 link` against android.jar and AndroidManifest.xml.
 *
 * The executable is the bundled ARM64 libaapt2.so (nativeLibraryDir) on Android.
 * On a host JVM the caller can pass a desktop aapt2 executable. This class never
 * imitates a successful run: a non-zero exit code or a missing output entry is an
 * error with the real tool output.
 */
object AndroidResourceCompiler {

    class ResourceException(message: String) : Exception(message)

    data class Options(
        val manifest: File,
        val resourceDirs: List<File>,
        val assetDirs: List<File> = emptyList(),
        val androidJar: File,
        val outputApk: File,
        val generatedSourcesDir: File,
        val packageName: String? = null,
        val minSdk: Int = 24,
        val targetSdk: Int = 34,
        val extraCompileArgs: List<String> = emptyList(),
        val extraLinkArgs: List<String> = emptyList()
    )

    data class Result(
        val compiledArchives: List<File>,
        val outputApk: File,
        val rJavaFiles: List<File>,
        val packageName: String,
        val toolOutput: String
    )

    data class ToolRun(val exitCode: Int, val output: String)

    fun compileResources(
        aapt2: File,
        resourceDirs: List<File>,
        outputDir: File,
        log: (String) -> Unit = {},
        extraArgs: List<String> = emptyList(),
        timeoutSeconds: Long = 300
    ): List<File> {
        requireTool(aapt2)
        outputDir.mkdirs()
        val result = ArrayList<File>()
        var index = 0
        for (dir in resourceDirs) {
            val canonical = dir.canonicalFile
            if (!canonical.isDirectory) throw ResourceException("Каталог ресурсов не найден: ${dir.path}")
            val hasEntries = canonical.listFiles()?.any { !it.name.startsWith(".") } == true
            if (!hasEntries) throw ResourceException("Каталог ресурсов пуст: ${canonical.path}")
            index++
            val archive = File(outputDir, "compiled-$index.zip")
            if (archive.exists()) archive.delete()
            val args = listOf("compile", "--dir", canonical.path, "-o", archive.path) + extraArgs
            log("aapt2 compile: ${canonical.name} → ${archive.name}")
            val run = runTool(aapt2, args, timeoutSeconds)
            if (run.exitCode != 0) {
                throw ResourceException("AAPT2 compile завершился с кодом ${run.exitCode}:\\n${run.output.take(4000)}")
            }
            if (!archive.isFile || archive.length() == 0L) {
                throw ResourceException("AAPT2 compile не создал ${archive.name}:\\n${run.output.take(4000)}")
            }
            result += archive
        }
        if (result.isEmpty()) throw ResourceException("Не переданы каталоги ресурсов")
        return result
    }

    fun link(
        aapt2: File,
        options: Options,
        compiledArchives: List<File>,
        log: (String) -> Unit = {},
        timeoutSeconds: Long = 300
    ): Result {
        requireTool(aapt2)
        val manifest = options.manifest.canonicalFile
        if (!manifest.isFile) throw ResourceException("AndroidManifest.xml не найден: ${manifest.path}")
        val androidJar = options.androidJar.canonicalFile
        if (!androidJar.isFile) throw ResourceException("android.jar не найден: ${androidJar.path}")
        val packageName = options.packageName?.takeIf { it.isNotBlank() } ?: readPackageName(manifest)
            ?: throw ResourceException("В AndroidManifest.xml не указан package и не задан namespace")
        if (compiledArchives.isEmpty()) throw ResourceException("Нет скомпилированных ресурсов для link")

        options.generatedSourcesDir.mkdirs()
        options.outputApk.absoluteFile.parentFile?.mkdirs()
        val temporaryOutput = File(
            options.outputApk.absoluteFile.parentFile,
            ".${options.outputApk.name}.linking-${System.nanoTime()}"
        )
        val args = ArrayList<String>()
        args += listOf(
            "link",
            "-o", temporaryOutput.path,
            "-I", androidJar.path,
            "--manifest", manifest.path,
            "--java", options.generatedSourcesDir.path,
            "--custom-package", packageName,
            "--min-sdk-version", options.minSdk.toString(),
            "--target-sdk-version", options.targetSdk.toString(),
            "--auto-add-overlay"
        )
        for (assets in options.assetDirs) {
            if (assets.isDirectory) args += listOf("-A", assets.canonicalPath)
        }
        args += options.extraLinkArgs
        for (archive in compiledArchives) args += archive.canonicalPath

        log("aapt2 link: package=$packageName, resources=${compiledArchives.size}, minSdk=${options.minSdk}")
        val run = runTool(aapt2, args, timeoutSeconds)
        if (run.exitCode != 0) {
            temporaryOutput.delete()
            throw ResourceException("AAPT2 link завершился с кодом ${run.exitCode}:\\n${run.output.take(4000)}")
        }
        if (!temporaryOutput.isFile || temporaryOutput.length() == 0L) {
            temporaryOutput.delete()
            throw ResourceException("AAPT2 link не создал APK: ${run.output.take(4000)}")
        }
        try {
            ZipFile(temporaryOutput).use { zip ->
                if (zip.getEntry("AndroidManifest.xml") == null) {
                    throw ResourceException("AAPT2 link: в результате нет AndroidManifest.xml")
                }
                if (zip.getEntry("resources.arsc") == null) {
                    throw ResourceException("AAPT2 link: в результате нет resources.arsc")
                }
            }
        } catch (error: ResourceException) {
            temporaryOutput.delete()
            throw error
        } catch (error: Exception) {
            temporaryOutput.delete()
            throw ResourceException("AAPT2 link создал повреждённый APK: ${error.message}")
        }
        val previous = File(options.outputApk.absoluteFile.parentFile, ".${options.outputApk.name}.previous")
        if (options.outputApk.exists() && !options.outputApk.renameTo(previous)) {
            temporaryOutput.delete()
            throw ResourceException("Не удалось сохранить предыдущий ${options.outputApk.name}")
        }
        if (!temporaryOutput.renameTo(options.outputApk)) {
            if (previous.exists()) previous.renameTo(options.outputApk)
            temporaryOutput.delete()
            throw ResourceException("Не удалось опубликовать ${options.outputApk.name}")
        }
        previous.delete()

        val rJavaFiles = options.generatedSourcesDir.walkTopDown()
            .filter { it.isFile && it.extension.equals("java", true) }
            .toList()
        if (rJavaFiles.isEmpty()) {
            throw ResourceException("AAPT2 link не создал R.java в ${options.generatedSourcesDir.path}")
        }
        return Result(
            compiledArchives = compiledArchives,
            outputApk = options.outputApk,
            rJavaFiles = rJavaFiles,
            packageName = packageName,
            toolOutput = run.output
        )
    }

    fun compileAndLink(
        aapt2: File,
        options: Options,
        workDir: File,
        log: (String) -> Unit = {},
        timeoutSeconds: Long = 300
    ): Result {
        val compiledDir = File(workDir, "compiled-res").apply { mkdirs() }
        val archives = compileResources(
            aapt2, options.resourceDirs, compiledDir, log,
            options.extraCompileArgs, timeoutSeconds
        )
        return link(aapt2, options, archives, log, timeoutSeconds)
    }

    /** Runs the real executable and returns exit code with combined stdout/stderr. */
    fun runTool(executable: File, args: List<String>, timeoutSeconds: Long = 300): ToolRun {
        requireTool(executable)
        val command = ArrayList<String>(args.size + 1)
        command += executable.absolutePath
        command += args
        val process = try {
            ProcessBuilder(command).redirectErrorStream(true).start()
        } catch (error: Exception) {
            throw ResourceException("Не удалось запустить ${executable.name}: ${error.message}")
        }
        val output = StringBuilder()
        val reader = Thread {
            try {
                process.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        output.append(line).append('\n')
                        if (output.length > 128_000) output.delete(0, output.length - 64_000)
                    }
                }
            } catch (_: Exception) {
            }
        }
        reader.isDaemon = true
        reader.start()
        val finished = try {
            process.waitFor(timeoutSeconds.coerceAtLeast(1), TimeUnit.SECONDS)
        } catch (error: InterruptedException) {
            process.destroyForcibly()
            throw ResourceException("Запуск ${executable.name} прерван")
        }
        if (!finished) {
            process.destroyForcibly()
            reader.join(2000)
            throw ResourceException("${executable.name} не завершился за $timeoutSeconds с")
        }
        reader.join(3000)
        return ToolRun(process.exitValue(), output.toString())
    }

    /**
     * Reads the package attribute from a text AndroidManifest.xml. Binary AXML
     * manifests are rejected here; project sources must contain a text manifest.
     */
    fun readPackageName(manifest: File): String? {
        val text = try {
            manifest.readText(Charsets.UTF_8)
        } catch (_: Exception) {
            return null
        }
        if (!text.trimStart().startsWith("<")) return null
        return Regex("""<manifest\b[^>]*\bpackage\s*=\s*["']([^"']+)["']""", RegexOption.DOT_MATCHES_ALL)
            .find(text)?.groupValues?.getOrNull(1)
    }

    private fun requireTool(executable: File) {
        if (!executable.isFile || executable.length() == 0L) {
            throw ResourceException("AAPT2 не найден: ${executable.path}")
        }
    }
}
