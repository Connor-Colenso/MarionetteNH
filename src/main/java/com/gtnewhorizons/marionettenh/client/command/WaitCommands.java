package com.gtnewhorizons.marionettenh.client.command;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;

import com.gtnewhorizons.marionettenh.client.ClientRuntime;
import com.gtnewhorizons.marionettenh.command.ArgSpec;
import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.common.command.CommonCommands;
import com.gtnewhorizons.marionettenh.common.inspect.PeekWait;
import com.gtnewhorizons.marionettenh.log.LogReader;
import com.gtnewhorizons.marionettenh.log.LogTail;
import com.gtnewhorizons.marionettenh.log.WaitGuard;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Phase;
import com.gtnewhorizons.marionettenh.session.WaitHistory;
import com.gtnewhorizons.marionettenh.util.FileWait;
import com.gtnewhorizons.marionettenh.util.Json;

import cpw.mods.fml.common.registry.GameData;

/** wait-for. */
final class WaitCommands extends ClientCommands {

    private final ServerSideCommands server;

    WaitCommands(ClientRuntime runtime, ServerSideCommands server) {
        super(runtime);
        this.server = server;
    }

    private interface Condition {

        boolean holds();
    }

    Object waitFor(Map<String, Object> args) {
        if (args.containsKey("peek")) return new PeekWait(server::peek, args, mc.mcDataDir);
        String key = WaitHistory.key(args);
        LogTail tail = !args.containsKey("log") ? null
            : new LogTail(
                LogReader.liveLogs(mc.mcDataDir),
                CommonCommands.pattern(args, "log", 0),
                Boolean.TRUE.equals(args.get("log-from-start")));
        FileWait file = CommonCommands.fileWait(args);
        Condition condition = tail != null ? tail::poll : file != null ? file::poll : condition(args);
        // Waits for something the player or a command set going stop when that threw. Loading a world logs all sorts.
        boolean guardByDefault = !args.containsKey("ready") && !args.containsKey("world") && !args.containsKey("ticks");
        WaitGuard guard = CommonCommands.guard(mc.mcDataDir, args, guardByDefault);
        long stuckMs = CommonCommands.stuckMs(args);
        long deadline = System.currentTimeMillis() + (long) (((Number) args.get("timeout")).doubleValue() * 1000);
        long started = System.currentTimeMillis();
        String description = asked(args);
        return (Deferred) phase -> {
            if (phase != Phase.RENDER_START && phase != Phase.CLIENT_END) return null;
            if (condition.holds()) {
                Map<String, Object> out = map("matched", Boolean.TRUE);
                long waited = System.currentTimeMillis() - started;
                out.put("waitedMs", waited);
                // A wait that held straight away says nothing about how long the thing takes.
                if (waited > 100) WaitHistory.record(mc.mcDataDir, key, waited);
                out.put("screen", screenName());
                if (tail != null) out.put("line", tail.matched());
                if (file != null) out.putAll(file.result(intArg(args, "show")));
                return out;
            }
            CommonCommands.failIfGuarded(guard, System.currentTimeMillis() - started);
            if (file != null) CommonCommands.failIfFileStuck(file, stuckMs);
            if (System.currentTimeMillis() > deadline) {
                throw new CommandException(
                    "timeout",
                    "condition never held: " + description
                        + (file != null ? ", " + file.describe() : ", the open screen is " + screenName())
                        + WaitHistory.hint(mc.mcDataDir, key)
                        + eventHint(args),
                    file != null ? map("resume", file.resume()) : null);
            }
            return null;
        };
    }

    /** The arguments that were given, without the defaults filled in for the rest. */
    private static String asked(Map<String, Object> args) {
        Map<String, Object> given = new LinkedHashMap<>(args);
        for (ArgSpec arg : CommandTable.get("wait-for").args) {
            if (arg.defaultValue != null && arg.defaultValue.equals(given.get(arg.name))) given.remove(arg.name);
        }
        return Json.write(given);
    }

    Condition condition(Map<String, Object> args) {
        if (args.containsKey("ready")) {
            // The client thread only starts pumping once loading is over, so all that's left is the first screen.
            return () -> mc.currentScreen != null || mc.theWorld != null;
        }
        if (args.containsKey("screen")) {
            String wanted = (String) args.get("screen");
            return () -> screenMatches(wanted);
        }
        if (args.containsKey("world")) {
            boolean wanted = (Boolean) args.get("world");
            return () -> (mc.theWorld != null && mc.thePlayer != null) == wanted;
        }
        if (args.containsKey("ticks")) {
            long target = runtime.clientTicks() + (Long) args.get("ticks");
            return () -> runtime.clientTicks() >= target;
        }
        if (args.containsKey("event")) {
            String type = (String) args.get("event");
            // since is a number for file waits (epoch ms), so it arrives as a Double
            long since = args.containsKey("since") ? runtime.events.fromCursor(((Number) args.get("since")).longValue())
                : runtime.events.head();
            return () -> runtime.events.any(type, since);
        }
        String wanted = (String) args.get("item");
        if (!args.containsKey("slot")) throw new CommandException("bad_args", "item needs slot as well");
        int index = intArg(args, "slot");
        return () -> {
            if (!(mc.currentScreen instanceof GuiContainer)) return false;
            List<?> slots = ((GuiContainer) mc.currentScreen).inventorySlots.inventorySlots;
            if (index < 0 || index >= slots.size()) return false;
            ItemStack stack = ((Slot) slots.get(index)).getStack();
            return stack != null && wanted.equals(
                GameData.getItemRegistry()
                    .getNameForObject(stack.getItem()));
        };
    }

    /** For an event wait that timed out: the types this run has recorded, so a misspelled one shows. */
    String eventHint(Map<String, Object> args) {
        Object type = args.get("event");
        if (type == null) return "";
        java.util.Set<String> seen = runtime.events.types();
        if (seen.contains(type)) return "";
        return ". No " + type + " event has been recorded this run, the types seen are " + seen;
    }
}
