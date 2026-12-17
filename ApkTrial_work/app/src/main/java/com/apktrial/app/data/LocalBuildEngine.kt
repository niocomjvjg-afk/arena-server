package com.apktrial.app.data

import android.content.Context
import com.apktrial.app.data.toolchain.AndroidResourceCompiler
import com.apktrial.app.data.toolchain.KotlinSourceCompiler
import com.apktrial.app.data.toolchain.ProjectAnalyzer
import com.apktrial.app.data.toolchain.OfflineBundle
import com.apktrial.app.data.toolchain.OfflineArtifactStore
import com.apktrial.app.data.toolchain.ToolchainStore
import java.io.ByteArrayInputStream
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/** Диагностика реальной готовности локальной сборки. Никаких фиктивных SUCCESS. */
object LocalBuildEngine {
    data class ToolchainReport(
        val missing: List<String>,
        val present: List<String> = emptyList(),
        val canAssembleUnsignedDexApk: Boolean = false,
        val canCompileAndroidSources: Boolean = false,
        val canRebuildExistingApk: Boolean = false
    ) {
        val isReady: Boolean get() = canCompileAndroidSources
        fun message(): String = if (missing.isEmpty()) {
            "полный локальный toolchain найден"
        } else {
            "не хватает: ${missing.joinToString(", ")}"
        }
    }

    data class JavaDexResult(
        val dexFiles: List<File>,
        val classCount: Int,
        val sourceCount: Int,
        val outputDirectory: File
    )

    fun toolchainDir(context: Context): File = File(context.filesDir, "toolchain")

    /** Анализирует ZIP-распакованный проект до запуска инструментов; Gradle-скрипты не исполняются. */
    fun analyzeProject(projectDirectory: File): ProjectAnalyzer.Report =
        ProjectAnalyzer.analyze(projectDirectory)

    /** Безопасно анализирует выбранный ZIP во временном cache-каталоге и удаляет распаковку. */
    fun analyzeProjectZip(zipBytes: ByteArray, cacheDir: File): ProjectAnalyzer.Report =
        ProjectAnalyzer.analyzeZip(zipBytes, cacheDir)

    /**
     * Безопасно распаковывает ZIP проекта в cache-каталог и возвращает корень проекта.
     * Gradlew не обязателен: корень ищется по settings.gradle / gradlew / AndroidManifest.xml
     * или по единственной верхней папке. Вызывающий обязан удалить папку после сборки.
     */
    fun unpackProjectZip(zipBytes: ByteArray, cacheDir: File): File {
        require(zipBytes.isNotEmpty()) { "ZIP проекта пуст" }
        val staging = File(cacheDir, "local-build-${System.nanoTime()}")
        check(staging.mkdirs()) { "Не удалось создать временную папку проекта" }
        try {
            var entries = 0
            var totalBytes = 0L
            val names = HashSet<String>()
            val stagingCanonical = staging.canonicalFile
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { input ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    entries++
                    require(entries <= 20_000) { "В ZIP слишком много файлов" }
                    val normalized = entry.name.replace('\\', '/').trimEnd('/')
                    require(normalized.isNotBlank() && !normalized.startsWith("/") &&
                        !Regex("""^[A-Za-z]:""").containsMatchIn(normalized) &&
                        normalized.split('/').none { it == ".." || it.isBlank() }) {
                        "Небезопасный путь в ZIP: ${entry.name}"
                    }
                    require(names.add(normalized)) { "Повторяющийся путь в ZIP: $normalized" }
                    val destination = File(stagingCanonical, normalized)
                    require(destination.canonicalPath.startsWith(stagingCanonical.path + File.separator)) {
                        "Путь выходит за временную папку: $normalized"
                    }
                    if (entry.isDirectory) {
                        destination.mkdirs()
                    } else {
                        destination.parentFile?.mkdirs()
                        var entryBytes = 0L
                        destination.outputStream().buffered(64 * 1024).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                entryBytes += count
                                totalBytes += count
                                require(entryBytes <= 256L * 1024L * 1024L) { "Слишком большой файл в ZIP: $normalized" }
                                require(totalBytes <= 768L * 1024L * 1024L) { "Распакованный ZIP превышает лимит 768 МиБ" }
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                    input.closeEntry()
                }
            }
            return ProjectAnalyzer.findProjectRoot(stagingCanonical)
        } catch (error: Throwable) {
            staging.deleteRecursively()
            throw error
        }
    }

