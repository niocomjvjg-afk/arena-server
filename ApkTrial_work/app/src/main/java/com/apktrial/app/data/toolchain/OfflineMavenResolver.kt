package com.apktrial.app.data.toolchain

import org.w3c.dom.Element
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory


object OfflineMavenResolver {

    class ResolutionException(message: String) : Exception(message)

    data class Request(
        val group: String,
        val artifact: String,
        val version: String?,
        val configuration: String = "implementation",
        val exclusions: Set<String> = emptySet()
    )

    data class ResolvedArtifact(
        val group: String,
        val artifact: String,
        val version: String,
        val packaging: String,
        val file: File,
        val sha256: String,
        val classesJar: File?,
        val libraryJars: List<File>,
        val resourceDirs: List<File>,
        val assetDirs: List<File>,
        val jniDirs: Map<String, File>,
        val manifest: File?,
        val rTxt: File?
    )

    data class Result(
        val artifacts: List<ResolvedArtifact>,
        val classpath: List<File>,
        val resourceDirs: List<File>,
        val assetDirs: List<File>,
        val jniDirs: Map<String, File>,
        val warnings: List<String>,
        val repositories: List<File>
    )

    private data class RawDependency(
        val group: String,
        val artifact: String,
        val version: String?,
        val type: String,
        val scope: String,
        val optional: Boolean,
        val exclusions: Set<String>
    )

    private data class RawPom(
        val group: String?,
        val artifact: String?,
        val version: String?,
        val packaging: String,
        val parentGroup: String?,
        val parentArtifact: String?,
        val parentVersion: String?,
        val properties: Map<String, String>,
        val dependencyManagement: List<RawDependency>,
        val dependencies: List<RawDependency>
    )

    private class EffectivePom(
        val group: String,
        val artifact: String,
        val version: String,
        val packaging: String,
        val properties: Map<String, String>,
        val dependencyManagement: List<RawDependency>,
        val dependencies: List<RawDependency>
    )

    private data class Key(val group: String, val artifact: String) {
        override fun toString() = "$group:$artifact"
    }

    private data class QueueItem(
        val key: Key,
        val version: String,
        val scope: String,
        val exclusions: Set<String>,
        val requestedBy: String
    )

    // Android's built-in XML parser does not support every Xerces feature.
    // Feature setup must never break the whole resolver at class-init time.
    private fun createXmlFactory(): DocumentBuilderFactory {
        val factory = DocumentBuilderFactory.newInstance()
        try { factory.isNamespaceAware = false } catch (_: Throwable) {}
        try { factory.isExpandEntityReferences = false } catch (_: Throwable) {}
        for (feature in listOf(
            "http://apache.org/xml/features/disallow-doctype-decl",
            "http://xml.org/sax/features/external-general-entities",
            "http://xml.org/sax/features/external-parameter-entities"
        )) {
            try { factory.setFeature(feature, false) } catch (_: Throwable) {}
        }
        return factory
    }

    private val xmlFactory: DocumentBuilderFactory by lazy { createXmlFactory() }

    fun isProcessorConfiguration(configuration: String): Boolean {
        val lower = configuration.lowercase()
        if (lower.startsWith("test") || lower.startsWith("androidtest")) return false
        return lower.contains("kapt") || lower.contains("ksp") || lower.contains("annotationprocessor")
    }


    fun requestsFrom(analyzer: List<ProjectAnalyzer.Dependency>): List<Request> =
        analyzer.mapNotNull { dependency ->
            if (dependency.configuration.startsWith("test") ||
                dependency.configuration.startsWith("androidTest")) return@mapNotNull null
            val group = dependency.group ?: return@mapNotNull null
            val artifact = dependency.artifact ?: return@mapNotNull null
            Request(group, artifact, dependency.version, dependency.configuration)
        }


