package com.gtnewhorizons.marionettenh.cli.launch;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipFile;

import com.gtnewhorizons.marionettenh.cli.Release;
import com.gtnewhorizons.marionettenh.session.LaunchRecord;

/**
 * launch --install: puts the Marionette mod jar that goes with this CLI into the game's mods/, the -dev one for a dev
 * run and the reobfuscated one for a pack, and takes out any other Marionette jar there so an old copy can't load. A
 * release CLI (bin/marionette) brings its own release's jars, a working tree one (bin/marionette-dev) the newest in
 * build/libs.
 */
public final class Install {

    private Install() {}

    /** The Marionette repo this CLI belongs to. Null when run some other way. */
    static File repo() {
        return Release.repoOf(Release.cliJar());
    }

    /** Where the mod jars that go with this CLI are: its release folder, or build/libs. */
    static File libs() {
        return Release.libsOf(Release.cliJar());
    }

    /** What to do about a jar missing from libs. */
    private static String rebuild(File libs, File repo) {
        return Release.isRelease(libs) ? "the release is broken, run python scripts/release.py --retry in " + repo
            : "run gradlew build in " + repo;
    }

    /**
     * A full pack runs reobfuscated mods, anything else from a Gradle run is a dev run. Only the game folder itself
     * counts, never the folders above it, so a dev run in a checkout under a folder like uie-fullpack still gets the
     * -dev jar. The task alone can't tell either, since it defaults to runClient for a replay or --command too.
     */
    public static boolean wantsDevJar(File gameDir, String task) {
        if (task != null && task.toLowerCase(Locale.ROOT)
            .contains("fullpack")) return false;
        // Every folder a full pack task has set up, and the instance and player folders next to it
        if (new File(gameDir, ".fullpack").isDirectory()) return false;
        // run/fullpack/Client before its first run, and a pack folder named for what it is
        File parent = gameDir.getAbsoluteFile()
            .getParentFile();
        return !namesPack(gameDir) && (parent == null || !namesPack(parent));
    }

    private static boolean namesPack(File folder) {
        return folder.getName()
            .toLowerCase(Locale.ROOT)
            .contains("fullpack");
    }

    /**
     * Why run leaves mods/ alone, or null when it installs. The Marionette repo's own Gradle runs put the jar in
     * themselves, and its dev runs load Marionette from the classpath, so there only a full pack replay needs it.
     */
    private static String skipped(File repo, File project, File gameDir, String task, boolean replay)
        throws IOException {
        if (!repo.getCanonicalFile()
            .equals(project.getCanonicalFile())) return null;
        if (!replay) return "this is the Marionette repo, its own run tasks put the jar in";
        if (wantsDevJar(gameDir, task)) return "this is the Marionette repo, its dev runs load it from the classpath";
        return null;
    }

    /** Whether run would change anything in mods/: a different jar to copy, or an old one to take out. */
    static boolean wouldChange(File gameDir, String task, File project, boolean replay) throws IOException {
        File repo = repo();
        if (repo == null || skipped(repo, project, gameDir, task, replay) != null) return false;
        File jar = newest(libs(), wantsDevJar(gameDir, task));
        // run fails on its own before touching anything
        if (jar == null) return false;
        File mods = new File(gameDir, "mods");
        return !otherCopies(mods, new File(mods, jar.getName())).isEmpty()
            || !sameBytes(jar, new File(mods, jar.getName()));
    }

    /**
     * Every Marionette jar FML would load from mods/ and mods/1.7.10/ except keep, told apart by the mod class inside
     * rather than the name, so a copy renamed to marionette-dev.jar can't load next to the new one as a duplicate.
     */
    static List<File> otherCopies(File mods, File keep) {
        List<File> out = new ArrayList<>();
        for (File folder : new File[] { mods, new File(mods, "1.7.10") }) {
            File[] files = folder.listFiles(File::isFile);
            if (files == null) continue;
            for (File file : files) {
                if (!file.equals(keep) && hasModClass(file)) out.add(file);
            }
        }
        return out;
    }

    /** Whether a jar or zip has Marionette's mod class in it. */
    static boolean hasModClass(File file) {
        String name = file.getName()
            .toLowerCase();
        if (!name.endsWith(".jar") && !name.endsWith(".zip")) return false;
        try (ZipFile zip = new ZipFile(file)) {
            return zip.getEntry(MOD_CLASS) != null;
        } catch (IOException e) {
            // Not a jar FML could load either
            return false;
        }
    }

    static boolean sameBytes(File a, File b) throws IOException {
        if (!a.isFile() || !b.isFile() || a.length() != b.length()) return false;
        return Arrays.equals(Files.readAllBytes(a.toPath()), Files.readAllBytes(b.toPath()));
    }

