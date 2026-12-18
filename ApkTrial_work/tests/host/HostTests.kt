import com.apktrial.app.data.toolchain.ApkValidator
import com.apktrial.app.data.toolchain.NativeBuildSupport
import com.apktrial.app.data.toolchain.OfflineMavenResolver
import com.apktrial.app.data.toolchain.ProjectAnalyzer
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

var failures = 0
var passed = 0

fun check(name: String, condition: Boolean, detail: String = "") {
    if (condition) {
        passed++
        println("PASS: $name")
    } else {
        failures++
        println("FAIL: $name ${if (detail.isNotBlank()) "— $detail" else ""}")
    }
}

fun expectFailure(name: String, block: () -> Unit) {
    try {
        block()
        failures++
        println("FAIL: $name — ошибка не возникла")
    } catch (error: Exception) {
        passed++
        println("PASS: $name — ${error.message?.take(100)}")
    }
}

fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

fun writeBytes(file: File, bytes: ByteArray) {
    file.parentFile?.mkdirs()
    file.writeBytes(bytes)
}

fun writeText(file: File, text: String) = writeBytes(file, text.toByteArray(Charsets.UTF_8))

fun jarWithClass(file: File, className: String, extra: Map<String, ByteArray> = emptyMap()) {
    file.parentFile?.mkdirs()
    ZipOutputStream(file.outputStream()).use { zip ->
        zip.putNextEntry(ZipEntry("${className.replace('.', '/')}.class"))
        val bytes = ByteArrayOutputStream().apply { write(byteArrayOf(0xca.toByte(), 0xfe.toByte(), 0xba.toByte(), 0xbe.toByte())) }.toByteArray()
        zip.write(bytes)
        zip.closeEntry()
        for ((name, data) in extra) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(data)
            zip.closeEntry()
        }
    }
}

fun aarWith(file: File, className: String, res: Boolean = true, assets: Boolean = true, jni: Boolean = true) {
    file.parentFile?.mkdirs()
    ZipOutputStream(file.outputStream()).use { zip ->
        fun put(name: String, data: ByteArray) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(data)
            zip.closeEntry()
        }
        val classes = ByteArrayOutputStream()
        ZipOutputStream(classes).use { inner ->
            inner.putNextEntry(ZipEntry("${className.replace('.', '/')}.class"))
            inner.write(byteArrayOf(0xca.toByte(), 0xfe.toByte(), 0xba.toByte(), 0xbe.toByte()))
            inner.closeEntry()
        }
        put("classes.jar", classes.toByteArray())
        if (res) put("res/values/values.xml", "<resources/>".toByteArray())
        if (assets) put("assets/aar.txt", "aar".toByteArray())
        if (jni) put("jni/arm64-v8a/libdemo.so", byteArrayOf(0x7f, 0x45, 0x4c, 0x46))
        put("AndroidManifest.xml", "<manifest package=\"com.aar\"/>".toByteArray())
        put("R.txt", "int string demo 0x0".toByteArray())
    }
}


fun buildTestApk(file: File, dexMagic: ByteArray = "dex\n035\u0000".toByteArray(Charsets.ISO_8859_1), broken: Boolean = false) {
    file.parentFile?.mkdirs()
    val records = mutableListOf<Pair<String, ByteArray>>()
    records += "AndroidManifest.xml" to byteArrayOf(1, 2, 3, 4)
    records += "resources.arsc" to byteArrayOf(2, 0, 12, 0)
    records += "classes.dex" to (dexMagic + ByteArray(120))
    fun p16(target: ByteArrayOutputStream, value: Int) { target.write(value and 0xff); target.write((value shr 8) and 0xff) }
    fun p32(target: ByteArrayOutputStream, value: Long) { for (i in 0 until 4) target.write(((value shr (8 * i)) and 0xff).toInt()) }
    val result = ByteArrayOutputStream()
    val cd = ByteArrayOutputStream()
    for ((name, data) in records) {
        val offset = result.size().toLong()
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        val crc = CRC32().apply { update(data) }.value
        val needsAlign = name == "resources.arsc" && !broken
        val extraLen = if (needsAlign) {
            val base = offset + 30L + nameBytes.size
            val padding = ((4 - ((base + 4L) % 4L)) % 4L).toInt()
            4 + padding
        } else 0
        p32(result, 0x04034b50); p16(result, 20); p16(result, 0); p16(result, 0); p16(result, 0); p16(result, 0)
        p32(result, crc); p32(result, data.size.toLong()); p32(result, data.size.toLong())
        p16(result, nameBytes.size); p16(result, extraLen)
        result.write(nameBytes)
        if (extraLen > 0) {
            p16(result, 0xD935); p16(result, extraLen - 4); result.write(ByteArray(extraLen - 4))
        }
        result.write(data)
        p32(cd, 0x02014b50); p16(cd, 20); p16(cd, 20); p16(cd, 0); p16(cd, 0); p16(cd, 0); p16(cd, 0)
        p32(cd, crc); p32(cd, data.size.toLong()); p32(cd, data.size.toLong())
        p16(cd, nameBytes.size); p16(cd, extraLen); p16(cd, 0); p16(cd, 0); p16(cd, 0); p32(cd, 0); p32(cd, offset)
        cd.write(nameBytes)
        if (extraLen > 0) {
            p16(cd, 0xD935); p16(cd, extraLen - 4); cd.write(ByteArray(extraLen - 4))
        }
    }
    val cdOffset = result.size().toLong()
    val cdBytes = cd.toByteArray()
    result.write(cdBytes)
    p32(result, 0x06054b50); p16(result, 0); p16(result, 0); p16(result, records.size); p16(result, records.size)
    p32(result, cdBytes.size.toLong()); p32(result, cdOffset); p16(result, 0)
    file.writeBytes(result.toByteArray())
}