    fun resolve(
        repositories: List<File>,
        requests: List<Request>,
        workDir: File,
        log: (String) -> Unit = {}
    ): Result {
        val roots = repositories.filter { it.isDirectory }.map { it.canonicalFile }
        if (roots.isEmpty()) throw ResolutionException("Не найдено ни одного локального Maven repository")
        val aarRoot = File(workDir, "maven").apply { mkdirs() }
        val warnings = linkedSetOf<String>()
        val pomCache = HashMap<String, EffectivePom>()
        val platformRequests = requests.filter { it.configuration == "platform" }
        val managedVersions = HashMap<Key, String>()
        for (platform in platformRequests) {
            val version = platform.version
            if (version.isNullOrBlank()) {
                warnings += "BOM ${platform.group}:${platform.artifact} указан без версии; пропущен"
                continue
            }
            try {
                val bom = effectivePom(roots, platform.group, platform.artifact, version, pomCache, 0)
                for ((key, dep) in dependencyManagementIndex(bom, roots, pomCache, 0)) {
                    if (!dep.version.isNullOrBlank()) managedVersions[key] = interpolate(dep.version!!, bom.properties)
                }
            } catch (error: Exception) {
                warnings += "BOM ${platform.group}:${platform.artifact}:$version не прочитан: ${error.message}"
            }
        }

        val queue = ArrayDeque<QueueItem>()
        for (request in requests) {
            if (request.configuration == "platform") continue
            val scope = mapScope(request.configuration)
            if (scope == null) {
                warnings += "Пропущена зависимость ${request.group}:${request.artifact} (${request.configuration})"
                continue
            }
            val key = Key(request.group, request.artifact)
            val rawVersion = request.version?.takeIf { it.isNotBlank() } ?: managedVersions[key]
            if (rawVersion.isNullOrBlank()) {
                warnings += "Не указана версия зависимости $key; BOM (platform) в offline repository её не задаёт — зависимость пропущена"
                continue
            }
            val version = try {
                concreteVersion(roots, key, rawVersion, warnings, log)
            } catch (error: Exception) {
                warnings += "Зависимость $key:$rawVersion пропущена: ${error.message}"
                continue
            }
            queue.add(QueueItem(key, version, scope, request.exclusions, "project"))
        }

        val resolved = LinkedHashMap<Key, QueueItem>()
        val conflicts = LinkedHashMap<Key, MutableSet<String>>()
        val artifactByKey = LinkedHashMap<Key, ResolvedArtifact>()

        while (queue.isNotEmpty()) {
            val item = queue.removeFirst()
            val existing = resolved[item.key]
            if (existing != null) {
                if (existing.version != item.version) {
                    conflicts.getOrPut(item.key) { linkedSetOf() }.add(item.version)
                    warnings += "Конфликт версий ${item.key}: выбрана ${existing.version} (ближайшая), " +
                        "отклонена ${item.version} от ${item.requestedBy}"
                }
                continue
            }
            resolved[item.key] = item
            if (findPom(roots, item.key, item.version) == null) {
                warnings += "POM не найден для ${item.key}:${item.version}; используется архив без транзитивных зависимостей"
            }
            val pom = try {
                effectivePom(roots, item.key.group, item.key.artifact, item.version, pomCache, 0)
            } catch (error: Exception) {
                warnings += "POM ${item.key}:${item.version} не прочитан: ${error.message}"
                EffectivePom(item.key.group, item.key.artifact, item.version, "jar", emptyMap(), emptyList(), emptyList())
            }
            log("Maven: ${item.key.group}:${item.key.artifact}:${item.version} (${pom.packaging}, ${item.scope})")

            val archive = resolveArchive(roots, item.key, item.version, pom.packaging)
            if (archive == null) {
                if (pom.packaging != "pom") {
                    warnings += "Offline-артефакт не найден: ${item.key.group}:${item.key.artifact}:${item.version} " +
                        "(${pom.packaging}); зависимость пропущена"
                }
            } else {
                try {
                    val resolvedArtifact = unpackArtifact(item.key, item.version, pom.packaging, archive, aarRoot)
                    artifactByKey[item.key] = resolvedArtifact
                } catch (error: Exception) {
                    if (error.message?.contains("SHA-256") == true) throw ResolutionException(error.message ?: "SHA-256 не совпал")
                    warnings += "Артефакт ${item.key}:${item.version} не распакован: ${error.message}"
                }
            }

            val management = dependencyManagementIndex(pom, roots, pomCache, 0)
            for (dependency in pom.dependencies) {
                val depScope = mapScope(dependency.scope)
                if (depScope == null) continue
                if (dependency.optional) continue
                val depKey = Key(dependency.group, dependency.artifact)
                if (isExcluded(depKey, item.exclusions)) continue
                if (depKey in resolved) {
                    if (resolved[depKey]!!.version != (dependency.version ?: "")) {
                        conflicts.getOrPut(depKey) { linkedSetOf() }.add(dependency.version ?: "?")
                    }
                    continue
                }
                val managed = management[depKey]
                val rawVersion = interpolate(dependency.version ?: managed?.version ?: "", pom.properties)
                if (rawVersion.isBlank()) {
                    warnings += "Не удалось определить версию ${depKey} (родитель ${item.key}:${item.version}); зависимость пропущена"
                    continue
                }
                val version = concreteVersion(roots, depKey, rawVersion, warnings, log)
                val mergedExclusions = item.exclusions + dependency.exclusions +
                    (managed?.exclusions ?: emptySet())
                queue.add(QueueItem(depKey, version, depScope, mergedExclusions, "${item.key}:${item.version}"))
            }
        }
        for ((key, versions) in conflicts) {
            if (versions.size > 1) {
                log("Maven: конфликт ${key}: версии ${versions.joinToString()}, выбрана ${resolved[key]?.version}")
            }
        }

        val artifacts = artifactByKey.values.toList()
        val classpath = ArrayList<File>()
        val resourceDirs = ArrayList<File>()
        val assetDirs = ArrayList<File>()
        val jniDirs = LinkedHashMap<String, File>()
        for (artifact in artifacts) {
            artifact.classesJar?.let { classpath += it }
            classpath += artifact.libraryJars
            if (artifact.file.extension.equals("jar", true)) classpath += artifact.file
            resourceDirs += artifact.resourceDirs
            assetDirs += artifact.assetDirs
            for ((abi, dir) in artifact.jniDirs) {
                if (abi !in jniDirs) jniDirs[abi] = dir
            }
        }
        return Result(
            artifacts = artifacts,
            classpath = classpath.distinct(),
            resourceDirs = resourceDirs.distinct(),
            assetDirs = assetDirs.distinct(),
            jniDirs = jniDirs,
            warnings = warnings.toList(),
            repositories = roots
        )
    }

