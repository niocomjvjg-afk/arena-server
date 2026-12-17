package com.apktrial.app.data.toolchain

import android.content.Context
import com.apktrial.app.data.LocalBuildEngine
import java.io.File
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.zip.ZipFile

/** Загружает ключ подписи из filesDir/signing. По умолчанию — встроенный debug-ключ. */
object SigningKeyLoader {
    data class SigningKey(
        val alias: String,
        val privateKey: PrivateKey,
        val certificates: List<X509Certificate>,
        val source: String
    )

    private const val DEBUG_ASSET = "signing/debug.p12"
    private const val DEBUG_PASSWORD = "apktrial"
    private const val CUSTOM_PASSWORD_FILE = "custom.p12.password"

    fun signingDir(context: Context): File = File(context.filesDir, "signing").apply { mkdirs() }

    fun ensureDebugKey(context: Context): File {
        val target = File(signingDir(context), "debug.p12")
        if (target.isFile && target.length() > 0L) return target
        val temp = File(target.parentFile, ".debug.p12.${System.nanoTime()}.part")
        try {
            context.assets.open(DEBUG_ASSET).use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            }
            require(temp.length() > 0L) { "Встроенный debug-ключ пуст" }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) throw IllegalStateException("Не удалось установить debug-ключ")
            return target
        } catch (error: Throwable) {
            temp.delete()
            throw IllegalStateException(
                "Встроенный signing/debug.p12 не найден в assets и отсутствует ${target.path}: ${error.message}",
                error
            )
        }
    }

    fun load(context: Context): SigningKey {
        val dir = signingDir(context)
        val custom = File(dir, "custom.p12")
        if (custom.isFile && custom.length() > 0L) {
            val password = File(dir, CUSTOM_PASSWORD_FILE).takeIf { it.isFile }
                ?.readText(Charsets.UTF_8)?.trim().orEmpty()
            require(password.isNotEmpty()) { "Для custom.p12 нужен файл signing/custom.p12.password" }
            return loadPkcs12(custom, password, "custom.p12")
        }
        val debug = ensureDebugKey(context)
        return loadPkcs12(debug, DEBUG_PASSWORD, "debug.p12")
    }

    private fun loadPkcs12(file: File, password: String, source: String): SigningKey {
        val keyStore = KeyStore.getInstance("PKCS12")
        file.inputStream().use { keyStore.load(it, password.toCharArray()) }
        val aliases = keyStore.aliases()
        while (aliases.hasMoreElements()) {
            val alias = aliases.nextElement()
            if (!keyStore.isKeyEntry(alias)) continue
            val key = keyStore.getKey(alias, password.toCharArray())
            if (key is PrivateKey) {
                val chain = keyStore.getCertificateChain(alias)
                    ?.filterIsInstance<X509Certificate>()
                    .orEmpty()
                require(chain.isNotEmpty()) { "У ключа $alias нет X.509 сертификата" }
                return SigningKey(alias, key, chain, source)
            }
        }
        throw IllegalStateException("В $source не найден приватный ключ")
    }
}

/**
 * Полный офлайн-конвейер сборки APK:
 * Project Analyzer → Offline Maven Resolver → Kotlin → Compose → Java (ECJ) →
 * Android Resources (AAPT2) → D8 → APK Assembly → ZIP Alignment → Signing → Validation.
 *
 * Каждый этап либо реально выполняется, либо завершается с настоящей ошибкой.
 * Пропущенные этапы (например Kotlin для Java-only проекта) помечаются SKIPPED.
 */
object LocalApkBuilder {

    enum class Stage(val title: String) {
        ANALYZE("Анализ проекта"),
        RESOLVE_DEPENDENCIES("Разрешение зависимостей"),
        RESOURCES("Android Resources"),
        KOTLIN("Kotlin"),
        COMPOSE("Compose"),
        JAVA("Java"),
        DEX("DEX"),
        APK_ASSEMBLY("APK"),
        ZIP_ALIGN("Выравнивание ZIP"),
        SIGNING("Подписание"),
        VERIFY("Проверка результата")
    }

    enum class StageStatus { PENDING, RUNNING, DONE, SKIPPED, FAILED }

    data class StageUpdate(val stage: Stage, val status: StageStatus, val detail: String = "")