    /** Проверяет инструменты APK/DEX и отдельно Kotlin/Compose-компиляторы. */
    fun probe(context: Context): ToolchainReport {
        val missing = mutableListOf<String>()
        val present = mutableListOf<String>()
        val dir = toolchainDir(context)

        fun check(label: String, file: File) {
            if (file.isFile && file.length() > 0L) present += label else missing += label
        }

        val nativeAapt = File(context.applicationInfo.nativeLibraryDir, "libaapt2.so")
        check("AAPT2 ARM64", nativeAapt)
        check("android.jar API 34", File(dir, ToolchainStore.ANDROID_JAR))
        check("D8", File(dir, ToolchainStore.D8_JAR))
        check("smali", File(dir, "smali.dex"))
        check("baksmali", File(dir, "baksmali.dex"))
        check("apksig", File(dir, "apksig.dex"))
        check("ECJ Java compiler", File(dir, "ecj.dex"))

        val d8Valid = try {
            ZipFile(File(dir, ToolchainStore.D8_JAR)).use { zip ->
                zip.getEntry("classes.dex") != null
            }
        } catch (_: Exception) { false }
        if (!d8Valid) {
            missing += "рабочий D8 (classes.dex внутри d8.jar)"
            present.remove("D8")
        }

        val kotlinAudit = KotlinSourceCompiler.audit(context)
        if (kotlinAudit.ready) {
            present += "Kotlin ${KotlinSourceCompiler.KOTLIN_VERSION} compiler DEX runtime"
            present += "Compose Compiler ${KotlinSourceCompiler.COMPOSE_COMPILER_VERSION} DEX plugin"
        } else {
            present += "Kotlin ${KotlinSourceCompiler.KOTLIN_VERSION} / Compose ${KotlinSourceCompiler.COMPOSE_COMPILER_VERSION} " +
                "исходные JVM JAR сохранены в offline-artifacts"
            missing += "Android DEX runtime для Kotlin compiler 1.9.0 и Compose Compiler 1.5.1"
            missing += "проверенный PACK_MANIFEST.json для Kotlin toolchain (${kotlinAudit.problems.size} проблем)"
        }
        val suppliedArtifacts = OfflineArtifactStore.inspect(context)
        if (suppliedArtifacts.candidateDependencyCount > 0) {
            present += "${suppliedArtifacts.candidateDependencyCount} AAR/JAR-кандидатов (версии не подключены к classpath)"
        }
        missing += "Полный AndroidX compile classpath с транзитивными зависимостями и метаданными Maven"
        if (kotlinAudit.notes.isNotEmpty()) {
            kotlinAudit.notes.forEach { missing += "Проверка на устройстве: $it" }
        }

        val bundleProblems = OfflineBundle.verify(context)
        if (bundleProblems.isNotEmpty()) {
            missing += "проверенный Kotlin offline bundle (${bundleProblems.joinToString { it.file }})"
        }

        val dexToolsPresent = listOf("smali.dex", "baksmali.dex", "apksig.dex", ToolchainStore.D8_JAR)
            .all { File(dir, it).isFile && File(dir, it).length() > 0L } && d8Valid
        val canAssembleUnsignedDexApk = dexToolsPresent && File(dir, "android-34.jar").isFile
        // Java-исходники (включая Java 17 через ECJ 3.39 и встроенный JDK 17 system image)
        // компилируются без Kotlin DEX. Kotlin/Compose требуют отдельного DEX runtime.
        val canCompileAndroidSources = canAssembleUnsignedDexApk &&
            File(dir, "ecj.dex").isFile && nativeAapt.isFile
        val canRebuildExistingApk = canAssembleUnsignedDexApk && File(dir, "apksig.dex").isFile

        return ToolchainReport(
            missing = missing.distinct(),
            present = present.distinct(),
            canAssembleUnsignedDexApk = canAssembleUnsignedDexApk,
            canCompileAndroidSources = canCompileAndroidSources,
            canRebuildExistingApk = canRebuildExistingApk
        )
    }