    private fun mapScope(scope: String?): String? {
        val normalized = scope?.trim()?.lowercase().orEmpty()
        if (isProcessorConfiguration(normalized) && normalized.isNotEmpty()) return "compile"
        return when (normalized) {
            "", "compile", "implementation", "api" -> "compile"
            "runtime", "runtimeonly" -> "runtime"
            "test", "testimplementation", "androidtestimplementation", "provided", "system", "import" -> null
            else -> null
        }
    }

    private fun isExcluded(key: Key, exclusions: Set<String>): Boolean =
        exclusions.any { it == key.toString() || it == key.group }

    private fun isDynamicVersion(version: String): Boolean {
        val value = version.trim()
        if (value.isEmpty()) return false
        if (value == "+" || value.endsWith("+")) return true
        if (value.equals("latest.release", true) || value.equals("latest.integration", true)) return true
        return (value.startsWith("[") || value.startsWith("(")) && value.contains(",") &&
            (value.endsWith("]") || value.endsWith(")"))
    }

    private fun availableVersions(roots: List<File>, key: Key): List<String> {
        val dirs = roots.map { File(it, "${key.group.replace('.', '/')}/${key.artifact}") }.filter { it.isDirectory }
        return dirs.flatMap { dir ->
            dir.listFiles { file -> file.isDirectory && (File(file, "${key.artifact}-${file.name}.pom").isFile ||
                File(file, "${key.artifact}-${file.name}.aar").isFile ||
                File(file, "${key.artifact}-${file.name}.jar").isFile) }
                ?.map { it.name }.orEmpty()
        }.distinct()
    }

