package com.apktrial.app.data.toolchain

import java.io.File

/**
 * Простое текстовое слияние AndroidManifest.xml приложения с манифестами
 * библиотек (AAR). Добавляет uses-permission/uses-feature и компоненты
 * <application> из библиотек, переписывая относительные имена (.Foo) в
 * полные имена пакета библиотеки. Существующие записи приложения не удаляются.
 *
 * Это не полный Gradle Manifest Merger (нет placeholders, tools:node, overlay
 * приоритетов и т.д.); результат проверяется AAPT2 link на реальных ошибках.
 */
object ManifestMerger {

    fun merge(appManifest: File, libraryManifests: List<File>, output: File): File {
        val appText = appManifest.readText(Charsets.UTF_8)
        val libraries = libraryManifests.filter { it.isFile && it.canonicalPath != appManifest.canonicalPath }
        if (libraries.isEmpty()) return appManifest
        val appPackage = AndroidResourceCompiler.readPackageName(appManifest)

        val addedPermissions = LinkedHashSet<String>()
        val addedFeatures = LinkedHashSet<String>()
        val addedComponents = LinkedHashSet<String>()
        val existingPermissionNames = Regex("""<uses-permission[^>]*android:name\s*=\s*["']([^"']+)["']""")
            .findAll(appText).map { it.groupValues[1] }.toSet()
        val existingFeatureNames = Regex("""<uses-feature[^>]*android:name\s*=\s*["']([^"']+)["']""")
            .findAll(appText).map { it.groupValues[1] }.toSet()

        for (library in libraries) {
            val text = try {
                library.readText(Charsets.UTF_8)
            } catch (_: Exception) {
                continue
            }
            if (!text.trimStart().startsWith("<")) continue
            val libPackage = AndroidResourceCompiler.readPackageName(library)
            val isDslManifest = libPackage == null && text.contains("<manifest")

            for (match in Regex("""<uses-permission\b[^>]*/>""").findAll(text)) {
                val name = Regex("""android:name\s*=\s*["']([^"']+)["']""")
                    .find(match.value)?.groupValues?.getOrNull(1) ?: continue
                if (name !in existingPermissionNames) addedPermissions += match.value.trim()
            }
            for (match in Regex("""<uses-feature\b[^>]*/>""").findAll(text)) {
                val name = Regex("""android:name\s*=\s*["']([^"']+)["']""")
                    .find(match.value)?.groupValues?.getOrNull(1) ?: continue
                if (name !in existingFeatureNames) addedFeatures += match.value.trim()
            }
            if (isDslManifest) continue
            val appStart = text.indexOf("<application")
            if (appStart < 0) continue
            val appTagEnd = text.indexOf('>', appStart)
            if (appTagEnd < 0) continue
            val appClose = text.lastIndexOf("</application>")
            if (appClose <= appTagEnd) continue
            val body = text.substring(appTagEnd + 1, appClose)
            val components = Regex(
                """<(activity|activity-alias|service|receiver|provider|meta-data|uses-library|uses-package)\b[\s\S]*?(?:/>|</\1>)"""
            ).findAll(body)
            for (component in components) {
                var element = component.value.trim()
                if (element.contains("tools:node=\"remove\"")) continue
                element = element.replace(
                    Regex("""(android:name\s*=\s*["'])\.([^"']+)(["'])""")
                ) { match ->
                    val pkg = libPackage
                    if (pkg == null) match.value else "${match.groupValues[1]}${pkg}.${match.groupValues[2]}${match.groupValues[3]}"
                }
                if (element !in appText) addedComponents += element
            }
        }

        if (addedPermissions.isEmpty() && addedFeatures.isEmpty() && addedComponents.isEmpty()) return appManifest
        val appTagIndex = appText.indexOf("<application")
        if (appTagIndex < 0) return appManifest
        val closeIndex = appText.lastIndexOf("</application>")
        if (closeIndex < appTagIndex) return appManifest

        val before = StringBuilder(appText.substring(0, appTagIndex))
        for (permission in addedPermissions) before.append("    ").append(permission).append('\n')
        for (feature in addedFeatures) before.append("    ").append(feature).append('\n')
        val middle = appText.substring(appTagIndex, closeIndex)
        val after = StringBuilder()
        for (component in addedComponents) after.append("        ").append(component).append('\n')
        var result = before.toString() + middle + after.toString() + appText.substring(closeIndex)
        if (appPackage != null) {
            result = result.replace("\${applicationId}", appPackage).replace("\${namespace}", appPackage)
        }

        output.absoluteFile.parentFile?.mkdirs()
        val temp = File(output.absoluteFile.parentFile, ".${output.name}.${System.nanoTime()}.part")
        temp.writeText(result, Charsets.UTF_8)
        if (output.exists()) output.delete()
        if (!temp.renameTo(output)) {
            temp.copyTo(output, overwrite = true)
            temp.delete()
        }
        return output
    }
}
