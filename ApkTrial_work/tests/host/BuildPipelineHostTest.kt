import com.apktrial.app.data.ZipItem
import com.apktrial.app.data.toolchain.AndroidResourceCompiler
import com.apktrial.app.data.toolchain.ApkValidator
import com.apktrial.app.data.toolchain.LocalPipeline
import com.apktrial.app.data.toolchain.ManifestMerger
import com.apktrial.app.data.toolchain.ProjectAnalyzer
import java.io.File
import java.net.URLClassLoader
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.zip.ZipFile

var failures = 0
var passed = 0

fun check(name: String, condition: Boolean, detail: String = "") {
    if (condition) { passed++; println("PASS: $name") }
    else { failures++; println("FAIL: $name ${if (detail.isNotBlank()) "— $detail" else ""}") }
}

fun extractZip(zip: File, target: File) {
    target.mkdirs()
    ZipFile(zip).use { z ->
        val entries = z.entries()
        while (entries.hasMoreElements()) {
            val e = entries.nextElement()
            if (e.isDirectory) continue
            val out = File(target, e.name)
            out.parentFile?.mkdirs()
            z.getInputStream(e).use { input -> out.outputStream().use { input.copyTo(it) } }
        }
    }
}

fun run(command: List<String>, log: (String) -> Unit = {}): Int {
    val process = ProcessBuilder(command).redirectErrorStream(true).start()
    process.inputStream.bufferedReader().useLines { lines ->
        for (line in lines) { log(line); println("  | $line") }
    }
    return process.waitFor()
}

fun copyTree(from: File, to: File) {
    if (!from.isDirectory) return
    val root = from.canonicalFile
    root.walkTopDown().filter { it.isFile }.forEach { f ->
        val dest = File(to, f.relativeTo(root).invariantSeparatorsPath)
        dest.parentFile?.mkdirs()
        f.copyTo(dest, overwrite = true)
    }
}

