package com.gtnewhorizons.marionettenh.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

class LaunchRecordTest {

    @Test
    void theFirstThreadOptionIsReadFromThisProcessOnly() {
        assertTrue(
            LaunchRecord.startedOnFirstThread(Collections.singletonMap("JAVA_STARTED_ON_FIRST_THREAD_42", "1"), "42"));
        // The parent's, inherited
        assertFalse(
            LaunchRecord.startedOnFirstThread(Collections.singletonMap("JAVA_STARTED_ON_FIRST_THREAD_41", "1"), "42"));
    }

    @Test
    void anOlderMacRecordGetsTheOptionItNeeds() {
        String main = "com.gtnewhorizons.retrofuturabootstrap.MainStartOnFirstThread";
        List<String> args = Collections.singletonList("-Xmx2G");
        List<String> fixed = Arrays.asList("-Xmx2G", "-XstartOnFirstThread");
        assertEquals(fixed, LaunchRecord.withFirstThread(args, main, true));
        assertEquals(fixed, LaunchRecord.withFirstThread(fixed, main, true));
        assertEquals(args, LaunchRecord.withFirstThread(args, main, false));
        assertEquals(args, LaunchRecord.withFirstThread(args, "net.minecraft.launchwrapper.Launch", true));
    }

    @Test
    void whatOneReplayAddedIsNotInTheNext() {
        List<String> before = Arrays.asList("-Xmx6G", "-Dmine=1");
        List<String> ran = new ArrayList<>(before);
        ran.addAll(Arrays.asList("-XX:+StartAttachListener", "-Dtext=two words", "-Dmine=1"));
        String extras = "-XX:+StartAttachListener\n-Dtext=two words\n-Dmine=1";
        assertEquals(before, LaunchRecord.withoutExtras(ran, extras));
        assertEquals(ran, LaunchRecord.withoutExtras(ran, null));
        assertEquals(before, LaunchRecord.withoutExtras(before, "-Dgone=1"));
    }
}
