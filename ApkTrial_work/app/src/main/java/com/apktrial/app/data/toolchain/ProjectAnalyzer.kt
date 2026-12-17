package com.apktrial.app.data.toolchain

import java.io.File
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * Read-only Android project inspection. Does not execute Gradle scripts or access the network.
 * "Supported" means the narrow Java-only path currently exposed by LocalPipeline, not Gradle parity.
 */
object ProjectAnalyzer {
    enum class Language { JAVA, KOTLIN, MIXED, NONE }

    data class Dependency(
        val configuration: String,
        val notation: String,
        val group: String?,
        val artifact: String?,
        val version: String?
    )

    data class Report(
        val root: File,
        val gradleFiles: List<String>,
        val modules: List<String>,
        val language: Language,
        val javaFiles: Int,
        val kotlinFiles: Int,
        val compose: Boolean,
        val composeCompiler: String?,
        val agp: String?,
        val kotlinPlugin: String?,
        val gradleWrapper: String?,
        val compileSdk: Int?,
        val minSdk: Int?,
        val targetSdk: Int?,
        val dependencies: List<Dependency>,
        val localJars: List<String>,
        val localAars: List<String>,
        val unsupported: List<String>,
        val warnings: List<String>,
        val structurallyValid: Boolean,
        val hasJavaOnlyCompileSubset: Boolean
    ) {
        fun summary(): String = buildString {
            appendLine("Язык: $language; Kotlin: $kotlinFiles; Java: $javaFiles")
            appendLine("Compose: $compose; compiler: ${composeCompiler ?: "не определён"}")
            appendLine("SDK: compile=${compileSdk ?: "?"}, min=${minSdk ?: "?"}, target=${targetSdk ?: "?"}")
            appendLine("AGP: ${agp ?: "?"}; Kotlin plugin: ${kotlinPlugin ?: "?"}; Gradle: ${gradleWrapper ?: "?"}")
            appendLine("Модулей: ${modules.size}; зависимостей: ${dependencies.size}")
            appendLine("Структура: ${if (structurallyValid) "распознана" else "неполная"}")
            appendLine("Ограниченный Java compile subset: $hasJavaOnlyCompileSubset")
            unsupported.forEach { appendLine("Не поддерживается: $it") }
            warnings.forEach { appendLine("Предупреждение: $it") }
        }
    }

    private val dependencyRegex = Regex(
        """(?m)^\s*(implementation|api|compileOnly|runtimeOnly|testImplementation|androidTestImplementation)\s*(?:\(\s*)?["']([^"']+)["']"""
    )
    private val coordinateRegex = Regex("""^([^:]+):([^:]+):([^:]+)$""")

