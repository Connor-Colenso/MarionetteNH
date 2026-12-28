package com.gtnewhorizons.held;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.gtnewhorizons.marionettenh.common.debug.Holds;
import com.gtnewhorizons.marionettenh.network.CommandException;

/** What HoldsTest runs under a debugger. Outside Marionette's own packages, which hold won't touch. */
public final class HeldProgram {

    private static final AtomicInteger WORK = new AtomicInteger();
    private static final AtomicInteger OTHER = new AtomicInteger();
    private static Long port;

    static void step(AtomicInteger counter) {
        counter.incrementAndGet();
    }

    static void never() {
        OTHER.set(0);
    }

    private static void loop(AtomicInteger counter) {
        while (true) {
            step(counter);
            try {
                Thread.sleep(1);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private static Map<?, ?> run(Object... pairs) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("skip", 0L);
        args.put("for", 10.0);
        args.put("port", port);
        for (int i = 0; i < pairs.length; i += 2) args.put((String) pairs[i], pairs[i + 1]);
        List<?> holds = (List<?>) ((Map<?, ?>) Holds.run(args)).get("holds");
        return holds.isEmpty() ? null : (Map<?, ?>) holds.get(holds.size() - 1);
    }

    private static String failure(Object... pairs) throws Exception {
        try {
            run(pairs);
            return "none";
        } catch (CommandException e) {
            return e.code;
        }
    }

    private static void is(Object wanted, Object got) {
        if (!wanted.equals(got)) throw new AssertionError("wanted " + wanted + ", got " + got);
    }

    /** Whether a thread's counter goes up over a while. */
    private static boolean moves(AtomicInteger counter) throws InterruptedException {
        int before = counter.get();
        Thread.sleep(150);
        return counter.get() > before;
    }

    public static void main(String[] argv) throws Exception {
        port = Long.valueOf(new BufferedReader(new InputStreamReader(System.in)).readLine());
        for (AtomicInteger counter : new AtomicInteger[] { WORK, OTHER }) {
            Thread thread = new Thread(() -> loop(counter), counter == WORK ? "work" : "other");
            thread.setDaemon(true);
            thread.start();
        }
        String here = HeldProgram.class.getName();

        // Never reached, so the debugger stays connected throughout
        is("waiting", run("class", here, "method", "never").get("state"));
        is("held", run("class", here, "method", "step", "thread", "other", "for", 0.2, "timeout", 5.0).get("state"));
        Thread.sleep(400);
        is("released", run().get("state"));
        is(true, moves(OTHER));
        is("not_found", failure("class", here, "method", "stepp"));

        // Two on one method hold a thread each. A release would hang up, and the debugger then changes port
        run("class", here, "method", "step", "for", 1.5);
        is("held", run("class", here, "method", "step", "for", 1.5, "timeout", 5.0).get("state"));
        Thread.sleep(100);
        is(false, moves(WORK));
        is(false, moves(OTHER));
        Thread.sleep(1700);
        is(true, moves(WORK));
        is(true, moves(OTHER));

        Map<?, ?> held = run("class", here, "method", "step", "thread", "^work$", "skip", 20L, "timeout", 5.0);
        is("held", held.get("state"));
        is("work", held.get("thread"));
        is(
            true,
            String.valueOf(held.get("stack"))
                .contains("HeldProgram.step"));
        is(false, moves(WORK));
        is(true, moves(OTHER));
        is(
            true,
            Holds.held()
                .contains("work"));
        is("released", run("release", true).get("state"));
        is(true, moves(WORK));

        is("bad_args", failure("class", "java.lang.String", "method", "length"));
        System.exit(0);
    }
}