    private fun concreteVersion(
        roots: List<File>,
        key: Key,
        requested: String,
        warnings: MutableSet<String>,
        log: (String) -> Unit
    ): String {
        val raw = requested.trim()
        val available = availableVersions(roots, key)
        if (!isDynamicVersion(raw)) {
            if (available.isEmpty() || raw in available) return raw
            val chosen = available.maxWithOrNull(::compareVersions) ?: return raw
            warnings += "Версия $key:$raw отсутствует в offline repository; используется $chosen"
            log("Maven: $key '$raw' → $chosen (ближайшая доступная)")
            return chosen
        }
        val matching = available.filter { matchesVersion(it, raw) }
        val chosen = matching.maxWithOrNull(::compareVersions)
            ?: run {
                val fallback = available.maxWithOrNull(::compareVersions)
                if (fallback != null) {
                    warnings += "Нет версии $key под '$raw'; используется $fallback"
                    log("Maven: $key '$raw' → $fallback (fallback)")
                    return fallback
                }
                throw ResolutionException(
                    "Не найдена версия $key, подходящая под '$raw', в offline repository. " +
                        "Доступные версии: ${available.sortedWith(::compareVersions).joinToString().ifBlank { "нет" }}"
                )
            }
        if (chosen != raw) {
            warnings += "Динамическая версия $key: '$raw' → $chosen"
            log("Maven: $key '$raw' → $chosen")
        }
        return chosen
    }

    private fun matchesVersion(version: String, spec: String): Boolean {
        val normalized = spec.trim()
        return when {
            normalized.equals("latest.release", true) -> !version.contains("SNAPSHOT", true)
            normalized.equals("latest.integration", true) -> true
            normalized == "+" -> true
            normalized.endsWith("+") -> version.startsWith(normalized.dropLast(1))
            normalized.contains(",") && (normalized.startsWith("[") || normalized.startsWith("(")) -> {
                val lowerInclusive = normalized.startsWith("[")
                val upperInclusive = normalized.endsWith("]")
                val body = normalized.drop(1).dropLast(1).trim()
                val parts = body.split(',')
                if (parts.size != 2) return false
                val lower = parts[0].trim().takeIf { it.isNotEmpty() }
                val upper = parts[1].trim().takeIf { it.isNotEmpty() }
                val lowerOk = lower == null || compareVersions(version, lower).let { if (lowerInclusive) it >= 0 else it > 0 }
                val upperOk = upper == null || compareVersions(version, upper).let { if (upperInclusive) it <= 0 else it < 0 }
                lowerOk && upperOk
            }
            else -> version == normalized
        }
    }

    private fun compareVersions(a: String, b: String): Int {
        val left = Regex("""[0-9]+|[^0-9]+""").findAll(a.lowercase().removePrefix("v")).map { it.value }.toList()
        val right = Regex("""[0-9]+|[^0-9]+""").findAll(b.lowercase().removePrefix("v")).map { it.value }.toList()
        val size = maxOf(left.size, right.size)
        for (index in 0 until size) {
            val l = left.getOrNull(index) ?: ""
            val r = right.getOrNull(index) ?: ""
            if (l == r) continue
            val lNum = l.toBigIntegerOrNull()
            val rNum = r.toBigIntegerOrNull()
            if (lNum != null && rNum != null) return lNum.compareTo(rNum)
            if (lNum != null) return 1
            if (rNum != null) return -1
            val compare = l.compareTo(r)
            if (compare != 0) return compare
        }
        return 0
    }

