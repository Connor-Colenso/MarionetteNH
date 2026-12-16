/*
 * Full pack test environment.
 *
 * Downloads a GTNH daily build (https://github.com/GTNewHorizons/GTNH-Daily-Builds), swaps this mod's
 * reobfuscated jar into it and launches the whole pack. Mod agnostic: anything built with gtnhconvention can
 * use it via `apply(from = "gradle/fullpack.gradle.kts")`.
 *
 * Tasks:
 *   runFullPackClient   Java 8 client from the mmcprism-java8 zip, launched like runObfClient
 *   runFullPackClient17 Java 17+ client from the mmcprism-java17 zip, launched the way Prism would from the zip's
 *                       patches, with the libraries they name downloaded into the cache below
 *   runFullPackServer   Java 17+ server from the server-java17 zip, launched via lwjgl3ify-forgePatches
 *
 * Both are JavaExec tasks: use --debug-jvm or IntelliJ's Debug action on the Gradle task to attach a debugger.
 *
 * Properties (-P on the command line or in gradle.properties / ~/.gradle/gradle.properties):
 *   fullPack.tag          Daily tag to use, e.g. daily-2026-10-12+784. Default: whatever is installed,
 *                         or the latest daily if nothing is installed yet.
 *   fullPack.update       true to switch to the latest daily.
 *   fullPack.extraMods    Comma separated jar paths to inject as well, e.g. a local build of a dependency.
 *   fullPack.selfJar      A built jar of this mod to inject instead of building reobfJar from the working tree.
 *                         Marionette's own release CLI passes its release's jar here.
 *   fullPack.removeMods   Comma separated regexes; pack jars whose file name matches are disabled.
 *   fullPack.dir          Instance root. Default: run/fullpack
 *   fullPack.xmx          Max heap. Default: 6G
 *   fullPack.jvmArgs      Extra JVM args, space separated.
 *   fullPack.serverJava   Java version for the server. Default: 21
 *   fullPack.clientJava   Java version for runFullPackClient17. Default: 21
 *   fullPack.acceptEula   true to write eula=true for the server, signifying you accept the Minecraft EULA.
 *   fullPack.repo         GitHub repo to pull releases from. Default: GTNewHorizons/GTNH-Daily-Builds
 *
 * Pack jars sharing a modid (from mcmod.info) or a file name stem with an injected jar are moved to
 * <instance>/.fullpack/disabled-mods and restored on the next run, so removing an extra mod is reversible.
 * Downloads are cached in ~/.gradle/caches/gtnh-fullpack, shared by every project that uses this script.
 */

import com.gtnewhorizons.retrofuturagradle.minecraft.RunMinecraftTask
import com.gtnewhorizons.retrofuturagradle.util.Distribution
import groovy.json.JsonSlurper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.util.zip.ZipFile
import javax.inject.Inject
import org.gradle.process.ExecOperations

abstract class SetupFullPackTask : DefaultTask() {
    @get:Input
    abstract val repo: Property<String>

    /** Regex matched against release asset names to pick the zip for this side. */
    @get:Input
    abstract val assetPattern: Property<String>

    @get:Input
    @get:Optional
    abstract val requestedTag: Property<String>

    @get:Input
    abstract val update: Property<Boolean>

    @get:Internal
    abstract val cacheDir: DirectoryProperty

