package com.gtnewhorizons.marionettenh.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnewhorizons.marionettenh.cli.launch.Launcher;
import com.gtnewhorizons.marionettenh.session.ControlFile;
import com.gtnewhorizons.marionettenh.session.OwnerFile;

class OwnersTest {

    @TempDir
    File temp;

    /** Stands in for a game's control port. */
    private ServerSocket port;

    @BeforeEach
    void listen() throws Exception {
        port = new ServerSocket(0, 8, InetAddress.getLoopbackAddress());
    }

    @AfterEach
    void close() throws Exception {
        port.close();
    }

    /**
     * A folder with a control file naming this JVM and a port that answers, which is as running a game as a test
     * gets.
     */
    private File liveGame(String name) throws Exception {
        File dir = new File(temp, name);
        new ControlFile(port.getLocalPort(), "token", dir).write();
        return dir;
    }

    private static long self() {
        return Owners.currentPid();
    }

    @SuppressWarnings("unchecked")
    private static String code(Map<String, Object> reply) {
        return (String) ((Map<String, Object>) reply.get("error")).get("code");
    }

    @Test
    void ownSessionNameWinsOverTheAgents() {
        Map<String, String> env = new HashMap<>();
        assertNull(Owners.caller(env));
        env.put("CLAUDE_CODE_SESSION_ID", "claude-1");
        assertEquals("claude-1", Owners.caller(env));
        env.put(Owners.SESSION_ENV, "  mine ");
        assertEquals("mine", Owners.caller(env));
        env.put(Owners.SESSION_ENV, " ");
        assertEquals("claude-1", Owners.caller(env));
    }

    @Test
    void noSessionMeansNoChecks() throws Exception {
        File game = liveGame("client");
        Owners.write(game, "a", false, self());
        assertNull(Owners.check(game, null, false, "state"));
        assertFalse(Owners.heldByOther(game, null));
    }

    @Test
    void anotherSessionsLiveGameIsRefused() throws Exception {
        File game = liveGame("client");
        Owners.write(game, "a", false, self());
        assertNull(Owners.check(game, "a", false, "state"));
        Map<String, Object> refused = Owners.check(game, "b", false, "state");
        assertNotNull(refused);
        assertEquals("other_session", code(refused));
        assertTrue(Owners.heldByOther(game, "b"));
        // Reading is fine
        assertNull(Owners.check(game, "b", false, "hello"));
        assertNull(Owners.check(game, "b", false, "logs"));
    }

    @Test
    void takeOverMakesItTheCallers() throws Exception {
        File game = liveGame("client");
        Owners.write(game, "a", false, self());
        assertNull(Owners.check(game, "b", true, "state"));
        assertEquals("b", Owners.read(game).session);
        assertEquals(self(), Owners.read(game).gamePid);
        assertNotNull(Owners.check(game, "a", false, "state"));
    }

    @Test
    void aGameTheOwnerDidNotLaunchIsFree() throws Exception {
        File game = liveGame("client");
        // Their game was another process, this one in the folder now is someone else's
        Owners.write(game, "a", false, self() + 1_000_000);
        assertNull(Owners.check(game, "b", false, "state"));
        assertFalse(Owners.heldByOther(game, "b"));
    }

    @Test
    void aCrashedGameIsFree() throws Exception {
        File game = liveGame("client");
        Owners.write(game, "a", false, self());
        assertTrue(Owners.heldByOther(game, "b"));
        // A crash leaves the control file behind but nothing answers on its port
        port.close();
        assertFalse(Owners.heldByOther(game, "b"));
        assertNull(Owners.check(game, "b", false, "state"));
    }

    @Test
    void aFolderWithNoGameIsFree() throws Exception {
        File game = new File(temp, "client");
        Owners.write(game, "a", false, self());
        assertNull(Owners.check(game, "b", false, "state"));
    }

    @Test
    void aLaunchStillGoingHoldsTheFolder() throws Exception {
        File game = new File(temp, "client");
        // This JVM is the launching CLI
        Owners.write(game, "a", true, -1);
        assertTrue(Owners.heldByOther(game, "b"));
        assertEquals("other_session", code(Owners.check(game, "b", false, "state")));
    }

    @Test
    void claimRefusesAndRollsBack() throws Exception {
        File game = liveGame("client");
        Owners.write(game, "a", false, self());
        try (Owners.Claim claim = new Owners.Claim("b")) {
            assertEquals("other_session", code(claim.take(game, false)));
        }
        assertEquals("a", Owners.read(game).session);

        File fresh = new File(temp, "fresh");
        try (Owners.Claim claim = new Owners.Claim("b")) {
            assertNull(claim.take(fresh, false));
            assertTrue(Owners.read(fresh).launching);
            // The launch failed, so nothing is left behind
        }
        assertNull(Owners.read(fresh));

        try (Owners.Claim claim = new Owners.Claim("b")) {
            assertNull(claim.take(game, true));
            // --take-over without the game coming up gives it back
        }
        assertEquals("a", Owners.read(game).session);
    }

