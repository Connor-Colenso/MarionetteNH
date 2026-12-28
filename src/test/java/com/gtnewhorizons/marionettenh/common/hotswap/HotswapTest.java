package com.gtnewhorizons.marionettenh.common.hotswap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnewhorizons.marionettenh.common.inspect.Peek;
import com.gtnewhorizons.marionettenh.network.CommandException;

class HotswapTest {

    @Test
    void classNamesComeFromPaths() {
        assertEquals("com.example.Thing$Inner", Hotswap.className("com/example/Thing$Inner.class"));
    }

    @Test
    void mixinsAreToldApartByTheirAnnotation() throws IOException {
        assertTrue(Hotswap.isMixin(classBytes("com/gtnewhorizons/marionettenh/mixins/early/MixinMouseHelper.class")));
        assertTrue(
            Hotswap.isMixin(
                classBytes("com/gtnewhorizons/marionettenh/mixins/early/MixinTileEntityRendererDispatcher.class")));
        // Hotswap has the annotation's name in it as a string, which once made it reload itself as a mixin.
        assertFalse(Hotswap.isMixin(classBytes("com/gtnewhorizons/marionettenh/common/hotswap/Hotswap.class")));
        assertFalse(Hotswap.isMixin(classBytes("com/gtnewhorizons/marionettenh/common/inspect/Peek.class")));
        assertFalse(Hotswap.isMixin("Lorg/spongepowered/asm/mixin/Mixin;".getBytes(StandardCharsets.ISO_8859_1)));
    }

    private static byte[] classBytes(String path) throws IOException {
        try (java.io.InputStream in = HotswapTest.class.getClassLoader()
            .getResourceAsStream(path)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            return out.toByteArray();
        }
    }

    @Test
    void aLibsFolderGivesItsNewestPackJar(@TempDir File libs) throws IOException {
        File old = touch(new File(libs, "mod-1.0.jar"), 1_000_000);
        File newest = touch(new File(libs, "mod-1.1.jar"), 3_000_000);
        touch(new File(libs, "mod-1.2-dev.jar"), 5_000_000);
        touch(new File(libs, "mod-1.2-sources.jar"), 6_000_000);
        // Outside a dev run the game wants the reobfuscated jar, so -dev and -sources are passed over.
        assertEquals(newest, Hotswap.newestJar(libs));
        assertTrue(old.exists());
    }

    @Test
    void aClassesFolderIsNotMistakenForALibsFolder(@TempDir File classes) throws IOException {
        new File(classes, "com").mkdirs();
        touch(new File(classes, "stray.jar"), 1_000_000);
        assertNull(Hotswap.newestJar(classes));
    }

    @Test
    void fromListsJarsAndFolders(@TempDir File dir) throws IOException {
        File jar = touch(new File(dir, "a.jar"), 1_000_000);
        File classes = new File(dir, "classes/com");
        classes.mkdirs();
        List<Hotswap.Source> sources = Hotswap
            .sources(jar.getPath() + ", " + classes.getParent(), HotswapTest.class.getClassLoader());
        assertEquals(2, sources.size());
        assertTrue(sources.get(0).jar);
        assertFalse(sources.get(1).jar);
        assertThrows(
            CommandException.class,
            () -> Hotswap.sources(new File(dir, "nope.jar").getPath(), HotswapTest.class.getClassLoader()));
    }

    @Test
    void withoutAnAgentItSaysSo() {
        CommandException e = assertThrows(
            CommandException.class,
            () -> Hotswap.run(new File("."), new LinkedHashMap<String, Object>()));
        assertEquals("needs_agent", e.code);
    }

    private static File touch(File file, long modified) throws IOException {
        Files.write(file.toPath(), new byte[0]);
        file.setLastModified(modified);
        return file;
    }

    // ---- poke ----

    static final class Box {

        int number = 1;
        boolean flag;
        String text = "old";
        Thread.State state = Thread.State.NEW;
        int[] array = { 1, 2, 3 };
        List<String> list = new ArrayList<>(Arrays.asList("a", "b"));
        Map<String, Integer> map = new LinkedHashMap<>();
        Box inner;
        static double ratio = 0.5;
    }

    @Test
    void pokeSetsFieldsOfEveryPlainKind() throws Exception {
        Box box = new Box();
        box.inner = new Box();
        box.map.put("k", 1);
        Map<String, Object> reply = Peek.write(box, "number", "0x10", 0);
        assertEquals(16, box.number);
        assertEquals(1L, reply.get("before"));
        assertEquals(16L, reply.get("after"));
        Peek.write(box, "flag", "true", 0);
        assertTrue(box.flag);
        Peek.write(box, "text", "new words", 0);
        assertEquals("new words", box.text);
        Peek.write(box, "state", "blocked", 0);
        assertEquals(Thread.State.BLOCKED, box.state);
        Peek.write(box, "inner.number", "7", 0);
        assertEquals(7, box.inner.number);
        Peek.write(box, "array[1]", "20", 0);
        assertEquals(20, box.array[1]);
        Peek.write(box, "list[0]", "z", 0);
        assertEquals("z", box.list.get(0));
        Peek.write(box, "map[k]", "5", 0);
        assertEquals(5, box.map.get("k"));
        Peek.write(box, "inner", "null", 0);
        assertNull(box.inner);
        Peek.write(new Peek.Statics(Box.class), "ratio", "0.25", 0);
        assertEquals(0.25, Box.ratio);
    }

    @Test
    void pokeRefusesWhatItCantBuild() {
        Box box = new Box();
        assertThrows(CommandException.class, () -> Peek.write(box, "number", "seven", 0));
        assertThrows(CommandException.class, () -> Peek.write(box, "nothere", "1", 0));
        assertThrows(CommandException.class, () -> Peek.write(box, "inner", "Box", 0));
        assertThrows(CommandException.class, () -> Peek.write(box, "state", "NOT_A_STATE", 0));
    }
}