    @get:Internal
    abstract val instanceDir: DirectoryProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun setup() {
        val instance = instanceDir.get().asFile
        val marker = File(instance, ".fullpack/tag")
        val installed = if (marker.isFile) marker.readText().trim() else null

        // Created here rather than held in a field: task fields end up in the configuration cache.
        val http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()
        val release: Map<*, *>? = when {
            requestedTag.isPresent -> fetchRelease(http, "tags/" + encode(requestedTag.get()))
            update.get() || installed == null -> fetchRelease(http, "latest")
            else -> null
        }
        val tag = release?.get("tag_name") as String? ?: installed!!
        if (tag == installed) {
            logger.lifecycle("Full pack: using installed $tag in $instance")
            // Installed before the launch files were kept: take them from the cached zip if it's still there
            if (!File(instance, PRISM_DIR).isDirectory) {
                val pattern = Regex(assetPattern.get())
                cacheDir.get().asFile.listFiles()
                    ?.firstOrNull { pattern.containsMatchIn(it.name) && it.name.contains(tag) }
                    ?.let { extract(it, instance, keepExisting = true, launchFilesOnly = true) }
            }
            return
        }

        val pattern = Regex(assetPattern.get())
        val asset = (release!!["assets"] as List<*>).map { it as Map<*, *> }
            .firstOrNull { pattern.containsMatchIn(it["name"] as String) }
            ?: throw GradleException("Release $tag has no asset matching ${pattern.pattern}")
        val zip = download(http, asset)

        logger.lifecycle("Full pack: installing $tag into $instance")
        val firstInstall = installed == null
        // Mods and libraries are replaced wholesale; everything else is overwritten file by file so saves survive.
        listOf("mods", "libraries", ".fullpack").forEach { File(instance, it).deleteRecursively() }
        extract(zip, instance, keepExisting = !firstInstall)
        if (firstInstall) configureServerForLocalUse(instance)

        marker.parentFile.mkdirs()
        marker.writeText(tag)
        logger.lifecycle("Full pack: $tag ready")
    }

    private fun encode(s: String) = java.net.URLEncoder.encode(s, Charsets.UTF_8)

    private fun request(url: String): HttpRequest.Builder {
        val builder = HttpRequest.newBuilder(URI(url)).header("User-Agent", "gtnh-fullpack-gradle")
        System.getenv("GITHUB_TOKEN")?.takeIf { it.isNotBlank() && url.startsWith("https://api.github.com/") }
            ?.let { builder.header("Authorization", "Bearer $it") }
        return builder
    }

    private fun fetchRelease(http: HttpClient, path: String): Map<*, *> {
        val url = "https://api.github.com/repos/${repo.get()}/releases/$path"
        val response = http.send(
            request(url).header("Accept", "application/vnd.github+json").build(),
            HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() != 200) {
            throw GradleException("GitHub API returned ${response.statusCode()} for $url: ${response.body().take(300)}")
        }
        return JsonSlurper().parseText(response.body()) as Map<*, *>
    }

