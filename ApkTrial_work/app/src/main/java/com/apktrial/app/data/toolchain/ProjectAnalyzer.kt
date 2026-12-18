package com.apktrial.app.data.toolchain

import java.io.File
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream


object ProjectAnalyzer {
    enum class Language { JAVA, KOTLIN, MIXED, NONE }

    data class Dependency(
        val configuration: String,
        val notation: String,
        val group: String?,
        val artifact: String?,
        val version: String?
    )

    data class AndroidModule(
        val relativePath: String,
        val manifest: String,
        val isApplication: Boolean,
        val namespace: String? = null,
        val isDynamicFeature: Boolean = false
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
        val hasJavaOnlyCompileSubset: Boolean,
        val androidModules: List<AndroidModule> = emptyList(),
        val applicationModule: AndroidModule? = null,
        val nativeConfig: NativeBuildSupport.Config = NativeBuildSupport.Config()
    ) {
        fun summary(): String = buildString {
            appendLine("Язык: $language; Kotlin: $kotlinFiles; Java: $javaFiles")
            appendLine("Compose: $compose; compiler: ${composeCompiler ?: "не определён"}")
            appendLine("SDK: compile=${compileSdk ?: "?"}, min=${minSdk ?: "?"}, target=${targetSdk ?: "?"}")
            appendLine("AGP: ${agp ?: "?"}; Kotlin plugin: ${kotlinPlugin ?: "?"}; Gradle: ${gradleWrapper ?: "?"}")
            appendLine("Модулей: ${modules.size}; Android-модулей: ${androidModules.size}; app: ${applicationModule?.relativePath ?: "?"}")
            appendLine("Зависимостей: ${dependencies.size}; локальных JAR: ${localJars.size}; AAR: ${localAars.size}")
            appendLine("Структура: ${if (structurallyValid) "распознана" else "неполная"}")
            appendLine("Ограниченный Java compile subset: $hasJavaOnlyCompileSubset")
            unsupported.forEach { appendLine("Не поддерживается: $it") }
            warnings.forEach { appendLine("Предупреждение: $it") }
        }
    }

    private val dependencyConfigurations = setOf(
        "implementation", "api", "compileOnly", "runtimeOnly", "compile",
        "debugImplementation", "releaseImplementation", "debugApi", "releaseApi",
        "debugCompileOnly", "releaseCompileOnly", "debugRuntimeOnly", "releaseRuntimeOnly",
        "testImplementation", "androidTestImplementation", "testRuntimeOnly",
        "androidTestRuntimeOnly", "testCompileOnly", "androidTestCompileOnly",
        "testApi", "androidTestApi", "debugImplementation", "profileImplementation",
        "annotationProcessor", "kapt", "ksp", "debugAnnotationProcessor", "releaseAnnotationProcessor",
        "debugKapt", "releaseKapt", "debugKsp", "releaseKsp"
    )
    private val coordinateRegex = Regex("""^([^:\s]+):([^:\s]+):([^:\s]+)$""")
    private val coordinateNoVersionRegex = Regex("""^([^:\s]+):([^:\s]+)$""")
    private val stringDependencyRegex = Regex(
        """(?m)^\s*([A-Za-z][A-Za-z0-9_]*)\s*(?:\(\s*)?["']([^"']+)["']"""
    )
    private val mapDependencyRegex = Regex(
        """(?m)^\s*([A-Za-z][A-Za-z0-9_]*)\s*\(?\s*(?:group\s*[:=]\s*["']([^"']+)["']\s*,\s*name\s*[:=]\s*["']([^"']+)["'](?:\s*,\s*version\s*[:=]\s*["']([^"']*)["'])?|name\s*[:=]\s*["']([^"']+)["']\s*,\s*group\s*[:=]\s*["']([^"']+)["'](?:\s*,\s*version\s*[:=]\s*["']([^"']*)["'])?)"""
    )
    private val aliasDependencyRegex = Regex(
        """(?m)^\s*([A-Za-z][A-Za-z0-9_]*)\s*(?:\(\s*)?(platform\s*\(\s*)?libs\.([A-Za-z0-9_.]+)\s*\)?"""
    )
    private val platformStringRegex = Regex(
        """(?m)^\s*[A-Za-z][A-Za-z0-9_]*\s*(?:\(\s*)?platform\s*\(\s*["']([^"']+)["']\s*\)"""
    )