    private fun findPom(roots: List<File>, key: Key, version: String): File? {
        val relative = "${key.group.replace('.', '/')}/${key.artifact}/$version/${key.artifact}-$version.pom"
        for (root in roots) {
            val file = File(root, relative)
            if (file.isFile) return file
        }
        return null
    }

    private fun findArchive(roots: List<File>, key: Key, version: String, packaging: String): File? {
        val extension = when (packaging) {
            "aar" -> "aar"
            "jar", "bundle", "" -> "jar"
            "pom" -> return null
            else -> packaging
        }
        val relative = "${key.group.replace('.', '/')}/${key.artifact}/$version/${key.artifact}-$version.$extension"
        for (root in roots) {
            val file = File(root, relative)
            if (file.isFile) return file
        }

        if (extension == "jar") {
            val aar = File(roots[0], "${key.group.replace('.', '/')}/${key.artifact}/$version/${key.artifact}-$version.aar")
            if (aar.isFile) return aar
        }
        return null
    }

    private fun resolveArchive(roots: List<File>, key: Key, version: String, packaging: String): File? {
        val relative = "${key.group.replace('.', '/')}/${key.artifact}/$version"
        val candidates = when (packaging) {
            "aar" -> listOf("aar", "jar")
            "pom" -> emptyList()
            else -> listOf(packaging.ifBlank { "jar" }, "jar", "aar")
        }
        for (root in roots) {
            for (ext in candidates) {
                val file = File(root, "$relative/${key.artifact}-$version.$ext")
                if (file.isFile) return file
            }
        }
        return null
    }

    private fun effectivePom(
        roots: List<File>,
        group: String,
        artifact: String,
        version: String,
        cache: MutableMap<String, EffectivePom>,
        depth: Int
    ): EffectivePom {
        if (depth > 32) throw ResolutionException("Слишком глубокая цепочка parent POM для $group:$artifact:$version")
        val cacheKey = "$group:$artifact:$version"
        cache[cacheKey]?.let { return it }
        val file = findPom(roots, Key(group, artifact), version)
            ?: return EffectivePom(group, artifact, version, "jar", emptyMap(), emptyList(), emptyList())
        val raw = try {
            parsePom(file)
        } catch (error: Exception) {
            return EffectivePom(group, artifact, version, "jar", emptyMap(), emptyList(), emptyList())
        }
        val parent = if (raw.parentGroup != null && raw.parentArtifact != null && raw.parentVersion != null) {
            effectivePom(roots, raw.parentGroup, raw.parentArtifact, raw.parentVersion, cache, depth + 1)
        } else null
        val props = LinkedHashMap<String, String>()
        parent?.properties?.let { props.putAll(it) }
        props.putAll(raw.properties)
        props["project.groupId"] = raw.group ?: parent?.group ?: group
        props["project.artifactId"] = raw.artifact ?: artifact
        props["project.version"] = raw.version ?: parent?.version ?: version
        props["pom.groupId"] = props["project.groupId"]!!
        props["pom.artifactId"] = props["project.artifactId"]!!
        props["pom.version"] = props["project.version"]!!
        props.putIfAbsent("project.parent.groupId", raw.parentGroup ?: "")
        props.putIfAbsent("project.parent.version", raw.parentVersion ?: "")

        val management = ArrayList<RawDependency>()
        parent?.dependencyManagement?.forEach { management += interpolateDep(it, props) }
        raw.dependencyManagement.forEach { management += interpolateDep(it, props) }
        val deps = raw.dependencies.map { interpolateDep(it, props) }

        val effectiveGroup = interpolate(raw.group ?: parent?.group ?: group, props)
        val effectiveArtifact = interpolate(raw.artifact ?: artifact, props)
        val effectiveVersion = interpolate(raw.version ?: parent?.version ?: version, props)
        val result = EffectivePom(
            effectiveGroup, effectiveArtifact, effectiveVersion,
            raw.packaging.ifBlank { "jar" }.trim().lowercase(),
            props, expandImports(management, roots, cache, depth), deps
        )
        cache[cacheKey] = result
        return result
    }

