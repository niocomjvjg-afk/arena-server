package com.apktrial.app.data.toolchain

import android.content.Context
import dalvik.system.DexClassLoader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.util.zip.ZipFile

/**
 * Real Kotlin 1.9.0 source compiler entry point for Android Runtime.
 *
 * Architecture and its limits:
 *  - A JVM JAR such as kotlin-compiler-embeddable-1.9.0.jar cannot be loaded by
 *    ART directly. It must be converted to DEX (classes.dex inside a ZIP) first.
 *    This class refuses raw JVM JARs and reports the missing DEX artifact.
 *  - The converted compiler, stdlib, script-runtime, reflect, trove4j, coroutines
 *    and annotations are loaded together through a single DexClassLoader.
 *    K2JVMCompiler is called through exec(PrintStream, String[]) so the process
 *    is not terminated by System.exit.
 *  - The Compose Compiler 1.5.1 plugin is a JVM compiler plugin. On a host JVM
 *    it is passed with -Xplugin. K2JVMCompiler loads plugins through a URL
 *    class loader, which reads .class entries, not classes.dex. Therefore a
 *    DEX-converted plugin alone is not proof of Compose support on ART; this
 *    implementation passes the plugin and exposes the real compiler result.
 *    It never reports Compose compilation as successful without real output.
 *  - None of this is tested on an ARM64 device in this repository state unless
 *    the report says so. The code does not claim untested compatibility.
 */
object KotlinSourceCompiler {

    const val KOTLIN_VERSION = "1.9.0"
    const val COMPOSE_COMPILER_VERSION = "1.5.1"

    class KotlinCompilationException(message: String) : Exception(message)

    data class Compatibility(val ok: Boolean, val message: String)

    data class CompatibilityIssue(val tool: String, val expected: String, val actual: String?, val problem: String)

    data class RuntimeAudit(
        val ready: Boolean,
        val problems: List<String>,
        val runtimeFiles: Map<String, File>,
        val composePlugin: File?,
        val notes: List<String>
    )

    data class CompileResult(
        val classFiles: List<File>,
        val compilerOutput: String,
        val composePluginUsed: File?
    )

    /** Official Kotlin <-> Compose compiler compatibility matrix entries used by ApkTrial. */
    private val composeCompatibility = mapOf(
        "1.9.0" to "1.5.1"
    )

    private val runtimeRoles = listOf(
        "kotlin-compiler-embeddable-$KOTLIN_VERSION.jar",
        "kotlin-stdlib-$KOTLIN_VERSION.jar",
        "kotlin-script-runtime-$KOTLIN_VERSION.jar",
        "kotlin-reflect-1.6.10.jar",
        "kotlin-daemon-embeddable-$KOTLIN_VERSION.jar",
        "trove4j-1.0.20200330.jar",
        "kotlinx-coroutines-core-jvm-1.5.0.jar",
        "annotations-13.0.jar"
    )

    fun composeCompilerFor(kotlinVersion: String): String? = composeCompatibility[kotlinVersion]

    fun checkCompatibility(
        kotlinVersion: String?,
        composeCompilerVersion: String?,
        agpVersion: String? = null,
        gradleVersion: String? = null,
        compileSdk: Int? = null
    ): List<CompatibilityIssue> {
        val issues = ArrayList<CompatibilityIssue>()
        if (kotlinVersion != null && kotlinVersion != KOTLIN_VERSION) {
            issues += CompatibilityIssue("Kotlin", KOTLIN_VERSION, kotlinVersion,
                "ApkTrial поставляет и проверяет только Kotlin $KOTLIN_VERSION")
        }
        if (composeCompilerVersion != null) {
            val expected = composeCompilerFor(kotlinVersion ?: KOTLIN_VERSION)
            if (expected != null && composeCompilerVersion != expected) {
                issues += CompatibilityIssue("Compose Compiler", expected, composeCompilerVersion,
                    "Compose Compiler $composeCompilerVersion несовместим с Kotlin ${kotlinVersion ?: KOTLIN_VERSION}")
            }
        }
        if (agpVersion != null && agpVersion != "8.2.0") {
            issues += CompatibilityIssue("AGP", "8.2.0", agpVersion,
                "ApkTrial проверяет связку AGP 8.2.0 / Gradle 8.5 / compileSdk 34")
        }
        if (gradleVersion != null && gradleVersion != "8.5") {
            issues += CompatibilityIssue("Gradle", "8.5", gradleVersion,
                "ApkTrial проверяет связку AGP 8.2.0 / Gradle 8.5 / compileSdk 34")
        }
        if (compileSdk != null && compileSdk != 34) {
            issues += CompatibilityIssue("compileSdk", "34", compileSdk.toString(),
                "В встроенном toolchain только android-34.jar")
        }
        return issues
    }

    fun dexFile(context: Context, jarName: String): File =
        File(OfflineBundle.dir(context), jarName.removeSuffix(".jar") + ".dex.jar")

