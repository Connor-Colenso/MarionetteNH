package com.gtnewhorizons.marionettenh.cli.analysis;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.Deque;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import com.gtnewhorizons.marionettenh.cli.MsysPaths;
import com.gtnewhorizons.marionettenh.cli.Utf8Args;
import com.gtnewhorizons.marionettenh.cli.analysis.ClassCode.Member;
import com.gtnewhorizons.marionettenh.cli.analysis.ClassCode.Use;
import com.gtnewhorizons.marionettenh.cli.launch.Launcher;

/**
 * side-check: code that can run on a dedicated server but uses something client only. FML's SideTransformer strips
 * every @SideOnly(CLIENT) method and field from a class as it loads on a server, and won't load a @SideOnly(CLIENT)
 * class there at all, so such a line throws NoSuchMethodError, NoSuchFieldError or NoClassDefFoundError the first time
 * it runs. Singleplayer never strips anything, so no singleplayer test can catch it.
 *
 * Reads the mod's bytecode offline. A use is a problem when the member it links to, with that side's members taken out
 * the way FML takes them out, is gone, or its class (or a parent of it) won't load, and the code it's in isn't client
 * only itself. --side server checks the reverse.
 */
public final class SideCheck {

    private static final String NONE = "";
    /**
     * Forge and FML keep their client only API here without @SideOnly, since it ships in the universal jar both sides
     * load. Using it isn't a problem on a server, but code that takes or implements it only runs on a client.
     */
    private static final String[] CLIENT_PACKAGES = { "net/minecraftforge/client/", "cpw/mods/fml/client/" };
    /** How many calls deep --diff follows a changed method into unchanged helpers. */
    static final int CALL_DEPTH = 3;
    private static final String GRADLE_TASK = "marionetteSideCheckClasspath";
    private static final String CLASSPATH_LINE = "MARIONETTE_CP ";
    private static final String INIT_SCRIPT = "gradle.rootProject { p ->\n" + "    p.tasks.register('"
        + GRADLE_TASK
        + "') {\n"
        + "        doLast {\n"
        + "            def seen = new LinkedHashSet()\n"
        + "            ['compileClasspath', 'runtimeClasspath'].each { n ->\n"
        + "                def c = p.configurations.findByName(n)\n"
        + "                if (c != null && c.canBeResolved) {\n"
        + "                    c.incoming.artifactView { lenient = true }.files.each { seen.add(it.absolutePath) }\n"
        + "                }\n"
        + "            }\n"
        + "            seen.each { println '"
        + CLASSPATH_LINE
        + "' + it }\n"
        + "        }\n"
        + "    }\n"
        + "}\n";
    /** The files a project's classpath comes from. When none of them changes, the cached classpath still holds. */
    private static final String[] BUILD_FILES = { "build.gradle", "build.gradle.kts", "settings.gradle",
        "settings.gradle.kts", "dependencies.gradle", "repositories.gradle", "gradle.properties",
        "gradle/libs.versions.toml" };
    private static final Pattern HUNK = Pattern.compile("^@@ -\\d+(?:,\\d+)? \\+(\\d+)(?:,(\\d+))? @@");

    /** CLIENT or SERVER: the side whose members are looked for. */
    private final String side;
    private final boolean strict;
    /** Methods (dotted.Class.method) to count as this side's code anyway, from --assume. */
    Pattern assume;

    /** The classes being checked, with their code. */
    final Map<String, ClassCode> targets = new LinkedHashMap<>();
    /** Every other readable class, by internal name, to where it is: a ZipFile or a class folder. */
    private final Map<String, Object> index = new HashMap<>();
    private final List<ZipFile> open = new ArrayList<>();
    private final Map<String, ClassCode> read = new HashMap<>();
    private final Set<String> unreadable = new LinkedHashSet<>();
    /** Classes a @SidedProxy names for this side. */
    private final Set<String> proxies = new HashSet<>();
    /** Synthetic methods (lambda bodies, accessors) to the methods that use them, owner.name+desc to callers. */
    private final Map<String, List<Object[]>> users = new HashMap<>();
    /** Target classes to the methods in other classes using them or a subclass, owner.name+desc to {class, method}. */
    private final Map<String, Map<String, Object[]>> classUsers = new HashMap<>();
    /** Target classes only ever used from this side's code. */
    private final Set<String> usedOnly = new HashSet<>();
    private final Map<String, List<String>> lineage = new HashMap<>();
    private final Map<String, List<Object[]>> reach = new HashMap<>();

    private final Map<String, String> blocked = new HashMap<>();
    private final Map<String, String> clientApi = new HashMap<>();
    private final Map<String, String> stripped = new HashMap<>();
    private final Map<String, String> methodContext = new HashMap<>();
    private final Map<String, String> classContext = new HashMap<>();

    SideCheck(String side, boolean strict) {
        this.side = side;
        this.strict = strict;
    }

    /** One use of something from the other side. */
    static final class Finding {

        final String className;
        final Member method;
        final String source;
        final int line;
        final char kindChar;
        final String target;
        final String why;
        /** For a helper chain from --diff, each call on the way and where, the last one being the use. */
        final List<String> via;

        Finding(ClassCode owner, Member method, int line, char kind, String target, String why, List<String> via) {
            this.className = owner.name;
            this.method = method;
            String path = sourcePath(owner);
            this.source = path == null ? null : path + (line > 0 ? ":" + line : "");
            this.line = line;
            this.kindChar = kind;
            this.target = target;
            this.why = why;
            this.via = via;
        }