    private fun interpolateDep(dependency: RawDependency, props: Map<String, String>): RawDependency =
        RawDependency(
            group = interpolate(dependency.group, props),
            artifact = interpolate(dependency.artifact, props),
            version = dependency.version?.let { interpolate(it, props) },
            type = interpolate(dependency.type, props),
            scope = interpolate(dependency.scope, props),
            optional = dependency.optional,
            exclusions = dependency.exclusions.map { interpolate(it, props) }.toSet()
        )

    private fun expandImports(
        management: List<RawDependency>,
        roots: List<File>,
        cache: MutableMap<String, EffectivePom>,
        depth: Int
    ): List<RawDependency> {
        val out = ArrayList<RawDependency>()
        for (dep in management) {
            val isImport = dep.scope.equals("import", true) && dep.type.equals("pom", true)
            if (!isImport) {
                out += dep
                continue
            }
            if (dep.version.isNullOrBlank()) continue
            val bom = effectivePom(roots, dep.group, dep.artifact, dep.version, cache, depth + 1)
            val bomManagement = dependencyManagementIndex(bom, roots, cache, depth + 1)
            for (entry in bomManagement.values) out += entry
        }

        val indexed = LinkedHashMap<Key, RawDependency>()
        for (entry in out) indexed[Key(entry.group, entry.artifact)] = entry
        return indexed.values.toList()
    }

    private fun dependencyManagementIndex(
        pom: EffectivePom,
        roots: List<File>,
        cache: MutableMap<String, EffectivePom>,
        depth: Int
    ): Map<Key, RawDependency> {
        val map = LinkedHashMap<Key, RawDependency>()
        for (dep in pom.dependencyManagement) {
            if (dep.scope.equals("import", true) && dep.type.equals("pom", true)) {
                if (dep.version.isNullOrBlank()) continue
                val bom = effectivePom(roots, dep.group, dep.artifact, dep.version, cache, depth + 1)
                map.putAll(dependencyManagementIndex(bom, roots, cache, depth + 1))
            } else {
                map[Key(dep.group, dep.artifact)] = dep
            }
        }
        return map
    }

    private fun parsePom(file: File): RawPom {
        val document = try {
            xmlFactory.newDocumentBuilder().parse(file)
        } catch (error: Exception) {
            throw ResolutionException("Не удалось разобрать POM ${file.path}: ${error.message}")
        }
        val root = document.documentElement ?: throw ResolutionException("Пустой POM: ${file.path}")
        fun childText(parent: Element, name: String): String? {
            val nodes = parent.childNodes
            for (index in 0 until nodes.length) {
                val node = nodes.item(index)
                if (node is Element && node.tagName == name) return node.textContent?.trim()
            }
            return null
        }
        fun children(parent: Element, name: String): List<Element> {
            val result = ArrayList<Element>()
            val nodes = parent.childNodes
            for (index in 0 until nodes.length) {
                val node = nodes.item(index)
                if (node is Element && node.tagName == name) result += node
            }
            return result
        }
        fun parseDependencies(container: Element?): List<RawDependency> {
            if (container == null) return emptyList()
            val deps = children(container, "dependency")
            return deps.mapNotNull { dep ->
                val group = childText(dep, "groupId") ?: return@mapNotNull null
                val artifact = childText(dep, "artifactId") ?: return@mapNotNull null
                val exclusions = children(dep, "exclusions").flatMap { exclusionsNode ->
                    children(exclusionsNode, "exclusion").mapNotNull { ex ->
                        val eg = childText(ex, "groupId") ?: return@mapNotNull null
                        val ea = childText(ex, "artifactId")
                        if (ea == null || ea == "*") eg else "$eg:$ea"
                    }
                }.toSet()
                RawDependency(
                    group = group,
                    artifact = artifact,
                    version = childText(dep, "version"),
                    type = childText(dep, "type") ?: "jar",
                    scope = childText(dep, "scope") ?: "compile",
                    optional = childText(dep, "optional")?.equals("true", true) == true,
                    exclusions = exclusions
                )
            }
        }
        val parentNode = children(root, "parent").firstOrNull()
        val propertiesNode = children(root, "properties").firstOrNull()
        val props = LinkedHashMap<String, String>()
        if (propertiesNode != null) {
            val nodes = propertiesNode.childNodes
            for (index in 0 until nodes.length) {
                val node = nodes.item(index)
                if (node is Element) props[node.tagName] = node.textContent?.trim().orEmpty()
            }
        }
        val depMgmtNode = children(root, "dependencyManagement").firstOrNull()
        return RawPom(
            group = childText(root, "groupId"),
            artifact = childText(root, "artifactId"),
            version = childText(root, "version"),
            packaging = childText(root, "packaging") ?: "jar",
            parentGroup = parentNode?.let { childText(it, "groupId") },
            parentArtifact = parentNode?.let { childText(it, "artifactId") },
            parentVersion = parentNode?.let { childText(it, "version") },
            properties = props,
            dependencyManagement = parseDependencies(depMgmtNode?.let { children(it, "dependencies").firstOrNull() }),
            dependencies = parseDependencies(children(root, "dependencies").firstOrNull())
        )
    }

