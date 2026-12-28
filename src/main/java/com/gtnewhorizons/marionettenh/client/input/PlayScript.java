package com.gtnewhorizons.marionettenh.client.input;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The steps play takes, read into a list before anything is pressed, so a typo in the last one doesn't leave the player
 * half way across a gap. Steps are split by commas or new lines and their words by spaces. Knows nothing of the game.
 */
public final class PlayScript {

    public enum Verb {
        TAP,
        HOLD,
        RELEASE,
        WAIT,
        LOOK,
        TURN,
        LOOK_AT,
        TRACK,
        SLOT,
        GO,
        UNTIL,
        REPEAT
    }

    /** Something to wait for: a word, how it compares, and what to. */
    public static final class Condition {

        public final String what;
        /** One of &lt; &lt;= &gt; &gt;=, null for a condition that just holds or doesn't. */
        public final String comparison;
        public final double number;
        public final String text;

        Condition(String what, String comparison, double number, String text) {
            this.what = what;
            this.comparison = comparison;
            this.number = number;
            this.text = text;
        }

        public boolean compare(double value) {
            switch (comparison) {
                case "<":
                    return value < number;
                case "<=":
                    return value <= number;
                case ">":
                    return value > number;
                default:
                    return value >= number;
            }
        }
    }

    public static final class Step {

        public final Verb verb;
        /** As written, for replies and errors. */
        public final String text;
        public final List<String> keys = new ArrayList<>();
        public double[] numbers = {};
        /** How long a tap is held, a turn takes, a wait lasts or an until may take, or how many times to repeat. */
        public int count;
        public String name;
        public Condition until;
        public final List<Step> body = new ArrayList<>();

        Step(Verb verb, String text) {
            this.verb = verb;
            this.text = text;
        }
    }

    public static final class BadStep extends IllegalArgumentException {

        BadStep(String step, String why) {
            super("bad step \"" + step + "\": " + why);
        }
    }

    public static final int UNTIL_TICKS = 200;
    private static final int MAX_TICKS = 72_000;
    private static final int MAX_DEPTH = 8;
    private static final Set<String> NUMBERS = new HashSet<>(
        Arrays.asList("x", "y", "z", "health", "food", "speed", "distance", "fall"));
    private static final Set<String> FLAGS = new HashSet<>(
        Arrays.asList("ground", "air", "water", "blocked", "gone", "hurt"));

    private PlayScript() {}

    public static List<Step> parse(String script) {
        List<List<Step>> open = new ArrayList<>();
        open.add(new ArrayList<>());
        List<Step> repeats = new ArrayList<>();
        for (String part : script.split("[,\\r\\n]")) {
            String text = part.trim();
            if (text.isEmpty() || text.startsWith("#")) continue;
            // x>10 reads the same as x > 10
            String[] asWritten = text.replaceAll("[<>]=?", " $0 ")
                .split("\\s+");
            String[] words = String.join(" ", asWritten)
                .toLowerCase(Locale.ROOT)
                .split(" ");
            if (words[0].equals("end")) {
                if (words.length > 1) throw new BadStep(text, "end takes nothing after it");
                if (repeats.isEmpty()) throw new BadStep(text, "there is no repeat to end");
                Step repeat = repeats.remove(repeats.size() - 1);
                open.remove(open.size() - 1);
                if (repeat.body.isEmpty()) throw new BadStep(repeat.text, "nothing between it and end");
                continue;
            }
            Step step = step(text, words, asWritten);
            open.get(open.size() - 1)
                .add(step);
            if (step.verb == Verb.REPEAT) {
                if (repeats.size() == MAX_DEPTH) throw new BadStep(text, "repeats go " + MAX_DEPTH + " deep at most");
                repeats.add(step);
                open.add(step.body);
            }
        }
        if (!repeats.isEmpty()) throw new BadStep(repeats.get(repeats.size() - 1).text, "it has no end");
        if (open.get(0)
            .isEmpty()) throw new IllegalArgumentException("no steps");
        return open.get(0);
    }