fun main(args: Array<String>) {
    val work = File(args.getOrNull(0) ?: "/tmp/apktrial-host-tests").apply {
        deleteRecursively()
        mkdirs()
    }
    val projectRoot = File(args.getOrNull(1) ?: ".")


    val fixture = File(projectRoot, "tests/fixtures/java-only-project")
    val report = ProjectAnalyzer.analyze(fixture)
    check("ProjectAnalyzer: Java-only распознан", report.structurallyValid && report.language == ProjectAnalyzer.Language.JAVA && report.javaFiles == 1, report.summary())
    check("ProjectAnalyzer: Java subset поддержан", report.hasJavaOnlyCompileSubset, report.summary())


    val ktProject = File(work, "kt-project").apply { mkdirs() }
    writeText(File(ktProject, "gradlew"), "#!/bin/sh")
    writeText(File(ktProject, "settings.gradle"), "include ':app'\n")
    writeText(File(ktProject, "build.gradle"), "plugins { id 'com.android.application' version '8.2.0' apply false }\n")
    writeText(File(ktProject, "app/build.gradle"), "android { compileSdk 34 defaultConfig { minSdk 24 } }\n")
    writeText(File(ktProject, "app/src/main/java/A.kt"), "class A\n")
    val ktReport = ProjectAnalyzer.analyze(ktProject)
    check("ProjectAnalyzer: Kotlin распознан", ktReport.language == ProjectAnalyzer.Language.KOTLIN && !ktReport.hasJavaOnlyCompileSubset)


    val repo = File(work, "repo")
    fun pom(path: String, group: String, artifact: String, version: String, packaging: String = "jar",
            deps: String = "", depMgmt: String = "", parent: String = "", props: String = "") {
        writeText(File(repo, path), """<?xml version="1.0"?>
<project>
  <groupId>$group</groupId><artifactId>$artifact</artifactId><version>$version</version>
  <packaging>$packaging</packaging>
  $parent
  <properties>$props</properties>
  <dependencyManagement><dependencies>$depMgmt</dependencies></dependencyManagement>
  <dependencies>$deps</dependencies>
</project>""")
    }
    pom("com/test/bom/2.0/bom-2.0.pom", "com.test", "bom", "2.0", "pom",
        depMgmt = "<dependency><groupId>com.test</groupId><artifactId>lib</artifactId><version>2.0</version></dependency>")
    pom("com/test/lib/2.0/lib-2.0.pom", "com.test", "lib", "2.0", "aar",
        deps = "<dependency><groupId>com.test</groupId><artifactId>trans</artifactId><version>3.0</version></dependency>" +
            "<dependency><groupId>com.test</groupId><artifactId>excluded</artifactId><version>1.0</version></dependency>" +
            "<dependency><groupId>com.test</groupId><artifactId>testonly</artifactId><version>1.0</version><scope>test</scope></dependency>")
    aarWith(File(repo, "com/test/lib/2.0/lib-2.0.aar"), "com.test.Lib")
    pom("com/test/lib/1.0/lib-1.0.pom", "com.test", "lib", "1.0", "jar")
    jarWithClass(File(repo, "com/test/lib/1.0/lib-1.0.jar"), "com.test.Lib")
    pom("com/test/trans/3.0/trans-3.0.pom", "com.test", "trans", "3.0", "jar")
    jarWithClass(File(repo, "com/test/trans/3.0/trans-3.0.jar"), "com.test.Trans")
    pom("com/test/excluded/1.0/excluded-1.0.pom", "com.test", "excluded", "1.0", "jar")
    jarWithClass(File(repo, "com/test/excluded/1.0/excluded-1.0.jar"), "com.test.Excluded")
    pom("com/test/testonly/1.0/testonly-1.0.pom", "com.test", "testonly", "1.0", "jar")
    jarWithClass(File(repo, "com/test/testonly/1.0/testonly-1.0.jar"), "com.test.TestOnly")
    val requests = listOf(
        OfflineMavenResolver.Request("com.test", "bom", "2.0", "platform"),
        OfflineMavenResolver.Request("com.test", "lib", null, "implementation"),
        OfflineMavenResolver.Request("com.test", "lib", "1.0", "implementation")
    )
    val resolved = OfflineMavenResolver.resolve(listOf(repo), requests, File(work, "resolve"))
    val names = resolved.artifacts.map { "${it.group}:${it.artifact}:${it.version}" }
    check("Maven: BOM задал версию 2.0", "com.test:lib:2.0" in names, names.toString())
    check("Maven: транзитивная зависимость 3.0", "com.test:trans:3.0" in names, names.toString())
    check("Maven: AAR classes.jar в classpath", resolved.classpath.any { it.name == "classes.jar" })
    check("Maven: AAR res/assets/jni извлечены",
        resolved.resourceDirs.isNotEmpty() && resolved.assetDirs.isNotEmpty() && resolved.jniDirs.containsKey("arm64-v8a"))
    check("Maven: manifest и R.txt прочитаны", resolved.artifacts.any { it.manifest != null && it.rTxt != null })
    check("Maven: SHA-256 записан", resolved.artifacts.all { it.sha256.length == 64 })
    check("Maven: конфликт версий обнаружен", resolved.warnings.any { it.contains("Конфликт версий") }, resolved.warnings.toString())


    val requests2 = listOf(OfflineMavenResolver.Request("com.test", "lib", "2.0", "implementation", setOf("com.test:excluded")))
    val excluded = OfflineMavenResolver.resolve(listOf(repo), requests2, File(work, "resolve2"))
    check("Maven: exclusion работает", excluded.artifacts.none { it.artifact == "excluded" })
    check("Maven: test scope пропущен", excluded.artifacts.none { it.artifact == "testonly" })


    val missing = OfflineMavenResolver.resolve(listOf(repo), listOf(OfflineMavenResolver.Request("com.test", "missing", "1.0")), File(work, "resolve3"))
    check("Maven: отсутствующая зависимость пропущена с предупреждением",
        missing.artifacts.isEmpty() && missing.warnings.any { it.contains("missing") }, missing.warnings.toString())

    writeText(File(repo, "com/test/trans/3.0/trans-3.0.jar.sha256"), "0".repeat(64) + "  trans-3.0.jar")
    expectFailure("Maven: SHA-256 sidecar mismatch — ошибка") {
        OfflineMavenResolver.resolve(listOf(repo), listOf(OfflineMavenResolver.Request("com.test", "trans", "3.0")), File(work, "resolve4"))
    }
    File(repo, "com/test/trans/3.0/trans-3.0.jar.sha256").delete()

    pom("com/test/dyn/1.0/dyn-1.0.pom", "com.test", "dyn", "1.0", "jar")
    jarWithClass(File(repo, "com/test/dyn/1.0/dyn-1.0.jar"), "com.test.Dyn")
    pom("com/test/dyn/1.2/dyn-1.2.pom", "com.test", "dyn", "1.2", "jar")
    jarWithClass(File(repo, "com/test/dyn/1.2/dyn-1.2.jar"), "com.test.Dyn")
    pom("com/test/dyn/2.0/dyn-2.0.pom", "com.test", "dyn", "2.0", "jar")
    jarWithClass(File(repo, "com/test/dyn/2.0/dyn-2.0.jar"), "com.test.Dyn")
    val dynamicResolved = OfflineMavenResolver.resolve(
        listOf(repo), listOf(OfflineMavenResolver.Request("com.test", "dyn", "1.+")), File(work, "resolve-dyn")
    )
    check("Maven: динамическая версия 1.+ выбрала 1.2",
        dynamicResolved.artifacts.any { it.version == "1.2" } && dynamicResolved.warnings.any { it.contains("1.+") },
        dynamicResolved.artifacts.joinToString { "${it.artifact}:${it.version}" })
    val latestResolved = OfflineMavenResolver.resolve(
        listOf(repo), listOf(OfflineMavenResolver.Request("com.test", "dyn", "latest.release")), File(work, "resolve-latest")
    )
    check("Maven: latest.release выбрал 2.0", latestResolved.artifacts.any { it.version == "2.0" },
        latestResolved.artifacts.joinToString { "${it.artifact}:${it.version}" })
    check("Maven: конфигурации ksp/kapt распознаются как processor classpath",
        OfflineMavenResolver.isProcessorConfiguration("ksp") &&
            OfflineMavenResolver.isProcessorConfiguration("kapt") &&
            OfflineMavenResolver.isProcessorConfiguration("annotationProcessor") &&
            !OfflineMavenResolver.isProcessorConfiguration("implementation") &&
            !OfflineMavenResolver.isProcessorConfiguration("testKapt"))
    val processorResolved = OfflineMavenResolver.resolve(
        listOf(repo), listOf(OfflineMavenResolver.Request("com.test", "dyn", "1.0", "ksp")), File(work, "resolve-proc")
    )
    check("Maven: ksp-запрос разрешается в classpath процессоров",
        processorResolved.classpath.any { it.name == "dyn-1.0.jar" }, processorResolved.classpath.toString())


    val goodApk = File(work, "good.apk")
    buildTestApk(goodApk)
    val good = ApkValidator.validate(goodApk)
    check("APK: хороший APK принят", good.valid, (good.errors + good.alignmentErrors).toString())
    check("APK: выравнивание resources.arsc = 4", ApkValidator.checkAlignment(goodApk).isEmpty())
    val brokenApk = File(work, "broken.apk")
    buildTestApk(brokenApk, broken = true)
    check("APK: смещённый resources.arsc отклонён", ApkValidator.checkAlignment(brokenApk).isNotEmpty())
    val badDex = File(work, "bad-dex.apk")
    buildTestApk(badDex, dexMagic = "notdex!!".toByteArray(Charsets.ISO_8859_1))
    check("APK: неправильный DEX magic отклонён", ApkValidator.validate(badDex).errors.any { it.contains("DEX magic") })
    val corrupt = File(work, "corrupt.apk")
    writeText(corrupt, "this is not a zip archive")
    check("APK: повреждённый ZIP отклонён", !ApkValidator.validate(corrupt).valid)
    val multidexApk = File(work, "multidex.apk")
    buildTestApk(multidexApk)


    val fx = File(projectRoot, "tests/fixtures")
    val ktOnly = ProjectAnalyzer.analyze(File(fx, "kotlin-only"))
    check("Fixture kotlin-only: KOTLIN + plugin 1.9.0", ktOnly.language == ProjectAnalyzer.Language.KOTLIN && ktOnly.kotlinPlugin == "1.9.0", ktOnly.summary())
    val ktJava = ProjectAnalyzer.analyze(File(fx, "kotlin-java"))
    check("Fixture kotlin-java: MIXED", ktJava.language == ProjectAnalyzer.Language.MIXED && ktJava.kotlinFiles == 1 && ktJava.javaFiles == 1, ktJava.summary())
    val compose = ProjectAnalyzer.analyze(File(fx, "compose"))
    check("Fixture compose: Compose + compiler 1.5.1", compose.compose && compose.composeCompiler == "1.5.1", compose.summary())
    val androidx = ProjectAnalyzer.analyze(File(fx, "androidx"))
    check("Fixture androidx: Maven-зависимость найдена", androidx.dependencies.any { it.notation == "androidx.core:core:1.12.0" }, androidx.summary())


    val plain = ProjectAnalyzer.analyze(File(fx, "plain-no-gradle"))
    check("Structure: проект без gradle/ gradlew распознан",
        plain.structurallyValid && plain.language == ProjectAnalyzer.Language.JAVA &&
            plain.javaFiles == 1 && plain.minSdk == 24 && plain.targetSdk == 34 &&
            plain.applicationModule?.relativePath == ".",
        plain.summary())

    val multi = ProjectAnalyzer.analyze(File(fx, "multimodule-catalog"))
    val multiDeps = multi.dependencies.map { it.notation }.toSet()
    val libModule = multi.androidModules.firstOrNull { it.relativePath == "lib" }
    val featureModule = multi.androidModules.firstOrNull { it.relativePath == "feature" }
    check("Structure: multi-module app + library + dynamic feature, тесты исключены из исходников",
        multi.structurallyValid && multi.javaFiles == 3 && multi.kotlinFiles == 0 &&
            multi.modules.containsAll(listOf("app", "lib", "feature")) &&
            multi.applicationModule?.relativePath == "app" && libModule != null && !libModule.isApplication &&
            featureModule != null && featureModule.isDynamicFeature && !featureModule.isApplication,
        multi.summary())
    check("KSP/KAPT, NDK/CMake, dynamic feature, includeBuild больше не отклоняются",
        multi.unsupported.none {
            it.contains("KSP") || it.contains("NDK") || it.contains("CMake") ||
                it.contains("dynamic") || it.contains("includeBuild") || it.contains("Динамические")
        }, multi.unsupported.toString())
    check("KSP/KAPT зависимости распознаны",
        multi.dependencies.any { it.configuration == "ksp" && it.notation == "com.example:auto:2.0" } &&
            multi.dependencies.any { it.configuration == "kapt" && it.notation == "com.example:legacy:1.5" },
        multi.dependencies.joinToString { "${it.configuration}:${it.notation}" })
    val nativeConfig = multi.nativeConfig
    check("NDK/CMake config: path, abiFilters, ndkVersion",
        nativeConfig.hasNativeBuild &&
            nativeConfig.cmakePaths.any { it.endsWith("src/main/cpp/CMakeLists.txt") } &&
            nativeConfig.abiFilters == listOf("arm64-v8a") &&
            nativeConfig.ndkVersion == "26.1.10909125",
        nativeConfig.toString())
    check("includeBuild: build.gradle вложенной сборки прочитан",
        multi.gradleFiles.any { it.startsWith("shared/") }, multi.gradleFiles.toString())
    val cmakeModel = NativeBuildSupport.parseCmake(
        File(projectRoot, "tests/fixtures/multimodule-catalog/app/src/main/cpp/CMakeLists.txt")
    )
    val cmakeLib = cmakeModel.libraries.firstOrNull { it.name == "nativehelper" }
    check("CMake: add_library и параметры разобраны",
        cmakeLib != null && cmakeLib.type == "SHARED" && cmakeLib.sources.any { it.endsWith("nativehelper.c") } &&
            cmakeLib.includeDirs.any { it.endsWith("include") } && cmakeLib.definitions.contains("NATIVE_HELPER=1") &&
            cmakeLib.linkLibraries.contains("log"),
        cmakeModel.toString())
    val nativePrepared = NativeBuildSupport.prepare(
        moduleRoots = listOf(File(fx, "multimodule-catalog/app")),
        config = nativeConfig,
        jniLibSourceDirs = listOf(File(fx, "multimodule-catalog/app/src/main/jniLibs")),
        aarJniDirs = emptyList(),
        workDir = File(work, "native-prepare"),
        minSdk = 24,
        ndkDir = null,
        log = {}
    )
    check("NDK/CMake: предсобранная .so найдена без NDK",
        nativePrepared.compiledLibDirs.isEmpty() && nativePrepared.abiFilters == setOf("arm64-v8a"),
        nativePrepared.toString())
    check("Catalog: версии AGP/Kotlin/SDK и зависимости из libs.versions.toml",
        multi.agp == "8.2.0" && multi.kotlinPlugin == "1.9.0" &&
            multi.compileSdk == 34 && multi.minSdk == 24 && multi.targetSdk == 34 &&
            "com.example:core:1.2.3" in multiDeps && "com.google.code.gson:gson:2.10.1" in multiDeps,
        "agp=${multi.agp} kotlin=${multi.kotlinPlugin} sdk=${multi.compileSdk}/${multi.minSdk}/${multi.targetSdk} deps=$multiDeps")
    check("Structure: library-модуль и version catalog не считаются неподдерживаемыми",
        multi.unsupported.none { it.contains("Несколько Android") || it.contains("Version catalog") || it.contains("Локальные JAR") },
        multi.unsupported.toString())
    check("Catalog: зависимости из alias/bundle распознаны как Maven-координаты",
        multi.dependencies.none { it.group == null },
        multi.dependencies.map { it.notation }.toString())
    check("Structure: внешние Maven-зависимости отмечены для offline resolver",
        multi.unsupported.any { it.startsWith("Внешние Maven") }, multi.unsupported.toString())

    println("\nRESULT: passed=$passed failures=$failures")
    if (failures > 0) kotlin.system.exitProcess(1)
}
