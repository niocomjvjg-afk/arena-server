package com.apktrial.app.data.toolchain

import android.content.Context
import dalvik.system.DexClassLoader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.util.zip.ZipFile


object KotlinProbe {
    private const val COMPILER_DEX = "kotlin-compiler-embeddable-1.9.0.dex.jar"
    private const val STDLIB_DEX = "kotlin-stdlib-1.9.0.dex.jar"

    data class Result(val ok: Boolean, val message: String, val classFiles: List<String>)

    fun compileHello(context: Context, workRoot: File): Result {
        OfflineBundle.ensureInstalled(context)
        val base = OfflineBundle.dir(context)
        val compilerJar = File(base, COMPILER_DEX)
        val stdlibJar = File(base, STDLIB_DEX)
        if (!compilerJar.isFile || !stdlibJar.isFile) {
            return Result(false, "нет Android-совместимого DEX-пакета: $COMPILER_DEX / $STDLIB_DEX", emptyList())
        }
        val compilerParts = base.listFiles { file ->
            file.isFile && file.name.startsWith("kotlin-compiler-embeddable-1.9.0") && file.name.endsWith(".dex.jar")
        }?.sortedBy { it.name }.orEmpty().ifEmpty { listOf(compilerJar) }
        fun containsDex(file: File): Boolean = try {
            ZipFile(file).use { it.getEntry("classes.dex") != null }
        } catch (_: Exception) {
            false
        }
        if (!containsDex(compilerJar)) {
            return Result(
                false,
                "Kotlin Compiler отсутствует в DEX-формате. Обычный JVM JAR нельзя загрузить через DexClassLoader.",
                emptyList()
            )
        }
        if (!containsDex(stdlibJar)) {
            return Result(
                false,
                "Kotlin stdlib отсутствует в DEX-формате. Обычный JVM JAR нельзя загрузить через DexClassLoader.",
                emptyList()
            )
        }
        val problems = OfflineBundle.verify(context)
        if (problems.isNotEmpty()) {
            return Result(false, "пакет повреждён: " + problems.joinToString { "${it.file} (${it.reason})" }, emptyList())
        }

        val src = File(workRoot, "hello.kt").apply {
            parentFile?.mkdirs()
            writeText("fun main() { println(\"привет с телефона\") }\n", Charsets.UTF_8)
        }
        val outDir = File(workRoot, "classes").apply { mkdirs() }
        val opt = File(context.codeCacheDir, "kotlin-opt").apply { mkdirs() }

        return try {
            val dexPath = (compilerParts + listOf(stdlibJar)).joinToString(File.pathSeparator) { it.absolutePath }
            val loader = DexClassLoader(dexPath, opt.absolutePath, null, context.classLoader)
            val cls = loader.loadClass("org.jetbrains.kotlin.cli.jvm.K2JVMCompiler")
            val instance = cls.getDeclaredConstructor().newInstance()
            val exec = cls.getMethod("exec", PrintStream::class.java, Array<String>::class.java)
            val err = ByteArrayOutputStream()
            val args = arrayOf(
                src.absolutePath,
                "-d", outDir.absolutePath,
                "-no-stdlib",
                "-no-reflect",
                "-cp", stdlibJar.absolutePath
            )
            val code = exec.invoke(instance, PrintStream(err, true, "UTF-8"), args).toString()
            val classes = outDir.walkTopDown().filter { it.isFile && it.extension == "class" }.map { it.name }.toList()
            if (code == "OK" && classes.isNotEmpty()) {
                Result(true, "компиляция прошла: ${classes.size} файл(ов) .class", classes)
            } else {
                Result(false, "код $code. ${err.toString("UTF-8").take(2000)}", classes)
            }
        } catch (e: NoSuchMethodException) {
            Result(false, "версия компилятора не имеет exec(): ${e.message}", emptyList())
        } catch (e: Throwable) {
            Result(false, "ошибка запуска компилятора: ${e.javaClass.simpleName}: ${e.message}", emptyList())
        }
    }
}
