package com.gtnewhorizons.marionettenh.common.inspect;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.gtnewhorizons.marionettenh.network.CommandException;

/**
 * What every poked value was before its first poke, so poke --undo can put a game back after a test, one whose script
 * was killed half way included. The owners are held weakly: a tile or world that has gone needs nothing put back.
 */
public final class Pokes {

    /** Puts one value back on its owner. */
    interface Setter {

        void set(Object owner, Object value) throws ReflectiveOperationException;
    }

    private static final class Poke {

        String side;
        String path;
        String member;
        WeakReference<Object> owner;
        Object before;
        Setter setter;
    }

    private static final List<Poke> POKES = Collections.synchronizedList(new ArrayList<>());

    private Pokes() {}

    /** Keeps the value from before the first poke only. Poking it again doesn't change what undo goes back to. */
    static void remember(String side, String path, Object owner, String member, Object before, Setter setter) {
        synchronized (POKES) {
            for (Iterator<Poke> all = POKES.iterator(); all.hasNext();) {
                Poke old = all.next();
                Object held = old.owner.get();
                if (held == null) all.remove();
                else if (held == owner && old.member.equals(member)) return;
            }
            Poke poke = new Poke();
            poke.side = side;
            poke.path = path;
            poke.member = member;
            poke.owner = new WeakReference<>(owner);
            poke.before = before;
            poke.setter = setter;
            POKES.add(poke);
        }
    }

    /** The pokes on this side that undo would put back, oldest first. */
    public static Map<String, Object> list(String side) {
        List<Object> rows = new ArrayList<>();
        synchronized (POKES) {
            for (Poke poke : POKES) {
                if (!poke.side.equals(side) || poke.owner.get() == null) continue;
                rows.add(row(poke));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("side", side);
        out.put("pokes", rows);
        return out;
    }

    /** Puts them back, newest first, on the thread of the side they were made on. */
    public static Map<String, Object> undo(String side) {
        List<Poke> mine = new ArrayList<>();
        synchronized (POKES) {
            for (Iterator<Poke> all = POKES.iterator(); all.hasNext();) {
                Poke poke = all.next();
                if (!poke.side.equals(side)) continue;
                mine.add(poke);
                all.remove();
            }
        }
        Collections.reverse(mine);
        List<Object> undone = new ArrayList<>();
        List<Object> failed = new ArrayList<>();
        long gone = 0;
        for (Poke poke : mine) {
            Object owner = poke.owner.get();
            if (owner == null) {
                gone++;
                continue;
            }
            try {
                poke.setter.set(owner, poke.before);
                undone.add(row(poke));
            } catch (ReflectiveOperationException | RuntimeException e) {
                failed.add(poke.path + ": " + e);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("side", side);
        out.put("undone", undone);
        if (gone > 0) out.put("gone", gone);
        if (!failed.isEmpty()) {
            out.put("failed", failed);
            throw new CommandException("undo_failed", "couldn't put back " + String.join(", ", strings(failed)), out);
        }
        return out;
    }

    private static List<String> strings(List<Object> values) {
        List<String> out = new ArrayList<>();
        for (Object value : values) out.add(String.valueOf(value));
        return out;
    }

    private static Map<String, Object> row(Poke poke) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("path", poke.path);
        out.put("before", Peek.view(poke.before, 0));
        return out;
    }
}
