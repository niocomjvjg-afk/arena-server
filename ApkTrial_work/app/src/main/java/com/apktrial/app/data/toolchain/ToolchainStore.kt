package com.apktrial.app.data.toolchain

import android.content.Context
import dalvik.system.DexClassLoader
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest


object ToolchainStore {
    const val VERSION = 6
    const val ANDROID_JAR = "android-34.jar"
    const val D8_JAR = "d8.jar"
    const val JAVA17_SYSTEM = "java-17-system.zip"
    const val JAVA17_HOME = "jdk-17-min"
    private const val ASSET_MANIFEST = "toolchain/TOOLCHAIN_MANIFEST.json"
    private const val INSTALLED_MANIFEST = "TOOLCHAIN_MANIFEST.json"
    private const val HASH_MARKER = "manifest.sha256"

    private data class Artifact(val file: String, val size: Long, val sha256: String)

    private val dexAssets = mapOf(
        LocalPipeline.Tool.SMALI to "smali.dex",
        LocalPipeline.Tool.BAKSMALI to "baksmali.dex",
        LocalPipeline.Tool.APKSIG to "apksig.dex",
        LocalPipeline.Tool.ECJ to "ecj.dex",
    )

    private val loaders = mutableMapOf<LocalPipeline.Tool, ClassLoader>()
    private var d8Cache: ClassLoader? = null
    private val installLock = Any()

    fun dir(ctx: Context): File = File(ctx.filesDir, "toolchain").apply { mkdirs() }

    private fun expectedFiles(): Set<String> =
        (dexAssets.values + ANDROID_JAR + D8_JAR + JAVA17_SYSTEM).toSet()

    private fun readEmbeddedManifest(ctx: Context): Pair<ByteArray, List<Artifact>> {
        val bytes = ctx.assets.open(ASSET_MANIFEST).use { it.readBytes() }
        val json = JSONObject(String(bytes, Charsets.UTF_8))
        require(json.getInt("version") == VERSION) { "Версия манифеста toolchain не совпадает с $VERSION" }
        val array = json.getJSONArray("files")
        val artifacts = ArrayList<Artifact>(array.length())
        for (index in 0 until array.length()) {
            val item = array.getJSONObject(index)
            val name = item.getString("file")
            require(name.isNotBlank() && File(name).name == name && !name.contains(92.toChar())) {
                "Недопустимое имя файла toolchain: $name"
            }
            val size = item.getLong("size")
            val hash = item.getString("sha256")
            require(size > 0L && hash.matches(Regex("[0-9a-fA-F]{64}"))) {
                "Некорректные метаданные toolchain: $name"
            }
            artifacts += Artifact(name, size, hash)
        }
        require(artifacts.map { it.file }.toSet() == expectedFiles() &&
            artifacts.size == expectedFiles().size) {
            "Манифест toolchain не совпадает с обязательным набором инструментов"
        }
        return bytes to artifacts
    }

    fun isInstalled(ctx: Context): Boolean = synchronized(installLock) {
        val target = dir(ctx)
        try {
            val (manifestBytes, artifacts) = readEmbeddedManifest(ctx)
            val version = File(target, "version.txt")
            val marker = File(target, HASH_MARKER)
            if (!version.isFile || version.readText(Charsets.UTF_8).trim() != VERSION.toString()) return@synchronized false
            val manifestHash = sha256(manifestBytes)
            if (!marker.isFile || marker.readText(Charsets.UTF_8).trim() != manifestHash) return@synchronized false
            artifacts.all { artifact ->
                val file = File(target, artifact.file)
                file.isFile && file.length() == artifact.size &&
                    sha256(file).equals(artifact.sha256, ignoreCase = true)
            }
        } catch (_: Exception) {
            false
        }
    }


    fun install(ctx: Context) = synchronized(installLock) {
        val (manifestBytes, artifacts) = readEmbeddedManifest(ctx)
        val manifestHash = sha256(manifestBytes)
        val base = ctx.filesDir
        val target = File(base, "toolchain")
        val staging = File.createTempFile("toolchain-stage-", "", base).apply {
            delete()
            mkdirs()
        }
        val backup = File(base, "toolchain-backup-${System.currentTimeMillis()}")
        try {
            for (artifact in artifacts) {
                val temp = File(staging, "${artifact.file}.part")
                val digest = MessageDigest.getInstance("SHA-256")
                var copied = 0L
                ctx.assets.open("toolchain/${artifact.file}").use { input ->
                    temp.outputStream().buffered(64 * 1024).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            digest.update(buffer, 0, count)
                            copied += count
                        }
                    }
                }
                val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
                require(copied == artifact.size) {
                    "Размер ${artifact.file}: $copied, ожидалось ${artifact.size}"
                }
                require(actualHash.equals(artifact.sha256, ignoreCase = true)) {
                    "SHA-256 не совпал: ${artifact.file}"
                }
                val destination = File(staging, artifact.file)
                if (!temp.renameTo(destination)) throw IllegalStateException("Не удалось подготовить ${artifact.file}")
                destination.setReadOnly()
            }
            extractJavaSystem(File(staging, JAVA17_SYSTEM), File(staging, JAVA17_HOME))
            File(staging, INSTALLED_MANIFEST).writeBytes(manifestBytes)
            File(staging, HASH_MARKER).writeText(manifestHash, Charsets.UTF_8)
            File(staging, "version.txt").writeText(VERSION.toString())