    fun composePluginFile(context: Context): File =
        File(OfflineBundle.dir(context), "compiler-$COMPOSE_COMPILER_VERSION.dex.jar")

    /**
     * Checks that the Kotlin runtime and Compose plugin exist in DEX form and pass
     * SHA-256 manifest verification. Raw JVM JARs are never accepted.
     */
    fun audit(context: Context): RuntimeAudit {
        val problems = ArrayList<String>()
        val notes = ArrayList<String>()
        val files = LinkedHashMap<String, File>()

        val manifestProblems = OfflineBundle.verify(context)
        if (manifestProblems.isNotEmpty()) {
            problems += "Пакет Kotlin toolchain не установлен или повреждён: " +
                manifestProblems.joinToString { "${it.file} (${it.reason})" }
        }
        val manifestFile = File(OfflineBundle.dir(context), OfflineBundle.MANIFEST)
        val listedFiles = if (manifestFile.isFile) {
            try {
                val json = org.json.JSONObject(manifestFile.readText(Charsets.UTF_8))
                val array = json.optJSONArray("artifacts")
                if (array == null) emptySet() else (0 until array.length())
                    .map { array.getJSONObject(it).optString("file") }.toSet()
            } catch (_: Exception) {
                emptySet()
            }
        } else emptySet()

        for (role in runtimeRoles) {
            val dexName = role.removeSuffix(".jar") + ".dex.jar"
            val file = File(OfflineBundle.dir(context), dexName)
            if (file.isFile) {
                files[role] = file
                if (!containsDex(file)) {
                    problems += "$dexName не содержит classes.dex (это не Android DEX-архив)"
                } else if (listedFiles.isNotEmpty() && dexName !in listedFiles) {
                    problems += "$dexName отсутствует в PACK_MANIFEST.json"
                }
            } else {
                val raw = File(OfflineBundle.dir(context), role)
                if (raw.isFile) {
                    problems += "$role — обычный JVM JAR; ART не может загрузить его напрямую. Нужен $dexName"
                } else {
                    problems += "Не найден $dexName"
                }
            }
        }
        val plugin = composePluginFile(context)
        if (plugin.isFile) {
            if (!containsDex(plugin)) {
                problems += "${plugin.name} не содержит classes.dex"
            }
            if (!hasComposePluginDescriptor(plugin)) {
                problems += "${plugin.name} не содержит Compose plugin service descriptor " +
                    "(META-INF/services/org.jetbrains.kotlin.compiler.plugin.CommandLineProcessor)"
            }
        } else {
            val rawPlugin = File(OfflineBundle.dir(context), "compose/compiler-$COMPOSE_COMPILER_VERSION.jar")
            problems += if (rawPlugin.isFile) {
                "compose/compiler-$COMPOSE_COMPILER_VERSION.jar — JVM plugin JAR, не DEX; нужен ${plugin.name}"
            } else {
                "Не найден Compose Compiler $COMPOSE_COMPILER_VERSION (${plugin.name})"
            }
        }

        notes += "Запуск Kotlin compiler на ART с DEX-конвертацией не проверен на физическом ARM64-устройстве в этой сборке"
        if (plugin.isFile && containsDex(plugin)) {
            notes += "K2JVMCompiler загружает -Xplugin через URLClassLoader (.class); DEX-плагин Compose на ART " +
                "может не загрузиться без встроенной регистрации плагина. Результат компилятора показывается без подмены."
        }
        return RuntimeAudit(
            ready = problems.isEmpty(),
            problems = problems,
            runtimeFiles = files,
            composePlugin = plugin.takeIf { it.isFile },
            notes = notes
        )
    }

