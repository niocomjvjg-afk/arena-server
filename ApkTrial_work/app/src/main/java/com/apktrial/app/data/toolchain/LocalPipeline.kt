package com.apktrial.app.data.toolchain

import com.apktrial.app.data.ApkZip
import com.apktrial.app.data.ZipItem
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.lang.reflect.InvocationTargetException
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.zip.ZipFile


class LocalPipeline(private val loader: (Tool) -> ClassLoader) {

    enum class Tool { SMALI, BAKSMALI, APKSIG, ECJ }

    class PipelineException(message: String) : Exception(message)

    private val dexRegex = Regex("""classes(\d*)\.dex""")
    private val smaliDirRegex = Regex("""smali(_classes\d+)?""")


    fun disassemble(originalDir: File, projectDir: File, apiLevel: Int, log: (String) -> Unit) {
        val dexFiles = originalDir.listFiles()
            ?.filter { it.isFile && dexRegex.matches(it.name) }
            ?.sortedBy { dexOrder(it.name) }
            ?: throw PipelineException("В APK не найдено classes.dex")
        for (dex in dexFiles) {
            val index = dexRegex.matchEntire(dex.name)!!.groupValues[1]
            val outDir = File(projectDir, if (index.isEmpty()) "smali" else "smali_classes$index")
            outDir.deleteRecursively()
            outDir.mkdirs()
            log("baksmali: ${dex.name} → ${outDir.name}")
            val cl = loader(Tool.BAKSMALI)
            val opcodesCls = cl.loadClass("com.android.tools.smali.dexlib2.Opcodes")
            val opcodes = call { opcodesCls.getMethod("forApi", Int::class.javaPrimitiveType).invoke(null, apiLevel) }
            val factory = cl.loadClass("com.android.tools.smali.dexlib2.DexFileFactory")
            val dexFile = call { factory.getMethod("loadDexFile", File::class.java, opcodesCls).invoke(null, dex, opcodes) }
            val optsCls = cl.loadClass("com.android.tools.smali.baksmali.BaksmaliOptions")
            val opts = call { optsCls.getConstructor().newInstance() }
            call { optsCls.getField("apiLevel").setInt(opts, apiLevel) }
            val dexIface = cl.loadClass("com.android.tools.smali.dexlib2.iface.DexFile")
            val baks = cl.loadClass("com.android.tools.smali.baksmali.Baksmali")
            val ok = call {
                baks.getMethod("disassembleDexFile", dexIface, File::class.java, Int::class.javaPrimitiveType, optsCls)
                    .invoke(null, dexFile, outDir, workerCount(), opts)
            } as Boolean
            if (!ok) throw PipelineException("baksmali не смог разобрать ${dex.name}")
        }
    }


    fun assemble(projectDir: File, apiLevel: Int, outDexDir: File, log: (String) -> Unit): List<File> {
        outDexDir.mkdirs()
        val dirs = projectDir.listFiles()
            ?.filter { it.isDirectory && smaliDirRegex.matches(it.name) }
            ?.sortedBy { smaliOrder(it.name) }
            ?: emptyList()
        if (dirs.isEmpty()) throw PipelineException("Нет папок smali для сборки")
        val result = mutableListOf<File>()
        for (dir in dirs) {
            val index = Regex("""smali_classes(\d+)""").matchEntire(dir.name)?.groupValues?.get(1).orEmpty()
            val outDex = File(outDexDir, if (index.isEmpty()) "classes.dex" else "classes$index.dex")
            val files = dir.walkTopDown().filter { it.isFile && it.extension == "smali" }.map { it.absolutePath }.toList()
            if (files.isEmpty()) throw PipelineException("В ${dir.name} нет .smali файлов")
            log("smali: ${dir.name} (${files.size} файлов) → ${outDex.name}")
            val cl = loader(Tool.SMALI)
            val optsCls = cl.loadClass("com.android.tools.smali.smali.SmaliOptions")
            val opts = call { optsCls.getConstructor().newInstance() }
            call { optsCls.getField("apiLevel").setInt(opts, apiLevel) }
            call { optsCls.getField("outputDexFile").set(opts, outDex.absolutePath) }
            call { optsCls.getField("jobs").setInt(opts, workerCount()) }
            val smali = cl.loadClass("com.android.tools.smali.smali.Smali")
            val ok = call {
                smali.getMethod("assemble", optsCls, java.util.List::class.java).invoke(null, opts, files)
            } as Boolean
            if (!ok || !outDex.exists()) throw PipelineException("smali не смог собрать ${dir.name}")
            result += outDex
        }
        return result
    }


    fun buildUnsignedApk(originalDir: File, newDex: List<File>, outApk: File) {
        val items = mutableListOf<ZipItem>()
        val originals = originalDir.walkTopDown()
            .filter { it.isFile && !(it.parentFile == originalDir && dexRegex.matches(it.name)) }
            .toList()
        for (file in originals) {
            val name = file.relativeTo(originalDir).invariantSeparatorsPath

            if (isOldSignature(name)) continue
            val stored = name == "resources.arsc" || name.endsWith(".so")
            items += ZipItem(name, file, stored = stored, align = if (name.endsWith(".so")) 16384 else 4)
        }
        for (dex in newDex) {
            items += ZipItem(dex.name, dex, stored = false)
        }
        ApkZip.write(items, outApk)
    }