    @Test
    void aGameLeftToLoadIsNotLaunchedOver() throws Exception {
        File game = new File(temp, "client");
        Process loading = new ProcessBuilder(
            new File(System.getProperty("java.home"), "bin/java").getPath(),
            "-cp",
            System.getProperty("java.class.path"),
            Sleeper.class.getName()).start();
        try {
            long pid = ((Number) Process.class.getMethod("pid")
                .invoke(loading)).longValue();
            try (Owners.Claim claim = new Owners.Claim("a")) {
                assertNull(claim.take(game, false));
                claim.stillLoading(game, pid);
            }
            // Nothing listens there yet, so its own session saw a free folder and started a second game in it
            for (String caller : new String[] { "a", "b" }) {
                try (Owners.Claim claim = new Owners.Claim(caller)) {
                    assertEquals("already_launching", code(claim.take(game, true)));
                }
            }
            assertEquals("a", Owners.read(game).session);
        } finally {
            loading.destroyForcibly()
                .waitFor();
        }
        try (Owners.Claim claim = new Owners.Claim("b")) {
            assertNull(claim.take(game, false), "it died, so the folder is free again");
        }
    }

    public static final class Sleeper {

        public static void main(String[] args) throws Exception {
            Thread.sleep(60_000);
        }
    }

    @Test
    void aFailedLaunchLeavesWhatTheGameWrote() throws Exception {
        File game = new File(temp, "client");
        try (Owners.Claim claim = new Owners.Claim("b")) {
            assertNull(claim.take(game, false));
            // The game is up and says whose it is, then the launch gives up on it
            Owners.write(game, "b", false, 1234);
        }
        assertEquals(1234, Owners.read(game).gamePid);
    }

    @Test
    void claimKeepsTheGameOnceItIsUp() throws Exception {
        File game = liveGame("client");
        try (Owners.Claim claim = new Owners.Claim("b")) {
            assertNull(claim.take(game, false));
            claim.launched(game);
        }
        Owners.Owner owner = Owners.read(game);
        assertEquals("b", owner.session);
        assertFalse(owner.launching);
        assertEquals(self(), owner.gamePid);
    }

    @Test
    void aLaunchWithNoSessionClearsTheClaim() throws Exception {
        File game = liveGame("client");
        Owners.write(game, "a", false, self() + 1_000_000);
        try (Owners.Claim claim = new Owners.Claim(null)) {
            assertNull(claim.take(game, false));
            claim.launched(game);
        }
        assertNull(Owners.read(game));
    }

    @Test
    void findsTheCallersGameNextToTheUsualFolder() throws Exception {
        File run = new File(temp, "run");
        File usual = liveGame("run/client");
        File theirs = liveGame("run/client-b");
        new File(run, "server").mkdirs();
        Owners.write(usual, "a", false, self());
        Owners.write(theirs, "b", false, self());
        String base = usual.getPath();
        assertEquals(
            theirs.getPath(),
            Owners.ownedBy("b", base)
                .getPath());
        assertEquals(
            usual.getPath(),
            Owners.ownedBy("a", base)
                .getPath());
        assertNull(Owners.ownedBy("c", base));
        assertNull(Owners.ownedBy(null, base));
        List<File> all = Owners.withSiblings(base);
        assertEquals(2, all.size());
    }

    @Test
    void pickSkipsOtherSessionsGames() throws Exception {
        File a = liveGame("a");
        File b = liveGame("b");
        Owners.write(a, "one", false, self());
        // b is newer but held by someone else
        b.setLastModified(System.currentTimeMillis() + 10_000);
        ControlFile.location(b)
            .setLastModified(System.currentTimeMillis() + 10_000);
        Owners.write(b, "two", false, self());
        String[] both = { a.getPath(), b.getPath() };
        assertEquals(a.getPath(), Targets.pick(both, null, "one"));
        assertEquals(b.getPath(), Targets.pick(both, null, "two"));
        assertEquals(b.getPath(), Targets.pick(both, null, null));
    }

    @Test
    void initScriptStringsAreQuoted() {
        assertEquals("'C:/game/run/client-b'", Launcher.groovyString("C:\\game\\run\\client-b"));
        assertEquals("'it\\'s'", Launcher.groovyString("it's"));
    }

    @Test
    void aGameStartedByHandBelongsToItsSession() throws Exception {
        Map<String, String> env = new HashMap<>();
        assertNull(OwnerFile.claimForGame(temp, env, 7));
        assertNull(Owners.read(temp), "nobody's, so no owner");

        env.put("CLAUDE_CODE_SESSION_ID", "claude-1");
        assertEquals("claude-1", OwnerFile.claimForGame(temp, env, 7));
        Owners.Owner owner = Owners.read(temp);
        assertEquals(7, owner.gamePid);
        assertFalse(owner.launching);
        assertTrue(owner.byHand);
        assertTrue(owner.is("claude-1", "claude-1"));
        // The same agent session naming itself for its marionette commands, but not for the java it ran
        assertTrue(owner.is("backlog", "claude-1"));
        assertFalse(owner.is("backlog", "claude-2"));
        assertFalse(owner.is(null, null));
    }

    @Test
    void aLaunchedGameBelongsToExactlyTheSessionThatLaunchedIt() {
        Map<String, String> env = new HashMap<>();
        env.put("CLAUDE_CODE_SESSION_ID", "claude-1");
        env.put(OwnerFile.SESSION_ENV, "agent-2");
        env.put(OwnerFile.LAUNCHED_ENV, "true");
        assertEquals("agent-2", OwnerFile.claimForGame(temp, env, 7));
        Owners.Owner owner = Owners.read(temp);
        assertFalse(owner.byHand);
        assertTrue(owner.is("agent-2", "claude-1"));
        // Several agents share one session id, and mustn't drive each other's games
        assertFalse(owner.is("agent-3", "claude-1"));
    }
}