    fun compile(
        context: Context,
        sources: List<File>,
        outputDir: File,
        classpath: List<File>,
        compose: Boolean,
        log: (String) -> Unit = {},
        jvmTarget: String = "1.8",
        extraArgs: List<String> = emptyList()
    ): CompileResult {
        if (sources.isEmpty()) throw KotlinCompilationException("Нет файлов .kt для компиляции")
        val audit = audit(context)
        if (!audit.ready) {
            throw KotlinCompilationException(
                "Kotlin compiler 1.9.0 не готов к запуску на Android Runtime:\\n" +
                    audit.problems.joinToString("\\n") { " - $it" }
            )
        }
        val pluginUsed = if (compose) {
            val plugin = audit.composePlugin
                ?: throw KotlinCompilationException("Compose обнаружен, но Compose Compiler $COMPOSE_COMPILER_VERSION отсутствует")
            if (!hasComposePluginDescriptor(plugin)) {
                throw KotlinCompilationException("Compose Compiler plugin descriptor отсутствует в ${plugin.name}")
            }
            plugin
        } else null

        outputDir.mkdirs()
        val optimized = File(context.codeCacheDir, "kotlin-compiler-opt").apply { mkdirs() }
        val dexPath = (audit.runtimeFiles.values.map { it.absolutePath } + pluginUsed?.absolutePath)
            .filterNotNull().distinct().joinToString(File.pathSeparator)
        val loader = try {
            DexClassLoader(dexPath, optimized.absolutePath, null, context.classLoader)
        } catch (error: Throwable) {
            throw KotlinCompilationException("Не удалось создать DexClassLoader для Kotlin compiler: ${error.message}")
        }
        val compilerClass = try {
            loader.loadClass("org.jetbrains.kotlin.cli.jvm.K2JVMCompiler")
        } catch (error: Throwable) {
            throw KotlinCompilationException(
                "K2JVMCompiler не загружается на ART: ${error.javaClass.simpleName}: ${error.message}"
            )
        }
        val instance = try {
            compilerClass.getDeclaredConstructor().newInstance()
        } catch (error: Throwable) {
            throw KotlinCompilationException("Не удалось создать K2JVMCompiler: ${error.message}")
        }
        val exec = try {
            compilerClass.getMethod("exec", PrintStream::class.java, Array<String>::class.java)
        } catch (error: NoSuchMethodException) {
            throw KotlinCompilationException("Версия Kotlin compiler не имеет метода exec(): ${error.message}")
        }

        val args = ArrayList<String>()
        // K2JVMCompiler читает classpath как JVM .class-архивы. Kotlin stdlib для
        // компиляции берётся из исходного JVM JAR (его читает JavaFileManager компилятора),
        // а сам compiler исполняется из DEX-архива через DexClassLoader.
        val rawStdlib = File(
            context.filesDir,
            "offline-artifacts/kotlin/kotlin-stdlib-$KOTLIN_VERSION.jar"
        )
        val effectiveClasspath = if (rawStdlib.isFile) {
            (classpath + rawStdlib).distinctBy { it.absolutePath }
        } else classpath
        args += listOf(
            "-no-stdlib", "-no-reflect",
            "-jvm-target", jvmTarget,
            "-classpath", effectiveClasspath.joinToString(File.pathSeparator) { it.absolutePath },
            "-d", outputDir.absolutePath
        )
        if (pluginUsed != null) {
            args += "-Xplugin=${pluginUsed.absolutePath}"
            log("Kotlin: Compose Compiler $COMPOSE_COMPILER_VERSION plugin подключён (${pluginUsed.name})")
        }
        args += extraArgs
        args += sources.map { it.absolutePath }

        val buffer = ByteArrayOutputStream()
        log("Kotlin: ${sources.size} исходников, classpath ${classpath.size} файлов")
        val exitCode = try {
            exec.invoke(instance, PrintStream(buffer, true, "UTF-8"), args.toTypedArray())
        } catch (error: java.lang.reflect.InvocationTargetException) {
            val cause = error.targetException ?: error
            throw KotlinCompilationException(
                "Kotlin compiler упал: ${cause.javaClass.simpleName}: ${cause.message}\\n${buffer.toString("UTF-8").take(3000)}"
            )
        } catch (error: Throwable) {
            throw KotlinCompilationException(
                "Не удалось запустить Kotlin compiler: ${error.javaClass.simpleName}: ${error.message}\\n" +
                    buffer.toString("UTF-8").take(3000)
            )
        }
        val output = buffer.toString("UTF-8")
        val classFiles = outputDir.walkTopDown().filter { it.isFile && it.extension == "class" }.toList()
        if (exitCode.toString() != "OK" || classFiles.isEmpty()) {
            throw KotlinCompilationException(
                "Kotlin compiler завершился с кодом $exitCode, .class файлов: ${classFiles.size}\\n${output.take(4000)}"
            )
        }
        return CompileResult(classFiles.sortedBy { it.path }, output, pluginUsed)
    }

    private fun containsDex(file: File): Boolean = try {
        ZipFile(file).use { zip ->
            val entry = zip.getEntry("classes.dex") ?: return false
            zip.getInputStream(entry).use { input ->
                val magic = ByteArray(8)
                var read = 0
                while (read < magic.size) {
                    val count = input.read(magic, read, magic.size - read)
                    if (count < 0) break
                    read += count
                }
                read == 8 && magic[0] == 'd'.code.toByte() && magic[1] == 'e'.code.toByte() &&
                    magic[2] == 'x'.code.toByte() && magic[3] == '\n'.code.toByte() &&
                    magic[7] == 0.toByte()
            }
        }
    } catch (_: Exception) {
        false
    }

    private fun hasComposePluginDescriptor(file: File): Boolean = try {
        ZipFile(file).use { zip ->
            zip.getEntry("META-INF/services/org.jetbrains.kotlin.compiler.plugin.CommandLineProcessor") != null ||
                zip.getEntry("META-INF/services/org.jetbrains.kotlin.compiler.plugin.ComponentRegistrar") != null
        }
    } catch (_: Exception) {
        false
    }
}