    /** Запускает AAPT2 и объединяет stdout/stderr для консоли сборки. */
    fun runAapt2(context: Context, args: List<String>, log: (String) -> Unit = {}): Int {
        val executable = File(context.applicationInfo.nativeLibraryDir, "libaapt2.so")
        require(executable.isFile) { "AAPT2 не найден: ${executable.absolutePath}" }
        val run = AndroidResourceCompiler.runTool(executable, args)
        run.output.lineSequence().filter { it.isNotBlank() }.forEach(log)
        return run.exitCode
    }

    /** D8 компилирует только готовые .class/JAR в DEX; это не Kotlin-компилятор. */
    fun runD8(
        context: Context,
        inputs: List<File>,
        outputDir: File,
        minApi: Int,
        log: (String) -> Unit = {}
    ) {
        require(inputs.isNotEmpty()) { "D8: не переданы входные .class/JAR" }
        inputs.forEach { require(it.isFile) { "D8: файл не найден: ${it.path}" } }
        outputDir.mkdirs()
        val loader = ToolchainStore.d8Loader(context)
        try {
            val d8 = loader.loadClass("com.android.tools.r8.D8")
            val main = d8.getMethod("main", Array<String>::class.java)
            val args = mutableListOf("--min-api", minApi.toString(), "--output", outputDir.absolutePath)
            args += inputs.map { it.absolutePath }
            log("D8: ${inputs.size} входных файлов")
            main.invoke(null, args.toTypedArray())
        } catch (error: InvocationTargetException) {
            val cause = error.targetException ?: error
            throw IllegalStateException("D8 завершился ошибкой: ${cause.message ?: cause}", cause)
        } catch (error: ReflectiveOperationException) {
            throw IllegalStateException("Не удалось запустить D8: ${error.message}", error)
        }
    }