    /**
     * Safely expands a selected project ZIP into cache, analyzes it, and always removes
     * the temporary tree. Limits mirror ProjectArchiveManager's ZIP validation limits.
     */
    fun analyzeZip(zipBytes: ByteArray, cacheDirectory: File): Report {
        require(zipBytes.isNotEmpty()) { "ZIP проекта пуст" }
        val staging = File(cacheDirectory, "project-analysis-${System.nanoTime()}")
        check(staging.mkdirs()) { "Не удалось создать временную папку анализа проекта" }
        try {
            var entries = 0
            var totalBytes = 0L
            val names = HashSet<String>()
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
                    val destination = File(staging, normalized)
                    require(destination.canonicalPath.startsWith(staging.canonicalPath + File.separator)) {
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
            val wrapper = staging.walkTopDown().firstOrNull { it.isFile && it.name == "gradlew" }
                ?: throw IllegalArgumentException("В ZIP не найден gradlew")
            return analyze(wrapper.parentFile ?: staging)
        } finally {
            staging.deleteRecursively()
        }
    }

    fun analyze(directory: File): Report {
        require(directory.isDirectory) { "Папка проекта не найдена: ${directory.path}" }
        val root = directory.canonicalFile
        fun included(dir: File) = dir == root ||
            (!dir.name.startsWith(".") && dir.name !in setOf("build", ".gradle", ".git", "node_modules"))

        val gradle = root.walkTopDown().onEnter(::included)
            .filter { it.isFile && (it.name == "build.gradle" || it.name == "build.gradle.kts") }
            .toList().sortedBy { it.relativeTo(root).invariantSeparatorsPath }
        val settings = listOf(File(root, "settings.gradle"), File(root, "settings.gradle.kts"))
            .firstOrNull { it.isFile }?.readSafely().orEmpty()
        val gradleText = gradle.joinToString("\n") { it.readSafely() }
        val allText = "$settings\n$gradleText"

        val sources = root.walkTopDown().onEnter(::included)
            .filter { it.isFile && (it.extension.equals("kt", true) || it.extension.equals("java", true)) }
            .toList()
        val kt = sources.count { it.extension.equals("kt", true) }
        val java = sources.size - kt
        val language = when {
            kt > 0 && java > 0 -> Language.MIXED
            kt > 0 -> Language.KOTLIN
            java > 0 -> Language.JAVA
            else -> Language.NONE
        }

        val moduleList = Regex("""include\s*\(?\s*["'](:[^"']+)["']""")
            .findAll(settings).map { it.groupValues[1].removePrefix(":") }.distinct().toList()
        val modules = if (moduleList.isEmpty() && (File(root, "src").exists() || File(root, "app").exists()))
            listOf(".") else moduleList

        val dependencies = dependencyRegex.findAll(gradleText).map { m ->
            val value = m.groupValues[2].trim()
            val c = coordinateRegex.matchEntire(value)
            Dependency(m.groupValues[1], value, c?.groupValues?.get(1),
                c?.groupValues?.get(2), c?.groupValues?.get(3))
        }.distinctBy { "${it.configuration}:${it.notation}" }.toList()

        fun intValue(vararg patterns: String): Int? {
            for (pattern in patterns) {
                val value = Regex(pattern).find(allText)?.groupValues?.getOrNull(1)?.toIntOrNull()
                if (value != null) return value
            }
            return null
        }
        val compileSdk = intValue("""compileSdk(?:Version)?\s*(?:=\s*)?(\d+)""")
        val minSdk = intValue("""minSdk(?:Version)?\s*(?:=\s*)?(\d+)""")
        val targetSdk = intValue("""targetSdk(?:Version)?\s*(?:=\s*)?(\d+)""")
        val agp = Regex("""com\.android\.tools\.build:gradle:([0-9][A-Za-z0-9.+-]*)""")
            .find(allText)?.groupValues?.get(1)
            ?: Regex("""com\.android\.application["']?\s+version\s+["']([^"']+)["']""")
                .find(allText)?.groupValues?.get(1)
        val kotlinPlugin = Regex("""org\.jetbrains\.kotlin(?:\.android|\.jvm)?["']?\s+version\s+["']([^"']+)["']""")
            .find(allText)?.groupValues?.get(1)
            ?: Regex("""kotlinVersion\s*=\s*["']([^"']+)["']""").find(allText)?.groupValues?.get(1)
        val composeCompiler = Regex("""kotlinCompilerExtensionVersion\s+['"]([^'"]+)['"]""")
            .find(allText)?.groupValues?.get(1)
            ?: Regex("""kotlinCompilerExtensionVersion\s*=\s*["']([^"']+)["']""").find(allText)?.groupValues?.get(1)
        val compose = Regex("""androidx\.compose|compose\s+true|compose\s*=\s*true""")
            .containsMatchIn(allText) || sources.any { it.readSafely().contains("@Composable") }
        val wrapper = File(root, "gradle/wrapper/gradle-wrapper.properties").takeIf { it.isFile }
            ?.readSafely()?.let { Regex("""gradle-([0-9][A-Za-z0-9.+-]*)-(?:bin|all)\.zip""").find(it)?.groupValues?.get(1) }

        val jars = root.walkTopDown().onEnter(::included)
            .filter { it.isFile && it.extension.equals("jar", true) }
            .map { it.relativeTo(root).invariantSeparatorsPath }.toList()
        val aars = root.walkTopDown().onEnter(::included)
            .filter { it.isFile && it.extension.equals("aar", true) }
            .map { it.relativeTo(root).invariantSeparatorsPath }.toList()

        val unsupported = linkedSetOf<String>()
        val warnings = linkedSetOf<String>()
        if (gradle.isEmpty()) unsupported += "Не найден build.gradle/build.gradle.kts"
        if (language == Language.NONE) unsupported += "Не найдены Java/Kotlin исходники"
        if (Regex("""includeBuild\s*\(""").containsMatchIn(settings)) unsupported += "Composite build / includeBuild"
        if (Regex("""com\.google\.devtools\.ksp|kotlin-kapt|id\s*\(?["']kotlin-kapt""").containsMatchIn(allText))
            unsupported += "KSP/KAPT annotation processing"
        if (Regex("""externalNativeBuild|cmake\s*\{|ndkVersion|ndkBuild""").containsMatchIn(allText))
            unsupported += "NDK/CMake native build"
        if (Regex("""com\.android\.library|com\.android\.dynamic-feature""").containsMatchIn(allText))
            unsupported += "Android library/dynamic-feature module"
        if (Regex("""versionCatalogs|libs\.versions\.toml|alias\s*\(""").containsMatchIn(allText))
            unsupported += "Version catalog / plugin aliases"
        if (Regex("""\d+\.\d+\.\+|latest\.(?:release|integration)""").containsMatchIn(allText))
            unsupported += "Динамические версии зависимостей"
        if (dependencies.any { it.group == null }) warnings += "Есть зависимости, не распознанные как обычные Maven-координаты"
        if (dependencies.isNotEmpty()) unsupported += "Внешние Maven-зависимости: текущий Java-компилятор ещё не подключает dependency classpath"
        if (jars.isNotEmpty() || aars.isNotEmpty()) unsupported += "Локальные JAR/AAR: текущий Java-компилятор ещё не подключает локальный classpath"
        if (modules.size > 1) unsupported += "Несколько Android-модулей"
        if (compileSdk == null) warnings += "compileSdk не определён"
        if (minSdk == null) warnings += "minSdk не определён"
        if (compose && composeCompiler == null) warnings += "Compose найден, версия compiler extension не определена"
        if (wrapper == null) warnings += "Gradle Wrapper distribution не найден"
        if (modules.isEmpty()) warnings += "Список модулей не распознан из settings.gradle"

        val valid = gradle.isNotEmpty() && language != Language.NONE
        // This is deliberately narrow: LocalPipeline currently compiles Java only,
        // and does not implement the complete Gradle/AGP/Compose toolchain.
        val supported = valid && language == Language.JAVA && !compose &&
            unsupported.isEmpty() && compileSdk != null && minSdk != null

        return Report(root, gradle.map { it.relativeTo(root).invariantSeparatorsPath }, modules,
            language, java, kt, compose, composeCompiler, agp, kotlinPlugin, wrapper,
            compileSdk, minSdk, targetSdk, dependencies, jars, aars,
            unsupported.toList(), warnings.toList(), valid, supported)
    }

    private fun File.readSafely(): String = try { readText(Charsets.UTF_8) } catch (_: Exception) { "" }
}
