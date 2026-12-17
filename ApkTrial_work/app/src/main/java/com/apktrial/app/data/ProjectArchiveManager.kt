package com.apktrial.app.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Reads and edits actual Android project files; no sidecar marker files are used. */
object ProjectArchiveManager {
    data class Metadata(
        val appName: String = "",
        val applicationId: String = "",
        val versionName: String = "",
        val versionCode: String = ""
    )

    data class Validation(val valid: Boolean, val message: String = "")
    data class Configuration(
        val appName: String,
        val applicationId: String,
        val versionName: String,
        val versionCode: String
    )

    private data class ArchiveFile(val name: String, val bytes: ByteArray, val time: Long)

    private const val MAX_ARCHIVE_ENTRIES = 20_000
    private const val MAX_ENTRY_BYTES = 256L * 1024L * 1024L
    private const val MAX_TOTAL_UNCOMPRESSED_BYTES = 768L * 1024L * 1024L

    fun validate(zipBytes: ByteArray): Validation {
        return try {
            val names = linkedSetOf<String>()
            var entryCount = 0
            var totalBytes = 0L
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entryCount++
                    if (entryCount > MAX_ARCHIVE_ENTRIES) {
                        return Validation(false, "Archive contains too many files (limit: $MAX_ARCHIVE_ENTRIES).")
                    }
                    val name = entry.name.replace('\\', '/')
                    if (!isSafeArchivePath(name)) {
                        return Validation(false, "Archive contains an unsafe path: $name")
                    }
                    val normalizedName = name.split('/').filter { it.isNotEmpty() && it != "." }.joinToString("/")
                    if (!names.add(normalizedName)) {
                        return Validation(false, "Archive contains a duplicate path: $normalizedName")
                    }
                    if (!entry.isDirectory) {
                        var entryBytes = 0L
                        val buffer = ByteArray(8192)
                        while (true) {
                            val read = zis.read(buffer)
                            if (read < 0) break
                            entryBytes += read
                            totalBytes += read
                            if (entryBytes > MAX_ENTRY_BYTES) {
                                return Validation(false, "Archive file is too large: $normalizedName")
                            }
                            if (totalBytes > MAX_TOTAL_UNCOMPRESSED_BYTES) {
                                return Validation(false, "Archive expands beyond the allowed size.")
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }

            val gradleWrapper = names.firstOrNull { it == "gradlew" || it.endsWith("/gradlew") }
                ?: return Validation(false, "Not a valid APKTrial project: gradlew was not found.")
            val rootPrefix = gradleWrapper.removeSuffix("gradlew")
            fun hasRootFile(file: String) = names.contains(rootPrefix + file)

            val hasSettings = hasRootFile("settings.gradle") || hasRootFile("settings.gradle.kts")
            val hasBuild = hasRootFile("build.gradle") || hasRootFile("build.gradle.kts")
            val hasAppBuild = names.contains(rootPrefix + "app/build.gradle") || names.contains(rootPrefix + "app/build.gradle.kts")
            val hasManifest = names.contains(rootPrefix + "app/src/main/AndroidManifest.xml")
            val hasWrapperJar = names.contains(rootPrefix + "gradle/wrapper/gradle-wrapper.jar")
            val hasWrapperProperties = names.contains(rootPrefix + "gradle/wrapper/gradle-wrapper.properties")
            when {
                !hasSettings -> Validation(false, "Android project is missing settings.gradle or settings.gradle.kts.")
                !hasBuild -> Validation(false, "Android project is missing the root build.gradle file.")
                !hasAppBuild -> Validation(false, "Android project is missing app/build.gradle or app/build.gradle.kts.")
                !hasManifest -> Validation(false, "Android project is missing app/src/main/AndroidManifest.xml.")
                !hasWrapperJar || !hasWrapperProperties -> Validation(false, "Gradle wrapper files are incomplete (gradle/wrapper/gradle-wrapper.jar and gradle-wrapper.properties are required).")
                else -> Validation(true)
            }
        } catch (e: Exception) {
            Validation(false, "Invalid or damaged ZIP archive: ${e.message ?: "read error"}")
        }
    }

    fun readMetadata(zipBytes: ByteArray): Metadata {
        val files = readArchive(zipBytes)
        val manifest = files.firstOrNull { it.name.endsWith("app/src/main/AndroidManifest.xml") }?.bytes?.toString(Charsets.UTF_8).orEmpty()
        val gradle = files.firstOrNull { it.name.endsWith("app/build.gradle") || it.name.endsWith("app/build.gradle.kts") }
            ?.bytes?.toString(Charsets.UTF_8).orEmpty()
        val strings = files.firstOrNull { it.name.endsWith("app/src/main/res/values/strings.xml") }
            ?.bytes?.toString(Charsets.UTF_8).orEmpty()

        val labelValue = Regex("android:label\\s*=\\s*['\"]([^'\"]+)['\"]").find(manifest)?.groupValues?.getOrNull(1).orEmpty()
        val resourceName = labelValue.takeIf { it.startsWith("@string/") }?.substringAfter("@string/")
        val resourceLabel = resourceName?.let { name ->
            Regex("<string\\b[^>]*\\bname\\s*=\\s*['\"]${Regex.escape(name)}['\"][^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
                .find(strings)?.groupValues?.getOrNull(1)?.let(::decodeXmlText)
        }
        val fallbackResourceLabel = Regex("<string\\b[^>]*\\bname\\s*=\\s*['\"]app_name['\"][^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
            .find(strings)?.groupValues?.getOrNull(1)?.let(::decodeXmlText)
        val appName = (
            resourceLabel
                ?: labelValue.takeIf { it.isNotBlank() && !it.startsWith("@string/") }?.let(::decodeXmlText)
                ?: fallbackResourceLabel
        ).orEmpty()
        val appId = Regex("\\bapplicationId\\s*(?:=)?\\s*['\"]([^'\"]+)['\"]").find(gradle)?.groupValues?.getOrNull(1)
            ?: Regex("<manifest\\b[^>]*\\bpackage\\s*=\\s*['\"]([^'\"]+)['\"]").find(manifest)?.groupValues?.getOrNull(1).orEmpty()
        val versionName = Regex("\\bversionName\\s*(?:=)?\\s*['\"]([^'\"]+)['\"]").find(gradle)?.groupValues?.getOrNull(1).orEmpty()
        val versionCode = Regex("\\bversionCode\\s*(?:=)?\\s*(\\d+)").find(gradle)?.groupValues?.getOrNull(1).orEmpty()
        return Metadata(appName, appId, versionName, versionCode)
    }

    /** Returns a changed ZIP only after a valid standard Gradle project has been verified. */
    fun configure(zipBytes: ByteArray, config: Configuration): ByteArray {
        val validation = validate(zipBytes)
        require(validation.valid) { validation.message }
        val appName = config.appName.trim()
        val applicationId = config.applicationId.trim()
        val versionName = config.versionName.trim()
        val versionCode = config.versionCode.trim()
        require(appName.isNotBlank()) { "App name cannot be empty." }
        if (applicationId.isNotBlank()) require(applicationId.matches(Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+"))) {
            "Application ID must look like com.example.app."
        }
        if (versionCode.isNotBlank()) require(versionCode.toLongOrNull() != null && versionCode.toLong() > 0L) {
            "Version code must be a positive integer."
        }

        val files = readArchive(zipBytes).toMutableList()
        var manifestIndex = files.indexOfFirst { it.name.endsWith("app/src/main/AndroidManifest.xml") }
        var gradleIndex = files.indexOfFirst { it.name.endsWith("app/build.gradle") || it.name.endsWith("app/build.gradle.kts") }
        require(manifestIndex >= 0 && gradleIndex >= 0) { "Required Android source files were not found." }

        var manifest = files[manifestIndex].bytes.toString(Charsets.UTF_8)
        val labelRegex = Regex("android:label\\s*=\\s*(['\"])(.*?)\\1", RegexOption.DOT_MATCHES_ALL)
        val labelMatch = labelRegex.find(manifest)
        val usesResourceLabel = labelMatch?.groupValues?.get(2)?.startsWith("@string/") == true
        if (labelMatch == null) {
            manifest = manifest.replaceFirst(Regex("<application\\b"), "<application android:label=\"${escapeXmlAttribute(appName)}\"")
        } else if (!usesResourceLabel) {
            manifest = manifest.replaceRange(labelMatch.range, "android:label=\"${escapeXmlAttribute(appName)}\"")
        }
        files[manifestIndex] = files[manifestIndex].copy(bytes = manifest.toByteArray(Charsets.UTF_8))

        if (usesResourceLabel) {
            val resourceName = labelMatch!!.groupValues[2].substringAfter("@string/")
            val stringPath = files.indexOfFirst { it.name.endsWith("app/src/main/res/values/strings.xml") }
            if (stringPath >= 0) {
                var content = files[stringPath].bytes.toString(Charsets.UTF_8)
                val stringRegex = Regex("(<string\\b[^>]*\\bname\\s*=\\s*['\"]${Regex.escape(resourceName)}['\"][^>]*>).*?(</string>)", RegexOption.DOT_MATCHES_ALL)
                content = if (stringRegex.containsMatchIn(content)) {
                    stringRegex.replace(content) { m -> m.groupValues[1] + escapeXmlText(appName) + m.groupValues[2] }
                } else {
                    content.replace("</resources>", "    <string name=\"${escapeXmlAttribute(resourceName)}\">${escapeXmlText(appName)}</string>\n</resources>")
                }
                files[stringPath] = files[stringPath].copy(bytes = content.toByteArray(Charsets.UTF_8))
            } else {
                val currentManifest = files[manifestIndex].bytes.toString(Charsets.UTF_8)
                val directLabel = labelRegex.replaceFirst(currentManifest, "android:label=\"${escapeXmlAttribute(appName)}\"")
                files[manifestIndex] = files[manifestIndex].copy(bytes = directLabel.toByteArray(Charsets.UTF_8))
            }
        }

        var gradle = files[gradleIndex].bytes.toString(Charsets.UTF_8)
        if (applicationId.isNotBlank()) gradle = replaceAssignment(gradle, "applicationId", applicationId)
        if (versionName.isNotBlank()) gradle = replaceAssignment(gradle, "versionName", versionName)
        if (versionCode.isNotBlank()) gradle = replaceNumericAssignment(gradle, "versionCode", versionCode)
        files[gradleIndex] = files[gradleIndex].copy(bytes = gradle.toByteArray(Charsets.UTF_8))

        return writeArchive(files)
    }

    private fun replaceAssignment(source: String, key: String, value: String): String {
        val regex = Regex("(\\b${Regex.escape(key)}\\s*(?:=)?\\s*)(['\"])(.*?)\\2", RegexOption.DOT_MATCHES_ALL)
        val safeValue = value.replace("\\", "\\\\").replace("\"", "\\\"")
        if (regex.containsMatchIn(source)) return regex.replace(source) { it.groupValues[1] + "\"" + safeValue + "\"" }
        val defaultConfig = Regex("(\\bdefaultConfig\\s*\\{)")
        return if (defaultConfig.containsMatchIn(source)) {
            defaultConfig.replaceFirst(source, "$1\n        $key = \"$safeValue\"")
        } else source
    }

    private fun replaceNumericAssignment(source: String, key: String, value: String): String {
        val regex = Regex("(\\b${Regex.escape(key)}\\s*(?:=)?\\s*)\\d+")
        if (regex.containsMatchIn(source)) return regex.replace(source) { it.groupValues[1] + value }
        val defaultConfig = Regex("(\\bdefaultConfig\\s*\\{)")
        return if (defaultConfig.containsMatchIn(source)) defaultConfig.replaceFirst(source, "$1\n        $key = $value") else source
    }

    private fun readArchive(bytes: ByteArray): List<ArchiveFile> {
        val result = ArrayList<ArchiveFile>()
        val names = HashSet<String>()
        var entryCount = 0
        var totalBytes = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entryCount++
                require(entryCount <= MAX_ARCHIVE_ENTRIES) { "ZIP contains too many entries" }
                val name = entry.name.replace('\\', '/')
                require(isSafeArchivePath(name)) { "Unsafe path in ZIP: $name" }
                val normalizedName = name.split('/').filter { it.isNotEmpty() && it != "." }.joinToString("/")
                require(names.add(normalizedName)) { "Duplicate path in ZIP: $normalizedName" }
                if (!entry.isDirectory) {
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var entryBytes = 0L
                    while (true) {
                        val read = zis.read(buffer)
                        if (read < 0) break
                        entryBytes += read
                        totalBytes += read
                        require(entryBytes <= MAX_ENTRY_BYTES) { "ZIP entry is too large: $normalizedName" }
                        require(totalBytes <= MAX_TOTAL_UNCOMPRESSED_BYTES) { "ZIP expands beyond the allowed size" }
                        output.write(buffer, 0, read)
                    }
                    result.add(ArchiveFile(normalizedName, output.toByteArray(), entry.time))
                }
                zis.closeEntry()
            }
        }
        return result
    }

    private fun isSafeArchivePath(path: String): Boolean {
        if (path.isBlank() || path.startsWith('/') || path.startsWith('\\')) return false
        if (Regex("""^[A-Za-z]:""").containsMatchIn(path)) return false
        return path.replace('\\', '/').split('/').none { it == ".." }
    }

    private fun writeArchive(files: List<ArchiveFile>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zos ->
            files.forEach { file ->
                val entry = ZipEntry(file.name).apply { if (file.time > 0L) time = file.time }
                zos.putNextEntry(entry)
                zos.write(file.bytes)
                zos.closeEntry()
            }
        }
        return output.toByteArray()
    }

    private fun decodeXmlText(value: String): String = value
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&")
        .trim()

    private fun escapeXmlText(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    private fun escapeXmlAttribute(value: String): String = escapeXmlText(value)
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
