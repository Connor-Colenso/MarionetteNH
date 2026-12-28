package com.gtnewhorizons.marionettenh.cli.analysis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnewhorizons.marionettenh.command.CommandTable;

class SideCheckTest {

    @TempDir
    Path temp;

    /** Stand-ins for FML's annotations and the vanilla and Forge classes, @SideOnly the way forgeBin has them. */
    private static final String[][] LIB = {
        { "cpw/mods/fml/relauncher/Side", "package cpw.mods.fml.relauncher;\npublic enum Side { CLIENT, SERVER }\n" },
        { "cpw/mods/fml/relauncher/SideOnly",
            "package cpw.mods.fml.relauncher;\nimport java.lang.annotation.*;\n@Retention(RetentionPolicy.RUNTIME)\n"
                + "public @interface SideOnly { Side value(); }\n" },
        { "cpw/mods/fml/common/SidedProxy",
            "package cpw.mods.fml.common;\nimport java.lang.annotation.*;\n@Retention(RetentionPolicy.RUNTIME)\n"
                + "public @interface SidedProxy { String clientSide() default \"\"; String serverSide() default \"\"; }\n" },
        { "net/minecraft/util/EnumChatFormatting",
            "package net.minecraft.util;\nimport cpw.mods.fml.relauncher.*;\npublic class EnumChatFormatting {\n"
                + "    @SideOnly(Side.CLIENT) public static String getTextWithoutFormattingCodes(String s) { return s; }\n"
                + "    public static String plain(String s) { return s; }\n"
                + "    @SideOnly(Side.CLIENT) public static int clientField;\n"
                + "}\n" },
        { "net/minecraft/util/IChatComponent",
            "package net.minecraft.util;\nimport cpw.mods.fml.relauncher.*;\npublic interface IChatComponent {\n"
                + "    @SideOnly(Side.CLIENT) String getFormattedText();\n"
                + "    String getUnformattedText();\n"
                + "}\n" },
        { "net/minecraft/client/Minecraft",
            "package net.minecraft.client;\nimport cpw.mods.fml.relauncher.*;\n@SideOnly(Side.CLIENT)\n"
                + "public class Minecraft { public static Minecraft getMinecraft() { return null; } }\n" },
        { "net/minecraft/item/Item",
            "package net.minecraft.item;\nimport cpw.mods.fml.relauncher.*;\npublic class Item {\n"
                + "    @SideOnly(Side.CLIENT) public void addInformation(java.util.List<String> l) {}\n"
                + "}\n" },
        { "net/minecraft/server/Dedicated",
            "package net.minecraft.server;\nimport cpw.mods.fml.relauncher.*;\npublic class Dedicated {\n"
                + "    @SideOnly(Side.SERVER) public static void serverThing() {}\n"
                + "}\n" },
        { "net/minecraftforge/client/IItemRenderer",
            "package net.minecraftforge.client;\npublic interface IItemRenderer { void render(); }\n" } };

    private static final String INFO = "package mod;\n" + "import cpw.mods.fml.relauncher.*;\n"
        + "import java.util.function.Function;\n"
        + "import net.minecraft.util.EnumChatFormatting;\n"
        + "public class Info {\n"
        + "    public static String toPlainText(String s) {\n"
        + "        return EnumChatFormatting.getTextWithoutFormattingCodes(s); // the GT #9145 bug\n"
        + "    }\n"
        + "    public static String fixed(String s) { return EnumChatFormatting.plain(s); }\n"
        + "    @SideOnly(Side.CLIENT) public static String tooltip(String s) {\n"
        + "        return EnumChatFormatting.getTextWithoutFormattingCodes(s);\n"
        + "    }\n"
        + "    public static Function<String, String> serverLambda() {\n"
        + "        return s -> EnumChatFormatting.getTextWithoutFormattingCodes(s);\n"
        + "    }\n"
        + "    @SideOnly(Side.CLIENT) public static Function<String, String> clientLambda() {\n"
        + "        return s -> EnumChatFormatting.getTextWithoutFormattingCodes(s);\n"
        + "    }\n"
        + "    public static Function<String, String> methodRef() { return EnumChatFormatting::getTextWithoutFormattingCodes; }\n"
        + "    public static int field() { return EnumChatFormatting.clientField; }\n"
        + "    public static Object mc() { return net.minecraft.client.Minecraft.getMinecraft(); }\n"
        + "    public static boolean isMc(Object o) { return o instanceof net.minecraft.client.Minecraft; }\n"
        + "    public static String chat(net.minecraft.util.IChatComponent c) {\n"
        + "        return c.getFormattedText() + c.getUnformattedText();\n"
        + "    }\n"
        + "    @SideOnly(Side.CLIENT) public static Runnable anon() {\n"
        + "        return new Runnable() { public void run() { EnumChatFormatting.getTextWithoutFormattingCodes(\"x\"); } };\n"
        + "    }\n"
        + "    public static Runnable anonServer() {\n"
        + "        return new Runnable() { public void run() { EnumChatFormatting.getTextWithoutFormattingCodes(\"x\"); } };\n"
        + "    }\n"
        + "    public static void server() { net.minecraft.server.Dedicated.serverThing(); }\n"
        + "    public static void useShared() { new Shared().run(); }\n"
        + "}\n";

