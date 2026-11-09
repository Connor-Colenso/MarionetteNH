
plugins {
    id("com.gtnewhorizons.gtnhconvention")
}

tasks.test {
    useJUnitPlatform()
}

// -Pmarionette.jvmArgs="-Dfile.encoding=Cp1252" and friends, for dev launches.
val marionetteJvmArgs = providers.gradleProperty("marionette.jvmArgs").getOrElse("").split(' ').filter { it.isNotBlank() }
tasks.withType<com.gtnewhorizons.retrofuturagradle.minecraft.RunMinecraftTask>().configureEach {
    extraJvmArgs.addAll(marionetteJvmArgs)
}

// runFullPackClient / runFullPackServer: test against a GTNH daily build
apply(from = "gradle/fullpack.gradle.kts")

val mainOutput = the<SourceSetContainer>()["main"].output

// The CLI is plain Java with no game classes, so it needs nothing but these two packages.
val cliJar = tasks.register<Jar>("cliJar") {
    group = "marionette"
    description = "Builds build/cli/marionette.jar, used by bin/marionette"
    from(mainOutput) {
        include("com/gtnewhorizons/marionettenh/command/**")
        include("com/gtnewhorizons/marionettenh/cli/**")
    }
    archiveFileName.set("marionette.jar")
    destinationDirectory.set(layout.buildDirectory.dir("cli"))
    manifest {
        attributes("Main-Class" to "com.gtnewhorizons.marionettenh.cli.Main")
    }
}

tasks.named("assemble") {
    dependsOn(cliJar)
}

tasks.register<JavaExec>("generateDocs") {
    group = "marionette"
    description = "Regenerates docs/commands.md from the command table"
    classpath = mainOutput
    mainClass.set("com.gtnewhorizons.marionettenh.command.GenerateDocs")
    args(layout.projectDirectory.file("docs/commands.md").asFile.absolutePath)
}