    static Map<String, Object> run(File gameDir, String task, File project, boolean replay) throws IOException {
        Map<String, Object> out = new LinkedHashMap<>();
        File repo = repo();
        if (repo == null) throw new IOException("can't tell which repo this CLI came from, run it with bin/marionette");
        String skip = skipped(repo, project, gameDir, task, replay);
        if (skip != null) {
            out.put("skipped", skip);
            return out;
        }
        boolean dev = wantsDevJar(gameDir, task);
        File libs = libs();
        File jar = newest(libs, dev);
        if (jar == null) {
            throw new IOException(
                "no " + (dev ? "-dev " : "reobfuscated ") + "Marionette jar in " + libs + ", " + rebuild(libs, repo));
        }
        File mods = new File(gameDir, "mods");
        mods.mkdirs();
        List<Object> replaced = new ArrayList<>();
        File dest = new File(mods, jar.getName());
        for (File old : otherCopies(mods, dest)) {
            Files.delete(old.toPath());
            replaced.add(
                mods.toPath()
                    .relativize(old.toPath())
                    .toString());
        }
        if (sameBytes(jar, dest)) {
            // Not even rewritten with the same bytes, another game may be reading it
            out.put("unchanged", true);
        } else {
            Files.copy(
                jar.toPath(),
                dest.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.COPY_ATTRIBUTES);
        }
        out.put("jar", jar.getName());
        out.put("flavour", dev ? "dev" : "reobfuscated");
        out.put("mods", mods.getPath());
        if (!replaced.isEmpty()) out.put("replaced", replaced);
        return out;
    }

    /** In every Marionette jar, whatever it's called. */
    private static final String MOD_CLASS = "com/gtnewhorizons/marionettenh/MarionetteNH.class";

    /** The build files a dependency on Marionette would be in. */
    private static final String[] BUILD_FILES = { "build.gradle", "build.gradle.kts", "dependencies.gradle",
        "dependencies.gradle.kts", "addon.gradle", "addon.gradle.kts", "settings.gradle", "settings.gradle.kts",
        "gradle.properties" };

    /**
     * Whether a Gradle dev run of project in gameDir gets Marionette without --install: a Marionette jar in mods/, or
     * the project's build, its Gradle arguments or the game's last recorded classpath naming it. Leans towards yes,
     * since a wrong no refuses a launch that would have worked, where a wrong yes only waits until the game has
     * loaded (see LoadWatch).
     */
    static boolean devRunHasIt(File gameDir, File project, String gradleArgs) throws IOException {
        File repo = repo();
        if (repo != null && repo.getCanonicalFile()
            .equals(project.getCanonicalFile())) return true;
        if (findInMods(gameDir) != null) return true;
        if (gradleArgs != null && gradleArgs.toLowerCase()
            .contains("marionette")) return true;
        for (String name : BUILD_FILES) {
            File file = new File(project, name);
            if (file.isFile()
                && new String(Files.readAllBytes(file.toPath()), StandardCharsets.ISO_8859_1).toLowerCase()
                    .contains("marionette"))
                return true;
        }
        try {
            LaunchRecord record = LaunchRecord.read(gameDir);
            return record != null && record.classpath.toLowerCase()
                .contains("marionette");
        } catch (IOException e) {
            return false;
        }
    }

    /** A Marionette jar in mods/ or mods/1.7.10/, by name or by what's in it, or null. */
    static File findInMods(File gameDir) {
        File mods = new File(gameDir, "mods");
        for (File folder : new File[] { mods, new File(mods, "1.7.10") }) {
            File[] files = folder.listFiles(File::isFile);
            if (files == null) continue;
            for (File file : files) {
                String name = file.getName()
                    .toLowerCase();
                if (name.startsWith("marionette") && (name.endsWith(".jar") || name.endsWith(".zip"))) return file;
                if (hasModClass(file)) return file;
            }
        }
        return null;
    }

    /** launch's refusal for a dev run that would come up without Marionette. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> missing(File gameDir, String task) {
        File mods = new File(gameDir, "mods");
        File repo = repo();
        File libs = libs();
        File jar = libs == null ? null : newest(libs, true);
        String fix = jar != null ? "Pass --install to put " + jar.getName() + " there"
            : repo != null ? "No -dev jar in " + libs + " either, " + rebuild(libs, repo)
                : "Pass --install to put the -dev jar there";
        Map<String, Object> failed = Launcher.failure(
            "no_marionette",
            "no Marionette jar in " + mods
                + " and nothing in the build puts it on the classpath, so "
                + task
                + " would start the game without it and launch would wait out its timeout. "
                + fix
                + ". Nothing was started.");
        Map<String, Object> error = (Map<String, Object>) failed.get("error");
        error.put("mods", mods.getPath());
        if (jar != null) error.put("wouldInstall", jar.getPath());
        return failed;
    }

    static File newest(File libs, boolean dev) {
        File[] files = libs == null ? null : libs.listFiles();
        if (files == null) return null;
        File newest = null;
        for (File file : files) {
            String name = file.getName();
            if (!name.endsWith(".jar") || name.endsWith("-sources.jar") || name.endsWith("-api.jar")) continue;
            if (name.endsWith("-dev.jar") != dev) continue;
            if (newest == null || file.lastModified() > newest.lastModified()) newest = file;
        }
        return newest;
    }
}