    private static final String[][] MOD = { { "mod/Info", INFO }, { "mod/ClientThing",
        "package mod;\nimport cpw.mods.fml.relauncher.*;\nimport net.minecraft.util.EnumChatFormatting;\n"
            + "@SideOnly(Side.CLIENT) public class ClientThing {\n"
            + "    public static String a(String s) { return EnumChatFormatting.getTextWithoutFormattingCodes(s); }\n"
            + "    public static class Inner {\n"
            + "        public static String b(String s) { return EnumChatFormatting.getTextWithoutFormattingCodes(s); }\n"
            + "    }\n"
            + "}\n" },
        { "mod/MyItem",
            "package mod;\nimport net.minecraft.util.EnumChatFormatting;\n"
                + "public class MyItem extends net.minecraft.item.Item {\n"
                + "    @Override public void addInformation(java.util.List<String> l) {\n"
                + "        l.add(EnumChatFormatting.getTextWithoutFormattingCodes(\"x\"));\n"
                + "    }\n"
                + "}\n" },
        { "mod/Caller",
            "package mod;\npublic class Caller {\n"
                + "    public static void viaBase(net.minecraft.item.Item i) { i.addInformation(null); }\n"
                + "    public static void viaSub(MyItem i) { i.addInformation(null); }\n"
                + "}\n" },
        { "mod/Renderer", "package mod;\npublic class Renderer implements net.minecraftforge.client.IItemRenderer {\n"
            + "    public void render() {\n"
            + "        net.minecraft.client.Minecraft.getMinecraft();\n"
            + "        new Runnable() { public void run() { net.minecraft.client.Minecraft.getMinecraft(); } }.run();\n"
            + "    }\n"
            + "}\n" },
        { "mod/Proxy", "package mod;\npublic class Proxy {\n"
            + "    @cpw.mods.fml.common.SidedProxy(clientSide = \"mod.ClientProxy\", serverSide = \"mod.CommonProxy\")\n"
            + "    public static CommonProxy proxy;\n"
            + "}\n" },
        { "mod/CommonProxy", "package mod;\npublic class CommonProxy { public void init() {} }\n" },
        { "mod/ClientProxy", "package mod;\npublic class ClientProxy extends CommonProxy {\n"
            + "    public void init() { net.minecraft.client.Minecraft.getMinecraft(); new Helper().run(); new Shared().run(); }\n"
            + "}\n" },
        { "mod/Helper",
            "package mod;\npublic class Helper { public void run() { net.minecraft.client.Minecraft.getMinecraft(); } }\n" },
        { "mod/Shared",
            "package mod;\npublic class Shared { public void run() { net.minecraft.client.Minecraft.getMinecraft(); } }\n" } };

    private static final String TEXT = "net.minecraft.util.EnumChatFormatting.getTextWithoutFormattingCodes(Ljava/lang/String;)Ljava/lang/String;";
    private static final String MC = "net.minecraft.client.Minecraft.getMinecraft()Lnet/minecraft/client/Minecraft;";

    private static final List<String> EXPECTED = Arrays.asList(
        "mod.Caller.viaBase -> net.minecraft.item.Item.addInformation(Ljava/util/List;)V",
        "mod.Info$2.run -> " + TEXT,
        "mod.Info.chat -> net.minecraft.util.IChatComponent.getFormattedText()Ljava/lang/String;",
        "mod.Info.field -> net.minecraft.util.EnumChatFormatting.clientField I",
        "mod.Info.isMc -> net.minecraft.client.Minecraft",
        "mod.Info.lambda$serverLambda$0 -> " + TEXT,
        "mod.Info.mc -> " + MC,
        "mod.Info.methodRef -> " + TEXT,
        "mod.Info.toPlainText -> " + TEXT,
        "mod.Shared.run -> " + MC);

