package com.gtnewhorizons.marionettenh.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

import net.minecraft.client.gui.GuiDisconnected;
import net.minecraft.client.gui.GuiErrorScreen;
import net.minecraft.client.gui.GuiGameOver;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Handler;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Phase;

class TroubleTest {

    /** Named like BetterCrashes' screen, the kind check goes by name. */
    static final class GuiCrashScreen extends GuiScreen {
    }

    /** Named like FML's, which extends GuiErrorScreen, so the name has to win over the class. */
    static final class GuiModsMissing extends GuiErrorScreen {

        GuiModsMissing() {
            super("Missing mods", "");
        }
    }

    private EventLog events;
    private Trouble trouble;
    private Dispatcher dispatcher;
    private final AtomicBoolean waitedThingHappened = new AtomicBoolean();

    @BeforeEach
    void setUp() {
        events = new EventLog();
        trouble = new Trouble(null, events);
        Map<String, Handler> handlers = new HashMap<>();
        handlers.put("state", args -> "state");
        handlers.put("wait-for", args -> (Dispatcher.Deferred) phase -> waitedThingHappened.get() ? "matched" : null);
        dispatcher = new Dispatcher(handlers);
        dispatcher.setWatchdog(trouble);
    }

    private CompletableFuture<Object> submit(String command) {
        return dispatcher.submit(CommandTable.get(command), new LinkedHashMap<String, Object>());
    }

    private void pump() {
        dispatcher.pump(Phase.CLIENT_END);
    }

    private static Map<String, Object> died() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("kind", "died");
        data.put("message", "the player died and the death screen is open");
        return data;
    }

    private static String code(CompletableFuture<Object> future) throws InterruptedException {
        try {
            future.get();
            return "ok";
        } catch (ExecutionException e) {
            return ((CommandException) e.getCause()).code;
        }
    }

    /** GuiDisconnected's constructor needs the game's translations, which a test doesn't have. */
    private static <T> T withoutConstructor(Class<T> type) throws Exception {
        java.lang.reflect.Field field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(((sun.misc.Unsafe) field.get(null)).allocateInstance(type));
    }

    @Test
    void screensThatMeanTrouble() throws Exception {
        assertEquals("died", Trouble.kind(new GuiGameOver()));
        assertEquals("disconnected", Trouble.kind(withoutConstructor(GuiDisconnected.class)));
        assertEquals("error_screen", Trouble.kind(new GuiErrorScreen("Oops", "something")));
        assertEquals("crashed", Trouble.kind(new GuiCrashScreen()));
        assertEquals("load_error", Trouble.kind(new GuiModsMissing()));
        assertNull(Trouble.kind(withoutConstructor(GuiMainMenu.class)));
        assertNull(Trouble.kind(null));
    }

    @Test
    void troubleStopsAWaitThatIsRunning() throws Exception {
        CompletableFuture<Object> waiting = submit("wait-for");
        pump();
        assertFalse(waiting.isDone());
        trouble.record(died());
        pump();
        assertEquals("trouble", code(waiting));
        try {
            waiting.get();
        } catch (ExecutionException e) {
            Map<String, Object> detail = ((CommandException) e.getCause()).detail;
            assertEquals("died", ((Map<?, ?>) detail.get("trouble")).get("kind"));
        }
    }

    @Test
    void aWaitThatHoldsStillGetsItsAnswer() throws Exception {
        CompletableFuture<Object> waiting = submit("wait-for");
        pump();
        // Such as wait-for --screen GuiGameOver, which holds in the same pump the death screen is noticed in
        trouble.record(died());
        waitedThingHappened.set(true);
        pump();
        assertEquals("matched", waiting.get());
    }

    @Test
    void troubleNobodyWasToldAboutStopsTheNextWait() throws Exception {
        trouble.record(died());
        CompletableFuture<Object> waiting = submit("wait-for");
        pump();
        assertEquals("trouble", code(waiting));
    }

    @Test
    void troubleAlreadyHandedOutLeavesNewWaitsAlone() throws Exception {
        trouble.record(died());
        assertEquals(
            1,
            trouble.drain()
                .size());
        CompletableFuture<Object> waiting = submit("wait-for");
        pump();
        pump();
        assertFalse(waiting.isDone());
    }

    @Test
    void quickCommandsAreNeverStopped() throws Exception {
        trouble.record(died());
        CompletableFuture<Object> state = submit("state");
        pump();
        assertEquals("state", state.get());
    }

    @Test
    void aDeathScreenReplacedByAFreshOneIsTheSameDeath() throws Exception {
        net.minecraft.client.Minecraft mc = withoutConstructor(net.minecraft.client.Minecraft.class);
        Trouble watching = new Trouble(mc, events);
        mc.currentScreen = withoutConstructor(GuiGameOver.class);
        watching.check();
        // What clicking Respawn does until the server answers
        mc.currentScreen = withoutConstructor(GuiGameOver.class);
        watching.check();
        assertEquals(
            1,
            watching.drain()
                .size());
        mc.currentScreen = null;
        watching.check();
        assertNull(watching.open);
        // Dying again after the respawn is a new death
        mc.currentScreen = withoutConstructor(GuiGameOver.class);
        watching.check();
        List<Object> again = watching.drain();
        assertEquals(1, again.size());
        assertFalse(((Map<?, ?>) again.get(0)).containsKey("text"), "the class name is no text");
    }

    @Test
    void aJoinThatGetsNowhereIsTroubleOnceAMinuteIsUp() throws Exception {
        CompletableFuture<Object> waiting = submit("wait-for");
        trouble.joinWait(true, 1_000);
        trouble.joinWait(true, 1_000 + Trouble.JOIN_STALL_MS - 1);
        pump();
        assertFalse(waiting.isDone(), "a minute isn't up yet");
        assertNull(trouble.open);
        trouble.joinWait(true, 1_000 + Trouble.JOIN_STALL_MS);
        pump();
        assertEquals("trouble", code(waiting));
        assertEquals("join_stalled", trouble.open.get("kind"));
        // Still stuck is the same trouble, not a new one every pump
        trouble.joinWait(true, 1_000 + 2 * Trouble.JOIN_STALL_MS);
        assertEquals(
            1,
            trouble.drain()
                .size());
    }

    @Test
    void aJoinThatFinishesClearsItsStall() {
        trouble.joinWait(true, 0);
        trouble.joinWait(true, Trouble.JOIN_STALL_MS);
        assertEquals("join_stalled", trouble.open.get("kind"));
        trouble.joinWait(false, Trouble.JOIN_STALL_MS + 1);
        assertNull(trouble.open);
        // The next join starts its own minute
        trouble.joinWait(true, 10 * Trouble.JOIN_STALL_MS);
        trouble.joinWait(true, 11 * Trouble.JOIN_STALL_MS - 1);
        assertNull(trouble.open);
        trouble.joinWait(true, 11 * Trouble.JOIN_STALL_MS);
        assertEquals("join_stalled", trouble.open.get("kind"));
    }

    @Test
    void eachAlertIsHandedOutOnce() {
        trouble.record(died());
        trouble.record(died());
        List<Object> first = trouble.drain();
        assertEquals(2, first.size());
        assertTrue(
            trouble.drain()
                .isEmpty());
        assertTrue(events.any("trouble", 0));
    }
}