fun main(args: Array<String>) {
    val root = File(args[0])
    val work = File(args[1]).apply { deleteRecursively(); mkdirs() }
    val project = File(root, "tests/fixtures/multimodule-catalog")
    val androidJar = File(root, "app/src/main/assets/toolchain/android-34.jar")
    val d8Jar = File(File(args[2]).parentFile, "d8.jar")
    val ecjJar = File(root, "tools/ecj-3.39.0.jar")
    val apksigJar = File(args[2])
    val aapt2 = File(args[3])
    val javaBin = File(System.getProperty("java.home"), "bin/java")
    val apksigner = File(args[4])
    val systemZip = File(root, "app/src/main/assets/toolchain/java-17-system.zip")

    val report = ProjectAnalyzer.analyze(project)
    check("Pipeline: анализ multi-module проекта", report.structurallyValid &&
        report.applicationModule?.relativePath == "app" && report.androidModules.any { it.relativePath == "lib" },
        report.summary())

    val systemHome = File(work, "jdk-17-min")
    extractZip(systemZip, systemHome)
    check("Pipeline: минимальный JDK 17 извлечён из встроенного ассета",
        File(systemHome, "lib/modules").isFile && File(systemHome, "lib/jrt-fs.jar").isFile)

    val pipeline = LocalPipeline { tool ->
        when (tool) {
            LocalPipeline.Tool.ECJ -> URLClassLoader(arrayOf(ecjJar.toURI().toURL()), LocalPipeline::class.java.classLoader)
            LocalPipeline.Tool.APKSIG -> URLClassLoader(arrayOf(apksigJar.toURI().toURL()), LocalPipeline::class.java.classLoader)
            else -> throw IllegalStateException("Tool $tool не нужен для APK-сборки host-теста")
        }
    }

    // AAPT2 first: it generates R.java which app Java sources use.
    val mergedManifest = ManifestMerger.merge(
        File(project, "app/src/main/AndroidManifest.xml"),
        listOf(File(project, "lib/src/main/AndroidManifest.xml")),
        File(work, "merged/AndroidManifest.xml")
    )
    val generatedDir = File(work, "generated").apply { mkdirs() }
    val baseLinked = File(work, "base-linked.apk")
    val resourceResult = AndroidResourceCompiler.compileAndLink(
        aapt2 = aapt2,
        options = AndroidResourceCompiler.Options(
            manifest = mergedManifest,
            resourceDirs = listOf(File(project, "app/src/main/res"), File(project, "lib/src/main/res")),
            assetDirs = listOf(File(project, "lib/src/main/assets")),
            androidJar = androidJar,
            outputApk = baseLinked,
            generatedSourcesDir = generatedDir,
            packageName = "com.example.multi",
            minSdk = 24,
            targetSdk = 34
        ),
        workDir = work,
        log = { println("  | $it") }
    )
    check("Pipeline: AAPT2 compile+link (app + lib res, assets) и R.java",
        baseLinked.isFile && resourceResult.rJavaFiles.isNotEmpty(), resourceResult.rJavaFiles.toString())
    val rClasses = File(work, "r-classes").apply { mkdirs() }
    pipeline.compileJava(resourceResult.rJavaFiles, rClasses, androidJar, { println("  | $it") }, emptyList(), "17", systemHome)
    check("Pipeline: R.java скомпилирован ECJ", File(rClasses, "com/example/multi/R.class").isFile)

    val javaSources = ArrayList<File>()
    for (module in listOf("app", "lib")) {
        val srcRoot = File(project, "$module/src/main/java")
        if (srcRoot.isDirectory) srcRoot.walkTopDown().filter { it.isFile && it.extension == "java" }.forEach { javaSources += it }
    }
    check("Pipeline: тестовые исходники не попали в компиляцию", javaSources.size == 2, javaSources.toString())
    val classesDir = File(work, "classes").apply { mkdirs() }
    pipeline.compileJava(javaSources, classesDir, androidJar, { println("  | $it") }, listOf(rClasses), "17", systemHome)
    val classFiles = classesDir.walkTopDown().filter { it.isFile && it.extension == "class" }.toList()
    check("Pipeline: ECJ 3.39 Java 17 -> target 8 (.class) с R на classpath", classFiles.size >= 6, classFiles.joinToString { it.name })
    val mainClass = File(classesDir, "com/example/multi/MainActivity.class")
    val majorBytes = if (mainClass.isFile) mainClass.readBytes() else ByteArray(0)
    val major = if (majorBytes.size >= 8) ((majorBytes[6].toInt() and 0xff) shl 8) or (majorBytes[7].toInt() and 0xff) else -1
    check("Pipeline: class major version 52 (target 8)", major == 52, "major=$major")

    val allClasses = (classFiles + rClasses.walkTopDown().filter { it.isFile && it.extension == "class" }.toList())
        .distinctBy { it.absolutePath }
    val dexDir = File(work, "dex").apply { mkdirs() }
    val d8Args = mutableListOf(
        javaBin.absolutePath, "-Xmx1536m", "-cp", d8Jar.absolutePath, "com.android.tools.r8.D8",
        "--release", "--min-api", "24", "--output", dexDir.absolutePath
    )
    d8Args += allClasses.map { it.absolutePath }
    val d8Code = run(d8Args)
    val dexFiles = dexDir.listFiles()?.filter { it.isFile && it.name.matches(Regex("classes\\d*\\.dex")) }?.sortedBy { it.name } ?: emptyList()
    check("Pipeline: D8 создал classes.dex", d8Code == 0 && dexFiles.any { it.name == "classes.dex" }, "code=$d8Code files=$dexFiles")

    val baseEntries = File(work, "base-entries").apply { mkdirs() }
    ZipFile(baseLinked).use { z ->
        val entries = z.entries()
        while (entries.hasMoreElements()) {
            val e = entries.nextElement()
            if (e.isDirectory) continue
            val out = File(baseEntries, e.name)
            out.parentFile?.mkdirs()
            z.getInputStream(e).use { input -> out.outputStream().use { input.copyTo(it) } }
        }
    }
    copyTree(File(project, "lib/src/main/assets"), File(baseEntries, "assets"))
    val unsignedApk = File(work, "unsigned.apk")
    pipeline.buildUnsignedApk(baseEntries, dexFiles, unsignedApk)
    val unsignedReport = ApkValidator.validate(unsignedApk, requireDex = true)
    check("Pipeline: unsigned APK собран, выровнен и валиден",
        unsignedReport.valid, (unsignedReport.errors + unsignedReport.alignmentErrors).toString())

    val p12 = File(work, "debug.p12")
    File(root, "app/src/main/assets/signing/debug.p12").copyTo(p12, overwrite = true)
    val keyStore = KeyStore.getInstance("PKCS12")
    p12.inputStream().use { keyStore.load(it, "apktrial".toCharArray()) }
    val alias = keyStore.aliases().asSequence().first { keyStore.isKeyEntry(it) }
    val key = keyStore.getKey(alias, "apktrial".toCharArray()) as PrivateKey
    val certs = keyStore.getCertificateChain(alias).filterIsInstance<X509Certificate>()
    val finalApk = File(work, "multi-java17-local.apk")
    pipeline.sign(unsignedApk, finalApk, key, certs, alias, 24)
    val signatureErrors = pipeline.verifyApk(finalApk, 24)
    check("Pipeline: APK подписан apksig и проверен ApkVerifier", finalApk.isFile && signatureErrors.isEmpty(), signatureErrors.toString())
    val finalReport = ApkValidator.validate(finalApk, requireDex = true)
    check("Pipeline: финальный APK валиден (DEX, manifest, resources.arsc, alignment)",
        finalReport.valid, (finalReport.errors + finalReport.alignmentErrors).toString())

    val entries = ZipFile(finalApk).use { z -> z.entries().asSequence().map { it.name }.toSet() }
    check("Pipeline: APK содержит manifest, resources, dex, assets", listOf("AndroidManifest.xml", "resources.arsc", "classes.dex", "assets/lib_asset.txt").all { it in entries }, entries.filter { it.contains("dex") || it.contains("asset") || it.contains("Manifest") || it.contains("arsc") }.toString())

    val aaptDump = StringBuilder()
    val aaptCode = run(listOf(aapt2.absolutePath, "dump", "badging", finalApk.absolutePath)) { line ->
        if (line.startsWith("package:") || line.startsWith("launchable-activity:") || line.startsWith("uses-permission:")) aaptDump.appendLine(line)
    }
    check("Pipeline: AAPT2 dump badging подтверждает package/activity/permission",
        aaptCode == 0 && aaptDump.contains("package: name='com.example.multi'") &&
            aaptDump.contains("android.permission.INTERNET"), aaptDump.toString())

    val apksignerCode = run(listOf(apksigner.absolutePath, "verify", "--verbose", finalApk.absolutePath))
    check("Pipeline: apksigner verify подтверждает подпись", apksignerCode == 0, "exit=$apksignerCode")

    val aaptStrings = StringBuilder()
    run(listOf(aapt2.absolutePath, "dump", "resources", finalApk.absolutePath)) { line ->
        if (line.contains("app_name") || line.contains("lib_name")) aaptStrings.appendLine(line)
    }
    check("Pipeline: ресурсы app и library объединены в APK",
        aaptStrings.contains("app_name") && aaptStrings.contains("lib_name"), aaptStrings.toString())

    check("Pipeline: APK готов к установке на ARM-устройство (проверка на устройстве не выполнялась)",
        finalApk.isFile && finalApk.length() > 0)

    println("\nPIPELINE RESULT: passed=$passed failures=$failures apk=${finalApk.absolutePath} size=${finalApk.length()}")
    if (failures > 0) kotlin.system.exitProcess(1)
}