    @Test
    void findsClientOnlyUsesFromCodeThatCanRunOnAServer() throws Exception {
        assumeTrue(ToolProvider.getSystemJavaCompiler() != null, "needs a JDK to compile the test classes");
        Path lib = compile("lib", null, LIB);
        Path mod = compile("mod", lib, MOD);

        Map<String, Object> result = check(mod, lib, null);
        assertEquals(new TreeSet<>(EXPECTED), new TreeSet<>(found(result)), String.valueOf(result));
        assertEquals(EXPECTED.size(), ((Number) result.get("count")).intValue());

        // The bug itself, with its line and why
        Map<String, Object> plain = finding(result, "mod.Info", "toPlainText");
        assertEquals(lineOf(INFO, "the GT #9145 bug"), ((Number) plain.get("line")).intValue());
        assertEquals("mod/Info.java:" + plain.get("line"), plain.get("source"));
        assertEquals("method", plain.get("kind"));
        assertEquals("@SideOnly(CLIENT)", plain.get("why"));
        assertEquals("class is @SideOnly(CLIENT)", finding(result, "mod.Info", "mc").get("why"));
        assertEquals("class", finding(result, "mod.Info", "isMc").get("kind"));
        assertEquals("field", finding(result, "mod.Info", "field").get("kind"));

        @SuppressWarnings("unchecked")
        Map<String, Object> skipped = (Map<String, Object>) result.get("clientOnlyMethods");
        @SuppressWarnings("unchecked")
        Map<String, Integer> why = (Map<String, Integer>) skipped.get("why");
        for (String reason : new String[] { "annotated", "annotated class", "nested in client code",
            "declared in client code", "lambda or synthetic, only used from client code",
            "overrides a @SideOnly method", "extends a client only class", "@SidedProxy client class",
            "only used from client code" }) {
            assertTrue(why.containsKey(reason), reason + " in " + why);
        }
    }

    @Test
    void strictOnlyGoesByTheAnnotations() throws Exception {
        assumeTrue(ToolProvider.getSystemJavaCompiler() != null, "needs a JDK to compile the test classes");
        Path lib = compile("lib", null, LIB);
        Path mod = compile("mod", lib, MOD);
        Map<String, String> raw = new LinkedHashMap<>();
        raw.put("strict", "true");
        List<String> expected = new ArrayList<>(EXPECTED);
        expected.addAll(
            Arrays.asList(
                "mod.MyItem.addInformation -> " + TEXT,
                "mod.Renderer.render -> " + MC,
                "mod.Renderer$1.run -> " + MC,
                "mod.ClientProxy.init -> " + MC,
                "mod.Helper.run -> " + MC));
        assertEquals(new TreeSet<>(expected), new TreeSet<>(found(check(mod, lib, raw))));
    }

    @Test
    void assumeCountsMatchingMethodsAsClientOnly() throws Exception {
        assumeTrue(ToolProvider.getSystemJavaCompiler() != null, "needs a JDK to compile the test classes");
        Path lib = compile("lib", null, LIB);
        Path mod = compile("mod", lib, MOD);
        Map<String, String> raw = new LinkedHashMap<>();
        raw.put("assume", "Info\\.toPlainText$");
        List<String> found = found(check(mod, lib, raw));
        assertFalse(found.contains("mod.Info.toPlainText -> " + TEXT), String.valueOf(found));
        assertEquals(EXPECTED.size() - 1, found.size());
    }

    @Test
    void serverSideIsTheReverse() throws Exception {
        assumeTrue(ToolProvider.getSystemJavaCompiler() != null, "needs a JDK to compile the test classes");
        Path lib = compile("lib", null, LIB);
        Path mod = compile("mod", lib, MOD);
        Map<String, String> raw = new LinkedHashMap<>();
        raw.put("side", "server");
        Map<String, Object> result = check(mod, lib, raw);
        assertEquals(Arrays.asList("mod.Info.server -> net.minecraft.server.Dedicated.serverThing()V"), found(result));
        assertTrue(result.containsKey("serverOnlyMethods"), String.valueOf(result.keySet()));
    }

