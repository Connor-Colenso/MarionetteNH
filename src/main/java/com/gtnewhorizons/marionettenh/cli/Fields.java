package com.gtnewhorizons.marionettenh.cli;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.gtnewhorizons.marionettenh.command.ArgSpec.ArgException;
import com.gtnewhorizons.marionettenh.command.Expect;

/**
 * --fields: print only some values of a reply, so a caller doesn't read a whole state or ui dump for two numbers. Paths
 * start in the result, the way expect's do. A failure always prints whole, since that's what says what went wrong.
 */
final class Fields {

    private Fields() {}

    /** Takes --fields a,b or --fields=a,b out of a command's tokens. Null when there is none. */
    static List<String> take(List<String> tokens) {
        List<String> paths = null;
        for (Iterator<String> it = tokens.iterator(); it.hasNext();) {
            String token = it.next();
            String value;
            if ("--fields".equals(token)) {
                it.remove();
                if (!it.hasNext()) throw new ArgException("--fields needs a value, such as --fields player.x,screen");
                value = it.next();
            } else if (token.startsWith("--fields=")) {
                value = token.substring("--fields=".length());
            } else {
                continue;
            }
            it.remove();
            paths = parse(value);
        }
        return paths;
    }

    static List<String> parse(String value) {
        List<String> paths = new ArrayList<>();
        for (String path : value.split(",")) {
            if (!path.trim()
                .isEmpty()) paths.add(path.trim());
        }
        if (paths.isEmpty())
            throw new ArgException("--fields needs at least one path, such as --fields player.x,screen");
        return paths;
    }

    /** The reply with only these paths in its result, keyed by path. Missing paths are listed, not left out. */
    static Map<String, Object> pick(Map<String, Object> reply, List<String> paths) {
        if (paths == null || !Boolean.TRUE.equals(reply.get("ok"))) return reply;
        Map<String, Object> picked = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        for (String path : paths) {
            String first = path.split("[.\\[]", 2)[0];
            Object root = "ok".equals(first) || "result".equals(first) ? reply : reply.get("result");
            Object value = Expect.lookup(root, path);
            if (value == Expect.MISSING) missing.add(path);
            else picked.put(path, value);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", Boolean.TRUE);
        out.put("result", picked);
        if (!missing.isEmpty()) out.put("missing", missing);
        return out;
    }
}