    private fun download(http: HttpClient, asset: Map<*, *>): File {
        val name = asset["name"] as String
        val size = (asset["size"] as Number).toLong()
        val sha256 = (asset["digest"] as String?)?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
        val dir = cacheDir.get().asFile.apply { mkdirs() }
        val target = File(dir, name)
        if (target.isFile && target.length() == size) return target

        val part = File(dir, "$name.part")
        logger.lifecycle("Full pack: downloading $name (${size / (1024 * 1024)} MiB)")
        val response = http.send(
            request(asset["browser_download_url"] as String).build(), HttpResponse.BodyHandlers.ofInputStream())
        if (response.statusCode() != 200) throw GradleException("Download of $name failed: HTTP ${response.statusCode()}")
        val digest = MessageDigest.getInstance("SHA-256")
        response.body().use { input ->
            part.outputStream().buffered(1 shl 20).use { output ->
                val buffer = ByteArray(1 shl 16)
                var done = 0L
                var lastReported = -1L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    digest.update(buffer, 0, read)
                    done += read
                    val percent = done * 100 / size
                    if (percent / 10 != lastReported) {
                        lastReported = percent / 10
                        logger.lifecycle("Full pack: $percent%")
                    }
                }
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (part.length() != size || (sha256 != null && sha256 != actual)) {
            val got = part.length()
            part.delete()
            throw GradleException("Download of $name is corrupt (size $got/$size, sha256 $actual, expected $sha256)")
        }
        // Only keep the current zip for this side, they are ~700 MiB each.
        val pattern = Regex(assetPattern.get())
        dir.listFiles()?.filter { it.name != name && pattern.containsMatchIn(it.name) }?.forEach { it.delete() }
        part.renameTo(target)
        return target
    }

    private fun extract(zip: File, instance: File, keepExisting: Boolean, launchFilesOnly: Boolean = false) {
        val root = instance.canonicalFile
        ZipFile(zip).use { zf ->
            // Prism zips nest the game dir as "<instance name>/.minecraft/", server zips are flat.
            val nested = zf.entries().asSequence().any { "/.minecraft/" in it.name }
            for (entry in zf.entries()) {
                // Prism's launch recipe (patches, mmc-pack.json and the libraries it ships) sits next to .minecraft
                val launchFile = nested && "/.minecraft/" !in entry.name &&
                    entry.name.substringAfter('/', "").let {
                        it.startsWith("patches/") || it.startsWith("libraries/") || it == "mmc-pack.json"
                    }
                val path = when {
                    launchFile -> PRISM_DIR + "/" + entry.name.substringAfter('/')
                    launchFilesOnly -> ""
                    nested -> entry.name.substringAfter("/.minecraft/", "")
                    else -> entry.name
                }
                if (path.isEmpty()) continue
                val out = File(root, path).canonicalFile
                if (!out.toPath().startsWith(root.toPath())) throw GradleException("Bad zip entry ${entry.name}")
                if (entry.isDirectory) {
                    out.mkdirs()
                    continue
                }
                if (keepExisting && out.exists() && out.name in USER_FILES) continue
                out.parentFile.mkdirs()
                zf.getInputStream(entry).use { input -> out.outputStream().use { input.copyTo(it) } }
            }
        }
    }

    /** A dev client logs in offline as "Developer", so the server has to accept it. */
    private fun configureServerForLocalUse(instance: File) {
        val properties = File(instance, "server.properties")
        if (!properties.isFile) return
        properties.writeText(
            properties.readText()
                .replace(Regex("(?m)^online-mode=.*$"), "online-mode=false")
                .replace(Regex("(?m)^white-list=.*$"), "white-list=false"))
    }

    companion object {
        /** Where a Prism zip's launch recipe is kept, for runFullPackClient17. */
        const val PRISM_DIR = ".fullpack/prism"

        /** Files a player or server admin edits; never overwritten when updating to a new daily. */
        val USER_FILES = setOf(
            "options.txt", "optionsof.txt", "optionsshaders.txt", "servers.dat", "eula.txt", "server.properties",
            "ops.json", "whitelist.json", "banned-ips.json", "banned-players.json", "usercache.json",
            "usernamecache.json")
    }
}

abstract class PrepareFullPackModsTask : DefaultTask() {
    @get:InputFiles
    abstract val injectedMods: ConfigurableFileCollection

    @get:Input
    abstract val removePatterns: ListProperty<String>

    @get:Internal
    abstract val instanceDir: DirectoryProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun prepare() {
        val instance = instanceDir.get().asFile
        val mods = File(instance, "mods")
        val disabled = File(instance, ".fullpack/disabled-mods")
        val injectedList = File(instance, ".fullpack/injected")

        // Undo the previous run so the pack is pristine again.
        if (injectedList.isFile) injectedList.readLines().filter { it.isNotBlank() }.forEach { File(mods, it).delete() }
        disabled.walkBottomUp().filter { it.isFile }.forEach { file ->
            val dest = File(mods, file.relativeTo(disabled).path)
            dest.parentFile.mkdirs()
            file.renameTo(dest)
        }
        disabled.deleteRecursively()

        val jars = injectedMods.files.filter { it.isFile && it.name.endsWith(".jar") }
        if (jars.isEmpty()) throw GradleException("Full pack: no mod jars to inject")
        val modIds = jars.flatMap { modIds(it) }.toSet()
        val stems = jars.map { stem(it.name) }.toSet()
        val patterns = removePatterns.get().map { Regex(it) }

        mods.walkTopDown().filter { it.isFile && it.name.endsWith(".jar") }.toList().forEach { jar ->
            val reason = when {
                patterns.any { it.containsMatchIn(jar.name) } -> "fullPack.removeMods"
                stem(jar.name) in stems -> "same name"
                else -> modIds(jar).intersect(modIds).takeIf { it.isNotEmpty() }?.let { "modid ${it.joinToString()}" }
            } ?: return@forEach
            val dest = File(disabled, jar.relativeTo(mods).path)
            dest.parentFile.mkdirs()
            jar.renameTo(dest)
            logger.lifecycle("Full pack: disabled ${jar.name} ($reason)")
        }

        jars.forEach { jar ->
            jar.copyTo(File(mods, jar.name), overwrite = true)
            logger.lifecycle("Full pack: injected ${jar.name}")
        }
        injectedList.parentFile.mkdirs()
        injectedList.writeText(jars.joinToString("\n") { it.name })
    }