    @Test
    void diffKeepsChangedMethodsAndFollowsThemIntoHelpers() throws Exception {
        assumeTrue(ToolProvider.getSystemJavaCompiler() != null, "needs a JDK to compile the test classes");
        assumeTrue(git(temp.toFile(), "--version") == 0, "needs git");
        Path lib = compile("lib", null, LIB);
        Path repo = Files.createDirectories(temp.resolve("repo"));
        String old = "package mod;\npublic class Old {\n"
            + "    public static String old(String s) { return net.minecraft.util.EnumChatFormatting.getTextWithoutFormattingCodes(s); }\n"
            + "}\n";
        String strip = "package mod;\npublic class Strip {\n" + "    public static String strip(String s) {\n"
            + "        return net.minecraft.util.EnumChatFormatting.getTextWithoutFormattingCodes(s);\n"
            + "    }\n"
            + "}\n";
        write(repo, "src/mod/Old.java", old);
        write(repo, "src/mod/Strip.java", strip);
        assertEquals(0, git(repo.toFile(), "init", "-q"));
        assertEquals(0, git(repo.toFile(), "add", "."));
        assertEquals(0, commit(repo.toFile(), "base"));
        // The change: a new server method calling the old helper, committed, and one not even added yet
        write(
            repo,
            "src/mod/NewThing.java",
            "package mod;\npublic class NewThing {\n" + "    public static String lines(String s) {\n"
                + "        return Strip.strip(s);\n"
                + "    }\n"
                + "}\n");
        assertEquals(0, git(repo.toFile(), "add", "."));
        assertEquals(0, commit(repo.toFile(), "change"));
        write(
            repo,
            "src/mod/Untracked.java",
            "package mod;\npublic class Untracked {\n"
                + "    public static Object mc() { return net.minecraft.client.Minecraft.getMinecraft(); }\n"
                + "}\n");
        Path classes = compileFrom("repo", lib, repo.resolve("src"));

        Map<String, String> raw = new LinkedHashMap<>();
        raw.put("diff", "HEAD~1");
        raw.put("project", repo.toString());
        Map<String, Object> result = check(classes, lib, raw);
        assertEquals(
            Arrays.asList("mod.NewThing.lines -> " + TEXT, "mod.Untracked.mc -> " + MC),
            found(result),
            String.valueOf(result));
        Map<String, Object> via = finding(result, "mod.NewThing", "lines");
        assertEquals(4, ((Number) via.get("line")).intValue());
        assertEquals(Arrays.asList("mod.Strip.strip (mod/Strip.java:4)"), via.get("via"));

        // Without --diff the helper's own use is what shows, and the caller isn't followed
        raw.remove("diff");
        List<String> all = found(check(classes, lib, raw));
        assertTrue(all.contains("mod.Strip.strip -> " + TEXT), String.valueOf(all));
        assertTrue(all.contains("mod.Old.old -> " + TEXT), String.valueOf(all));
        assertFalse(all.contains("mod.NewThing.lines -> " + TEXT), String.valueOf(all));
    }

    @Test
    void diffLinesComeFromTheNewSide() {
        Map<String, BitSet> diff = SideCheck.parseDiff(
            Arrays.asList(
                "diff --git a/src/a/A.java b/src/a/A.java",
                "--- a/src/a/A.java",
                "+++ b/src/a/A.java",
                "@@ -10,2 +10,3 @@ class A {",
                "@@ -40 +41 @@",
                "@@ -50,4 +52,0 @@",
                "--- a/src/a/Gone.java",
                "+++ /dev/null",
                "@@ -1,9 +0,0 @@"));
        assertEquals(1, diff.size());
        BitSet lines = diff.get("src/a/A.java");
        assertEquals("{10, 11, 12, 41, 52, 53}", lines.toString());
    }