    fun sign(unsigned: File, signed: File, key: PrivateKey, certs: List<X509Certificate>, alias: String, minSdk: Int) {
        val cl = loader(Tool.APKSIG)
        val cfgBuilderCls = cl.loadClass("com.android.apksig.ApkSigner\$SignerConfig\$Builder")
        val cfg = call {
            val b = cfgBuilderCls.getConstructor(String::class.java, PrivateKey::class.java, List::class.java)
                .newInstance(alias, key, certs)
            cfgBuilderCls.getMethod("build").invoke(b)
        }
        val builderCls = cl.loadClass("com.android.apksig.ApkSigner\$Builder")
        val builder = call { builderCls.getConstructor(List::class.java).newInstance(listOf(cfg)) }
        call { builderCls.getMethod("setInputApk", File::class.java).invoke(builder, unsigned) }
        call { builderCls.getMethod("setOutputApk", File::class.java).invoke(builder, signed) }
        call { builderCls.getMethod("setMinSdkVersion", Int::class.javaPrimitiveType).invoke(builder, minSdk) }
        call { builderCls.getMethod("setV1SigningEnabled", Boolean::class.javaPrimitiveType).invoke(builder, minSdk < 24) }
        call { builderCls.getMethod("setV2SigningEnabled", Boolean::class.javaPrimitiveType).invoke(builder, true) }
        val signer = call { builderCls.getMethod("build").invoke(builder) }
        call { cl.loadClass("com.android.apksig.ApkSigner").getMethod("sign").invoke(signer) }
    }


    fun compileJava(
        sources: List<File>,
        outDir: File,
        androidJar: File,
        log: (String) -> Unit,
        classpath: List<File> = emptyList(),
        javaRelease: String = "17",
        systemHome: File? = null,
        processorPath: List<File> = emptyList(),
        generatedSourcesDir: File? = null,
        generateOnly: Boolean = false,
        processorNames: List<String> = emptyList(),
        processorLoader: ClassLoader? = null
    ) {
        if (sources.isEmpty()) throw PipelineException("Нет файлов .java для компиляции")
        if (!androidJar.isFile) throw PipelineException("Не найден android.jar: ${androidJar.path}")
        outDir.mkdirs()
        val usableSystemHome = systemHome?.takeIf {
            File(it, "lib/modules").isFile && File(it, "lib/jrt-fs.jar").isFile && File(it, "release").isFile
        }
        log("ecj 3.39: ${sources.size} файлов, Java $javaRelease, classpath ${classpath.size} записей" +
            if (usableSystemHome != null) ", system modules: ${usableSystemHome.path}" else ", system modules: runtime JVM")
        val cl = processorLoader ?: loader(Tool.ECJ)
        val mainCls = cl.loadClass("org.eclipse.jdt.internal.compiler.batch.Main")

        fun invoke(args: Array<String>): Pair<Boolean, String> {
            val output = StringWriter()
            val writer = PrintWriter(output)
            val compiler = call {
                mainCls.getConstructor(PrintWriter::class.java, PrintWriter::class.java, Boolean::class.javaPrimitiveType)
                    .newInstance(writer, writer, false)
            }
            val ok = call { mainCls.getMethod("compile", Array<String>::class.java).invoke(compiler, args) } as Boolean
            writer.flush()
            return ok to output.toString()
        }


        val stripped = strippedAndroidJar(androidJar, outDir.absoluteFile.parentFile)
        val modernClasspath = ArrayList<File>()
        modernClasspath += stripped
        modernClasspath += classpath
        val procArgs = ArrayList<String>()
        if (processorPath.isNotEmpty() || processorNames.isNotEmpty()) {
            if (processorNames.isNotEmpty()) {
                procArgs += listOf("-processor", processorNames.joinToString(","))
            } else {
                procArgs += listOf("-processorpath", processorPath.joinToString(File.pathSeparator) { it.absolutePath })
            }
            generatedSourcesDir?.let {
                it.mkdirs()
                procArgs += listOf("-s", it.absolutePath)
            }
            if (generateOnly) procArgs += "-proc:only"
        } else {
            procArgs += "-proc:none"
        }
        val modernArgs = ArrayList<String>()
        modernArgs += listOf("-source", javaRelease, "-target", "1.8", "-nowarn")
        modernArgs += procArgs
        if (usableSystemHome != null) {
            modernArgs += listOf("--system", usableSystemHome.absolutePath)
        }
        modernArgs += listOf(
            "-classpath", modernClasspath.joinToString(File.pathSeparator) { it.absolutePath },
            "-d", outDir.absolutePath
        )
        modernArgs += sources.map { it.absolutePath }
        var (ok, output) = invoke(modernArgs.toTypedArray())
        if (!ok) {
            val systemProblem = output.contains("invalid location for system libraries") ||
                output.contains("jrt-fs") || output.contains("system modules") ||
                output.contains("java.lang.module") || output.contains("Failed to walk modules") ||
                output.contains("FileSystemProvider") || output.contains("NoSuchFileException") ||
                output.contains("UnsupportedOperationException") && output.contains("jrt")
            if (systemProblem) {
                log("ECJ: system modules Java $javaRelease недоступны на этой Runtime (нужен Android 8+ / API 26+); повтор с Java 8 bootclasspath")
                outDir.listFiles()?.forEach { it.deleteRecursively() }
                val legacyArgs = ArrayList<String>()
                legacyArgs += listOf(
                    "-1.8", "-nowarn",
                    "-bootclasspath", androidJar.absolutePath,
                    "-d", outDir.absolutePath
                )
                legacyArgs += procArgs
                if (classpath.isNotEmpty()) {
                    legacyArgs += "-classpath"
                    legacyArgs += classpath.joinToString(File.pathSeparator) { it.absolutePath }
                }
                legacyArgs += sources.map { it.absolutePath }
                val retry = invoke(legacyArgs.toTypedArray())
                if (!retry.first) {
                    throw PipelineException(
                        "Ошибка компиляции Java (Java 8 fallback; современные конструкции требуют JDK system modules):\n" +
                            retry.second.take(4000)
                    )
                }
                log("ECJ: компиляция Java 8 завершена (fallback)")
                return
            }
            throw PipelineException("Ошибка компиляции Java:\n${output.take(4000)}")
        }
    }


