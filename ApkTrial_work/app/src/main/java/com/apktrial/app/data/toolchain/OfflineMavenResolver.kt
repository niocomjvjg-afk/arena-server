package com.apktrial.app.data.toolchain

import org.w3c.dom.Element
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Offline Maven repository resolver for ApkTrial.
 *
 * Reads real Maven repository layout: group/artifact/version/artifact-version.pom,
 * .jar and .aar. It implements parent inheritance, property interpolation,
 * dependencyManagement, BOM imports, exclusions, scopes, transitive dependencies,
 * version conflict detection (nearest-wins), AAR unpacking (classes.jar, res,
 * assets, jni, AndroidManifest.xml, R.txt) and SHA-256 verification when a
 * .sha256 file exists next to an artifact.
 *
 * It never accesses the network. Missing POM or artifact files are hard errors.
 * No Android imports: the same code runs in host JVM tests.
 */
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

    private val includedScopes = setOf("compile", "runtime")
    private val xmlFactory: DocumentBuilderFactory = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = false
        isExpandEntityReferences = false
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
    }

    /** Converts ProjectAnalyzer dependencies into Maven requests. */
    fun requestsFrom(analyzer: List<ProjectAnalyzer.Dependency>): List<Request> =
        analyzer.mapNotNull { dependency ->
            if (dependency.configuration.startsWith("test") ||
                dependency.configuration.startsWith("androidTest")) return@mapNotNull null
            val group = dependency.group ?: return@mapNotNull null
            val artifact = dependency.artifact ?: return@mapNotNull null
            Request(group, artifact, dependency.version, dependency.configuration)
        }

    /**
     * Resolves [requests] only from [repositories]. Every repository is a local Maven
     * root. AAR/JAR archives are unpacked into [workDir]/maven. The returned classpath,
     * resource, asset and JNI directories are real files ready for the compilers.
     */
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
            val version = platform.version ?: throw ResolutionException(
                "BOM ${platform.group}:${platform.artifact} указан без версии"
            )
            val bom = effectivePom(roots, platform.group, platform.artifact, version, pomCache, 0)
            for ((key, dep) in dependencyManagementIndex(bom, roots, pomCache, 0)) {
                if (!dep.version.isNullOrBlank()) managedVersions[key] = interpolate(dep.version!!, bom.properties)
            }
        }
        // Project BOMs may declare versions for versionless dependencies in build.gradle.
        for (platform in platformRequests) {
            val version = platform.version ?: continue
            val bom = effectivePom(roots, platform.group, platform.artifact, version, pomCache, 0)
            val direct = linkedMapOf<String, String>()
            for ((key, dep) in dependencyManagementIndex(bom, roots, pomCache, 0)) {
                if (!dep.version.isNullOrBlank()) direct[key.toString()] = interpolate(dep.version!!, bom.properties)
            }
            managedVersions.putAll(managedVersions)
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
            val version = request.version?.takeIf { it.isNotBlank() } ?: managedVersions[key]
                ?: throw ResolutionException(
                    "Не указана версия зависимости $key; BOM (platform) в offline repository её не задаёт. " +
                        "Динамические версии не поддерживаются offline"
                )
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
            val pom = effectivePom(roots, item.key.group, item.key.artifact, item.version, pomCache, 0)
            log("Maven: ${item.key.group}:${item.key.artifact}:${item.version} (${pom.packaging}, ${item.scope})")

            val archive = resolveArchive(roots, item.key, item.version, pom.packaging) ?: run {
                if (pom.packaging == "pom") null else throw ResolutionException(
                    "Offline-артефакт не найден: ${item.key.group}:${item.key.artifact}:${item.version} " +
                        "(${pom.packaging}) в ${roots.joinToString { it.path }}"
                )
            }
            if (archive != null) {
                val resolvedArtifact = unpackArtifact(item.key, item.version, pom.packaging, archive, aarRoot)
                artifactByKey[item.key] = resolvedArtifact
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
                val version = interpolate(dependency.version ?: managed?.version ?: "", pom.properties)
                if (version.isBlank()) {
                    warnings += "Не удалось определить версию ${depKey} (родитель ${item.key}:${item.version}); зависимость пропущена"
                    continue
                }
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

    private fun mapScope(scope: String?): String? = when (scope?.trim()?.lowercase().orEmpty()) {
        "", "compile", "implementation", "api" -> "compile"
        "runtime", "runtimeonly" -> "runtime"
        "test", "testimplementation", "androidtestimplementation", "provided", "system", "import" -> null
        else -> null
    }

    private fun isExcluded(key: Key, exclusions: Set<String>): Boolean =
        exclusions.any { it == key.toString() || it == key.group }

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
        // Some POMs use packaging "jar" but only an AAR is present in the offline repo.
        if (extension == "jar") {
            val aar = File(roots[0], "${key.group.replace('.', '/')}/${key.artifact}/$version/${key.artifact}-$version.aar")
            if (aar.isFile) return aar
        }
        return null
    }

    private fun resolveArchive(roots: List<File>, key: Key, version: String, packaging: String): File? {
        val relative = "${key.group.replace('.', '/')}/${key.artifact}/$version"
        val candidates = when (packaging) {
            "aar" -> listOf("aar")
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
            ?: throw ResolutionException(
                "Offline POM не найден: $group:$artifact:$version " +
                    "(ожидался ${group.replace('.', '/')}/$artifact/$version/$artifact-$version.pom)"
            )
        val raw = parsePom(file)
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
        // Later entries override earlier ones, as in Maven dependencyManagement.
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

    /** Unpacks a local project AAR outside a Maven repository (libs directory). */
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
                    // Multiple AARs can contribute different .so files to one ABI. Extract to per-ABI merge dir.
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
