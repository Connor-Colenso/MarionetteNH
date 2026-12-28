package com.gtnewhorizons.marionettenh.cli;

import java.util.LinkedHashMap;
import java.util.Map;

import com.gtnewhorizons.marionettenh.cli.launch.Launcher;
import com.gtnewhorizons.marionettenh.command.Expect;

/**
 * expect: a check on the reply before it, answered by the CLI. A session file of commands and expects is a regression
 * test without any Python around it, since session exits non-zero when one failed.
 */
final class Expectations {

    private Expectations() {}

    static Map<String, Object> check(Map<String, Object> last, Map<String, Object> args) {
        if (last == null) {
            return Launcher.failure(
                "no_reply",
                "expect checks the reply before it, so it goes in a session or an MCP conversation after another command");
        }
        String path = args.get("path") == null ? "" : (String) args.get("path");
        Object wantOk = args.get("ok");
        Map<String, Object> result = new LinkedHashMap<>();
        if (args.get("label") != null) result.put("label", args.get("label"));
        result.put("path", path);
        if (wantOk != null && !wantOk.equals(Boolean.TRUE.equals(last.get("ok")))) {
            return failed(
                result,
                "the reply was " + (Boolean.TRUE.equals(last.get("ok")) ? "ok"
                    : "a failure: " + Expect.describe(last.get("error"))));
        }
        // A path starts in the result, unless it says ok, error or result itself.
        String first = path.split("[.\\[]", 2)[0];
        Object root = "ok".equals(first) || "error".equals(first) || "result".equals(first) ? last : last.get("result");
        Object value = Expect.lookup(root, path);
        result.put("value", value == Expect.MISSING ? null : value);
        boolean anyCheck = false;
        for (String name : new String[] { "equals", "not-equals", "matches", "min", "max", "contains", "exists" }) {
            anyCheck |= args.get(name) != null;
        }
        if (!anyCheck && wantOk == null && value == Expect.MISSING) return failed(result, "it isn't there");
        String why = Expect.check(value, args);
        if (why != null) return failed(result, why);
        result.put("held", Boolean.TRUE);
        return Launcher.success(result);
    }

    private static Map<String, Object> failed(Map<String, Object> result, String why) {
        String label = result.get("label") == null ? "" : result.get("label") + ": ";
        Map<String, Object> reply = Launcher.failure("expect_failed", label + result.get("path") + ": " + why);
        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) reply.get("error");
        error.put("path", result.get("path"));
        error.put("value", result.get("value"));
        return reply;
    }
}