    /**
     * Stage 9: ограниченный этап Java → DEX.
     *
     * Принимает только Java-only проект без Compose, внешних Maven-зависимостей и
     * локальных JAR/AAR. Компилирует Java через ECJ 3.39 (Java 17 со встроенным
     * JDK 17 system image, fallback Java 8), преобразует .class в DEX через D8
     * (с multidex), проверяет DEX magic и публикует результат атомарно. Это НЕ сборка APK.
     * Полная сборка APK со структурой модулей, Maven/AAR и ресурсами — LocalApkBuilder.
     */
    fun compileJavaSourcesToDex(
        context: Context,
        projectDirectory: File,
        outputDirectory: File,
        minApi: Int,
        log: (String) -> Unit = {}
    ): JavaDexResult {
        require(minApi in 1..34) { "minApi должен быть в диапазоне 1..34: $minApi" }
        require(projectDirectory.isDirectory) { "Папка проекта не найдена: ${projectDirectory.path}" }
        val report = analyzeProject(projectDirectory)
        if (!report.structurallyValid) {
            throw IllegalStateException(
                "Структура проекта не распознана: ${report.unsupported.joinToString("; ").ifBlank { "нет build.gradle или исходников" }}"
            )
        }
        when (report.language) {
            ProjectAnalyzer.Language.KOTLIN -> throw IllegalStateException(
                "Этап Java → DEX принимает только Java-only проекты; найден Kotlin"
            )
            ProjectAnalyzer.Language.MIXED -> throw IllegalStateException(
                "Этап Java → DEX принимает только Java-only проекты; найден mixed Kotlin + Java"
            )
            ProjectAnalyzer.Language.NONE -> throw IllegalStateException("В проекте нет Java-исходников")
            ProjectAnalyzer.Language.JAVA -> Unit
        }
        if (report.compose) throw IllegalStateException("Проект использует Compose; этап Java → DEX не поддерживает Compose")
        if (report.dependencies.isNotEmpty()) {
            throw IllegalStateException(
                "Проект содержит Maven-зависимости (${report.dependencies.joinToString { it.notation }}); " +
                    "этап Java → DEX не подключает внешний classpath"
            )
        }
        if (report.localJars.isNotEmpty() || report.localAars.isNotEmpty()) {
            throw IllegalStateException(
                "Проект содержит локальные JAR/AAR; этап Java → DEX их не подключает: " +
                    (report.localJars + report.localAars).joinToString()
            )
        }
        val otherUnsupported = report.unsupported.filterNot {
            it.startsWith("Внешние Maven") || it.startsWith("Локальные JAR")
        }
        if (otherUnsupported.isNotEmpty()) {
            throw IllegalStateException("Проект содержит неподдерживаемые функции: ${otherUnsupported.joinToString("; ")}")
        }

        // ensureInstalled заново распакует встроенный toolchain, если файл повреждён.
        ToolchainStore.ensureInstalled(context)
        val dir = toolchainDir(context)
        val androidJar = File(dir, ToolchainStore.ANDROID_JAR)
        val d8Jar = File(dir, ToolchainStore.D8_JAR)
        require(androidJar.isFile && androidJar.length() > 0L) { "Не найден android.jar: ${androidJar.path}" }
        require(d8Jar.isFile && d8Jar.length() > 0L) { "Не найден d8.jar: ${d8Jar.path}" }
        require(d8HasDex(d8Jar)) { "d8.jar не содержит classes.dex" }
        val ecj = File(dir, "ecj.dex")
        require(ecj.isFile && ecj.length() > 0L) { "Не найден ecj.dex" }

        val sources = findJavaSources(projectDirectory)
        require(sources.isNotEmpty()) { "В проекте не найдено .java файлов" }

        val workRoot = File(context.cacheDir, "java-dex-${System.nanoTime()}").apply { mkdirs() }
        val classesDir = File(workRoot, "classes").apply { mkdirs() }
        val dexDir = File(workRoot, "dex").apply { mkdirs() }
        val outputParent = outputDirectory.absoluteFile.parentFile
            ?: throw IllegalArgumentException("Недоступна родительская папка результата")
        outputParent.mkdirs()
        val staging = File(outputParent, ".${outputDirectory.name}.staging-${System.nanoTime()}")
        val backup = File(outputParent, ".${outputDirectory.name}.backup-${System.nanoTime()}")
        try {
            log("Java → DEX: ${sources.size} исходников, minApi=$minApi")
            val pipeline = ToolchainStore.pipeline(context)
            pipeline.compileJava(
                sources, classesDir, androidJar, log, classpath = emptyList(),
                systemHome = ToolchainStore.javaSystemHome(context)
            )
            val classFiles = classesDir.walkTopDown()
                .filter { it.isFile && it.extension == "class" }
                .sortedBy { it.path }
                .toList()
            require(classFiles.isNotEmpty()) { "ECJ не создал .class файлы" }
            log("ECJ: ${classFiles.size} .class файлов")

            runD8(context, classFiles, dexDir, minApi, log)
            val dexFiles = dexDir.listFiles()
                ?.filter { it.isFile && Regex("""classes\d*\.dex""").matches(it.name) }
                ?.sortedBy { dexIndex(it.name) }
                ?: emptyList()
            require(dexFiles.any { it.name == "classes.dex" }) { "D8 не создал classes.dex" }
            for (dex in dexFiles) {
                validateDex(dex)
            }
            log("DEX: ${dexFiles.joinToString { it.name }} (${if (dexFiles.size > 1) "multidex" else "single dex"})")

            check(staging.mkdirs()) { "Не удалось создать staging-папку результата" }
            for (dex in dexFiles) {
                dex.copyTo(File(staging, dex.name), overwrite = true)
            }
            File(staging, "build-info.txt").writeText(
                "stage=java-to-dex\nsources=${sources.size}\nclasses=${classFiles.size}\n" +
                    "dex=${dexFiles.joinToString(",") { it.name }}\nminApi=$minApi\n",
                Charsets.UTF_8
            )

            // Атомарная публикация: старая успешная сборка сохраняется при любой ошибке.
            if (outputDirectory.exists() && !outputDirectory.renameTo(backup)) {
                throw IllegalStateException("Не удалось сохранить предыдущий результат ${outputDirectory.path}")
            }
            if (!staging.renameTo(outputDirectory)) {
                if (backup.exists()) backup.renameTo(outputDirectory)
                throw IllegalStateException("Не удалось опубликовать результат ${outputDirectory.path}")
            }
            backup.deleteRecursively()
            return JavaDexResult(
                dexFiles = dexFiles.map { File(outputDirectory, it.name) },
                classCount = classFiles.size,
                sourceCount = sources.size,
                outputDirectory = outputDirectory
            )
        } catch (error: Throwable) {
            staging.deleteRecursively()
            if (!outputDirectory.exists() && backup.exists()) backup.renameTo(outputDirectory)
            throw error
        } finally {
            workRoot.deleteRecursively()
            backup.deleteRecursively()
        }
    }