    /** "gregtech-5.09.54.221.jar" -> "gregtech", "CoFHCore-[1.7.10]3.1.4-329.jar" -> "cofhcore" */
    private fun stem(name: String) = name.removeSuffix(".jar").split(Regex("[-_+\\[ ]\\[?\\d")).first().lowercase()

    private fun modIds(jar: File): Set<String> = try {
        ZipFile(jar).use { zf ->
            val info = zf.getEntry("mcmod.info") ?: return emptySet()
            val text = zf.getInputStream(info).bufferedReader().readText()
            Regex("\"modid\"\\s*:\\s*\"([^\"]+)\"").findAll(text).map { it.groupValues[1].lowercase() }.toSet()
        }
    } catch (e: java.io.IOException) {
        emptySet()
    }
}

/**
 * Starts a client from a Prism zip's launch files (see [PrismLaunch]). A task of its own rather than a JavaExec: the
 * classpath and main class are only known once setup has run, and a JavaExec with the configuration cache ignores a
 * main class set while it runs.
 */
abstract class RunPrismClientTask : DefaultTask() {
    @get:Inject
    abstract val execOperations: ExecOperations

    @get:Internal
    abstract val prismDir: DirectoryProperty

    @get:Internal
    abstract val libraryCache: DirectoryProperty

    @get:Internal
    abstract val assetsDir: DirectoryProperty

    @get:Nested
    abstract val javaLauncher: Property<JavaLauncher>

    @get:Input
    abstract val maxHeap: Property<String>

    @get:Input
    abstract val extraJvmArgs: ListProperty<String>

    @get:Input
    abstract val username: Property<String>

