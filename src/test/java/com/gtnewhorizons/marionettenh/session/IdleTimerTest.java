package com.gtnewhorizons.marionettenh.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnewhorizons.marionettenh.command.ArgSpec.ArgException;
import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.command.Durations;

class IdleTimerTest {

    private static final long MINUTE = 60_000L;

    @TempDir
    File temp;

    /** The time each test steps its timer to. */
    private long now = 1_000_000L;

    /** Steps once a second for that long, and says whether the timer ever wanted the game closed. */
    private boolean run(IdleTimer timer, long ms, boolean inUse, boolean handedOver) {
        boolean due = timer.step(now, inUse, handedOver);
        for (long end = now + ms; now < end;) {
            now += 1000;
            due |= timer.step(now, inUse, handedOver);
        }
        return due;
    }

    private static IdleTimer armed() {
        IdleTimer timer = new IdleTimer(-1);
        timer.arm();
        return timer;
    }

    @Test
    void closesAfterHalfAnHourOfNothing() {
        IdleTimer timer = armed();
        assertFalse(run(timer, 30 * MINUTE - 1000, false, false));
        assertTrue(run(timer, 1000, false, false));
    }

    @Test
    void aGameNobodyDrivesNeverCloses() {
        IdleTimer timer = new IdleTimer(-1);
        assertFalse(run(timer, 24 * 60 * MINUTE, false, false));
        assertNull(
            timer.describe()
                .get("closesInSeconds"));
        // The first command makes it a session's game
        timer.commandStarted();
        timer.commandEnded();
        assertTrue(run(timer, 31 * MINUTE, false, false));
    }

    @Test
    void aCommandStartsTheWaitOver() {
        IdleTimer timer = armed();
        assertFalse(run(timer, 29 * MINUTE, false, false));
        timer.commandStarted();
        timer.commandEnded();
        assertEquals(30 * MINUTE, timer.closesInMs(), "before the game has even ticked again");
        assertFalse(run(timer, 29 * MINUTE, false, false));
        assertTrue(run(timer, 2 * MINUTE, false, false));
    }

    @Test
    void aCommandStillRunningIsUse() {
        IdleTimer timer = armed();
        timer.commandStarted();
        assertFalse(run(timer, 3 * 60 * MINUTE, false, false));
        timer.commandEnded();
        assertTrue(run(timer, 31 * MINUTE, false, false));
    }

    @Test
    void someonePlayingIsUse() {
        IdleTimer timer = armed();
        assertFalse(run(timer, 5 * 60 * MINUTE, true, false));
        assertFalse(run(timer, 29 * MINUTE, false, false));
    }

    @Test
    void aGameHandedOverWaitsTwoHours() {
        IdleTimer timer = armed();
        assertFalse(run(timer, 119 * MINUTE, false, true));
        assertTrue(run(timer, MINUTE, false, true));
    }

    @Test
    void keepHoldsItOpenForThatLong() {
        IdleTimer timer = armed();
        timer.keep(3 * 60 * MINUTE);
        assertFalse(run(timer, 180 * MINUTE - 1000, false, false));
        assertTrue(run(timer, 1000, false, false));
    }

    @Test
    void aShortKeepNeverShortensTheLimit() {
        IdleTimer timer = armed();
        timer.keep(MINUTE);
        assertFalse(run(timer, 29 * MINUTE, false, false));
        timer.keep(3 * 60 * MINUTE);
        timer.keep(0);
        assertEquals(30 * MINUTE, timer.closesInMs());
    }

    @Test
    void countsDownTheLastFiveMinutes() {
        IdleTimer timer = armed();
        run(timer, 24 * MINUTE, false, false);
        assertFalse(timer.closingSoon());
        run(timer, 90_000, false, false);
        assertTrue(timer.closingSoon());
        assertEquals(
            Boolean.TRUE,
            timer.describe()
                .get("closingSoon"));
        timer.commandStarted();
        assertFalse(timer.closingSoon());
        timer.commandEnded();
    }

    /** A machine that slept for a night must not close every game the moment it wakes. */
    @Test
    void sleepIsNotIdleTime() {
        IdleTimer timer = armed();
        run(timer, MINUTE, false, false);
        now += 9 * 60 * MINUTE;
        assertFalse(timer.step(now, false, false));
        assertTrue(timer.closesInMs() > 28 * MINUTE);
        // Nor does the clock going back count, or stop it counting on
        now -= 60 * MINUTE;
        assertFalse(timer.step(now, false, false));
        assertTrue(run(timer, 30 * MINUTE, false, false));
    }

    @Test
    void theEnvironmentSetsTheLimitAndKeep() {
        Map<String, String> env = new HashMap<>();
        env.put(IdleTimer.LIMIT_ENV, "2m");
        IdleTimer timer = IdleTimer.fromEnvironment(env);
        timer.arm();
        assertFalse(run(timer, MINUTE, false, true));
        assertTrue(run(timer, MINUTE, false, true), "an own limit goes for a handed over game too");

        env.put(IdleTimer.LIMIT_ENV, "0");
        timer = IdleTimer.fromEnvironment(env);
        timer.arm();
        assertFalse(run(timer, 24 * 60 * MINUTE, false, false));

        env.put(IdleTimer.LIMIT_ENV, "soon");
        env.put(IdleTimer.KEEP_ENV, "1h");
        timer = IdleTimer.fromEnvironment(env);
        timer.arm();
        assertFalse(run(timer, 59 * MINUTE, false, false));
        assertTrue(run(timer, MINUTE, false, false));
    }

    @Test
    void readsLengthsOfTime() {
        assertEquals(90_000, Durations.parse("90s"));
        assertEquals(45 * MINUTE, Durations.parse(" 45M "));
        assertEquals(90 * MINUTE, Durations.parse("1h30m"));
        assertEquals(90 * MINUTE, Durations.parse("1h 30m"));
        assertEquals(90 * MINUTE, Durations.parse("1.5h"));
        assertEquals(0, Durations.parse("0"));
        assertEquals(CommandTable.MAX_WAIT_MS, Durations.parse("9000d"));
        for (String wrong : new String[] { null, "", "30", "3 hours", "h", "-3h", "1h30", "3h?" }) {
            assertThrows(ArgException.class, () -> Durations.parse(wrong), wrong);
        }
    }

    @Test
    void writesLengthsOfTime() {
        assertEquals("0s", Durations.format(-5));
        assertEquals("40s", Durations.format(40_999));
        assertEquals("30m", Durations.format(30 * MINUTE));
        assertEquals("2h 5m", Durations.format(125 * MINUTE + 9000));
        assertEquals("2h", Durations.format(120 * MINUTE + 9000));
        assertEquals("1d 1h", Durations.format(25 * 60 * MINUTE));
    }

    @Test
    void saysWhyTheLastGameClosed() {
        assertNull(IdleClosed.describe(temp));
        assertTrue(new File(temp, "marionette").mkdirs());
        IdleClosed.write(temp, 30 * MINUTE);
        assertTrue(
            IdleClosed.describe(temp)
                .contains("after 30m with nothing using it"));
        IdleClosed.clear(temp);
        assertNull(IdleClosed.describe(temp));
    }
}
