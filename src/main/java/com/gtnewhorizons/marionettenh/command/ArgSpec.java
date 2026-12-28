package com.gtnewhorizons.marionettenh.command;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** One argument of a command. Immutable, built with the fluent copies below. */
public final class ArgSpec {

    public enum Type {

        STRING("string"),
        INT("integer"),
        NUMBER("number"),
        BOOL("boolean"),
        ENUM("string");

        public final String jsonType;

        Type(String jsonType) {
            this.jsonType = jsonType;
        }
    }

    public final String name;
    public final Type type;
    public final String help;
    public final boolean required;
    public final Object defaultValue;
    public final List<String> choices;
    public final Long min;
    public final Long max;
    /** A file path typed relative to where the CLI runs. The CLI makes it absolute before the game sees it. */
    public final boolean localPath;

    /** An integer the game keeps as a long, such as a cursor or a seed. Any other has to fit an int. */
    private final boolean wide;

    private ArgSpec(String name, Type type, String help, boolean required, Object defaultValue, List<String> choices,
        Long min, Long max) {
        this(name, type, help, required, defaultValue, choices, min, max, false, false);
    }

    private ArgSpec(String name, Type type, String help, boolean required, Object defaultValue, List<String> choices,
        Long min, Long max, boolean localPath, boolean wide) {
        this.name = name;
        this.type = type;
        this.help = help;
        this.required = required;
        this.defaultValue = defaultValue;
        this.choices = choices;
        this.min = min;
        this.max = max;
        this.localPath = localPath;
        this.wide = wide;
    }

    public static ArgSpec string(String name, String help) {
        return new ArgSpec(name, Type.STRING, help, false, null, Collections.<String>emptyList(), null, null);
    }

    public static ArgSpec integer(String name, String help) {
        return new ArgSpec(name, Type.INT, help, false, null, Collections.<String>emptyList(), null, null);
    }

    public static ArgSpec number(String name, String help) {
        return new ArgSpec(name, Type.NUMBER, help, false, null, Collections.<String>emptyList(), null, null);
    }

    public static ArgSpec bool(String name, String help) {
        return new ArgSpec(name, Type.BOOL, help, false, null, Collections.<String>emptyList(), null, null);
    }

    public static ArgSpec choice(String name, String help, String... choices) {
        return new ArgSpec(
            name,
            Type.ENUM,
            help,
            false,
            null,
            Collections.unmodifiableList(Arrays.asList(choices)),
            null,
            null);
    }

    public ArgSpec required() {
        return new ArgSpec(name, type, help, true, defaultValue, choices, min, max, localPath, wide);
    }

    public ArgSpec def(Object value) {
        return new ArgSpec(name, type, help, required, value, choices, min, max, localPath, wide);
    }

    public ArgSpec range(long low, long high) {
        return new ArgSpec(name, type, help, required, defaultValue, choices, low, high, localPath, wide);
    }

    /** Marks a string argument as a path on the machine the CLI runs on, relative to the folder it runs in. */
    public ArgSpec localPath() {
        return new ArgSpec(name, type, help, required, defaultValue, choices, min, max, true, wide);
    }

    /** Lets an integer argument be any long. */
    public ArgSpec wide() {
        return new ArgSpec(name, type, help, required, defaultValue, choices, min, max, localPath, true);
    }

    /** Coerces a raw value (from JSON or a CLI string) to this argument's type, or throws ArgException. */
    public Object coerce(Object raw) {
        switch (type) {
            case STRING:
                if (raw instanceof String) return raw;
                if (raw instanceof Number || raw instanceof Boolean) return String.valueOf(raw);
                throw new ArgException(name + " must be a string");
            case ENUM:
                if (raw instanceof String && choices.contains(raw)) return raw;
                throw new ArgException(name + " must be one of " + choices + ", got " + raw);
            case BOOL:
                if (raw instanceof Boolean) return raw;
                if ("true".equals(raw)) return Boolean.TRUE;
                if ("false".equals(raw)) return Boolean.FALSE;
                throw new ArgException(name + " must be true or false, got " + raw);
            case INT:
                return checkRange(toLong(raw));
            case NUMBER:
                Double number = null;
                try {
                    if (raw instanceof Number) number = ((Number) raw).doubleValue();
                    else if (raw instanceof String) number = Double.valueOf(((String) raw).trim());
                } catch (NumberFormatException e) {
                    // falls through to the error below
                }
                // NaN and Infinity parse, but a wait of Infinity seconds overflows every deadline it goes into.
                if (number == null || number.isNaN() || number.isInfinite()) {
                    throw new ArgException(name + " must be a number, got " + raw);
                }
                if ((min != null && number < min) || (max != null && number > max)) {
                    throw new ArgException(name + " must be between " + min + " and " + max + ", got " + raw);
                }
                return number;
            default:
                throw new IllegalStateException(type.toString());
        }
    }

    private long toLong(Object raw) {
        try {
            if (raw instanceof Long || raw instanceof Integer) return ((Number) raw).longValue();
            if (raw instanceof Double && ((Double) raw) == Math.rint((Double) raw)) return ((Double) raw).longValue();
            if (raw instanceof String) return Long.parseLong((String) raw);
        } catch (NumberFormatException e) {
            // falls through to the error below
        }
        throw new ArgException(name + " must be an integer, got " + raw);
    }

    private Long checkRange(long value) {
        // The game's own numbers are nearly all ints. Cut down to one, a too big value became a different number.
        if (!wide && value != (int) value) {
            throw new ArgException(name + " is too big or too small a number, got " + value);
        }
        if ((min != null && value < min) || (max != null && value > max)) {
            throw new ArgException(name + " must be between " + min + " and " + max + ", got " + value);
        }
        return value;
    }

    public static final class ArgException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        public ArgException(String message) {
            super(message);
        }
    }
}