        Map<String, Object> toJson() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("class", dotted(className));
            out.put("method", method.name + method.desc);
            out.put("line", line);
            if (source != null) out.put("source", source);
            out.put("kind", kindChar == Use.CLASS ? "class" : kindChar == Use.FIELD ? "field" : "method");
            out.put("target", target);
            out.put("why", why);
            if (via != null) out.put("via", via);
            return out;
        }
    }

    // ---- the command ----

    public static Map<String, Object> run(Map<String, Object> args) throws IOException, InterruptedException {
        long start = System.nanoTime();
        File project = new File(args.containsKey("project") ? MsysPaths.toNative((String) args.get("project")) : ".")
            .getCanonicalFile();
        if (!project.isDirectory()) return Launcher.failure("bad_args", "no folder at " + project);

        List<File> inputs = new ArrayList<>();
        if (args.containsKey("from")) {
            for (String part : split((String) args.get("from"))) {
                File file = new File(MsysPaths.toNative(part)).getCanonicalFile();
                if (!file.exists()) return Launcher.failure("bad_args", "nothing at " + file);
                inputs.add(file);
            }
        } else {
            inputs.addAll(defaultInput(project));
            if (inputs.isEmpty()) {
                return Launcher.failure(
                    "no_build",
                    "no -dev jar in build/libs and no build/classes in " + project
                        + ", build it first (gradlew jar or classes) or pass --from");
            }
        }

        String side = "server".equals(args.get("side")) ? "SERVER" : "CLIENT";
        SideCheck check = new SideCheck(side, Boolean.TRUE.equals(args.get("strict")));
        Pattern only;
        try {
            check.assume = compile((String) args.get("assume"));
            only = compile((String) args.get("class"));
        } catch (PatternSyntaxException e) {
            return Launcher.failure("bad_args", e.getMessage());
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("project", project.getPath());
        List<String> inputNames = new ArrayList<>();
        for (File input : inputs) inputNames.add(input.getPath());
        result.put("input", inputNames);
        result.put("side", side.toLowerCase(Locale.ROOT));

        Map<String, BitSet> diff = null;
        if (args.containsKey("diff")) {
            List<String> diffLines = new ArrayList<>();
            Map<String, Object> failed = gitDiff(project, (String) args.get("diff"), diffLines);
            if (failed != null) return failed;
            diff = parseDiff(diffLines);
        }

        try {
            for (File input : inputs) check.addTargets(input);
            Map<String, Object> classpath = new LinkedHashMap<>();
            List<File> minecraft = minecraftClasses(project);
            List<String> minecraftNames = new ArrayList<>();
            for (File file : minecraft) minecraftNames.add(file.getPath());
            classpath.put("minecraft", minecraftNames);
            List<File> extra = new ArrayList<>();
            for (String part : split((String) args.get("classpath"))) {
                File file = new File(MsysPaths.toNative(part)).getCanonicalFile();
                if (!file.exists()) return Launcher.failure("bad_args", "nothing at " + file);
                extra.add(file);
            }
            List<File> gradle = Boolean.FALSE.equals(args.get("gradle")) ? Collections.emptyList()
                : gradleClasspath(project, classpath);
            if (Boolean.FALSE.equals(args.get("gradle"))) classpath.put("gradle", "skipped");
            classpath.put("jars", minecraft.size() + extra.size() + gradle.size());
            if (minecraft.isEmpty()) {
                classpath.put(
                    "warning",
                    "no Minecraft classes with their @SideOnly: neither build/classes/java/patchedMc nor ForgeGradle's"
                        + " forgeBin jar, so vanilla and Forge members aren't checked. Pass one with --classpath.");
            }
            // The first copy of a class wins, so what was asked for comes before what was found
            for (File file : extra) check.addClasspath(file);
            for (File file : minecraft) check.addClasspath(file);
            for (File file : gradle) check.addClasspath(file);
            result.put("classpath", classpath);

            check.findUsers();
            check.inferUsedOnly();
            List<Finding> findings = new ArrayList<>();
            Map<String, Integer> sideOnly = new TreeMap<>();
            int[] scanned = new int[3];
            Map<String, BitSet> sourceLines = new HashMap<>();
            for (ClassCode owner : check.targets.values()) {
                if (only != null && !only.matcher(dotted(owner.name))
                    .find()) continue;
                scanned[0]++;
                for (Member method : owner.methods.values()) {
                    if (method.uses.isEmpty()) continue;
                    if (diff != null && !changed(owner, method, diff, sourceLines)) continue;
                    scanned[1]++;
                    String context = check.context(owner, method);
                    if (context != null) {
                        sideOnly.merge(context, 1, Integer::sum);
                        continue;
                    }
                    scanned[2]++;
                    check.check(owner, method, findings);
                    if (diff != null) check.checkCallees(owner, method, CALL_DEPTH, findings);
                }
            }

            findings.sort((a, b) -> {
                int c = a.className.compareTo(b.className);
                if (c == 0) c = (a.method.name + a.method.desc).compareTo(b.method.name + b.method.desc);
                if (c == 0) c = Integer.compare(a.line, b.line);
                return c != 0 ? c : a.target.compareTo(b.target);
            });
            int limit = ((Number) args.get("limit")).intValue();
            List<Object> listed = new ArrayList<>();
            Map<String, Integer> hits = new HashMap<>();
            for (Finding finding : findings) {
                if (listed.size() < limit) listed.add(finding.toJson());
                hits.merge(finding.target, 1, Integer::sum);
            }
            result.put("count", findings.size());
            result.put("findings", listed);
            if (listed.size() < findings.size()) result.put("truncated", Boolean.TRUE);
            result.put("targets", topTargets(hits, 30));
            result.put("classes", scanned[0]);
            result.put("methods", scanned[1]);
            result.put("checked", scanned[2]);
            String label = side.toLowerCase(Locale.ROOT) + "OnlyMethods";
            Map<String, Object> skipped = new LinkedHashMap<>();
            int total = 0;
            for (int n : sideOnly.values()) total += n;
            skipped.put("count", total);
            skipped.put("why", sideOnly);
            result.put(label, skipped);
            if (diff != null) {
                Map<String, Object> diffInfo = new LinkedHashMap<>();
                diffInfo.put("ref", args.get("diff"));
                diffInfo.put("files", diff.size());
                diffInfo.put("methodsChanged", scanned[1]);
                result.put("diff", diffInfo);
            }
            if (!check.unreadable.isEmpty()) result.put("unreadable", new ArrayList<>(check.unreadable));
        } finally {
            check.close();
        }
        result.put("seconds", Math.round((System.nanoTime() - start) / 1e7) / 100.0);
        return Launcher.success(result);
    }

    private static List<Object> topTargets(Map<String, Integer> hits, int most) {
        List<Map.Entry<String, Integer>> entries = new ArrayList<>(hits.entrySet());
        entries.sort((a, b) -> {
            int c = Integer.compare(b.getValue(), a.getValue());
            return c != 0 ? c
                : a.getKey()
                    .compareTo(b.getKey());
        });
        List<Object> out = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : entries) {
            if (out.size() >= most) break;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("target", entry.getKey());
            row.put("uses", entry.getValue());
            out.add(row);
        }
        return out;
    }

    // ---- what to read ----

    /**
     * The project's newest -dev jar in build/libs or its build/classes/(language)/main, whichever was built last. A
     * shadowed mod's -dev-preshadow jar counts too, it's the mod's own classes without the shaded libraries.
     */
    static List<File> defaultInput(File project) {
        File jar = null;
        File[] libs = new File(project, "build/libs").listFiles();
        if (libs != null) {
            for (File file : libs) {
                String name = file.getName()
                    .toLowerCase(Locale.ROOT);
                if (!file.isFile() || !(name.endsWith("-dev.jar") || name.endsWith("-dev-preshadow.jar"))) continue;
                if (jar == null || file.lastModified() > jar.lastModified()) jar = file;
            }
        }
        List<File> classes = new ArrayList<>();
        long newestClass = 0;
        File[] languages = new File(project, "build/classes").listFiles(File::isDirectory);
        if (languages != null) {
            Arrays.sort(languages);
            for (File language : languages) {
                File main = new File(language, "main");
                if (!main.isDirectory()) continue;
                classes.add(main);
                newestClass = Math.max(newestClass, newestFile(main));
            }
        }
        if (jar != null && (classes.isEmpty() || jar.lastModified() >= newestClass)) {
            return Collections.singletonList(jar);
        }
        return classes;
    }

    private static long newestFile(File dir) {
        long newest = 0;
        Deque<File> todo = new ArrayDeque<>();
        todo.add(dir);
        while (!todo.isEmpty()) {
            File[] children = todo.pop()
                .listFiles();
            if (children == null) continue;
            for (File child : children) {
                if (child.isDirectory()) todo.add(child);
                else newest = Math.max(newest, child.lastModified());
            }
        }
        return newest;
    }

    /**
     * Minecraft and Forge with their @SideOnly: a RetroFuturaGradle project's own build/classes/java/patchedMc, then
     * ForgeGradle's forgeBin jar from the Gradle cache.
     */
    static List<File> minecraftClasses(File project) {
        List<File> out = new ArrayList<>();
        File patched = new File(project, "build/classes/java/patchedMc");
        if (patched.isDirectory()) out.add(patched);
        File forgeBin = forgeBin();
        if (forgeBin != null) out.add(forgeBin);
        return out;
    }

    private static File gradleHome() {
        String home = System.getenv("GRADLE_USER_HOME");
        return home != null && !home.isEmpty() ? new File(home) : new File(System.getProperty("user.home"), ".gradle");
    }

    private static File forgeBin() {
        File[] versions = new File(gradleHome(), "caches/minecraft/net/minecraftforge/forge").listFiles();
        File newest = null;
        if (versions == null) return null;
        for (File version : versions) {
            if (!version.getName()
                .startsWith("1.7.10")) continue;
            File[] jars = version.listFiles();
            if (jars == null) continue;
            for (File jar : jars) {
                if (!jar.getName()
                    .startsWith("forgeBin-")
                    || !jar.getName()
                        .endsWith(".jar"))
                    continue;
                if (newest == null || jar.lastModified() > newest.lastModified()) newest = jar;
            }
        }
        return newest;
    }

    /**
     * The project's compile and runtime classpath from Gradle, cached in build/marionette until one of the build files
     * changes. Says what it did in report.gradle.
     */
    static List<File> gradleClasspath(File project, Map<String, Object> report)
        throws IOException, InterruptedException {
        boolean windows = File.separatorChar == '\\';
        File gradlew = new File(project, windows ? "gradlew.bat" : "gradlew");
        if (!gradlew.isFile()) {
            report.put("gradle", "no gradlew in " + project);
            return Collections.emptyList();
        }
        File cache = new File(project, "build/marionette/side-check-classpath.txt");
        String key = "key " + buildKey(project);
        if (cache.isFile()) {
            List<String> lines = Files.readAllLines(cache.toPath(), StandardCharsets.UTF_8);
            List<File> files = new ArrayList<>();
            boolean fresh = !lines.isEmpty() && key.equals(lines.get(0));
            for (int i = 1; fresh && i < lines.size(); i++) {
                File file = new File(lines.get(i));
                if (!file.exists()) fresh = false;
                files.add(file);
            }
            if (fresh) {
                report.put("gradle", "cached");
                return files;
            }
        }

        File init = File.createTempFile("marionette-side-check", ".gradle");
        try {
            Files.write(init.toPath(), INIT_SCRIPT.getBytes(StandardCharsets.UTF_8));
            List<String> command = new ArrayList<>();
            if (windows) command.addAll(Arrays.asList("cmd", "/c"));
            command.add(gradlew.getPath());
            command.addAll(
                Arrays.asList(
                    "-q",
                    "--console=plain",
                    "--no-configuration-cache",
                    "-I",
                    init.getAbsolutePath(),
                    GRADLE_TASK));
            ProcessBuilder builder = new ProcessBuilder(command).directory(project)
                .redirectErrorStream(true);
            File jdk = Launcher.jdkForGradle(
                builder.environment()
                    .get("JAVA_HOME"));
            if (jdk != null) builder.environment()
                .put("JAVA_HOME", jdk.getPath());
            builder.environment()
                .remove(Utf8Args.ENV);
            long started = System.currentTimeMillis();
            Process process = builder.start();
            List<String> output = new ArrayList<>();
            try (BufferedReader in = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) output.add(line);
            }
            int exit = process.waitFor();
            List<File> files = new ArrayList<>();
            List<String> other = new ArrayList<>();
            for (String line : output) {
                if (line.startsWith(CLASSPATH_LINE)) files.add(new File(line.substring(CLASSPATH_LINE.length())));
                else if (!line.trim()
                    .isEmpty()) other.add(line);
            }
            if (exit != 0) {
                report.put("gradle", "failed, only Minecraft and --classpath were read");
                report.put("gradleTail", other.subList(Math.max(0, other.size() - 20), other.size()));
                return Collections.emptyList();
            }
            List<String> lines = new ArrayList<>();
            lines.add(key);
            for (File file : files) lines.add(file.getPath());
            cache.getParentFile()
                .mkdirs();
            Files.write(cache.toPath(), lines, StandardCharsets.UTF_8);
            report.put("gradle", "asked Gradle in " + (System.currentTimeMillis() - started) / 1000 + "s, cached");
            return files;
        } finally {
            init.delete();
        }
    }

    private static String buildKey(File project) {
        StringBuilder key = new StringBuilder();
        for (String name : BUILD_FILES) {
            File file = new File(project, name);
            if (!file.isFile()) continue;
            key.append(name)
                .append(':')
                .append(file.length())
                .append(':')
                .append(file.lastModified())
                .append(';');
        }
        return Integer.toHexString(
            key.toString()
                .hashCode());
    }

    // ---- indexing ----

    void addTargets(File input) throws IOException {
        if (input.isDirectory()) {
            Deque<File> todo = new ArrayDeque<>();
            todo.add(input);
            while (!todo.isEmpty()) {
                File[] children = todo.pop()
                    .listFiles();
                if (children == null) continue;
                Arrays.sort(children);
                for (File child : children) {
                    if (child.isDirectory()) todo.add(child);
                    else if (isClass(child.getName())) addTarget(Files.readAllBytes(child.toPath()), child.getPath());
                }
            }
            return;
        }
        try (ZipFile zip = new ZipFile(input)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory() || !isClass(entry.getName())) continue;
                try (InputStream in = zip.getInputStream(entry)) {
                    addTarget(readAll(in), input.getName() + "!" + entry.getName());
                }
            }
        }
    }

    private void addTarget(byte[] bytes, String where) {
        try {
            ClassCode code = ClassCode.read(bytes, true);
            targets.putIfAbsent(code.name, code);
            proxies.addAll("CLIENT".equals(side) ? code.clientProxies : code.serverProxies);
        } catch (IOException | RuntimeException e) {
            unreadable.add(where);
        }
    }

    void addClasspath(File file) {
        if (file.isDirectory()) {
            String root = file.getPath();
            Deque<File> todo = new ArrayDeque<>();
            todo.add(file);
            while (!todo.isEmpty()) {
                File[] children = todo.pop()
                    .listFiles();
                if (children == null) continue;
                for (File child : children) {
                    if (child.isDirectory()) {
                        todo.add(child);
                    } else if (isClass(child.getName())) {
                        String relative = child.getPath()
                            .substring(root.length() + 1)
                            .replace(File.separatorChar, '/');
                        index.putIfAbsent(relative.substring(0, relative.length() - 6), child);
                    }
                }
            }
            return;
        }
        if (!file.isFile() || !file.getName()
            .toLowerCase(Locale.ROOT)
            .endsWith(".jar")) return;
        try {
            ZipFile zip = new ZipFile(file);
            open.add(zip);
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() || !isClass(name) || name.startsWith("META-INF/")) continue;
                index.putIfAbsent(name.substring(0, name.length() - 6), zip);
            }
        } catch (IOException e) {
            unreadable.add(file.getName());
        }
    }

    void close() {
        for (ZipFile zip : open) {
            try {
                zip.close();
            } catch (IOException ignored) {
                // Only read from
            }
        }
        open.clear();
    }

    private static boolean isClass(String name) {
        return name.endsWith(".class") && !name.endsWith("module-info.class") && !name.endsWith("package-info.class");
    }

    /** A class from the targets, the classpath or the JDK, read without code. Null when nobody has it. */
    ClassCode info(String name) {
        if (name == null) return null;
        ClassCode target = targets.get(name);
        if (target != null) return target;
        if (read.containsKey(name)) return read.get(name);
        ClassCode found = null;
        try {
            byte[] bytes = null;
            Object where = index.get(name);
            if (where instanceof ZipFile zip) {
                try (InputStream in = zip.getInputStream(zip.getEntry(name + ".class"))) {
                    bytes = readAll(in);
                }
            } else if (where instanceof File file) {
                bytes = Files.readAllBytes(file.toPath());
            } else {
                try (InputStream in = ClassLoader.getSystemResourceAsStream(name + ".class")) {
                    if (in != null) bytes = readAll(in);
                }
            }
            if (bytes != null) found = ClassCode.read(bytes, false);
        } catch (IOException | RuntimeException e) {
            unreadable.add(name);
        }
        read.put(name, found);
        return found;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
        return out.toByteArray();
    }

    /**
     * Who uses what among the targets: the callers of each synthetic method, so a lambda or accessor counts as its
     * user's code, and the methods in other classes that use each class or a subclass of it.
     */
    void findUsers() {
        for (ClassCode owner : targets.values()) {
            for (Member method : owner.methods.values()) {
                Object[] user = { owner, method };
                String userKey = owner.name + '.' + method.key();
                Set<String> classesSeen = new HashSet<>();
                for (Use use : method.uses) {
                    if (use.owner == null) continue;
                    if (use.kind == Use.METHOD) {
                        ClassCode calleeClass = targets.get(use.owner);
                        Member callee = calleeClass == null ? null : calleeClass.method(use.name, use.desc);
                        if (callee != null && callee != method && callee.is(ClassCode.ACC_SYNTHETIC)) {
                            users.computeIfAbsent(use.owner + '.' + callee.key(), k -> new ArrayList<>())
                                .add(user);
                        }
                    }
                    if (strict || !classesSeen.add(use.owner)) continue;
                    for (String used : targetLineage(use.owner)) {
                        if (used.equals(owner.name)) continue;
                        classUsers.computeIfAbsent(used, k -> new LinkedHashMap<>())
                            .putIfAbsent(userKey, user);
                    }
                }
            }
        }
    }

    /** The class and the target classes it extends or implements, whose code runs when it's used. */
    private List<String> targetLineage(String name) {
        List<String> cached = lineage.get(name);
        if (cached != null) return cached;
        List<String> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Deque<String> todo = new ArrayDeque<>();
        todo.add(name);
        while (!todo.isEmpty()) {
            String next = todo.pop();
            if (!seen.add(next)) continue;
            ClassCode code = targets.get(next);
            if (code == null) continue;
            out.add(next);
            if (code.superName != null) todo.add(code.superName);
            todo.addAll(code.interfaces);
        }
        lineage.put(name, out);
        return out;
    }

    /**
     * Marks the target classes only ever used from this side's code, in rounds until nothing changes, since one class
     * being this side's can make the classes it alone uses this side's too. A class used nowhere among the targets
     * (reflection, a registry, another mod) stays unmarked.
     */
    void inferUsedOnly() {
        if (strict) return;
        for (int round = 0; round < 100; round++) {
            boolean grew = false;
            for (Map.Entry<String, Map<String, Object[]>> entry : classUsers.entrySet()) {
                if (usedOnly.contains(entry.getKey()) || classContext(targets.get(entry.getKey())) != null) continue;
                boolean all = true;
                for (Object[] user : entry.getValue()
                    .values()) {
                    if (context((ClassCode) user[0], (Member) user[1]) == null) {
                        all = false;
                        break;
                    }
                }
                if (all) {
                    usedOnly.add(entry.getKey());
                    grew = true;
                }
            }
            methodContext.clear();
            classContext.clear();
            if (!grew) break;
        }
    }

    // ---- what's on the other side ----

    /** The @SideOnly class that keeps this one from loading on the other side: itself or a parent. Null if none. */
    String blockedBy(String name) {
        if (name == null || name.startsWith("java/")) return null;
        String cached = blocked.get(name);
        if (cached != null) return cached.isEmpty() ? null : cached;
        blocked.put(name, NONE);
        String found = null;
        ClassCode code = info(name);
        if (code != null) {
            if (side.equals(code.side)) {
                found = name;
            } else {
                found = blockedBy(code.superName);
                for (int i = 0; found == null && i < code.interfaces.size(); i++) {
                    found = blockedBy(code.interfaces.get(i));
                }
            }
        }
        blocked.put(name, found == null ? NONE : found);
        return found;
    }

    /**
     * True when only this side's code can have one: it can't load on the other side, or for the client, it is or
     * extends Forge's client API.
     */
    private boolean sideType(String name) {
        if (blockedBy(name) != null) return true;
        if (!"CLIENT".equals(side) || name == null) return false;
        String cached = clientApi.get(name);
        if (cached != null) return !cached.isEmpty();
        clientApi.put(name, NONE);
        boolean found = false;
        for (String prefix : CLIENT_PACKAGES) {
            if (name.startsWith(prefix)) found = true;
        }
        ClassCode code = found || name.startsWith("java/") ? null : info(name);
        if (code != null) {
            found = sideType(code.superName);
            for (int i = 0; !found && i < code.interfaces.size(); i++) found = sideType(code.interfaces.get(i));
        }
        clientApi.put(name, found ? name : NONE);
        return found;
    }

    /**
     * Where the member a use links to is declared, when every declaration it could link to is @SideOnly for this side
     * and so gone there. Null when it still links, or nothing declares it in the classes that can be read.
     */
    String strippedDeclaration(Use use) {
        String key = use.owner + '.' + use.name + (use.kind == Use.FIELD ? ":" : "") + use.desc;
        String cached = stripped.get(key);
        if (cached != null) return cached.isEmpty() ? null : cached;
        String found = resolveStripped(use);
        stripped.put(key, found == null ? NONE : found);
        return found;
    }

    private String resolveStripped(Use use) {
        boolean field = use.kind == Use.FIELD;
        String strippedIn = null;
        Set<String> seen = new HashSet<>();
        Deque<String> interfaces = new ArrayDeque<>();
        // The JVM looks in the class and its superclasses, then their interfaces
        for (String name = use.owner; name != null && seen.add(name);) {
            ClassCode code = info(name);
            if (code == null) break;
            Member member = field ? code.field(use.name, use.desc) : code.method(use.name, use.desc);
            if (member != null) {
                if (!side.equals(member.side)) return null;
                if (strippedIn == null) strippedIn = name;
            }
            interfaces.addAll(code.interfaces);
            name = code.superName;
        }
        while (!interfaces.isEmpty()) {
            String name = interfaces.pop();
            if (!seen.add(name)) continue;
            ClassCode code = info(name);
            if (code == null) continue;
            Member member = field ? code.field(use.name, use.desc) : code.method(use.name, use.desc);
            if (member != null) {
                if (!side.equals(member.side)) return null;
                if (strippedIn == null) strippedIn = name;
            }
            interfaces.addAll(code.interfaces);
        }
        return strippedIn;
    }

    /** Adds what the method uses from the other side, wherever it is. */
    void check(ClassCode owner, Member method, List<Finding> out) {
        Set<String> seen = new HashSet<>();
        for (Use use : method.uses) {
            String why = whyOtherSide(use);
            if (why == null) continue;
            String target = target(use);
            if (seen.add(use.line + " " + target))
                out.add(new Finding(owner, method, use.line, use.kind, target, why, null));
        }
    }

    private static String target(Use use) {
        return dotted(use.owner)
            + (use.kind == Use.CLASS ? "" : "." + use.name + (use.kind == Use.FIELD ? " " + use.desc : use.desc));
    }

    /** Why a use reaches the other side, null when it doesn't. */
    private String whyOtherSide(Use use) {
        if (use.owner == null || use.owner.startsWith("[")) return null;
        String annotation = "@SideOnly(" + side + ")";
        String root = blockedBy(use.owner);
        if (root != null) {
            // new already says so, the constructor call after it would only say it twice
            if (use.kind == Use.METHOD && "<init>".equals(use.name)) return null;
            return root.equals(use.owner) ? "class is " + annotation
                : "class extends or implements " + dotted(root) + ", which is " + annotation;
        }
        if (use.kind == Use.CLASS) return null;
        String declared = strippedDeclaration(use);
        if (declared == null) return null;
        return declared.equals(use.owner) ? annotation : annotation + " in " + dotted(declared);
    }

    /**
     * For --diff: what the methods a changed method calls among the targets use from the other side, through up to
     * depth calls, so a changed server method calling an unchanged helper that does it still shows up. Calls that are a
     * problem themselves (an @SideOnly method, a client only class) are already findings and aren't followed.
     */
    void checkCallees(ClassCode owner, Member method, int depth, List<Finding> out) {
        Set<String> seen = new HashSet<>();
        for (Use use : method.uses) {
            if (use.kind != Use.METHOD || whyOtherSide(use) != null) continue;
            Object[] callee = declaredTarget(use);
            if (callee == null || callee[1] == method) continue;
            for (Object[] reached : reachable((ClassCode) callee[0], (Member) callee[1], depth)) {
                Finding leaf = (Finding) reached[0];
                if (!seen.add(use.line + " " + leaf.target)) continue;
                @SuppressWarnings("unchecked")
                List<String> chain = (List<String>) reached[1];
                out.add(new Finding(owner, method, use.line, leaf.kindChar, leaf.target, leaf.why, chain));
            }
        }
    }

    /** Findings in a method and in what it calls, up to depth calls deep, each with the calls that get there. */
    private List<Object[]> reachable(ClassCode owner, Member method, int depth) {
        String key = depth + " " + owner.name + '.' + method.key();
        List<Object[]> cached = reach.get(key);
        if (cached != null) return cached;
        reach.put(key, Collections.emptyList());
        List<Object[]> out = new ArrayList<>();
        String here = dotted(owner.name) + "." + method.name;
        List<Finding> direct = new ArrayList<>();
        check(owner, method, direct);
        for (Finding finding : direct) {
            List<String> chain = new ArrayList<>();
            chain.add(here + " (" + finding.source + ")");
            out.add(new Object[] { finding, chain });
        }
        if (depth > 1) {
            for (Use use : method.uses) {
                if (out.size() >= 50) break;
                if (use.kind != Use.METHOD || whyOtherSide(use) != null) continue;
                Object[] callee = declaredTarget(use);
                if (callee == null || callee[1] == method) continue;
                for (Object[] deeper : reachable((ClassCode) callee[0], (Member) callee[1], depth - 1)) {
                    @SuppressWarnings("unchecked")
                    List<String> rest = (List<String>) deeper[1];
                    List<String> chain = new ArrayList<>();
                    String source = sourcePath(owner);
                    chain.add(here + " (" + (source == null ? "?" : source + ":" + use.line) + ")");
                    chain.addAll(rest);
                    out.add(new Object[] { deeper[0], chain });
                }
            }
        }
        reach.put(key, out);
        return out;
    }

    /** The target method with code a call links to: in its owner, a superclass of it, or a default method. */
    private Object[] declaredTarget(Use use) {
        Set<String> seen = new HashSet<>();
        Deque<String> todo = new ArrayDeque<>();
        todo.add(use.owner);
        while (!todo.isEmpty()) {
            String name = todo.pollFirst();
            if (!seen.add(name)) continue;
            ClassCode code = targets.get(name);
            if (code == null) continue;
            Member member = code.method(use.name, use.desc);
            if (member != null)
                return member.lines.length > 0 || !member.uses.isEmpty() ? new Object[] { code, member } : null;
            if (code.superName != null) todo.addFirst(code.superName);
            todo.addAll(code.interfaces);
        }
        return null;
    }

    // ---- what's this side's own code ----

    /**
     * Why a method only ever runs on this side, so what it uses from this side is fine. Null when it may run on the
     * other side.
     */
    String context(ClassCode owner, Member method) {
        String key = owner.name + '.' + method.key();
        String cached = methodContext.get(key);
        if (cached != null) return cached.isEmpty() ? null : cached;
        // Assumed not, while working it out, so a cycle of lambdas ends
        methodContext.put(key, NONE);
        String found = findContext(owner, method);
        methodContext.put(key, found == null ? NONE : found);
        return found;
    }

    private String findContext(ClassCode owner, Member method) {
        String sideName = side.toLowerCase(Locale.ROOT);
        if (side.equals(method.side)) return "annotated";
        String outer = classContext(owner);
        if (outer != null) return outer;
        if (method.is(ClassCode.ACC_SYNTHETIC)) {
            List<Object[]> callers = users.get(owner.name + '.' + method.key());
            if (callers != null) {
                boolean all = true;
                for (Object[] caller : callers) {
                    if (context((ClassCode) caller[0], (Member) caller[1]) == null) {
                        all = false;
                        break;
                    }
                }
                if (all) return "lambda or synthetic, only used from " + sideName + " code";
            }
            if (method.is(ClassCode.ACC_BRIDGE)) {
                for (Use use : method.uses) {
                    if (use.kind != Use.METHOD || !owner.name.equals(use.owner) || !method.name.equals(use.name)) {
                        continue;
                    }
                    Member real = owner.method(use.name, use.desc);
                    if (real != null && real != method && context(owner, real) != null) return "bridge";
                }
            }
        }
        if (assume != null && assume.matcher(dotted(owner.name) + "." + method.name)
            .find()) return "--assume";
        if (strict) return null;
        if (overridesSideOnly(owner, method)) return "overrides a @SideOnly method";
        if (takesSideOnlyType(method)) return "takes a " + sideName + " only type";
        return null;
    }

    private String classContext(ClassCode owner) {
        String cached = classContext.get(owner.name);
        if (cached != null) return cached.isEmpty() ? null : cached;
        classContext.put(owner.name, NONE);
        String found = findClassContext(owner);
        classContext.put(owner.name, found == null ? NONE : found);
        return found;
    }

    private String findClassContext(ClassCode owner) {
        String sideName = side.toLowerCase(Locale.ROOT);
        if (side.equals(owner.side)) return "annotated class";
        if (annotatedNest(owner)) return "nested in " + sideName + " code";
        ClassCode outer = outerOf(owner);
        if (owner.local && outer != null) {
            // A local or anonymous class is only ever made by the code it sits in
            if (owner.enclosingMethod != null) {
                Member enclosing = outer.methods.get(owner.enclosingMethod);
                if (enclosing != null && context(outer, enclosing) != null) return "declared in " + sideName + " code";
            } else if (classContext(outer) != null) {
                return "declared in " + sideName + " code";
            }
        }
        if (strict) return null;
        if (sideType(owner.name)) return "extends a " + sideName + " only class";
        if (proxies.contains(owner.name)) return "@SidedProxy " + sideName + " class";
        if (usedOnly.contains(owner.name)) return "only used from " + sideName + " code";
        return null;
    }

    private ClassCode outerOf(ClassCode code) {
        String outerName = code.outerClass;
        if (outerName == null && code.name.indexOf('$') > 0) {
            outerName = code.name.substring(0, code.name.lastIndexOf('$'));
        }
        return outerName == null ? null : targets.get(outerName);
    }

    /** True when a class it's nested in, or the method a local class sits in, is @SideOnly for this side. */
    private boolean annotatedNest(ClassCode code) {
        for (int depth = 0; code != null && depth < 32; depth++) {
            ClassCode outer = outerOf(code);
            if (outer == null) return false;
            if (code.enclosingMethod != null) {
                Member enclosing = outer.methods.get(code.enclosingMethod);
                if (enclosing != null && side.equals(enclosing.side)) return true;
            }
            if (side.equals(outer.side)) return true;
            code = outer;
        }
        return false;
    }

    /** True when a parent declares the method (same name and parameters) @SideOnly for this side. */
    private boolean overridesSideOnly(ClassCode owner, Member method) {
        if (method.name.startsWith("<") || method.is(ClassCode.ACC_STATIC)) return false;
        String params = method.desc.substring(0, method.desc.indexOf(')') + 1);
        Set<String> seen = new HashSet<>();
        Deque<String> todo = new ArrayDeque<>();
        if (owner.superName != null) todo.add(owner.superName);
        todo.addAll(owner.interfaces);
        while (!todo.isEmpty()) {
            String name = todo.pop();
            if (!seen.add(name) || name.startsWith("java/")) continue;
            ClassCode parent = info(name);
            if (parent == null) continue;
            for (Member candidate : parent.methods.values()) {
                if (candidate.name.equals(method.name) && candidate.desc.startsWith(params)
                    && side.equals(candidate.side)) return true;
            }
            if (parent.superName != null) todo.add(parent.superName);
            todo.addAll(parent.interfaces);
        }
        return false;
    }

    /**
     * True when a parameter's type is this side's (see sideType). Nothing on the other side can hand it one, so only
     * this side calls it, like a renderer taking RenderBlocks or a handler for a client event.
     */
    private boolean takesSideOnlyType(Member method) {
        String desc = method.desc;
        int end = desc.indexOf(')');
        for (int i = 1; i < end; i++) {
            if (desc.charAt(i) != 'L') continue;
            int semicolon = desc.indexOf(';', i);
            if (sideType(desc.substring(i + 1, semicolon))) return true;
            i = semicolon;
        }
        return false;
    }

    // ---- --diff ----

    private static Map<String, Object> gitDiff(File project, String ref, List<String> out)
        throws IOException, InterruptedException {
        Process process = new ProcessBuilder(
            "git",
            "-C",
            project.getPath(),
            "diff",
            "-U0",
            "--no-color",
            "--no-ext-diff",
            ref,
            "--").redirectErrorStream(true)
                .start();
        List<String> lines = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(
            new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) lines.add(line);
        }
        if (process.waitFor() != 0) {
            Map<String, Object> failed = Launcher.failure("bad_args", "git diff " + ref + " failed in " + project);
            @SuppressWarnings("unchecked")
            Map<String, Object> error = (Map<String, Object>) failed.get("error");
            error.put("git", lines.subList(0, Math.min(lines.size(), 10)));
            return failed;
        }
        out.addAll(lines);
        // git diff leaves out files it doesn't track yet, but they're as new as anything in the working tree
        if (!ref.contains("..")) {
            Process untracked = new ProcessBuilder(
                "git",
                "-C",
                project.getPath(),
                "ls-files",
                "--others",
                "--exclude-standard",
                "--full-name").redirectErrorStream(true)
                    .start();
            List<String> files = new ArrayList<>();
            try (BufferedReader in = new BufferedReader(
                new InputStreamReader(untracked.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) files.add(line);
            }
            if (untracked.waitFor() == 0) {
                for (String file : files) {
                    if (!file.endsWith(".java") && !file.endsWith(".kt") && !file.endsWith(".scala")) continue;
                    out.add("+++ b/" + file);
                    out.add("@@ -0,0 +1,100000 @@");
                }
            }
        }
        return null;
    }

    /**
     * The new side's changed lines per file, from git diff -U0. A deletion counts as a change to the lines around it.
     */
    static Map<String, BitSet> parseDiff(List<String> lines) {
        Map<String, BitSet> out = new LinkedHashMap<>();
        BitSet current = null;
        for (String line : lines) {
            if (line.startsWith("+++ ")) {
                String path = line.substring(4);
                if (path.startsWith("b/")) path = path.substring(2);
                current = "/dev/null".equals(path) ? null : out.computeIfAbsent(path, k -> new BitSet());
                continue;
            }
            if (current == null || !line.startsWith("@@")) continue;
            Matcher m = HUNK.matcher(line);
            if (!m.find()) continue;
            int start = Integer.parseInt(m.group(1));
            int count = m.group(2) == null ? 1 : Integer.parseInt(m.group(2));
            if (count == 0) current.set(Math.max(1, start), start + 2);
            else current.set(start, start + count);
        }
        return out;
    }

    /**
     * True when the diff touches the method: a changed line in its source file between a few lines above its first line
     * (its signature and annotations) and its last. Constructors and static initialisers hold field initialisers from
     * all over the file, so only their own lines count.
     */
    static boolean changed(ClassCode owner, Member method, Map<String, BitSet> diff, Map<String, BitSet> cache) {
        if (method.lines.length == 0) return false;
        String source = sourcePath(owner);
        if (source == null) return false;
        BitSet changed = cache.get(source);
        if (changed == null) {
            changed = new BitSet();
            for (Map.Entry<String, BitSet> entry : diff.entrySet()) {
                String path = entry.getKey();
                if (path.equals(source) || path.endsWith("/" + source)) changed.or(entry.getValue());
            }
            cache.put(source, changed);
        }
        if (changed.isEmpty()) return false;
        if (method.name.startsWith("<")) {
            for (int line : method.lines) {
                if (changed.get(line)) return true;
            }
            return false;
        }
        int from = Math.max(1, method.firstLine() - 3);
        int next = changed.nextSetBit(from);
        return next >= 0 && next <= method.lastLine();
    }

    /** package/SourceFile.java for a class, null when the class file doesn't name its source. */
    static String sourcePath(ClassCode owner) {
        if (owner.sourceFile == null) return null;
        int slash = owner.name.lastIndexOf('/');
        return slash < 0 ? owner.sourceFile : owner.name.substring(0, slash + 1) + owner.sourceFile;
    }

    // ---- helpers ----

    private static List<String> split(String list) {
        List<String> out = new ArrayList<>();
        if (list == null) return out;
        for (String part : list.split(",")) {
            if (!part.trim()
                .isEmpty()) out.add(part.trim());
        }
        return out;
    }

    private static Pattern compile(String regex) {
        return regex == null || regex.isEmpty() ? null : Pattern.compile(regex);
    }

    static String dotted(String internalName) {
        return internalName.replace('/', '.');
    }
}