            if (target.exists() && !target.renameTo(backup)) {
                throw IllegalStateException("Не удалось обновить старый toolchain")
            }
            if (!staging.renameTo(target)) {
                if (backup.exists()) backup.renameTo(target)
                throw IllegalStateException("Не удалось установить toolchain")
            }
            backup.deleteRecursively()
            synchronized(loaders) {
                loaders.clear()
                d8Cache = null
            }
        } catch (error: Throwable) {
            staging.deleteRecursively()
            if (!target.exists() && backup.exists()) backup.renameTo(target)
            throw error
        }
    }

    fun ensureInstalled(ctx: Context) = synchronized(installLock) {
        if (!isInstalled(ctx)) install(ctx)
        check(isInstalled(ctx)) { "Локальный toolchain повреждён после установки" }
    }


    fun javaSystemHome(ctx: Context): File? = synchronized(installLock) {
        val target = File(dir(ctx), JAVA17_HOME)
        if (isJavaSystemHome(target)) return target
        val archive = File(dir(ctx), JAVA17_SYSTEM)
        if (!archive.isFile) return null
        return try {
            extractJavaSystem(archive, target)
            target.takeIf { isJavaSystemHome(it) }
        } catch (_: Throwable) {
            null
        }
    }

    private fun isJavaSystemHome(dir: File): Boolean =
        File(dir, "lib/modules").isFile && File(dir, "lib/jrt-fs.jar").isFile && File(dir, "release").isFile

    private fun extractJavaSystem(archive: File, target: File) {
        val parent = target.absoluteFile.parentFile
            ?: throw IllegalStateException("Недоступна папка для JDK 17")
        parent.mkdirs()
        val temp = File(parent, ".${target.name}.${System.nanoTime()}.part").apply { deleteRecursively(); mkdirs() }
        try {
            val allowed = setOf("lib/modules", "lib/jrt-fs.jar", "release")
            java.util.zip.ZipInputStream(archive.inputStream().buffered(64 * 1024)).use { input ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    val name = entry.name.replace('\\', '/').trimStart('/')
                    if (entry.isDirectory || name !in allowed) { input.closeEntry(); continue }
                    val destination = File(temp, name)
                    destination.parentFile?.mkdirs()
                    destination.outputStream().buffered(64 * 1024).use { output ->
                        input.copyTo(output, 64 * 1024)
                    }
                    input.closeEntry()
                }
            }
            check(isJavaSystemHome(temp)) { "В java-17-system.zip нет lib/modules, lib/jrt-fs.jar или release" }
            if (target.exists()) target.deleteRecursively()
            if (!temp.renameTo(target)) {
                temp.copyRecursively(target, overwrite = true)
                temp.deleteRecursively()
            }
        } catch (error: Throwable) {
            temp.deleteRecursively()
            throw error
        }
    }

    fun loader(ctx: Context, tool: LocalPipeline.Tool): ClassLoader = synchronized(loaders) {
        loaders.getOrPut(tool) {
            val dex = File(dir(ctx), dexAssets.getValue(tool))
            require(dex.isFile && dex.length() > 0L) { "Инструмент не установлен: ${dex.name}" }
            val optimized = File(ctx.codeCacheDir, "toolchain-opt-v$VERSION").apply { mkdirs() }
            DexClassLoader(dex.absolutePath, optimized.absolutePath, null, ctx.classLoader)
        }
    }


    fun d8Loader(ctx: Context): ClassLoader = synchronized(loaders) {
        val file = File(dir(ctx), D8_JAR)
        require(file.isFile && file.length() > 0L) { "D8 не установлен: ${file.name}" }
        d8Cache ?: run {
            val optimized = File(ctx.codeCacheDir, "toolchain-opt-d8-v$VERSION").apply { mkdirs() }
            DexClassLoader(file.absolutePath, optimized.absolutePath, null, ctx.classLoader).also { d8Cache = it }
        }
    }

    fun pipeline(ctx: Context): LocalPipeline = LocalPipeline { loader(ctx, it) }

    fun ecjLoaderWithProcessors(ctx: Context, processorJars: List<File>, workDir: File): ClassLoader {
        val dexPaths = ArrayList<String>()
        dexPaths += File(dir(ctx), dexAssets.getValue(LocalPipeline.Tool.ECJ)).absolutePath
        val outRoot = File(workDir, "processor-dex").apply { mkdirs() }
        for ((index, jar) in processorJars.withIndex()) {
            val out = File(outRoot, "processor-$index").apply { mkdirs() }
            com.apktrial.app.data.LocalBuildEngine.runD8(ctx, listOf(jar), out, 24)
            val dexFiles = out.listFiles()?.filter {
                it.isFile && Regex("""classes\d*\.dex""").matches(it.name)
            }?.sortedBy { it.name }.orEmpty()
            if (dexFiles.isEmpty()) throw IllegalStateException("D8 не преобразовал processor ${jar.name} в DEX")
            dexFiles.forEach { dexPaths += it.absolutePath }
        }
        val optimized = File(ctx.codeCacheDir, "toolchain-opt-ecj-processors").apply { mkdirs() }
        return DexClassLoader(dexPaths.joinToString(File.pathSeparator), optimized.absolutePath, null, ctx.classLoader)
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }
}