    private fun strippedAndroidJar(androidJar: File, cacheDir: File?): File {
        val target = File(cacheDir ?: androidJar.parentFile, "android-${androidJar.nameWithoutExtension.removePrefix("android-")}-stripped-v2.jar")
        if (target.isFile && target.length() > 0L) return target
        val temp = File(target.parentFile, ".${target.name}.${System.nanoTime()}.part")
        try {
            java.util.zip.ZipFile(androidJar).use { input ->
                java.util.zip.ZipOutputStream(temp.outputStream().buffered(64 * 1024)).use { output ->
                    val entries = input.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        val name = entry.name
                        if (entry.isDirectory || name.startsWith("java/") ||
                            name.startsWith("javax/crypto/") || name.startsWith("javax/net/") ||
                            name.startsWith("javax/security/") ||
                            name == "module-info.class" || name.endsWith("/module-info.class")) continue
                        output.putNextEntry(java.util.zip.ZipEntry(name))
                        input.getInputStream(entry).use { it.copyTo(output) }
                        output.closeEntry()
                    }
                }
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) temp.copyTo(target, overwrite = true)
            temp.delete()
            return target
        } catch (error: Throwable) {
            temp.delete()
            throw PipelineException("Не удалось подготовить stripped android.jar: ${error.message}")
        }
    }


    fun verifyApk(apk: File, minSdk: Int): List<String> {
        val cl = loader(Tool.APKSIG)
        return call {
            val builderCls = cl.loadClass("com.android.apksig.ApkVerifier\$Builder")
            val builder = builderCls.getConstructor(File::class.java).newInstance(apk)
            try {
                builderCls.getMethod("setMinCheckedPlatformVersion", Int::class.javaPrimitiveType)
                    .invoke(builder, minSdk)
            } catch (_: NoSuchMethodException) {

            }
            val verifier = builderCls.getMethod("build").invoke(builder)
            val result = cl.loadClass("com.android.apksig.ApkVerifier").getMethod("verify").invoke(verifier)
            val resultCls = result!!.javaClass
            val verified = resultCls.getMethod("isVerified").invoke(result) as Boolean
            val errors = resultCls.getMethod("getErrors").invoke(result) as List<*>
            val messages = errors.map { it.toString() }.toMutableList()
            if (!verified && messages.isEmpty()) messages += "ApkVerifier: подпись не подтверждена"
            messages
        }
    }

    private fun dexOrder(name: String): Int =
        dexRegex.matchEntire(name)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    private fun smaliOrder(name: String): Int =
        Regex("""smali_classes(\d+)""").matchEntire(name)?.groupValues?.get(1)?.toIntOrNull() ?: 0


    private fun workerCount(): Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)

    private inline fun <T> call(block: () -> T): T {
        try {
            return block()
        } catch (e: InvocationTargetException) {
            throw PipelineException(e.targetException?.message ?: e.targetException.toString())
        } catch (e: ReflectiveOperationException) {
            throw PipelineException("Инструмент не найден или версия не совпадает: ${e.message}")
        }
    }

    private fun isOldSignature(name: String): Boolean {
        if (!name.startsWith("META-INF/")) return false
        val upper = name.uppercase()
        return upper == "META-INF/MANIFEST.MF" || upper.endsWith(".SF") || upper.endsWith(".RSA") ||
            upper.endsWith(".DSA") || upper.endsWith(".EC")
    }


    fun listEntries(apk: File): List<String> = ZipFile(apk).use { z ->
        java.util.Collections.list(z.entries()).map { it.name }
    }
}
