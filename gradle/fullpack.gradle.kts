/*
 * Full pack test environment.
 *
 * Downloads a GTNH daily build (https://github.com/GTNewHorizons/GTNH-Daily-Builds), swaps this mod's
 * reobfuscated jar into it and launches the whole pack. Mod agnostic: anything built with gtnhconvention can
 * use it via `apply(from = "gradle/fullpack.gradle.kts")`.
 *
 * Tasks:
 *   runFullPackClient   Java 8 client from the mmcprism-java8 zip, launched like runObfClient
 *   runFullPackServer   Java 17+ server from the server-java17 zip, launched via lwjgl3ify-forgePatches
 *
 * Both are JavaExec tasks: use --debug-jvm or IntelliJ's Debug action on the Gradle task to attach a debugger.
 *
 * Properties (-P on the command line or in gradle.properties / ~/.gradle/gradle.properties):
 *   fullPack.tag          Daily tag to use, e.g. daily-2026-10-12+784. Default: whatever is installed,
 *                         or the latest daily if nothing is installed yet.
 *   fullPack.update       true to switch to the latest daily.
 *   fullPack.extraMods    Comma separated jar paths to inject as well, e.g. a local build of a dependency.
 *   fullPack.removeMods   Comma separated regexes; pack jars whose file name matches are disabled.
 *   fullPack.dir          Instance root. Default: run/fullpack
 *   fullPack.xmx          Max heap. Default: 6G
 *   fullPack.jvmArgs      Extra JVM args, space separated.
 *   fullPack.serverJava   Java version for the server. Default: 21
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

    private fun extract(zip: File, instance: File, keepExisting: Boolean) {
        val root = instance.canonicalFile
        ZipFile(zip).use { zf ->
            // Prism zips nest the game dir as "<instance name>/.minecraft/", server zips are flat.
            val nested = zf.entries().asSequence().any { "/.minecraft/" in it.name }
            for (entry in zf.entries()) {
                val path = if (nested) entry.name.substringAfter("/.minecraft/", "") else entry.name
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
        injectedMods.from(tasks.named("reobfJar"))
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