    private data class Catalog(
        val versions: Map<String, String>,
        val libraries: Map<String, String>,
        val bundles: Map<String, List<String>>,
        val plugins: Map<String, Pair<String, String?>>,
        val declared: Boolean
    )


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
            return analyze(findProjectRoot(staging))
        } finally {
            staging.deleteRecursively()
        }
    }


    fun findProjectRoot(staging: File): File {
        val root = staging.canonicalFile
        fun isSkipped(name: String) = name.startsWith(".") || name in setOf("build", "node_modules")
        fun findShallowest(predicate: (File) -> Boolean): File? {
            val queue = ArrayDeque<Pair<File, Int>>()
            queue.add(root to 0)
            var best: File? = null
            var bestDepth = Int.MAX_VALUE
            while (queue.isNotEmpty()) {
                val (dir, depth) = queue.removeFirst()
                if (depth > bestDepth) continue
                val children = dir.listFiles()?.sortedBy { it.name } ?: continue
                for (child in children) {
                    if (!child.isFile || isSkipped(child.name)) continue
                    val canonical = child.canonicalFile
                    if (!canonical.path.startsWith(root.path + File.separator)) continue
                    if (predicate(child)) {
                        val d = child.relativeTo(root).invariantSeparatorsPath.count { it == '/' }
                        if (d < bestDepth) {
                            best = child
                            bestDepth = d
                        }
                    }
                }
                for (child in children) {
                    if (child.isDirectory && !isSkipped(child.name)) {
                        if (depth + 1 <= bestDepth) queue.add(child to depth + 1)
                    }
                }
            }
            return best
        }

        val gradleMarker = findShallowest {
            it.name == "settings.gradle" || it.name == "settings.gradle.kts" ||
                it.name == "gradlew" || it.name == "gradlew.bat"
        }
        if (gradleMarker != null) return gradleMarker.parentFile?.canonicalFile ?: root

        val manifest = findShallowest { it.name == "AndroidManifest.xml" }
        if (manifest != null) {
            val relative = manifest.canonicalFile.relativeTo(root).invariantSeparatorsPath
            val srcIndex = relative.indexOf("/src/")
            if (srcIndex > 0) return File(root, relative.substring(0, srcIndex)).canonicalFile
            return manifest.parentFile?.canonicalFile ?: root
        }
        val topLevel = root.listFiles { f -> f.isDirectory }?.filter { !isSkipped(it.name) } ?: emptyList()
        if (topLevel.size == 1) {
            val single = topLevel.first()
            val hasContent = single.walkTopDown().maxDepth(3)
                .any { it.isFile && (it.name.startsWith("build.gradle") || it.name == "AndroidManifest.xml") }
            if (hasContent) return single.canonicalFile
        }
        return root
    }

    fun analyze(directory: File): Report {
        require(directory.isDirectory) { "Папка проекта не найдена: ${directory.path}" }
        val root = directory.canonicalFile

        val settingsFiles = listOf(File(root, "settings.gradle"), File(root, "settings.gradle.kts"))
            .filter { it.isFile }
        val settings = settingsFiles.joinToString("\n") { it.readSafely() }
        val warnings = linkedSetOf<String>()
        val includedBuildDirs = parseIncludeBuilds(root, settings)
        for (path in includeBuildPaths(settings)) {
            if (includedBuildDirs.none { it == File(root, path).canonicalFile }) {
                warnings += "includeBuild не найден: $path"
            }
        }
        val scanRoots = (listOf(root) + includedBuildDirs).distinctBy { it.canonicalPath }
        fun scan(base: File, predicate: (File) -> Boolean): List<File> =
            base.walkTopDown().onEnter { dir ->
                dir == base || (!dir.name.startsWith(".") && dir.name !in setOf("build", ".gradle", ".git", "node_modules", "buildSrc"))
            }.filter(predicate).toList()
        val gradleFiles = scanRoots.flatMap { base ->
            scan(base) { it.isFile && (it.name == "build.gradle" || it.name == "build.gradle.kts") }
        }.distinctBy { it.canonicalPath }.sortedBy { it.relativeTo(root).invariantSeparatorsPath }
        val includedSettingsText = includedBuildDirs.joinToString("\n") { dir ->
            listOf(File(dir, "settings.gradle"), File(dir, "settings.gradle.kts"))
                .filter { it.isFile }.joinToString("\n") { it.readSafely() }
        }
        val gradleText = gradleFiles.joinToString("\n") { it.readSafely() }
        val propertiesText = File(root, "gradle.properties").takeIf { it.isFile }?.readSafely().orEmpty()
        val allText = "$settings\n$includedSettingsText\n$gradleText"

        val catalogFiles = (listOfNotNull(findVersionCatalog(root)) +
            includedBuildDirs.mapNotNull { findVersionCatalog(it) }).distinctBy { it.canonicalPath }
        val catalog = mergeCatalogs(catalogFiles.map { parseCatalog(it.readSafely()) })
        val properties = HashMap<String, String>()
        properties += parseKeyValues(propertiesText)
        properties += parseKeyValues(gradleText)
        properties += parseExtBlock(gradleText)
        properties += catalog.versions

        fun interpolate(value: String): String {
            var result = value
            for (pass in 0 until 4) {
                val next = Regex("""\$\{([A-Za-z0-9_.-]+)\}|\$([A-Za-z_][A-Za-z0-9_.-]*)""").replace(result) { match ->
                    val name = match.groupValues[1].ifBlank { match.groupValues[2] }
                    val key = name.substringAfterLast('.')
                    properties[name] ?: properties[key] ?: match.value
                }
                if (next == result) break
                result = next
            }
            return result
        }

        val sources = scanRoots.flatMap { base ->
            scan(base) { it.isFile && (it.extension.equals("kt", true) || it.extension.equals("java", true)) }
                .filter { !isTestSourcePath(it.relativeTo(base).invariantSeparatorsPath) }
        }.distinctBy { it.canonicalPath }
        val kt = sources.count { it.extension.equals("kt", true) }
        val java = sources.size - kt
        val language = when {
            kt > 0 && java > 0 -> Language.MIXED
            kt > 0 -> Language.KOTLIN
            java > 0 -> Language.JAVA
            else -> Language.NONE
        }

        val manifestFiles = scanRoots.flatMap { base ->
            scan(base) { it.isFile && it.name == "AndroidManifest.xml" }
        }.distinctBy { it.canonicalPath }.sortedBy { it.relativeTo(root).invariantSeparatorsPath }
        val manifestText = manifestFiles.joinToString("\n") { it.readSafely() }

        val androidModules = discoverModules(root, manifestFiles)
        val applicationModule = androidModules.firstOrNull { it.isApplication && it.relativePath == "." }
            ?: androidModules.firstOrNull { it.isApplication && it.relativePath == "app" }
            ?: androidModules.firstOrNull { it.isApplication }
            ?: androidModules.firstOrNull()

        val moduleList = Regex("""(?m)^\s*include\b(.*)$""").findAll(settings)
            .flatMap { line -> Regex("""["'](:?[^"']+)["']""").findAll(line.groupValues[1]).map { it.groupValues[1].removePrefix(":") } }
            .distinct().toList()
        val modules = when {
            moduleList.isNotEmpty() -> moduleList
            androidModules.isNotEmpty() -> androidModules.map { it.relativePath }.distinct()
            else -> listOf(".")
        }

        val dependencies = extractDependencies(gradleText, catalog, ::interpolate)

        fun sdkValue(name: String, manifestPatterns: List<String>): Int? {
            Regex("""$name(?:Version)?\s*(?:=\s*)?(\d+)""").find(allText)?.groupValues?.getOrNull(1)
                ?.toIntOrNull()?.let { return it }
            Regex("""$name(?:Version)?\s*(?:=\s*)?(?:libs\.versions\.)?([A-Za-z0-9_-]+)""")
                .find(allText)?.groupValues?.getOrNull(1)?.let { id ->
                    if (id.all { it.isDigit() }) return id.toIntOrNull()
                    val value = catalog.versions[id] ?: properties[id]
                        ?: catalog.versions.entries.firstOrNull { it.key.equals(id, true) }?.value
                        ?: properties.entries.firstOrNull { it.key.equals(id, true) }?.value
                    value?.toIntOrNull()?.let { return it }
                }
            for (pattern in manifestPatterns) {
                Regex(pattern).find(manifestText)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
            }
            for (source in listOf(catalog.versions, properties)) {
                source.entries.firstOrNull { it.key.equals(name, true) }?.value?.toIntOrNull()?.let { return it }
            }
            return null
        }
        val compileSdk = sdkValue("compileSdk", emptyList())
        val minSdk = sdkValue("minSdk", listOf("""minSdkVersion\s*=\s*["'](\d+)["']"""))
        val targetSdk = sdkValue("targetSdk", listOf("""targetSdkVersion\s*=\s*["'](\d+)["']"""))

        val agp = Regex("""com\.android\.tools\.build:gradle:([0-9][A-Za-z0-9.+-]*)""")
            .find(allText)?.groupValues?.get(1)
            ?: Regex("""com\.android\.application["']?\s+version\s+["']([^"']+)["']""")
                .find(allText)?.groupValues?.get(1)
            ?: catalog.plugins.entries.firstOrNull {
                it.value.first == "com.android.application" || it.value.first == "com.android.tools.build"
            }?.value?.second
        val kotlinPlugin = Regex("""org\.jetbrains\.kotlin(?:\.[a-z]+)?["']?\s+version\s+["']([^"']+)["']""")
            .find(allText)?.groupValues?.get(1)
            ?: Regex("""kotlinVersion\s*=\s*["']([^"']+)["']""").find(allText)?.groupValues?.get(1)
            ?: catalog.plugins.entries.firstOrNull { it.value.first.startsWith("org.jetbrains.kotlin") }?.value?.second
            ?: catalog.versions.entries.firstOrNull { it.key.equals("kotlin", true) }?.value
        val composeCompiler = Regex("""kotlinCompilerExtensionVersion\s+['"]([^'"]+)['"]""")
            .find(allText)?.groupValues?.get(1)
            ?: Regex("""kotlinCompilerExtensionVersion\s*=\s*["']([^"']+)["']""").find(allText)?.groupValues?.get(1)
            ?: Regex("""kotlinCompilerExtensionVersion\s*=\s*(?:libs\.versions\.)?([A-Za-z0-9_-]+)""")
                .find(allText)?.groupValues?.get(1)?.let { name ->
                    if (name.matches(Regex("""[0-9].*"""))) name
                    else catalog.versions[name] ?: properties[name]
                }
            ?: catalog.versions.entries.firstOrNull {
                it.key.equals("composeCompiler", true) || it.key.equals("compose-compiler", true)
            }?.value
        val compose = Regex("""androidx\.compose|compose\s+true|compose\s*=\s*true|buildFeatures[^}]*compose""")
            .containsMatchIn(allText) || sources.any { it.readSafely().contains("@Composable") } ||
            catalog.libraries.values.any { it.startsWith("androidx.compose") }
        val wrapper = File(root, "gradle/wrapper/gradle-wrapper.properties").takeIf { it.isFile }
            ?.readSafely()?.let { Regex("""gradle-([0-9][A-Za-z0-9.+-]*)-(?:bin|all)\.zip""").find(it)?.groupValues?.get(1) }

        val jars = scanRoots.flatMap { base ->
            scan(base) { it.isFile && it.extension.equals("jar", true) }
        }.map { it.relativeTo(root).invariantSeparatorsPath }.distinct()
        val aars = scanRoots.flatMap { base ->
            scan(base) { it.isFile && it.extension.equals("aar", true) }
        }.map { it.relativeTo(root).invariantSeparatorsPath }.distinct()
        val nativeConfig = NativeBuildSupport.parseConfig(allText)

        val unsupported = linkedSetOf<String>()
        if (gradleFiles.isEmpty() && manifestFiles.isEmpty()) {
            warnings += "Не найден build.gradle/build.gradle.kts или AndroidManifest.xml — будет использована собственная структура"
        }
        if (manifestFiles.isEmpty()) warnings += "Не найден AndroidManifest.xml — будет создан минимальный манифест"
        if (language == Language.NONE) unsupported += "Не найдены Java/Kotlin исходники"
        if (dependencies.any { it.group == null }) {
            warnings += "Есть зависимости, не распознанные как обычные Maven-координаты"
        }
        if (dependencies.isNotEmpty()) {
            unsupported += "Внешние Maven-зависимости: classpath подключается из локального Maven repository"
        }
        if (modules.size > 1) {
            val appCount = androidModules.count { it.isApplication }
            if (appCount > 1) warnings += "Найдено несколько application-модулей; выбран ${applicationModule?.relativePath ?: "первый"}"
            if (androidModules.isEmpty() && moduleList.size > 1) warnings += "Модули из settings.gradle не содержат AndroidManifest.xml"
        }
        if (compileSdk == null) warnings += "compileSdk не определён"
        if (minSdk == null) warnings += "minSdk не определён"
        if (compose && composeCompiler == null) warnings += "Compose найден, версия compiler extension не определена"
        if (wrapper == null) warnings += "Gradle Wrapper distribution не найден"
        if (applicationModule == null) warnings += "Application-модуль не распознан"
        if (jars.isNotEmpty() || aars.isNotEmpty()) {
            warnings += "Локальные JAR/AAR подключены: JAR=${jars.size}, AAR=${aars.size}"
        }

        val valid = language != Language.NONE || manifestFiles.isNotEmpty() || gradleFiles.isNotEmpty()
        val supported = valid && language == Language.JAVA && !compose &&
            unsupported.none { !it.startsWith("Внешние Maven") } && compileSdk != null && minSdk != null

        return Report(
            root = root,
            gradleFiles = gradleFiles.map { it.relativeTo(root).invariantSeparatorsPath },
            modules = modules,
            language = language,
            javaFiles = java,
            kotlinFiles = kt,
            compose = compose,
            composeCompiler = composeCompiler,
            agp = agp,
            kotlinPlugin = kotlinPlugin,
            gradleWrapper = wrapper,
            compileSdk = compileSdk,
            minSdk = minSdk,
            targetSdk = targetSdk,
            dependencies = dependencies,
            localJars = jars,
            localAars = aars,
            unsupported = unsupported.toList(),
            warnings = warnings.toList(),
            structurallyValid = valid,
            hasJavaOnlyCompileSubset = supported,
            androidModules = androidModules,
            applicationModule = applicationModule,
            nativeConfig = nativeConfig
        )
    }

    private fun includeBuildPaths(settings: String): List<String> =
        Regex("""includeBuild\s*\(?\s*["']([^"']+)["']""").findAll(settings)
            .map { it.groupValues[1] }.distinct().toList()

    private fun parseIncludeBuilds(root: File, settings: String): List<File> =
        includeBuildPaths(settings).map { File(root, it).canonicalFile }.filter { it.isDirectory }

    private fun mergeCatalogs(catalogs: List<Catalog>): Catalog {
        if (catalogs.isEmpty()) return Catalog(emptyMap(), emptyMap(), emptyMap(), emptyMap(), false)
        if (catalogs.size == 1) return catalogs.first()
        val versions = LinkedHashMap<String, String>()
        val libraries = LinkedHashMap<String, String>()
        val bundles = LinkedHashMap<String, List<String>>()
        val plugins = LinkedHashMap<String, Pair<String, String?>>()
        for (catalog in catalogs) {
            catalog.versions.forEach { (key, value) -> versions.putIfAbsent(key, value) }
            catalog.libraries.forEach { (key, value) -> libraries.putIfAbsent(key, value) }
            catalog.bundles.forEach { (key, value) -> bundles.putIfAbsent(key, value) }
            catalog.plugins.forEach { (key, value) -> plugins.putIfAbsent(key, value) }
        }
        return Catalog(versions, libraries, bundles, plugins, catalogs.any { it.declared })
    }

    private fun manifestsNotEmpty(files: List<File>): Boolean = files.isNotEmpty()

    private fun isTestSourcePath(relative: String): Boolean {
        val normalized = relative.replace('\\', '/')
        return Regex("""(^|/)src/(test[^/]*|androidTest[^/]*|[^/]+Test)/""").containsMatchIn(normalized)
    }

    private fun discoverModules(root: File, manifests: List<File>): List<AndroidModule> {
        val result = ArrayList<AndroidModule>()
        for (manifest in manifests) {
            val canonical = manifest.canonicalFile
            val parent = canonical.parentFile ?: continue
            val grandParent = parent.parentFile
            val moduleDir = if (grandParent != null && grandParent.name == "src" && grandParent.parentFile != null) {
                grandParent.parentFile!!
            } else if (grandParent != null && grandParent.name == "src") {
                root
            } else {
                val rel = canonical.relativeTo(root).invariantSeparatorsPath
                when {
                    rel.startsWith("src/") -> root
                    rel == "AndroidManifest.xml" -> root
                    else -> parent
                }
            }
            val rel = moduleDir.canonicalFile.relativeTo(root).invariantSeparatorsPath.ifBlank { "." }
            val manifestRel = canonical.relativeTo(root).invariantSeparatorsPath
            val text = canonical.readSafely()
            val gradleText = listOf("build.gradle", "build.gradle.kts")
                .map { File(moduleDir, it) }
                .firstOrNull { it.isFile }?.readSafely().orEmpty()
            val dynamicFeature = gradleText.contains("com.android.dynamic-feature")
            val isApplication = !dynamicFeature && (
                gradleText.contains("com.android.application") ||
                    (gradleText.isBlank() && text.contains("<application"))
                )
            val namespace = Regex("""namespace\s*=?\s*["']([^"']+)["']""").find(gradleText)?.groupValues?.get(1)
                ?: AndroidResourceCompiler.readPackageName(canonical)
            result += AndroidModule(rel, manifestRel, isApplication, namespace, dynamicFeature)
        }
        val distinct = result.distinctBy { it.relativePath }
            .sortedWith(compareBy({ if (it.relativePath == "app") 0 else if (it.relativePath == ".") 1 else 2 }, { it.relativePath }))
        return distinct
    }

    private fun findVersionCatalog(root: File): File? {
        val candidates = listOf(
            File(root, "gradle/libs.versions.toml"),
            File(root, "gradle/libs.versions.toml"),
            File(root, "libs.versions.toml")
        )
        candidates.firstOrNull { it.isFile }?.let { return it }
        return root.walkTopDown().onEnter { it == root || (!it.name.startsWith(".") && it.name !in setOf("build", "node_modules")) }
            .filter { it.isFile && it.name == "libs.versions.toml" }
            .toList().sortedBy { it.relativeTo(root).invariantSeparatorsPath }.firstOrNull()
    }

    private fun parseCatalog(text: String): Catalog {
        val versions = LinkedHashMap<String, String>()
        val libraries = LinkedHashMap<String, String>()
        val bundles = LinkedHashMap<String, List<String>>()
        val plugins = LinkedHashMap<String, Pair<String, String?>>()
        var section = ""
        val rawLibraries = LinkedHashMap<String, String>()
        val rawBundles = LinkedHashMap<String, List<String>>()
        val rawPlugins = LinkedHashMap<String, String>()
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.substring(1, line.length - 1).trim()
                continue
            }
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val key = line.substring(0, eq).trim().trim('"')
            val value = line.substring(eq + 1).trim().substringBefore(" #").trim()
            when (section) {
                "versions" -> versions[key] = unquote(value)
                "libraries" -> rawLibraries[key] = value
                "bundles" -> rawBundles[key] = Regex("""["']([^"']+)["']""").findAll(value).map { it.groupValues[1] }.toList()
                "plugins" -> rawPlugins[key] = value
            }
        }
        fun resolveLibrary(key: String): String? {
            val raw = rawLibraries[key] ?: rawLibraries.entries.firstOrNull {
                it.key.replace('-', '.').replace('_', '.') == key.replace('-', '.').replace('_', '.')
            }?.value ?: return null
            if (!raw.startsWith("{")) return unquote(raw)
            val module = Regex("""(?:module|name)\s*=\s*["']([^"']+)["']""").find(raw)?.groupValues?.get(1)
            val group = Regex("""group\s*=\s*["']([^"']+)["']""").find(raw)?.groupValues?.get(1)
            val version = Regex("""version\s*=\s*["']([^"']+)["']""").find(raw)?.groupValues?.get(1)
                ?: Regex("""version\.ref\s*=\s*["']([^"']+)["']""").find(raw)?.groupValues?.get(1)?.let { versions[it] }
            val coordinate = when {
                module != null && module.contains(':') -> module
                module != null && group != null -> "$group:$module"
                else -> null
            } ?: return null
            return if (version != null) "$coordinate:$version" else coordinate
        }
        for (key in rawLibraries.keys) {
            resolveLibrary(key)?.let { libraries[key] = it }
        }
        for ((key, items) in rawBundles) {
            bundles[key] = items.mapNotNull { resolveLibrary(it) }
        }
        for ((alias, raw) in rawPlugins) {
            val id = Regex("""id\s*=\s*["']([^"']+)["']""").find(raw)?.groupValues?.get(1) ?: continue
            val version = Regex("""version\s*=\s*["']([^"']+)["']""").find(raw)?.groupValues?.get(1)
                ?: Regex("""version\.ref\s*=\s*["']([^"']+)["']""").find(raw)?.groupValues?.get(1)?.let { versions[it] }
            plugins[alias] = id to version
        }
        return Catalog(versions, libraries, bundles, plugins, true)
    }

    private fun unquote(value: String): String {
        val v = value.trim()
        if (v.length >= 2 && ((v.startsWith("\"") && v.endsWith("\"")) || (v.startsWith("'") && v.endsWith("'")))) {
            return v.substring(1, v.length - 1)
        }
        return v
    }

    private fun parseKeyValues(text: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        for (match in Regex("""(?m)^\s*(?:val|var|def|ext\.)?\s*([A-Za-z_][A-Za-z0-9_.-]*)\s*=\s*["']([^"'\n]*)["']""").findAll(text)) {
            val name = match.groupValues[1]
            result[name] = match.groupValues[2]
            result[name.substringAfterLast('.')] = match.groupValues[2]
        }
        return result
    }

    private fun parseExtBlock(text: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        for (match in Regex("""(?s)ext\s*\{(.*?)\}""").findAll(text)) {
            for (line in match.groupValues[1].lineSequence()) {
                val m = Regex("""^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*["']([^"']+)["']""").find(line) ?: continue
                result[m.groupValues[1]] = m.groupValues[2]
            }
        }
        return result
    }

    private fun extractDependencies(
        gradleText: String,
        catalog: Catalog,
        interpolate: (String) -> String
    ): List<Dependency> {
        val result = ArrayList<Dependency>()

        fun add(configuration: String, notationRaw: String) {
            if (configuration !in dependencyConfigurations) return
            val notation = interpolate(notationRaw).trim()
            if (notation.isBlank() || notation.contains('$')) return
            val c = coordinateRegex.matchEntire(notation)
            val c2 = if (c == null) coordinateNoVersionRegex.matchEntire(notation) else null
            result += Dependency(
                configuration = configuration,
                notation = notation,
                group = c?.groupValues?.get(1) ?: c2?.groupValues?.get(1),
                artifact = c?.groupValues?.get(2) ?: c2?.groupValues?.get(2),
                version = c?.groupValues?.get(3)
            )
        }

        fun resolveAlias(alias: String): List<String> {
            val dotted = alias.replace('-', '.').replace('_', '.')
            val candidates = listOf(alias, dotted, alias.replace('.', '-'), alias.replace('.', '_'))
            for (candidate in candidates) {
                catalog.bundles.entries.firstOrNull {
                    it.key.replace('-', '.').replace('_', '.') == dotted
                }?.let { return it.value }
                catalog.libraries.entries.firstOrNull {
                    it.key == candidate || it.key.replace('-', '.').replace('_', '.') == dotted
                }?.let { return listOf(it.value) }
            }
            val parts = dotted.split('.')
            if (parts.firstOrNull() == "bundles" && parts.size > 1) {
                val rest = parts.drop(1).joinToString(".")
                catalog.bundles.entries.firstOrNull {
                    it.key.replace('-', '.').replace('_', '.') == rest
                }?.let { return it.value }
            }
            if (parts.firstOrNull() == "versions" && parts.size > 1) {
                val rest = parts.drop(1).joinToString(".")
                catalog.versions[rest]?.let { if (it.matches(Regex(""".*:.*:.*"""))) return listOf(it) }
            }
            return emptyList()
        }

        for (match in stringDependencyRegex.findAll(gradleText)) {
            val configuration = match.groupValues[1]
            if (configuration !in dependencyConfigurations) continue
            add(configuration, match.groupValues[2])
        }
        for (match in mapDependencyRegex.findAll(gradleText)) {
            val configuration = match.groupValues[1]
            val group = match.groupValues[2].ifBlank { match.groupValues[6] }
            val name = match.groupValues[3].ifBlank { match.groupValues[5] }
            val version = match.groupValues[4].ifBlank { match.groupValues[7] }
            if (group.isNotBlank() && name.isNotBlank()) {
                add(configuration, if (version.isBlank()) "$group:$name" else "$group:$name:$version")
            }
        }
        for (match in aliasDependencyRegex.findAll(gradleText)) {
            val configuration = match.groupValues[1]
            if (configuration !in dependencyConfigurations) continue
            val platform = match.groupValues[2].isNotBlank()
            val resolved = resolveAlias(match.groupValues[3])
            if (resolved.isEmpty()) {
                result += Dependency(configuration, "libs.${match.groupValues[3]}", null, null, null)
            } else {
                for (notation in resolved) {
                    if (platform) {
                        val c = coordinateRegex.matchEntire(interpolate(notation))
                        if (c != null) {
                            result += Dependency("platform", notation, c.groupValues[1], c.groupValues[2], c.groupValues[3])
                        }
                    } else {
                        add(configuration, notation)
                    }
                }
            }
        }
        for (match in platformStringRegex.findAll(gradleText)) {
            val notation = interpolate(match.groupValues[1]).trim()
            val c = coordinateRegex.matchEntire(notation)
            if (c != null) {
                result += Dependency("platform", notation, c.groupValues[1], c.groupValues[2], c.groupValues[3])
            }
        }
        return result.distinctBy { "${it.configuration}:${it.notation}" }
    }

    private fun File.readSafely(): String = try { readText(Charsets.UTF_8) } catch (_: Exception) { "" }
}