    data class Callbacks(
        val onStage: (StageUpdate) -> Unit = {},
        val onProgress: (Int, String) -> Unit = { _, _ -> },
        val onLog: (String) -> Unit = {}
    )

    data class Result(
        val signedApk: File,
        val unsignedApk: File,
        val packageName: String,
        val dexFiles: List<String>,
        val resolvedArtifacts: List<String>,
        val stages: Map<Stage, StageStatus>,
        val warnings: List<String>
    )

    fun build(
        context: Context,
        projectDirectory: File,
        workDir: File,
        minApiOverride: Int? = null,
        targetSdkOverride: Int? = null,
        aapt2Override: File? = null,
        repositoriesOverride: List<File>? = null,
        callbacks: Callbacks = Callbacks()
    ): Result {
        val stageStatus = LinkedHashMap<Stage, StageStatus>()
        for (stage in Stage.values()) stageStatus[stage] = StageStatus.PENDING
        var current: Stage? = null
        val warnings = ArrayList<String>()

        fun log(line: String) = callbacks.onLog(line)
        fun begin(stage: Stage, detail: String = "") {
            current = stage
            stageStatus[stage] = StageStatus.RUNNING
            callbacks.onStage(StageUpdate(stage, StageStatus.RUNNING, detail))
            callbacks.onProgress((stage.ordinal * 100) / Stage.values().size, "${stage.title}…")
            log("=== ${stage.title} ===")
        }
        fun done(stage: Stage, detail: String = "") {
            stageStatus[stage] = StageStatus.DONE
            callbacks.onStage(StageUpdate(stage, StageStatus.DONE, detail))
        }
        fun skip(stage: Stage, detail: String) {
            stageStatus[stage] = StageStatus.SKIPPED
            callbacks.onStage(StageUpdate(stage, StageStatus.SKIPPED, detail))
            log("${stage.title}: пропущено — $detail")
        }

        try {
            workDir.mkdirs()
            check(workDir.isDirectory) { "Не удалось создать рабочую папку: ${workDir.path}" }

            // 1. Project Analyzer
            begin(Stage.ANALYZE)
            val report = ProjectAnalyzer.analyze(projectDirectory)
            if (!report.structurallyValid) {
                throw IllegalStateException(
                    "Структура проекта не распознана: ${report.unsupported.joinToString("; ").ifBlank { "нет build.gradle или исходников" }}"
                )
            }
            val blocking = report.unsupported.filterNot {
                it.startsWith("Внешние Maven") || it.startsWith("Локальные JAR")
            }
            if (blocking.isNotEmpty()) {
                throw IllegalStateException("Проект содержит неподдерживаемые функции: ${blocking.joinToString("; ")}")
            }
            val compatibilityIssues = KotlinSourceCompiler.checkCompatibility(
                report.kotlinPlugin, report.composeCompiler, report.agp, report.gradleWrapper, report.compileSdk
            )
            if (compatibilityIssues.isNotEmpty()) {
                throw IllegalStateException(
                    "Проверка совместимости не пройдена:\n" + compatibilityIssues.joinToString("\n") {
                        " - ${it.tool}: ожидается ${it.expected}, найдено ${it.actual ?: "не указано"} — ${it.problem}"
                    }
                )
            }
            val appModule = report.applicationModule
            val moduleRoot = when {
                appModule != null -> File(projectDirectory, appModule.relativePath).let { if (it.name == ".") projectDirectory else it }
                File(projectDirectory, "app/src/main/AndroidManifest.xml").isFile -> File(projectDirectory, "app")
                File(projectDirectory, "src/main/AndroidManifest.xml").isFile -> projectDirectory
                else -> {
                    val fallback = report.androidModules.firstOrNull()
                    if (fallback != null) File(projectDirectory, fallback.relativePath)
                    else throw IllegalStateException("Не найден AndroidManifest.xml в модулях проекта")
                }
            }
            val manifest = when {
                appModule != null -> File(projectDirectory, appModule.manifest)
                File(moduleRoot, "src/main/AndroidManifest.xml").isFile -> File(moduleRoot, "src/main/AndroidManifest.xml")
                else -> report.androidModules.first().let { File(projectDirectory, it.manifest) }
            }
            val mainRoot = manifest.parentFile ?: moduleRoot
            val minSdk = minApiOverride ?: report.minSdk ?: 24
            val targetSdk = targetSdkOverride ?: report.targetSdk ?: report.compileSdk ?: 34
            val packageName = AndroidResourceCompiler.readPackageName(manifest)
                ?: appModule?.namespace
                ?: Regex("""namespace\s*=?\s*["']([^"']+)["']""")
                    .findAll(report.gradleFiles.joinToString("\n") {
                        File(projectDirectory, it).let { f -> if (f.isFile) f.readText(Charsets.UTF_8) else "" }
                    })?.lastOrNull()?.groupValues?.getOrNull(1)
                ?: throw IllegalStateException("Не удалось определить package/namespace приложения")
            done(Stage.ANALYZE, "Java=${report.javaFiles}, Kotlin=${report.kotlinFiles}, Compose=${report.compose}, package=$packageName")

            // Проверяем встроенный toolchain; ensureInstalled восстанавливает повреждённые файлы.
            ToolchainStore.ensureInstalled(context)
            val toolDir = LocalBuildEngine.toolchainDir(context)
            val androidJar = File(toolDir, ToolchainStore.ANDROID_JAR)
            val d8Jar = File(toolDir, ToolchainStore.D8_JAR)
            require(androidJar.isFile) { "Нет android.jar в toolchain" }
            require(d8Jar.isFile && containsDex(d8Jar)) { "D8 недоступен или повреждён" }
            val aapt2 = aapt2Override ?: File(context.applicationInfo.nativeLibraryDir, "libaapt2.so")

            // 2. Dependency Resolver
            begin(Stage.RESOLVE_DEPENDENCIES)
            val repositories = repositoriesOverride ?: defaultRepositories(context)
            val workResolveDir = File(workDir, "resolve")
            val gradleText = report.gradleFiles.joinToString("\n") {
                File(projectDirectory, it).let { f -> if (f.isFile) f.readText(Charsets.UTF_8) else "" }
            }
            val requests = OfflineMavenResolver.requestsFrom(report.dependencies)
            val resolved: OfflineMavenResolver.Result = if (requests.isEmpty()) {
                OfflineMavenResolver.Result(emptyList(), emptyList(), emptyList(), emptyList(), emptyMap(), emptyList(), repositories)
            } else {
                val available = repositories.filter { it.isDirectory }
                if (available.isEmpty()) {
                    throw OfflineMavenResolver.ResolutionException(
                        "Проекту нужны Maven-зависимости (${requests.size}), но локальный Maven repository пуст. " +
                            "Ожидается ${defaultRepositoryDir(context).path}"
                    )
                }
                OfflineMavenResolver.resolve(available, requests, workResolveDir) { line -> log(line) }
            }
            warnings += resolved.warnings
            resolved.warnings.forEach { log("Maven: $it") }
            done(Stage.RESOLVE_DEPENDENCIES, "артефактов: ${resolved.artifacts.size}, classpath: ${resolved.classpath.size}")

            // Локальные AAR проекта (libs/*.aar): распаковка и подключение к classpath.
            val localAarArtifacts = report.localAars.mapIndexed { index, relative ->
                OfflineMavenResolver.unpackLocalAar(File(projectDirectory, relative), File(workDir, "local-aars"), index)
            }
            if (localAarArtifacts.isNotEmpty()) log("Локальные AAR: ${localAarArtifacts.joinToString { it.artifact }}")
            val allClasspath = (resolved.classpath + localAarArtifacts.flatMap {
                listOfNotNull(it.classesJar) + it.libraryJars
            }).distinctBy { it.absolutePath }
            val allResourceDirs = resolved.resourceDirs + localAarArtifacts.flatMap { it.resourceDirs }
            val allAssetDirs = resolved.assetDirs + localAarArtifacts.flatMap { it.assetDirs }
            val allJniMaps = listOf(resolved.jniDirs) + localAarArtifacts.map { it.jniDirs }
            val libraryManifests = resolved.artifacts.mapNotNull { it.manifest } + localAarArtifacts.mapNotNull { it.manifest }

            val pipeline = ToolchainStore.pipeline(context)
            val javaSystemHome = ToolchainStore.javaSystemHome(context)

            // 3. Android Resources (AAPT2 compile + link) — до Java/Kotlin, потому что
            // AAPT2 создаёт R.java, на который ссылаются исходники приложения.
            // Собираем res/assets/jniLibs из app-модуля и всех library-модулей, включая
            // main, debug/release и custom sourceSets (кроме test/androidTest).
            val allModuleRoots = (report.androidModules
                .filter { !it.isApplication || it.manifest == appModule?.manifest }
                .map { File(projectDirectory, it.relativePath).let { d -> if (d.name == ".") projectDirectory else d } } +
                listOf(moduleRoot)).distinctBy { it.canonicalPath }
            fun moduleDirs(kind: String): List<File> {
                val result = ArrayList<File>()
                for (rootDir in allModuleRoots) {
                    val srcDir = File(rootDir, "src")
                    val sets = srcDir.listFiles { f -> f.isDirectory }?.sortedBy { it.name } ?: continue
                    for (set in sets) {
                        val setRelative = set.relativeTo(projectDirectory).invariantSeparatorsPath
                        if (isExcludedSourceSet(setRelative + "/")) continue
                        val dir = File(set, kind)
                        if (dir.isDirectory) result += dir
                    }
                }
                return result.distinctBy { it.canonicalPath }
            }
            val resourceDirs = ArrayList<File>()
            resourceDirs += moduleDirs("res").filter { it.listFiles()?.any { f -> !f.name.startsWith(".") } == true }
            resourceDirs += allResourceDirs.filter { it.isDirectory && it.listFiles()?.isNotEmpty() == true }
            if (resourceDirs.isEmpty()) {
                // Проект без res: AAPT2 всё равно должен собрать resources.arsc и R.java.
                val emptyRes = File(workDir, "empty-res/values").apply { mkdirs() }
                File(emptyRes, "__apktrial_empty.xml").writeText("<resources/>\n", Charsets.UTF_8)
                resourceDirs += File(workDir, "empty-res")
                log("res: каталоги ресурсов не найдены, используется пустой resources")
            }
            val assetDirs = ArrayList<File>()
            assetDirs += moduleDirs("assets").filter { it.isDirectory && it.listFiles()?.isNotEmpty() == true }
            assetDirs += allAssetDirs.filter { it.isDirectory && it.listFiles()?.isNotEmpty() == true }
            val baseLinkedApk = File(workDir, "base-linked.apk")
            val generatedDir = File(workDir, "generated").apply { mkdirs() }
            val rClassesDir = File(workDir, "r-classes").apply { mkdirs() }
            begin(Stage.RESOURCES)
            val appManifestRelative = try {
                manifest.canonicalFile.relativeTo(projectDirectory.canonicalFile).invariantSeparatorsPath
            } catch (_: Exception) {
                ""
            }
            val libraryManifestsFromModules = report.androidModules
                .filter { it.manifest != appManifestRelative && it.manifest != appModule?.manifest && !it.isApplication }
                .map { File(projectDirectory, it.manifest) }
                .filter { it.isFile }
            val mergedManifest = ManifestMerger.merge(
                manifest,
                (libraryManifests + libraryManifestsFromModules).distinctBy { it.canonicalPath },
                File(workDir, "merged/AndroidManifest.xml")
            )
            if (mergedManifest.canonicalPath != manifest.canonicalPath) log("Manifest: объединены манифесты библиотек (${libraryManifests.size})")
            val resourceResult = AndroidResourceCompiler.compileAndLink(
                aapt2 = aapt2,
                options = AndroidResourceCompiler.Options(
                    manifest = mergedManifest,
                    resourceDirs = resourceDirs,
                    assetDirs = assetDirs,
                    androidJar = androidJar,
                    outputApk = baseLinkedApk,
                    generatedSourcesDir = generatedDir,
                    packageName = packageName,
                    minSdk = minSdk,
                    targetSdk = targetSdk
                ),
                workDir = workDir,
                log = { line -> log(line) }
            )
            // R.java создаётся AAPT2 и сразу компилируется ECJ, чтобы R был доступен
            // компиляторам Kotlin и Java на следующем шаге.
            pipeline.compileJava(resourceResult.rJavaFiles, rClassesDir, androidJar, { line -> log(line) }, emptyList(), systemHome = javaSystemHome)
            done(Stage.RESOURCES, "res dirs=${resourceDirs.size}, R.java=${resourceResult.rJavaFiles.size}")

            // 4. Kotlin Compiler
            val kotlinSources = collectSources(projectDirectory, "kt")
            val kotlinClassesDir = File(workDir, "kotlin-classes").apply { mkdirs() }
            begin(Stage.KOTLIN)
            val kotlinClasspath = (listOf(androidJar) +
                rClassesDir.takeIf { hasClasses(it) }?.let { listOf(it) }.orEmpty() +
                allClasspath).distinctBy { it.absolutePath }
            if (kotlinSources.isEmpty()) {
                skip(Stage.KOTLIN, "нет .kt файлов")
            } else {
                val result = KotlinSourceCompiler.compile(
                    context = context,
                    sources = kotlinSources,
                    outputDir = kotlinClassesDir,
                    classpath = kotlinClasspath,
                    compose = report.compose,
                    log = { line -> log(line) }
                )
                done(Stage.KOTLIN, ".class файлов: ${result.classFiles.size}")
            }

            // 5. Compose Compiler
            begin(Stage.COMPOSE)
            if (!report.compose) {
                skip(Stage.COMPOSE, "Compose не используется")
            } else if (kotlinSources.isEmpty()) {
                throw IllegalStateException("Проект помечен как Compose, но не содержит .kt исходников")
            } else {
                if (report.composeCompiler != KotlinSourceCompiler.COMPOSE_COMPILER_VERSION) {
                    throw IllegalStateException(
                        "Compose Compiler ${report.composeCompiler ?: "не указан"} не поддерживается; " +
                            "нужен ${KotlinSourceCompiler.COMPOSE_COMPILER_VERSION} для Kotlin ${KotlinSourceCompiler.KOTLIN_VERSION}"
                    )
                }
                val plugin = KotlinSourceCompiler.composePluginFile(context)
                if (!plugin.isFile) {
                    throw IllegalStateException("Compose Compiler plugin DEX не установлен: ${plugin.name}")
                }
                val composeRuntime = resolved.artifacts.firstOrNull {
                    it.group == "androidx.compose.runtime" || it.artifact == "runtime"
                }
                if (composeRuntime == null) {
                    throw IllegalStateException(
                        "Compose обнаружен, но androidx.compose.runtime отсутствует в offline Maven repository"
                    )
                }
                done(Stage.COMPOSE, "plugin ${plugin.name}, runtime ${composeRuntime.group}:${composeRuntime.artifact}:${composeRuntime.version}")
            }

            // 6. Java (ECJ) — только для .java, никогда для Kotlin
            val javaSources = collectSources(projectDirectory, "java")
            val javaClassesDir = File(workDir, "java-classes").apply { mkdirs() }
            val localJars = report.localJars.map { File(projectDirectory, it) }.filter { it.isFile }
            begin(Stage.JAVA)
            if (javaSources.isEmpty()) {
                skip(Stage.JAVA, "нет .java файлов")
            } else {
                val javaClasspath = (rClassesDir.takeIf { hasClasses(it) }?.let { listOf(it) }.orEmpty() +
                    kotlinClassesDir.takeIf { hasClasses(it) }?.let { listOf(it) }.orEmpty() +
                    allClasspath + localJars).distinctBy { it.absolutePath }
                pipeline.compileJava(javaSources, javaClassesDir, androidJar, { line -> log(line) }, javaClasspath, systemHome = javaSystemHome)
                val count = javaClassesDir.walkTopDown().count { it.isFile && it.extension == "class" }
                require(count > 0) { "ECJ не создал .class файлы" }
                done(Stage.JAVA, "ECJ 3.39: .class файлов: $count")
            }


            // 7. DEX (D8 получает только .class, никогда исходники)
            begin(Stage.DEX)
            val classFiles = ArrayList<File>()
            classFiles += kotlinClassesDir.walkTopDown().filter { it.isFile && it.extension == "class" }
            classFiles += javaClassesDir.walkTopDown().filter { it.isFile && it.extension == "class" }
            classFiles += rClassesDir.walkTopDown().filter { it.isFile && it.extension == "class" }
            if (classFiles.isEmpty()) throw IllegalStateException("Нет .class файлов для D8")
            val dexDir = File(workDir, "dex").apply { mkdirs() }
            LocalBuildEngine.runD8(context, classFiles.sortedBy { it.path }, dexDir, minSdk, { line -> log(line) })
            val dexFiles = dexDir.listFiles()
                ?.filter { it.isFile && Regex("""classes\d*\.dex""").matches(it.name) }
                ?.sortedBy { Regex("""classes(\d*)\.dex""").matchEntire(it.name)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
                ?: emptyList()
            if (dexFiles.none { it.name == "classes.dex" }) throw IllegalStateException("D8 не создал classes.dex")
            dexFiles.forEach { LocalBuildEngine.validateDex(it) }
            done(Stage.DEX, "${dexFiles.joinToString { it.name }} (${if (dexFiles.size > 1) "multidex" else "single dex"})")

            // 8. APK Assembly из настоящих результатов этапов
            begin(Stage.APK_ASSEMBLY)
            val baseEntries = File(workDir, "base-entries").apply { mkdirs() }
            extractZipSafely(baseLinkedApk, baseEntries)
            // AAR assets и native libraries
            for (assetDir in allAssetDirs) {
                copyTreeIfAbsent(assetDir, File(baseEntries, "assets"))
            }
            for (jniMap in allJniMaps) {
                for ((abi, dir) in jniMap) {
                    copyTree(dir, File(File(baseEntries, "lib"), abi), overwrite = true)
                }
            }
            for (jniLibs in moduleDirs("jniLibs") + moduleDirs("jni")) {
                if (!jniLibs.isDirectory) continue
                jniLibs.listFiles { f -> f.isDirectory }?.forEach { abiDir ->
                    copyTree(abiDir, File(File(baseEntries, "lib"), abiDir.name), overwrite = true)
                }
            }
            val unsignedApk = File(workDir, "unsigned.apk")
            pipeline.buildUnsignedApk(baseEntries, dexFiles, unsignedApk)
            done(Stage.APK_ASSEMBLY, "записей: ${ApkValidator.validate(unsignedApk, requireDex = false).entries.size}")

            // 9. ZIP alignment check (ApkZip выравнивает сразу при записи)
            begin(Stage.ZIP_ALIGN)
            val alignmentErrors = ApkValidator.checkAlignment(unsignedApk)
            if (alignmentErrors.isNotEmpty()) {
                throw IllegalStateException("Ошибки выравнивания APK: ${alignmentErrors.joinToString("; ")}")
            }
            done(Stage.ZIP_ALIGN, "resources.arsc: 4 байта, .so: 16384 байта")

            // 10. APK Signing
            begin(Stage.SIGNING)
            val signingKey = SigningKeyLoader.load(context)
            val outDir = File(workDir, "out").apply { mkdirs() }
            val finalApk = File(outDir, "${packageName.replace('.', '-')}-local.apk")
            val signingTemp = File(outDir, ".${finalApk.name}.signing-${System.nanoTime()}")
            pipeline.sign(unsignedApk, signingTemp, signingKey.privateKey, signingKey.certificates, signingKey.alias, minSdk)
            if (!signingTemp.isFile || signingTemp.length() == 0L) {
                signingTemp.delete()
                throw IllegalStateException("apksig не создал подписанный APK")
            }
            if (finalApk.exists()) finalApk.delete()
            if (!signingTemp.renameTo(finalApk)) {
                signingTemp.delete()
                throw IllegalStateException("Не удалось опубликовать подписанный APK")
            }
            done(Stage.SIGNING, "ключ: ${signingKey.source}, alias=${signingKey.alias}, minSdk=$minSdk")

            // 11. Validation: ZIP, DEX, resources, signature
            begin(Stage.VERIFY)
            val structural = ApkValidator.validate(finalApk, requireDex = true)
            if (!structural.valid) {
                throw IllegalStateException(
                    "Проверка APK не пройдена: " +
                        (structural.errors + structural.alignmentErrors).joinToString("; ")
                )
            }
            val signatureErrors = pipeline.verifyApk(finalApk, minSdk)
            if (signatureErrors.isNotEmpty()) {
                throw IllegalStateException("Проверка подписи APK не пройдена: ${signatureErrors.joinToString("; ")}")
            }
            done(Stage.VERIFY, "APK=${finalApk.length()} байт, dex=${structural.dexFiles.joinToString { it }}, подпись подтверждена")

            callbacks.onProgress(100, "Готово: ${finalApk.name}")
            return Result(
                signedApk = finalApk,
                unsignedApk = unsignedApk,
                packageName = packageName,
                dexFiles = structural.dexFiles,
                resolvedArtifacts = resolved.artifacts.map { "${it.group}:${it.artifact}:${it.version}" },
                stages = stageStatus.toMap(),
                warnings = warnings.toList()
            )
        } catch (error: Throwable) {
            val stage = current
            if (stage != null && stageStatus[stage] != StageStatus.DONE && stageStatus[stage] != StageStatus.SKIPPED) {
                stageStatus[stage] = StageStatus.FAILED
                val message = error.message ?: error.javaClass.simpleName
                callbacks.onStage(StageUpdate(stage, StageStatus.FAILED, message))
                callbacks.onProgress(-1, "${stage.title}: ошибка")
                throw IllegalStateException("Этап «${stage.title}» завершился ошибкой: $message", error)
            }
            throw error
        }
    }

    fun defaultRepositoryDir(context: Context): File =
        File(context.filesDir, "maven-repo").apply { mkdirs() }

    fun defaultRepositories(context: Context): List<File> = listOf(
        defaultRepositoryDir(context),
        File(context.filesDir, "offline-artifacts/maven"),
        File(context.filesDir, "offline-artifacts/repository")
    ).filter { it.isDirectory }

    private fun collectSources(projectDirectory: File, extension: String): List<File> {
        val root = projectDirectory.canonicalFile
        val result = ArrayList<File>()
        val stack = ArrayDeque<File>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            val children = dir.listFiles()?.sortedBy { it.name } ?: continue
            for (child in children) {
                val name = child.name
                if (name.startsWith(".") || name == "build" || name == "node_modules" ||
                    name == "buildSrc" || name == "gradle") continue
                val canonical = child.canonicalFile
                if (!canonical.path.startsWith(root.path + File.separator)) continue
                val relative = child.relativeTo(root).invariantSeparatorsPath
                if (child.isDirectory) {
                    if (!isExcludedSourceSet(relative + "/")) stack.add(child)
                } else if (child.isFile && child.extension.equals(extension, true)) result += child
            }
        }
        return result.sortedBy { it.relativeTo(root).invariantSeparatorsPath }
    }

