package com.gtnewhorizons.marionettenh.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

class Utf8ArgsTest {

    @Test
    void utf8ArgsComeBackFromTheEnvironment() {
        String[] lossy = { "items", "--search", "??????" };
        List<String> real = Utf8Args
            .fromEnv(lossy, "items\u001f--search\u001f\u0436\u0435\u043b\u0435\u0437\u043e\u001f");
        assertEquals(Arrays.asList("items", "--search", "\u0436\u0435\u043b\u0435\u0437\u043e"), real);
        // Left over from some other call, so not ours
        assertNull(Utf8Args.fromEnv(lossy, "state\u001f"));
        assertNull(Utf8Args.fromEnv(lossy, "items\u001f--filter\u001f\u0436\u0435\u043b\u0435\u0437\u043e\u001f"));
        assertNull(Utf8Args.fromEnv(lossy, null));
    }

    @Test
    void windowsCommandLineSplitsLikeTheCRuntime() {
        assertEquals(
            Arrays.asList("C:\\Program Files\\java.exe", "-jar", "a b.jar", "say \"hi\"", "x\\\\", "c:\\dir\\"),
            Utf8Args.splitWindows(
                "\"C:\\Program Files\\java.exe\" -jar \"a b.jar\" \"say \\\"hi\\\"\" x\\\\ \"c:\\dir\\\\\""));
        assertEquals(Arrays.asList("a", "", "b"), Utf8Args.splitWindows("a \"\" b"));
        String[] lossy = { "chat", "--text", "?????? world" };
        assertEquals(
            Arrays.asList("chat", "--text", "\u043f\u0440\u0438\u0432\u0435\u0442 world"),
            Utf8Args.fromCommandLine(
                lossy,
                "java -Dx=1 -jar m.jar chat --text \"\u043f\u0440\u0438\u0432\u0435\u0442 world\""));
    }

    @Test
    void onlyFreeTextIsWorthAskingWindowsAbout() {
        assertTrue(Utf8Args.hasFreeText(new String[] { "items", "--search", "gradle" }));
        assertTrue(Utf8Args.hasFreeText(new String[] { "@server", "command", "--text=say hi" }));
        assertTrue(Utf8Args.hasFreeText(new String[] { "--dir", "x", "state" }));
        assertTrue(!Utf8Args.hasFreeText(new String[] { "click-at", "--x", "1", "--y", "2", "--button", "left" }));
        assertTrue(!Utf8Args.hasFreeText(new String[] { "--timeout", "5", "state" }));
        assertTrue(!Utf8Args.hasFreeText(new String[] { "help", "items" }));
    }
}