    private val propertyRegex = Regex("""\$\{([^}]+)\}""")

    private fun interpolate(value: String, properties: Map<String, String>): String {
        var current = value
        repeat(10) {
            if (!current.contains("\${")) return current
            val replaced = propertyRegex.replace(current) { match ->
                properties[match.groupValues[1]] ?: match.value
            }
            if (replaced == current) return current
            current = replaced
        }
        return current
    }


    fun unpackLocalAar(aar: File, workDir: File, index: Int): ResolvedArtifact {
        if (!aar.isFile) throw ResolutionException("Локальный AAR не найден: ${aar.path}")
        val target = File(workDir, "local-aar-$index").apply { mkdirs() }
        extractZipSafely(aar, target)
        val classesJar = File(target, "classes.jar").takeIf { it.isFile }
            ?: throw ResolutionException("Локальный AAR ${aar.name} не содержит classes.jar")
        val libs = File(target, "libs").takeIf { it.isDirectory }
            ?.listFiles { f -> f.isFile && f.extension.equals("jar", true) }
            ?.sortedBy { it.name }.orEmpty()
        val res = File(target, "res").takeIf { it.isDirectory }?.let { listOf(it) }.orEmpty()
        val assets = File(target, "assets").takeIf { it.isDirectory }?.let { listOf(it) }.orEmpty()
        val jniRoot = File(target, "jni")
        val jni = LinkedHashMap<String, File>()
        if (jniRoot.isDirectory) {
            jniRoot.listFiles { f -> f.isDirectory }?.sortedBy { it.name }?.forEach { abiDir ->
                val merged = File(workDir, "local-jni-merged/${abiDir.name}").apply { mkdirs() }
                abiDir.listFiles()?.forEach { so ->
                    if (so.isFile) so.copyTo(File(merged, so.name), overwrite = true)
                }
                jni[abiDir.name] = merged
            }
        }
        return ResolvedArtifact(
            group = "local", artifact = aar.nameWithoutExtension, version = "0", packaging = "aar",
            file = aar, sha256 = sha256File(aar), classesJar = classesJar, libraryJars = libs,
            resourceDirs = res, assetDirs = assets, jniDirs = jni,
            manifest = File(target, "AndroidManifest.xml").takeIf { it.isFile },
            rTxt = File(target, "R.txt").takeIf { it.isFile }
        )
    }