    fun validateDex(dex: File): Boolean {
        require(dex.isFile && dex.length() >= 112) { "DEX повреждён или пуст: ${dex.name}" }
        dex.inputStream().use { input ->
            val magic = ByteArray(8)
            var read = 0
            while (read < magic.size) {
                val count = input.read(magic, read, magic.size - read)
                if (count < 0) break
                read += count
            }
            val ok = read == 8 && magic[0] == 'd'.code.toByte() && magic[1] == 'e'.code.toByte() &&
                magic[2] == 'x'.code.toByte() && magic[3] == '\n'.code.toByte() &&
                magic[4] == '0'.code.toByte() && (magic[5] == '3'.code.toByte() || magic[5] == '4'.code.toByte()) &&
                magic[6] in '5'.code.toByte()..'9'.code.toByte() && magic[7] == 0.toByte()
            require(ok) { "Некорректный DEX magic в ${dex.name}" }
        }
        return true
    }

    /** Безопасный обход каталога проекта: без выхода за корень, build и .git. */
    fun findJavaSources(projectDirectory: File): List<File> {
        val root = projectDirectory.canonicalFile
        val result = ArrayList<File>()
        val stack = ArrayDeque<File>()
        stack.add(root)
        var visited = 0
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            val children = dir.listFiles()?.sortedBy { it.name } ?: continue
            for (child in children) {
                visited++
                require(visited <= 50_000) { "Слишком много файлов в проекте" }
                val name = child.name
                if (name.startsWith(".") || name == "build" || name == "node_modules" ||
                    name == "buildSrc" || name == "gradle") continue
                val canonical = child.canonicalFile
                if (!canonical.path.startsWith(root.path + File.separator)) continue
                val relative = child.relativeTo(root).invariantSeparatorsPath
                if (child.isDirectory) {
                    val normalized = (relative + "/").replace('\\', '/')
                    val isTestSet = Regex("""(^|/)src/(test[^/]*|androidTest[^/]*|[^/]+Test)/""")
                        .containsMatchIn(normalized)
                    if (!isTestSet) stack.add(child)
                } else if (child.isFile && child.extension.equals("java", true)) {
                    result += child
                }
            }
        }
        return result.sortedBy { it.relativeTo(root).invariantSeparatorsPath }
    }

    private fun d8HasDex(d8Jar: File): Boolean = try {
        ZipFile(d8Jar).use { zip -> zip.getEntry("classes.dex") != null }
    } catch (_: Exception) {
        false
    }

    private fun dexIndex(name: String): Int =
        Regex("""classes(\d*)\.dex""").matchEntire(name)?.groupValues?.get(1)?.toIntOrNull() ?: 0
}