    /** The game folder. Plain, so marionette launch --instance can point it at another folder. */
    @get:Internal
    var workingDir: File = File(".")

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun run() {
        val gameDir = workingDir.absoluteFile
        val launch = PrismLaunch.resolve(
            prismDir.get().asFile, libraryCache.get().asFile, gameDir, assetsDir.get().asFile, username.get(), logger)
        val java = javaLauncher.get().executablePath.asFile.absolutePath
        val command = listOf("-Xms" + maxHeap.get(), "-Xmx" + maxHeap.get(), "-Dfml.readTimeout=180") +
            launch.jvmArgs + extraJvmArgs.get() +
            listOf("-cp", launch.classpath.joinToString(File.pathSeparator) { it.absolutePath }, launch.mainClass) +
            launch.gameArgs
        logger.lifecycle("Full pack: starting ${launch.mainClass} with ${launch.classpath.size} jars on $java")
        val result = execOperations.exec {
            executable = java
            workingDir(gameDir)
            args(command)
            isIgnoreExitValue = true
        }
        logger.lifecycle("Full pack: the game exited with ${result.exitValue}")
    }
}

/**
 * Builds the launch Prism would make from a Prism zip's patches: classpath, JVM arguments, main class and game
 * arguments. Libraries come from the URLs in the patches, checked against their sha1 and cached in [libraries], so it
 * needs no launcher installed. Later components override earlier ones by group and artifact, as in Prism, so Forge's
 * Guava replaces Minecraft's.
 */
class PrismLaunch(
    val classpath: List<File>, val jvmArgs: List<String>, val mainClass: String, val gameArgs: List<String>) {
    companion object {
        fun resolve(
            prism: File, libraries: File, gameDir: File, assets: File, username: String, logger: org.gradle.api.logging.Logger
        ): PrismLaunch {
            val patchDir = File(prism, "patches")
            if (!patchDir.isDirectory) {
                throw GradleException("No Prism launch files in $prism. Run with -PfullPack.update=true to reinstall the daily")
            }
            val slurper = JsonSlurper()
            // In the order mmc-pack.json lists the components, as Prism does
            val pack = File(prism, "mmc-pack.json")
            val components = if (!pack.isFile) emptyList() else
                ((slurper.parse(pack) as Map<*, *>)["components"] as List<*>).map { (it as Map<*, *>)["uid"] as String }
            val patches = patchDir.listFiles { f -> f.name.endsWith(".json") }!!
                .map { slurper.parse(it) as Map<*, *> }
                .sortedWith(compareBy(
                    { components.indexOf(it["uid"]).let { i -> if (i < 0) Int.MAX_VALUE else i } },
                    { (it["order"] as Number?)?.toInt() ?: 0 }))
            val os = System.getProperty("os.name").lowercase().let {
                when {
                    it.contains("win") -> "windows"
                    it.contains("mac") -> "osx"
                    else -> "linux"
                }
            }
            val arm = System.getProperty("os.arch").lowercase().let { it.contains("aarch64") || it.contains("arm64") }
            val http = java.net.http.HttpClient.newBuilder().followRedirects(java.net.http.HttpClient.Redirect.NORMAL).build()

            val byArtifact = LinkedHashMap<String, File>()
            val shipped = ArrayList<File>()
            for (patch in patches) {
                @Suppress("UNCHECKED_CAST")
                val libs = ((patch["libraries"] ?: emptyList<Any>()) as List<Map<*, *>>) +
                    ((patch["+libraries"] ?: emptyList<Any>()) as List<Map<*, *>>)
                for (lib in libs) {
                    if (!allowed(lib["rules"] as List<*>?, os, arm)) continue
                    val name = lib["name"] as String
                    val parts = name.split(':')
                    if (!nativesMatch(parts[1], os, arm)) continue
                    val artifact = (lib["downloads"] as Map<*, *>?)?.get("artifact") as Map<*, *>?
                    val file = when {
                        artifact != null -> fetch(http, artifact, File(libraries, mavenPath(parts)), logger)
                        // Shipped in the zip's libraries folder, like lwjgl3ify's forgePatches
                        lib["downloads"] == null -> File(prism, "libraries/" + parts[1] + "-" + parts[2] +
                            (if (parts.size > 3) "-" + parts[3] else "") + ".jar")
                            .also { if (!it.isFile) throw GradleException("$name isn't in the zip's libraries ($it)") }
                        // Classifier-only natives of LWJGL 2, which a Java 17+ launch doesn't use
                        else -> continue
                    }
                    if (lib["downloads"] == null) shipped.add(file)
                    else byArtifact[parts[0] + ":" + parts[1] + ":" + (if (parts.size > 3) parts[3] else "")] = file
                }
            }
            val minecraft = patches.first { it["uid"] == "net.minecraft" }
            val mainJar = minecraft["mainJar"] as Map<*, *>
            val jar = fetch(
                http, (mainJar["downloads"] as Map<*, *>)["artifact"] as Map<*, *>,
                File(libraries, mavenPath((mainJar["name"] as String).split(':'))), logger)

            val jvm = patches.flatMap { (it["+jvmArgs"] as List<*>?)?.map { a -> a.toString() } ?: emptyList() }
            val main = patches.mapNotNull { it["mainClass"] as String? }.last()
            val assetIndex = (minecraft["assetIndex"] as Map<*, *>?)?.get("id") as String? ?: "1.7.10"
            val values = mapOf(
                "auth_player_name" to username, "version_name" to (minecraft["version"] as String? ?: "1.7.10"),
                "game_directory" to gameDir.absolutePath, "assets_root" to assets.absolutePath,
                "assets_index_name" to assetIndex, "auth_uuid" to "0", "auth_access_token" to "0",
                "user_properties" to "{}", "user_type" to "legacy")
            val game = (minecraft["minecraftArguments"] as String).split(' ').filter { it.isNotBlank() }
                .map { arg -> Regex("\\$\\{(\\w+)}").replace(arg) { values[it.groupValues[1]] ?: it.value } }
                .toMutableList()
            patches.flatMap { (it["+tweakers"] as List<*>?) ?: emptyList<Any>() }
                .forEach { game += listOf("--tweakClass", it.toString()) }
            return PrismLaunch(shipped + byArtifact.values + jar, jvm, main, game)
        }

        /** Prism's rules: the last one that applies wins, os names like windows, windows-arm64, osx, linux. */
        private fun allowed(rules: List<*>?, os: String, arm: Boolean): Boolean {
            if (rules.isNullOrEmpty()) return true
            var allow = false
            for (rule in rules.map { it as Map<*, *> }) {
                val name = (rule["os"] as Map<*, *>?)?.get("name") as String?
                if (name == null || name == os || name == "$os-arm64" && arm) allow = rule["action"] == "allow"
            }
            return allow
        }

        /** LWJGL 3 ships a natives jar per os and arch, only this machine's goes on the classpath. */
        private fun nativesMatch(artifact: String, os: String, arm: Boolean): Boolean {
            val natives = Regex("natives-(windows|linux|macos|osx|freebsd)(?:-(.+))?$").find(artifact) ?: return true
            val nativeOs = natives.groupValues[1].let { if (it == "macos") "osx" else it }
            val arch = natives.groupValues[2]
            return nativeOs == os && (if (arm) arch == "arm64" else arch.isEmpty())
        }

        private fun mavenPath(parts: List<String>): String {
            val (group, artifact, version) = parts
            val classifier = if (parts.size > 3) "-" + parts[3] else ""
            return group.replace('.', '/') + "/$artifact/$version/$artifact-$version$classifier.jar"
        }

        private fun fetch(
            http: java.net.http.HttpClient, artifact: Map<*, *>, target: File, logger: org.gradle.api.logging.Logger
        ): File {
            val sha1 = artifact["sha1"] as String?
            if (target.isFile && (sha1 == null || sha1Of(target) == sha1)) return target
            val url = artifact["url"] as String
            logger.lifecycle("Full pack: downloading $url")
            target.parentFile.mkdirs()
            val part = File(target.parentFile, target.name + ".part")
            val response = http.send(
                java.net.http.HttpRequest.newBuilder(URI(url)).header("User-Agent", "gtnh-fullpack-gradle").build(),
                java.net.http.HttpResponse.BodyHandlers.ofFile(part.toPath()))
            if (response.statusCode() != 200) {
                part.delete()
                throw GradleException("Download of $url failed: HTTP ${response.statusCode()}")
            }
            if (sha1 != null && sha1Of(part) != sha1) {
                part.delete()
                throw GradleException("Download of $url is corrupt, sha1 isn't $sha1")
            }
            java.nio.file.Files.move(
                part.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            return target
        }

        private fun sha1Of(file: File): String {
            val digest = MessageDigest.getInstance("SHA-1")
            file.inputStream().use { input ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

fun fullPackProperty(name: String) = providers.gradleProperty("fullPack.$name")

val fullPackDir = layout.projectDirectory.dir(fullPackProperty("dir").getOrElse("run/fullpack"))
val fullPackCache = File(gradle.gradleUserHomeDir, "caches/gtnh-fullpack")
val fullPackXmx = fullPackProperty("xmx").getOrElse("6G")
val fullPackJvmArgs = fullPackProperty("jvmArgs").getOrElse("").split(' ').filter { it.isNotBlank() }
val fullPackGroup = "full pack"

fun registerFullPackSide(side: String, assetPattern: String): TaskProvider<PrepareFullPackModsTask> {
    val instance = fullPackDir.dir(side)
    val setup = tasks.register<SetupFullPackTask>("setupFullPack$side") {
        group = fullPackGroup
        description = "Downloads and installs the GTNH daily $side"
        repo.set(fullPackProperty("repo").orElse("GTNewHorizons/GTNH-Daily-Builds"))
        this.assetPattern.set(assetPattern)
        requestedTag.set(fullPackProperty("tag"))
        update.set(fullPackProperty("update").map { it.toBoolean() }.orElse(false))
        cacheDir.set(fullPackCache)
        instanceDir.set(instance)
    }
    return tasks.register<PrepareFullPackModsTask>("prepareFullPack$side") {
        group = fullPackGroup
        description = "Injects this mod into the GTNH daily $side"
        dependsOn(setup)
        val selfJar = fullPackProperty("selfJar").orNull
        if (selfJar != null) injectedMods.from(selfJar) else injectedMods.from(tasks.named("reobfJar"))
        injectedMods.from(fullPackProperty("extraMods").map { mods -> mods.split(',').filter { it.isNotBlank() } }.orElse(emptyList()))
        removePatterns.set(fullPackProperty("removeMods").map { it.split(',').filter { p -> p.isNotBlank() } }
            .orElse(emptyList()))
        instanceDir.set(instance)
    }
}

val prepareFullPackClient = registerFullPackSide("Client", "-mmcprism-java8\\.zip$")
val prepareFullPackServer = registerFullPackSide("Server", "-server-java17-\\d+\\.zip$")
val prepareFullPackClient17 = registerFullPackSide("Client17", "-mmcprism-java17-\\d+\\.zip$")

tasks.register<RunMinecraftTask>("runFullPackClient", Distribution.CLIENT).configure {
    setup(project)
    group = fullPackGroup
    description = "Runs the GTNH daily client (Java 8) with this mod"
    val obfClient = tasks.named<RunMinecraftTask>("runObfClient").get()
    dependsOn(prepareFullPackClient, "downloadVanillaJars", "downloadVanillaAssets")
    workingDir = fullPackDir.dir("Client").asFile
    classpath(obfClient.classpath)
    mainClass.set("net.minecraft.launchwrapper.Launch")
    // Only what a real launcher passes: the pack brings its own mixin/coremod loaders, and the dev
    // environment's extra tweakers and JVM flags (mixin debug export etc.) don't belong here.
    tweakClasses.set(listOf("cpw.mods.fml.common.launcher.FMLTweaker"))
    mcExtExtraRunJvmArguments.set(emptyList())
    extraJvmArgs.set(fullPackJvmArgs)
    maxHeapSize = fullPackXmx
}

tasks.register<RunPrismClientTask>("runFullPackClient17") {
    group = fullPackGroup
    description = "Runs the GTNH daily client (Java 17+) with this mod, as Prism would"
    dependsOn(prepareFullPackClient17, "downloadVanillaAssets")
    workingDir = fullPackDir.dir("Client17").asFile
    prismDir.set(fullPackDir.dir("Client17/" + SetupFullPackTask.PRISM_DIR))
    libraryCache.set(File(fullPackCache, "libraries"))
    assetsDir.set(File(gradle.gradleUserHomeDir, "caches/retro_futura_gradle/assets"))
    javaLauncher.set(project.extensions.getByType<JavaToolchainService>().launcherFor {
        languageVersion.set(JavaLanguageVersion.of(fullPackProperty("clientJava").getOrElse("21")))
    })
    maxHeap.set(fullPackXmx)
    extraJvmArgs.set(fullPackJvmArgs)
    username.set("Developer")
}

tasks.register<JavaExec>("runFullPackServer") {
    group = fullPackGroup
    description = "Runs the GTNH daily server (Java 17+) with this mod"
    dependsOn(prepareFullPackServer)
    val instance = fullPackDir.dir("Server").asFile
    val acceptEula = fullPackProperty("acceptEula").map { it.toBoolean() }.getOrElse(false)
    workingDir = instance
    javaLauncher.set(project.extensions.getByType<JavaToolchainService>().launcherFor {
        languageVersion.set(JavaLanguageVersion.of(fullPackProperty("serverJava").getOrElse("21")))
    })
    // Equivalent of the pack's `java @java9args.txt -jar lwjgl3ify-forgePatches.jar nogui`. JavaExec can't do -jar,
    // the manifest's Class-Path still applies when the jar is on the classpath and Main-Class is read in doFirst.
    val launcherJar = File(instance, "lwjgl3ify-forgePatches.jar")
    classpath(launcherJar)
    mainClass.set("me.eigenraven.lwjgl3ify.rfb.entry.ServerMain")
    minHeapSize = fullPackXmx
    maxHeapSize = fullPackXmx
    jvmArgs("-Dfml.readTimeout=180", "-Duser.language=en", "@" + File(instance, "java9args.txt").absolutePath)
    jvmArgs(fullPackJvmArgs)
    args("nogui")
    standardInput = System.`in`
    doFirst {
        java.util.jar.JarFile(launcherJar).use { jar ->
            jar.manifest?.mainAttributes?.getValue("Main-Class")?.let { mainClass.set(it) }
        }
        val eula = File(instance, "eula.txt")
        if (acceptEula) eula.writeText("eula=true\n")
        if (!eula.isFile || !eula.readText().contains(Regex("(?m)^eula=true"))) {
            throw GradleException(
                "Set eula=true in $eula, or pass -PfullPack.acceptEula=true, to accept the Minecraft EULA " +
                    "(https://aka.ms/MinecraftEULA)")
        }
    }
}
