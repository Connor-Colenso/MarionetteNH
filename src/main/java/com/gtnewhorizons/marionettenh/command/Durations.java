package com.gtnewhorizons.marionettenh.command;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.gtnewhorizons.marionettenh.command.ArgSpec.ArgException;

/** Lengths of time as someone types them: 90s, 45m, 3h, 2d, or a few together such as 1h30m. */
public final class Durations {

    private static final Pattern PART = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*([smhd])");

    private Durations() {}

    /** Milliseconds. A bare 0 is fine, any other number needs its unit, since 30 could mean seconds or minutes. */
    public static long parse(String text) {
        String value = text == null ? ""
            : text.trim()
                .toLowerCase(java.util.Locale.ROOT);
        if ("0".equals(value)) return 0;
        Matcher part = PART.matcher(value);
        double ms = 0;
        int end = 0;
        while (part.find() && part.start() == end) {
            ms += Double.parseDouble(part.group(1)) * unitMs(part.group(2));
            end = part.end();
            while (end < value.length() && value.charAt(end) == ' ') end++;
            part.region(end, value.length());
        }
        if (value.isEmpty() || end != value.length()) {
            throw new ArgException("expected a length of time such as 90s, 45m, 3h or 1h30m, got " + text);
        }
        return (long) Math.min(ms, CommandTable.MAX_WAIT_MS);
    }

    private static long unitMs(String unit) {
        return switch (unit) {
            case "s" -> 1000L;
            case "m" -> 60_000L;
            case "h" -> 3_600_000L;
            default -> 86_400_000L;
        };
    }

    /** The two largest units that aren't zero, such as 2h 5m or 40s. */
    public static String format(long ms) {
        long seconds = Math.max(0, ms) / 1000;
        long[] amounts = { seconds / 86400, seconds / 3600 % 24, seconds / 60 % 60, seconds % 60 };
        String units = "dhms";
        StringBuilder out = new StringBuilder();
        for (int i = 0, shown = 0; i < amounts.length && shown < 2; i++) {
            if (amounts[i] == 0) {
                // Nothing smaller than the next unit down is worth a mention: 2h 0m 5s is 2h
                if (shown > 0) break;
                continue;
            }
            if (shown++ > 0) out.append(' ');
            out.append(amounts[i])
                .append(units.charAt(i));
        }
        return out.length() == 0 ? "0s" : out.toString();
    }
}
