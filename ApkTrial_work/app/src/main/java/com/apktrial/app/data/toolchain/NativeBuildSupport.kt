package com.apktrial.app.data.toolchain

import java.io.File

object NativeBuildSupport {
    data class Config(
        val cmakePaths: List<String> = emptyList(),
        val abiFilters: List<String> = emptyList(),
        val ndkVersion: String? = null,
        val hasNativeBuild: Boolean = false
    )

    data class CmakeLibrary(
        val name: String,
        val type: String,
        val sources: List<String> = emptyList(),
        val includeDirs: List<String> = emptyList(),
        val definitions: List<String> = emptyList(),
        val linkLibraries: List<String> = emptyList(),
        val imported: Boolean = false
    )

    data class CmakeModel(
        val file: File,
        val libraries: List<CmakeLibrary>,
        val includeDirs: List<String>,
        val definitions: List<String>
    )

    data class Prepared(
        val abiFilters: Set<String>,
        val compiledLibDirs: Map<String, File>,
        val warnings: List<String>
    )

    private val knownAbis = setOf(
        "armeabi", "armeabi-v7a", "arm64-v8a", "x86", "x86_64", "mips", "mips64", "riscv64"
    )

    private val abiTargets = mapOf(
        "arm64-v8a" to "aarch64-linux-android",
        "armeabi-v7a" to "armv7a-linux-androideabi",
        "x86" to "i686-linux-android",
        "x86_64" to "x86_64-linux-android",
        "riscv64" to "riscv64-linux-android"
    )

    fun parseConfig(gradleText: String): Config {
        val cmakePaths = LinkedHashSet<String>()
        for (match in Regex("""cmake\s*\{([^{}]*)\}""").findAll(gradleText)) {
            val pathMatches = Regex("""path\s*(?:=\s*)?(?:file\s*\(\s*)?["']([^"']+)["']""")
                .findAll(match.groupValues[1])
            for (pathMatch in pathMatches) cmakePaths += pathMatch.groupValues[1]
        }
        if (cmakePaths.isEmpty()) {
            val direct = Regex(
                """externalNativeBuild[\s\S]{0,300}?cmake\s*\{[\s\S]{0,200}?path\s*(?:=\s*)?(?:file\s*\(\s*)?["']([^"']+)["']"""
            )
            for (match in direct.findAll(gradleText)) cmakePaths += match.groupValues[1]
        }
        val abiFilters = LinkedHashSet<String>()
        val lines = gradleText.lines()
        for (index in lines.indices) {
            if (!lines[index].contains("abiFilters")) continue
            val snippet = lines.subList(index, minOf(lines.size, index + 8)).joinToString("\n")
            for (match in Regex("""["']([^"']+)["']""").findAll(snippet)) {
                val value = match.groupValues[1]
                if (value in knownAbis) abiFilters += value
            }
        }
        val ndkVersion = Regex("""ndkVersion\s*(?:=\s*)?["']([^"']+)["']""").find(gradleText)?.groupValues?.get(1)
            ?: Regex("""ndkVersion\s*=\s*([A-Za-z0-9_.-]+)""").find(gradleText)?.groupValues?.get(1)
        val hasNative = gradleText.contains("externalNativeBuild") ||
            gradleText.contains("ndkBuild") || ndkVersion != null || abiFilters.isNotEmpty()
        return Config(
            cmakePaths = cmakePaths.toList(),
            abiFilters = abiFilters.toList(),
            ndkVersion = ndkVersion,
            hasNativeBuild = hasNative
        )
    }