    private fun unpackArtifact(
        key: Key,
        version: String,
        packaging: String,
        archive: File,
        aarRoot: File
    ): ResolvedArtifact {
        val digest = sha256File(archive)
        val sidecar = File(archive.path + ".sha256")
        if (sidecar.isFile) {
            val expected = sidecar.readText(Charsets.UTF_8).trim().split(Regex("\\s+")).firstOrNull().orEmpty()
            if (expected.isNotBlank() && !expected.equals(digest, true)) {
                throw ResolutionException("SHA-256 не совпал для ${archive.name}: ожидалось $expected, получено $digest")
            }
        }
        val isAar = archive.extension.equals("aar", true)
        if (!isAar) {
            return ResolvedArtifact(key.group, key.artifact, version, "jar", archive, digest,
                null, emptyList(), emptyList(), emptyList(), emptyMap(), null, null)
        }
        val target = File(aarRoot, "${key.group}_${key.artifact}_$version").apply { mkdirs() }
        extractZipSafely(archive, target)
        val classesJar = File(target, "classes.jar").takeIf { it.isFile }
            ?: throw ResolutionException("AAR ${archive.name} не содержит classes.jar")
        val libs = File(target, "libs").takeIf { it.isDirectory }
            ?.listFiles { f -> f.isFile && f.extension.equals("jar", true) }
            ?.sortedBy { it.name }.orEmpty()
        val res = File(target, "res").takeIf { it.isDirectory }?.let { listOf(it) }.orEmpty()
        val assets = File(target, "assets").takeIf { it.isDirectory }?.let { listOf(it) }.orEmpty()
        val jniRoot = File(target, "jni")
        val jni = LinkedHashMap<String, File>()
        if (jniRoot.isDirectory) {
            jniRoot.listFiles { f -> f.isDirectory }?.sortedBy { it.name }?.forEach { abiDir ->
                val names = abiDir.listFiles()?.joinToString { it.name }.orEmpty()
                if (names.isNotBlank()) {

                    val merged = File(aarRoot, "jni-merged/$abiDir.name").apply { mkdirs() }
                    abiDir.listFiles()?.forEach { so ->
                        if (so.isFile) so.copyTo(File(merged, so.name), overwrite = true)
                    }
                    jni[abiDir.name] = merged
                }
            }
        }
        val manifest = File(target, "AndroidManifest.xml").takeIf { it.isFile }
        val rTxt = File(target, "R.txt").takeIf { it.isFile }
        return ResolvedArtifact(
            group = key.group, artifact = key.artifact, version = version, packaging = "aar",
            file = archive, sha256 = digest, classesJar = classesJar, libraryJars = libs,
            resourceDirs = res, assetDirs = assets,
            jniDirs = jni, manifest = manifest, rTxt = rTxt
        )
    }

    private fun extractZipSafely(archive: File, target: File) {
        val targetRoot = target.canonicalFile
        ZipFile(archive).use { zip ->
            val entries = zip.entries()
            var count = 0
            var total = 0L
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                count++
                if (count > 20_000) throw ResolutionException("AAR содержит слишком много файлов: ${archive.name}")
                val normalized = entry.name.replace('\\', '/').trimEnd('/')
                if (normalized.isBlank()) continue
                val parts = normalized.split('/')
                if (normalized.startsWith("/") || parts.any { it.isEmpty() || it == "." || it == ".." }) {
                    throw ResolutionException("Небезопасный путь в AAR ${archive.name}: ${entry.name}")
                }
                val destination = File(targetRoot, normalized)
                if (!destination.canonicalPath.startsWith(targetRoot.path + File.separator)) {
                    throw ResolutionException("Путь выходит за папку распаковки AAR: ${entry.name}")
                }
                if (entry.isDirectory) {
                    destination.mkdirs()
                    continue
                }
                destination.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input ->
                    destination.outputStream().buffered(64 * 1024).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > 512L * 1024L * 1024L) {
                                throw ResolutionException("Распакованный AAR превышает 512 МиБ")
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }
        }
    }

    private fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
