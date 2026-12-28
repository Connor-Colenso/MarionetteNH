package com.gtnewhorizons.marionettenh.common.inspect;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraftforge.common.DimensionManager;

import com.gtnewhorizons.marionettenh.command.Expect;
import com.gtnewhorizons.marionettenh.common.command.CommonCommands;
import com.gtnewhorizons.marionettenh.common.world.Freeze;
import com.gtnewhorizons.marionettenh.log.WaitGuard;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Handler;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Phase;
import com.gtnewhorizons.marionettenh.session.WaitHistory;

import cpw.mods.fml.common.FMLCommonHandler;

/**
 * wait-for --peek: reads a value once a tick through the side's own peek handler, which may itself hand the read to
 * the integrated server, until the checks hold. Replaces a polling loop of peek calls from outside.
 */
public final class PeekWait implements Deferred {

    private static final String[] PEEK_ARGS = { "root", "class", "side", "x", "y", "z", "dim", "player" };
    private static final String[] CHECKS = { "equals", "not-equals", "matches", "min", "max" };
    private static final Object UNSET = new Object();

    private final Handler peek;
    private final Map<String, Object> args;
    private final Map<String, Object> peekArgs = new LinkedHashMap<>();
    private final boolean changes;
    private final File gameDir;
    private final String key;
    private final long started = System.currentTimeMillis();
    private final long deadline;
    private Deferred pending;
    private Object first = UNSET;
    private long polls;
    private final WaitGuard guard;
    private final long stuckMs;
    private String lastSeen;
    private long lastChangeAt = System.currentTimeMillis();

    public PeekWait(Handler peek, Map<String, Object> args, File gameDir) {
        this.peek = peek;
        this.args = args;
        this.gameDir = gameDir;
        changes = Boolean.TRUE.equals(args.get("changes"));
        boolean any = changes;
        for (String check : CHECKS) any |= args.get(check) != null;
        if (!any) {
            throw new CommandException(
                "bad_args",
                "peek needs something to wait for: equals, not-equals, matches, min, max or changes");
        }
        for (String name : PEEK_ARGS) {
            if (args.containsKey(name)) peekArgs.put(name, args.get(name));
        }
        peekArgs.put("path", args.get("peek"));
        peekArgs.put("depth", 0L);
        key = "peek:" + args.get("peek");
        deadline = started + (long) (((Number) args.get("timeout")).doubleValue() * 1000);
        guard = CommonCommands.guard(gameDir, args, true);
        stuckMs = CommonCommands.stuckMs(args);
    }

    @Override
    public Object poll(Phase phase) throws Exception {
        if (pending == null) {
            // One read a tick is plenty and keeps a server side read from piling up.
            if (phase != Phase.CLIENT_END) return null;
            Object reply = peek.run(peekArgs);
            if (reply instanceof Deferred) {
                pending = (Deferred) reply;
                return null;
            }
            return consider(reply);
        }
        Object reply = pending.poll(phase);
        if (reply == null) {
            if (System.currentTimeMillis() <= deadline) return null;
            throw new CommandException(
                "timeout",
                args.get("peek") + " wasn't read again before the timeout, the server is busy or hung, after "
                    + polls
                    + " reads");
        }
        pending = null;
        return consider(reply);
    }

    @Override
    public void cancel() {
        if (pending != null) pending.cancel();
    }

    /** A server with nobody on it stops ticking the very thing being waited for. Only ever so on a dedicated one. */
    private String frozenNote() {
        if (FMLCommonHandler.instance()
            .getSide()
            .isClient()) return "";
        Object dim = args.get("dim");
        String hint = Freeze.hint(DimensionManager.getWorld(dim instanceof Number id ? id.intValue() : 0));
        return hint == null ? "" : ". " + hint;
    }

    private Object consider(Object reply) {
        polls++;
        Object value = reply instanceof Map ? ((Map<?, ?>) reply).get("value") : reply;
        boolean firstRead = first == UNSET;
        if (firstRead) first = value;
        String seen = Expect.describe(value);
        if (!seen.equals(lastSeen)) {
            lastSeen = seen;
            lastChangeAt = System.currentTimeMillis();
        }
        boolean changed = !seen.equals(Expect.describe(first));
        boolean holds = (!changes || changed) && Expect.check(value, args) == null;
        if (holds) {
            long waited = System.currentTimeMillis() - started;
            WaitHistory.record(gameDir, key, waited);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("matched", Boolean.TRUE);
            out.put("waitedMs", waited);
            out.put("value", value);
            out.put("first", first);
            out.put("polls", polls);
            return out;
        }
        CommonCommands.failIfGuarded(guard, System.currentTimeMillis() - started);
        long quiet = System.currentTimeMillis() - lastChangeAt;
        if (stuckMs > 0 && quiet >= stuckMs) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("value", value);
            detail.put("first", first);
            detail.put("quietMs", quiet);
            detail.put("polls", polls);
            throw new CommandException(
                "stuck",
                args.get("peek") + " stayed "
                    + seen
                    + " for "
                    + quiet / 1000
                    + "s"
                    + (changes ? "" : ", and " + Expect.check(value, args))
                    + frozenNote(),
                detail);
        }
        if (System.currentTimeMillis() > deadline) {
            String why = changes && !changed ? "it stayed " + Expect.describe(value) : Expect.check(value, args);
            throw new CommandException(
                "timeout",
                args.get("peek") + " never got there: "
                    + why
                    + " after "
                    + polls
                    + " reads"
                    + frozenNote()
                    + WaitHistory.hint(gameDir, key));
        }
        return null;
    }
}