    fun parseCmake(file: File): CmakeModel {
        val dir = file.canonicalFile.parentFile ?: file.absoluteFile.parentFile
        val text = try {
            file.readText(Charsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
        val cleaned = StringBuilder()
        for (rawLine in text.lines()) {
            val line = rawLine.trim()
            if (line.startsWith("#")) continue
            cleaned.append(line.substringBefore(" #")).append('\n')
        }
        val script = cleaned.toString()
        val libraries = LinkedHashMap<String, CmakeLibrary>()
        val globalIncludeDirs = ArrayList<String>()
        val globalDefinitions = ArrayList<String>()

        fun expand(value: String): String = value
            .replace("\${CMAKE_CURRENT_SOURCE_DIR}", dir.absolutePath)
            .replace("\${CMAKE_SOURCE_DIR}", dir.absolutePath)
            .replace("\${PROJECT_SOURCE_DIR}", dir.absolutePath)
            .replace("\${CMAKE_CURRENT_LIST_DIR}", dir.absolutePath)

        fun args(head: String, body: String): List<String> {
            val result = ArrayList<String>()
            val current = StringBuilder()
            var quote: Char? = null
            var depth = 0
            for (char in body) {
                when {
                    quote != null -> {
                        if (char == quote) quote = null else current.append(char)
                    }
                    char == '"' || char == '\'' -> quote = char
                    char == '(' -> { depth++; current.append(char) }
                    char == ')' && depth > 0 -> { depth--; current.append(char) }
                    char.isWhitespace() && depth == 0 -> {
                        if (current.isNotEmpty()) {
                            result += current.toString()
                            current.clear()
                        }
                    }
                    else -> current.append(char)
                }
            }
            if (current.isNotEmpty()) result += current.toString()
            return result.map { expand(it) }
        }

        for (match in Regex("""([A-Za-z_][A-Za-z0-9_]*)\s*\(([^()]*)\)""", RegexOption.DOT_MATCHES_ALL).findAll(script)) {
            val command = match.groupValues[1].lowercase()
            val tokens = args(command, match.groupValues[2])
            if (tokens.isEmpty()) continue
            when (command) {
                "add_library" -> {
                    val name = tokens[0]
                    if (name.contains("\${")) continue
                    val rest = tokens.drop(1)
                    val type = rest.firstOrNull { it.uppercase() in setOf("SHARED", "STATIC", "MODULE", "OBJECT", "INTERFACE") }
                        ?.uppercase() ?: "STATIC"
                    val imported = rest.any { it.equals("IMPORTED", true) }
                    val keywords = setOf("SHARED", "STATIC", "MODULE", "OBJECT", "INTERFACE", "IMPORTED", "GLOBAL", "EXCLUDE_FROM_ALL", "ALIAS")
                    val sources = rest.dropWhile { it != type && !it.equals(type, true) }.drop(1)
                        .filter { it.uppercase() !in keywords && !it.startsWith("\${") }
                    libraries[name] = CmakeLibrary(name, type, sources, imported = imported)
                }
                "target_sources" -> {
                    val name = tokens[0]
                    val library = libraries[name] ?: continue
                    val sources = tokens.drop(1).filter {
                        it.uppercase() !in setOf("PRIVATE", "PUBLIC", "INTERFACE") && !it.startsWith("\${")
                    }
                    libraries[name] = library.copy(sources = (library.sources + sources).distinct())
                }
                "include_directories" -> {
                    globalIncludeDirs += tokens.filter { it.uppercase() !in setOf("PRIVATE", "PUBLIC", "INTERFACE", "SYSTEM", "AFTER", "BEFORE") }
                }
                "target_include_directories" -> {
                    val name = tokens[0]
                    val library = libraries[name] ?: continue
                    val dirs = tokens.drop(1).filter { it.uppercase() !in setOf("PRIVATE", "PUBLIC", "INTERFACE", "SYSTEM", "AFTER", "BEFORE") }
                    libraries[name] = library.copy(includeDirs = (library.includeDirs + dirs).distinct())
                }
                "add_compile_definitions" -> {
                    globalDefinitions += tokens
                }
                "target_compile_definitions" -> {
                    val name = tokens[0]
                    val library = libraries[name] ?: continue
                    val defs = tokens.drop(1).filter { it.uppercase() !in setOf("PRIVATE", "PUBLIC", "INTERFACE") }
                    libraries[name] = library.copy(definitions = (library.definitions + defs).distinct())
                }
                "target_link_libraries" -> {
                    val name = tokens[0]
                    val library = libraries[name] ?: continue
                    val libs = tokens.drop(1).filter { it.uppercase() !in setOf("PRIVATE", "PUBLIC", "INTERFACE") }
                    libraries[name] = library.copy(linkLibraries = (library.linkLibraries + libs).distinct())
                }
            }
        }
        return CmakeModel(file, libraries.values.toList(), globalIncludeDirs.distinct(), globalDefinitions.distinct())
    }

    fun findCmakeFiles(moduleRoots: List<File>, config: Config): List<File> {
        val result = LinkedHashSet<File>()
        for (path in config.cmakePaths) {
            val direct = File(path)
            if (direct.isAbsolute && direct.isFile) {
                result += direct.canonicalFile
                continue
            }
            for (root in moduleRoots) {
                val candidate = File(root, path)
                if (candidate.isFile) {
                    result += candidate.canonicalFile
                    break
                }
            }
        }
        if (result.isEmpty() && config.hasNativeBuild) {
            for (root in moduleRoots) {
                if (!root.isDirectory) continue
                root.walkTopDown().onEnter {
                    it == root || (it.name != "build" && it.name != ".gradle" && it.name != ".git" && !it.name.startsWith("."))
                }.filter { it.isFile && it.name == "CMakeLists.txt" }.forEach { result += it.canonicalFile }
            }
        }
        return result.toList()
    }

    fun prepare(
        moduleRoots: List<File>,
        config: Config,
        jniLibSourceDirs: List<File>,
        aarJniDirs: List<Map<String, File>>,
        workDir: File,
        minSdk: Int,
        ndkDir: File?,
        log: (String) -> Unit
    ): Prepared {
        val warnings = ArrayList<String>()
        val filters = config.abiFilters.toSet()
        val cmakeFiles = findCmakeFiles(moduleRoots, config)
        val sharedLibraries = cmakeFiles.flatMap { parseCmake(it).libraries }
            .filter { it.type == "SHARED" && !it.imported }
        val existingNames = HashSet<String>()
        for (dir in jniLibSourceDirs) {
            if (!dir.isDirectory) continue
            dir.walkTopDown().filter { it.isFile && it.name.endsWith(".so") }.forEach { existingNames += it.name }
        }
        for (map in aarJniDirs) {
            for (abiDir in map.values) {
                abiDir.listFiles()?.forEach { if (it.isFile && it.name.endsWith(".so")) existingNames += it.name }
            }
        }
        val missing = sharedLibraries.filter { "lib${it.name}.so" !in existingNames }
        val compiledDirs = LinkedHashMap<String, File>()
        if (missing.isNotEmpty()) {
            val ndk = ndkDir?.takeIf { it.isDirectory }
                ?: throw IllegalStateException(
                    "NDK/CMake: не найдены предсобранные библиотеки ${missing.joinToString { "lib${it.name}.so" }} " +
                        "и не установлен NDK. Добавьте .so в jniLibs или NDK в filesDir/toolchain/ndk."
                )
            val abis = config.abiFilters.ifEmpty { listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64") }
                .filter { it in abiTargets }
            if (abis.isEmpty()) throw IllegalStateException("NDK/CMake: не заданы поддерживаемые ABI (${config.abiFilters.joinToString()})")
            val binDir = findNdkBin(ndk) ?: throw IllegalStateException("NDK/CMake: в ${ndk.path} не найден clang")
            val cmakeByLib = HashMap<String, CmakeModel>()
            for (file in cmakeFiles) {
                val model = parseCmake(file)
                for (library in model.libraries) cmakeByLib.putIfAbsent(library.name, model)
            }
            for (library in missing) {
                val model = cmakeByLib[library.name] ?: continue
                val cmakeDir = model.file.parentFile ?: continue
                val modelLibrary = model.libraries.firstOrNull { it.name == library.name } ?: library
                val sources = modelLibrary.sources.map { File(it).let { f -> if (f.isAbsolute) f else File(cmakeDir, it) } }
                    .filter { it.isFile }
                if (sources.isEmpty()) {
                    throw IllegalStateException("NDK/CMake: у библиотеки ${library.name} не найдены исходники")
                }
                val includeDirs = (modelLibrary.includeDirs + model.includeDirs).map {
                    File(it).let { f -> if (f.isAbsolute) f else File(cmakeDir, it) }
                }.filter { it.isDirectory }
                val definitions = (modelLibrary.definitions + model.definitions)
                val useCpp = sources.any { it.extension.lowercase() in setOf("cpp", "cc", "cxx") }
                val compiler = File(binDir, if (useCpp) "clang++" else "clang")
                if (!compiler.isFile) throw IllegalStateException("NDK/CMake: не найден компилятор ${compiler.path}")
                for (abi in abis) {
                    val triple = abiTargets[abi] ?: continue
                    val outDir = File(workDir, "native-libs/$abi").apply { mkdirs() }
                    val outFile = File(outDir, "lib${library.name}.so")
                    val command = ArrayList<String>()
                    command += compiler.absolutePath
                    command += listOf("--target=$triple$minSdk", "-shared", "-fPIC", "-O2", "-o", outFile.absolutePath)
                    for (dir in includeDirs) command += "-I${dir.absolutePath}"
                    for (definition in definitions) command += "-D$definition"
                    command += sources.map { it.absolutePath }
                    for (link in modelLibrary.linkLibraries) {
                        if (link.startsWith("-")) command += link
                        else command += "-l$link"
                    }
                    log("Native: ${library.name} [$abi] (${sources.size} файлов)")
                    val run = AndroidResourceCompiler.runTool(compiler, command.drop(1), 300)
                    if (run.exitCode != 0 || !outFile.isFile || outFile.length() == 0L) {
                        throw IllegalStateException("NDK/CMake: ошибка сборки ${library.name} для $abi:\n${run.output.take(3000)}")
                    }
                    compiledDirs[abi] = outDir
                }
            }
        } else if (sharedLibraries.isNotEmpty()) {
            log("Native: используются предсобранные библиотеки (${sharedLibraries.joinToString { it.name }})")
        }
        return Prepared(filters, compiledDirs, warnings)
    }

    private fun findNdkBin(ndk: File): File? {
        val prebuilt = File(ndk, "toolchains/llvm/prebuilt")
        val hostDirs = prebuilt.listFiles { f -> f.isDirectory }?.sortedBy { it.name }.orEmpty()
        for (host in hostDirs) {
            val bin = File(host, "bin")
            if (File(bin, "clang").isFile) return bin
        }
        val direct = File(ndk, "bin")
        if (File(direct, "clang").isFile) return direct
        return null
    }
}