    /** Test/androidTest sourceSets не компилируются в основной APK. */
    private fun isExcludedSourceSet(relative: String): Boolean {
        val normalized = relative.replace('\\', '/')
        return Regex("""(^|/)src/(test[^/]*|androidTest[^/]*|[^/]+Test)/""").containsMatchIn(normalized)
    }

    private fun hasClasses(dir: File): Boolean =
        dir.isDirectory && dir.walkTopDown().any { it.isFile && it.extension == "class" }

    private fun containsDex(jar: File): Boolean = try {
        ZipFile(jar).use { it.getEntry("classes.dex") != null }
    } catch (_: Exception) {
        false
    }

    private fun extractZipSafely(apk: File, target: File) {
        val root = target.canonicalFile
        ZipFile(apk).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val normalized = entry.name.replace('\\', '/').trimEnd('/')
                if (normalized.isBlank()) continue
                val parts = normalized.split('/')
                require(!normalized.startsWith("/") && parts.none { it.isEmpty() || it == "." || it == ".." }) {
                    "Небезопасный путь в APK: ${entry.name}"
                }
                val destination = File(root, normalized)
                require(destination.canonicalPath.startsWith(root.path + File.separator)) {
                    "Путь выходит за папку распаковки: ${entry.name}"
                }
                if (entry.isDirectory) {
                    destination.mkdirs()
                } else {
                    destination.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        destination.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }
        }
    }

    private fun copyTreeIfAbsent(from: File, to: File) {
        if (!from.isDirectory) return
        val root = from.canonicalFile
        root.walkTopDown().filter { it.isFile }.forEach { file ->
            val relative = file.relativeTo(root).invariantSeparatorsPath
            val destination = File(to, relative)
            if (!destination.exists()) {
                destination.parentFile?.mkdirs()
                file.copyTo(destination, overwrite = false)
            }
        }
    }

    private fun copyTree(from: File, to: File, overwrite: Boolean) {
        if (!from.isDirectory) return
        val root = from.canonicalFile
        root.walkTopDown().filter { it.isFile }.forEach { file ->
            val relative = file.relativeTo(root).invariantSeparatorsPath
            val destination = File(to, relative)
            destination.parentFile?.mkdirs()
            if (overwrite || !destination.exists()) file.copyTo(destination, overwrite = overwrite)
        }
    }
}
