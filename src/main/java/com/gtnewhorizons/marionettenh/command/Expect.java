package com.gtnewhorizons.marionettenh.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import com.gtnewhorizons.marionettenh.command.ArgSpec.ArgException;
import com.gtnewhorizons.marionettenh.util.Json;

/**
 * Checks a value against what was typed on the command line. expect runs them on the last reply, wait-for --peek on
 * a live value each tick. No game classes, the CLI uses this too.
 */
public final class Expect {

    /** What lookup gives for a path that isn't there, so a real null can still be told apart. */
    public static final Object MISSING = new Object() {

        @Override
        public String toString() {
            return "missing";
        }
    };

    private Expect() {}

    /** A dotted path with [n] or .n indexes through maps and lists. -1 is the last element. */
    public static Object lookup(Object root, String path) {
        Object current = root;
        for (String token : tokens(path)) {
            if (current instanceof Map) {
                Map<?, ?> map = (Map<?, ?>) current;
                if (!map.containsKey(token)) return MISSING;
                current = map.get(token);
            } else if (current instanceof List && token.matches("-?\\d+")) {
                List<?> list = (List<?>) current;
                int index = Integer.parseInt(token);
                if (index < 0) index += list.size();
                if (index < 0 || index >= list.size()) return MISSING;
                current = list.get(index);
            } else {
                return MISSING;
            }
        }
        return current;
    }

    static List<String> tokens(String path) {
        List<String> out = new ArrayList<>();
        if (path == null) return out;
        for (String part : path.replace("[", ".")
            .replace("]", "")
            .split("\\.")) {
            if (!part.isEmpty()) out.add(part);
        }
        return out;
    }

    /** The same JSON, the same text, or the same number. */
    public static boolean equalsText(Object value, String expected) {
        if (value == MISSING) return false;
        if (value == null) return "null".equals(expected.trim());
        if (value instanceof String) return value.equals(expected) || Json.write(value)
            .equals(expected);
        if (value instanceof Number) {
            try {
                return Double.parseDouble(expected.trim()) == ((Number) value).doubleValue();
            } catch (NumberFormatException e) {
                return false;
            }
        }
        if (value instanceof Boolean) return value.toString()
            .equalsIgnoreCase(expected.trim());
        try {
            return Json.write(Json.parse(expected))
                .equals(Json.write(value));
        } catch (RuntimeException e) {
            return String.valueOf(value)
                .equals(expected);
        }
    }

    public static String describe(Object value) {
        if (value == MISSING) return "missing";
        try {
            return Json.write(value);
        } catch (RuntimeException e) {
            return String.valueOf(value);
        }
    }

    /**
     * Null when every check given in args holds, otherwise what didn't. Reads equals, not-equals, matches, exists,
     * min, max and contains, whichever are there.
     */
    public static String check(Object value, Map<String, Object> args) {
        Object exists = args.get("exists");
        if (exists != null) {
            boolean wanted = Boolean.TRUE.equals(exists);
            if (wanted && value == MISSING) return "it isn't there";
            if (!wanted && value != MISSING) return "it is there: " + describe(value);
        }
        String equals = (String) args.get("equals");
        if (equals != null && !equalsText(value, equals)) return "it is " + describe(value) + ", not " + equals;
        String notEquals = (String) args.get("not-equals");
        if (notEquals != null && equalsText(value, notEquals)) return "it is " + notEquals;
        String matches = (String) args.get("matches");
        if (matches != null) {
            Pattern regex;
            try {
                regex = Pattern.compile(matches);
            } catch (PatternSyntaxException e) {
                throw new ArgException("matches is not a valid regex: " + e.getDescription());
            }
            String text = value instanceof String ? (String) value : describe(value);
            if (value == MISSING || !regex.matcher(text)
                .find()) return "it is " + describe(value) + ", which doesn't match " + matches;
        }
        Object min = args.get("min");
        Object max = args.get("max");
        if (min != null || max != null) {
            if (!(value instanceof Number)) return "it is " + describe(value) + ", not a number";
            double number = ((Number) value).doubleValue();
            if (min != null && number < ((Number) min).doubleValue())
                return "it is " + describe(value) + ", below " + min;
            if (max != null && number > ((Number) max).doubleValue())
                return "it is " + describe(value) + ", above " + max;
        }
        String contains = (String) args.get("contains");
        if (contains != null) {
            boolean found = false;
            if (value instanceof String) found = ((String) value).contains(contains);
            else if (value instanceof List) {
                for (Object item : (List<?>) value) {
                    if (equalsText(item, contains)) found = true;
                }
            } else if (value instanceof Map) found = ((Map<?, ?>) value).containsKey(contains);
            if (!found) return "it is " + describe(value) + ", which doesn't contain " + contains;
        }
        return null;
    }
}