    @Test
    void defaultInputIsWhicheverWasBuiltLast() throws IOException {
        Path project = Files.createDirectories(temp.resolve("project"));
        Path libs = Files.createDirectories(project.resolve("build/libs"));
        Path classes = Files.createDirectories(project.resolve("build/classes/java/main/a"));
        Path jar = Files.write(libs.resolve("mod-1.0-dev.jar"), new byte[0]);
        Files.write(libs.resolve("mod-1.0.jar"), new byte[0]);
        Path clazz = Files.write(classes.resolve("A.class"), new byte[0]);
        long now = System.currentTimeMillis();
        jar.toFile()
            .setLastModified(now - 60_000);
        clazz.toFile()
            .setLastModified(now);
        assertEquals(
            Arrays.asList(
                project.resolve("build/classes/java/main")
                    .toFile()),
            SideCheck.defaultInput(project.toFile()));
        jar.toFile()
            .setLastModified(now + 60_000);
        assertEquals(Arrays.asList(jar.toFile()), SideCheck.defaultInput(project.toFile()));
    }

    // ---- helpers ----

    private Map<String, Object> check(Path classes, Path lib, Map<String, String> extra)
        throws IOException, InterruptedException {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("from", classes.toString());
        raw.put("classpath", lib.toString());
        raw.put("gradle", "false");
        raw.put("project", temp.toString());
        if (extra != null) raw.putAll(extra);
        Map<String, Object> reply = SideCheck.run(
            CommandTable.get("side-check")
                .validate(raw));
        assertEquals(Boolean.TRUE, reply.get("ok"), String.valueOf(reply));
        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) reply.get("result");
        return result;
    }

    /** class.method -> target for each finding, in the reply's order. */
    @SuppressWarnings("unchecked")
    private static List<String> found(Map<String, Object> result) {
        List<String> out = new ArrayList<>();
        for (Object item : (List<Object>) result.get("findings")) {
            Map<String, Object> finding = (Map<String, Object>) item;
            String method = (String) finding.get("method");
            out.add(
                finding.get("class") + "." + method.substring(0, method.indexOf('(')) + " -> " + finding.get("target"));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> finding(Map<String, Object> result, String className, String method) {
        for (Object item : (List<Object>) result.get("findings")) {
            Map<String, Object> finding = (Map<String, Object>) item;
            if (className.equals(finding.get("class")) && ((String) finding.get("method")).startsWith(method + "(")) {
                return finding;
            }
        }
        throw new AssertionError("no finding in " + className + "." + method + ": " + result.get("findings"));
    }

    private static int lineOf(String source, String marker) {
        String[] lines = source.split("\n");
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].contains(marker)) return i + 1;
        }
        throw new AssertionError(marker);
    }

    private Path compile(String name, Path classpath, String[][] sources) throws IOException {
        Path src = Files.createDirectories(temp.resolve("src-" + name));
        for (String[] source : sources) write(src, source[0] + ".java", source[1]);
        return compileFrom(name, classpath, src);
    }

    /** Compiles every .java under src the way GTNH's Jabel builds come out, Java 8 class files. */
    private Path compileFrom(String name, Path classpath, Path src) throws IOException {
        Path out = Files.createDirectories(temp.resolve("out-" + name));
        List<String> args = new ArrayList<>(Arrays.asList("-d", out.toString(), "-nowarn", "-Xlint:-options"));
        if (!System.getProperty("java.specification.version")
            .startsWith("1.")) {
            args.addAll(Arrays.asList("--release", "8"));
        }
        if (classpath != null) args.addAll(Arrays.asList("-cp", classpath.toString()));
        try (java.util.stream.Stream<Path> walk = Files.walk(src)) {
            walk.filter(
                p -> p.toString()
                    .endsWith(".java"))
                .forEach(p -> args.add(p.toString()));
        }
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertEquals(0, compiler.run(null, null, null, args.toArray(new String[0])), "compiling " + name);
        return out;
    }

    private static void write(Path root, String relative, String content) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.write(file, content.getBytes(StandardCharsets.UTF_8));
    }

    private static int commit(File repo, String message) throws IOException, InterruptedException {
        return git(
            repo,
            "-c",
            "user.name=test",
            "-c",
            "user.email=test@example.invalid",
            "-c",
            "commit.gpgsign=false",
            "commit",
            "-q",
            "-m",
            message);
    }

    private static int git(File dir, String... args) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add("git");
        command.addAll(Arrays.asList(args));
        Process process;
        try {
            process = new ProcessBuilder(command).directory(dir)
                .redirectErrorStream(true)
                .start();
        } catch (IOException e) {
            return -1;
        }
        try (java.io.InputStream in = process.getInputStream()) {
            byte[] buffer = new byte[4096];
            while (in.read(buffer) > 0) {
                // Only the exit code matters
            }
        }
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            return -1;
        }
        return process.exitValue();
    }
}