    private static Step step(String text, String[] words, String[] asWritten) {
        Step step;
        switch (words[0]) {
            case "wait":
                step = new Step(Verb.WAIT, text);
                atMost(step, words, 2);
                step.count = words.length > 1 ? ticks(step, words[1]) : 1;
                return step;
            case "hold":
            case "release":
                step = new Step(words[0].equals("hold") ? Verb.HOLD : Verb.RELEASE, text);
                for (int i = 1; i < words.length; i++) step.keys.add(words[i]);
                if (step.verb == Verb.HOLD && step.keys.isEmpty()) throw new BadStep(text, "which keys?");
                return step;
            case "look":
            case "turn":
                step = new Step(words[0].equals("look") ? Verb.LOOK : Verb.TURN, text);
                aim(step, words, 2, "yaw and pitch");
                for (double by : step.numbers) {
                    // The game brings the yaw back in range a turn at a time, for ever when it's far out
                    if (step.verb == Verb.TURN && Math.abs(by) > MAX_TURN)
                        throw new BadStep(text, "turn goes " + MAX_TURN + " degrees at most");
                }
                return step;
            case "look-at":
                step = new Step(Verb.LOOK_AT, text);
                aim(step, words, 3, "x, y and z");
                return step;
            case "track":
                step = new Step(Verb.TRACK, text);
                atMost(step, words, 2);
                if (words.length < 2) throw new BadStep(text, "track which entity? off stops it");
                step.name = words[1].equals("off") ? null : asWritten[1];
                return step;
            case "slot":
                step = new Step(Verb.SLOT, text);
                atMost(step, words, 2);
                double slot = words.length < 2 ? -1 : number(step, words[1]);
                step.count = (int) slot;
                if (slot != step.count || step.count < 0 || step.count > 8)
                    throw new BadStep(text, "hotbar slots are 0 to 8");
                return step;
            case "go":
                step = new Step(Verb.GO, text);
                if (words.length < 3) throw new BadStep(text, "go needs x and z");
                step.numbers = new double[] { number(step, words[1]), number(step, words[2]) };
                for (int i = 3; i < words.length; i++) {
                    if (!words[i].equals("sprint") && !words[i].equals("sneak"))
                        throw new BadStep(text, "after x and z comes sprint or sneak, not " + words[i]);
                    step.keys.add(words[i]);
                }
                return step;
            case "until":
                step = new Step(Verb.UNTIL, text);
                until(step, words, asWritten, 1);
                return step;
            case "repeat":
                step = new Step(Verb.REPEAT, text);
                if (words.length > 1 && words[1].equals("until")) {
                    step.count = Integer.MAX_VALUE;
                    int limit = until(step, words, asWritten, 2);
                    if (limit > 0) throw new BadStep(text, "repeat until has no within, --timeout ends it");
                    return step;
                }
                atMost(step, words, 2);
                if (words.length < 2) throw new BadStep(text, "how many times? Or repeat until something");
                step.count = ticks(step, words[1]);
                return step;
            default:
                return tap(text, words);
        }
    }

    /** jump, attack 20, forward sprint 40: keys held together, then let go. The word tap before them is optional. */
    private static Step tap(String text, String[] words) {
        Step step = new Step(Verb.TAP, text);
        step.count = 1;
        int from = words[0].equals("tap") ? 1 : 0;
        int to = words.length;
        // 1 to 9 are keys as well, so a number is only a length after a key
        if (to - from > 1 && words[to - 1].matches("-?\\d+")) step.count = ticks(step, words[--to]);
        for (int i = from; i < to; i++) step.keys.add(words[i]);
        if (step.keys.isEmpty()) throw new BadStep(text, "which keys?");
        return step;
    }

    private static void aim(Step step, String[] words, int numbers, String what) {
        if (words.length < numbers + 1) throw new BadStep(step.text, words[0] + " needs " + what);
        atMost(step, words, numbers + 2);
        step.numbers = new double[numbers];
        for (int i = 0; i < numbers; i++) step.numbers[i] = number(step, words[i + 1]);
        step.count = words.length > numbers + 1 ? ticks(step, words[numbers + 1]) : 1;
    }

    /** Reads the condition and its within, which is returned, 0 when there was none. */
    private static int until(Step step, String[] words, String[] asWritten, int at) {
        if (words.length <= at) throw new BadStep(step.text, "until what?");
        String what = words[at++];
        if (NUMBERS.contains(what)) {
            if (words.length < at + 2 || !words[at].matches("[<>]=?"))
                throw new BadStep(step.text, what + " needs <, <=, > or >= and a number");
            step.until = new Condition(what, words[at], number(step, words[at + 1]), null);
            at += 2;
        } else if (what.equals("screen") || what.equals("target")) {
            if (words.length <= at) throw new BadStep(step.text, "which " + what + "? none for no " + what);
            step.until = new Condition(what, null, 0, asWritten[at++]);
        } else if (FLAGS.contains(what)) {
            step.until = new Condition(what, null, 0, null);
        } else {
            throw new BadStep(
                step.text,
                "can't wait for " + what
                    + ", only for ground, air, water, blocked, hurt, gone, screen NAME, target NAME, and x, y, z,"
                    + " health, food, speed, distance or fall against a number");
        }
        step.count = Math.max(step.count, UNTIL_TICKS);
        if (at == words.length) return 0;
        if (!words[at].equals("within") || words.length != at + 2)
            throw new BadStep(step.text, "after the condition comes within TICKS, not " + words[at]);
        return step.count = ticks(step, words[at + 1]);
    }

    private static void atMost(Step step, String[] words, int most) {
        if (words.length > most) throw new BadStep(step.text, "too much after " + words[0] + ": " + words[most]);
    }

    private static double number(Step step, String word) {
        try {
            double value = Double.parseDouble(word);
            if (!Double.isNaN(value) && !Double.isInfinite(value)) return value;
        } catch (NumberFormatException e) {
            // said below
        }
        throw new BadStep(step.text, word + " is not a number");
    }

    /** Ten times round. */
    private static final int MAX_TURN = 3600;

    private static int ticks(Step step, String word) {
        double value = number(step, word);
        if (value != Math.rint(value) || value < 1 || value > MAX_TICKS)
            throw new BadStep(step.text, word + " should be a whole number from 1 to " + MAX_TICKS);
        return (int) value;
    }
}
