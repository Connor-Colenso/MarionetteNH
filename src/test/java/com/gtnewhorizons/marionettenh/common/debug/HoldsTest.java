package com.gtnewhorizons.marionettenh.common.debug;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.gtnewhorizons.held.HeldProgram;

/** In a JVM of its own, since only one started with its debugger can hold a thread. */
class HoldsTest {

    @Test
    @Timeout(60)
    void holdsOneThreadAndLetsItGo() throws Exception {
        Process child = new ProcessBuilder(
            new File(System.getProperty("java.home"), "bin/java").getPath(),
            "-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=127.0.0.1:0",
            "-cp",
            System.getProperty("java.class.path"),
            HeldProgram.class.getName()).redirectErrorStream(true)
                .start();
        StringBuilder said = new StringBuilder();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(child.getInputStream()))) {
            String line;
            while ((line = in.readLine()) != null) {
                said.append(line)
                    .append('\n');
                if (line.startsWith("Listening for transport") && said.indexOf("sent") < 0) {
                    child.getOutputStream()
                        .write((line.replaceAll(".*: ", "") + "\n").getBytes("UTF-8"));
                    child.getOutputStream()
                        .flush();
                    said.append("sent\n");
                }
            }
        }
        assertEquals(true, child.waitFor(10, TimeUnit.SECONDS));
        assertEquals(0, child.exitValue(), said.toString());
    }
}
