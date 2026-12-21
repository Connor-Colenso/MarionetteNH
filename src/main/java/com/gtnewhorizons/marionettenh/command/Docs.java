package com.gtnewhorizons.marionettenh.command;

import java.util.Locale;

/** Text generated from the command table: CLI help and docs/commands.md. */
public final class Docs {

    private Docs() {}

    public static String helpIndex() {
        StringBuilder out = new StringBuilder();
        out.append("marionette: drive a running GTNH client over its control socket\n\n");
        out.append(
            "Usage: marionette [--dir GAME_DIR] [--timeout SECONDS] [--stall SECONDS] [--take-over] [--fields PATHS] [@TARGET] <command> [--arg value ...]\n");
        out.append("       --fields player.x,screen, before the command or among its args, prints only those values\n");
        out.append("       of an ok reply, paths as expect takes them. A failure always prints whole.\n");
        out.append(
            "       marionette session     read commands from stdin, one JSON reply per line. It stops at the\n");
        out.append("       first failure, --keep-going runs on. --quiet prints only failures, lines with --fields\n");
        out.append("       and a last line with how many commands ran. Lines starting with # are comments.\n");
        out.append("       Under Claude Code one run blocks for 110s at most, as a Bash call is given up on at 120\n");
        out.append(
            "       unless it asks for more: launch and wait-for answer still_waiting with the commands to carry\n");
        out.append(
            "       on, a default --timeout of 120s or less shrinks to fit, and anything else that would block\n");
        out.append("       longer is refused with too_long. A call with a longer\n");
        out.append("       timeout sets MARIONETTE_MAX_BLOCK_SECONDS to match less 10s (540 for 600), and 0 turns\n");
        out.append("       the limit off (for a background call).\n");
        out.append("       @client, @server or @GAME_DIR picks the game, also at the start of a session line.\n");
        out.append("       In a session, use @TARGET changes where lines without one go.\n");
        out.append(
            "       Under an agent session (MARIONETTE_SESSION or CLAUDE_CODE_SESSION_ID) a game belongs to the\n");
        out.append("       session that launched it. Others are refused unless they pass --take-over, and launch\n");
        out.append("       --instance NAME starts a game of their own next to it.\n");
        out.append("       marionette mcp         serve the command table over MCP on stdio\n");
        out.append("       marionette help [command]\n");
        for (String group : CommandTable.groups()) {
            out.append('\n')
                .append(group)
                .append(":\n");
            for (CommandSpec spec : CommandTable.ALL) {
                if (spec.group.equals(group)) {
                    out.append(String.format(Locale.ROOT, "  %-16s %s%n", spec.name, spec.summary));
                }
            }
        }
        return out.toString();
    }

    public static String help(CommandSpec spec) {
        StringBuilder out = new StringBuilder();
        out.append("marionette ")
            .append(spec.name)
            .append(": ")
            .append(spec.summary)
            .append('\n');
        if (!spec.args.isEmpty()) {
            out.append("\nArguments:\n");
            for (ArgSpec a : spec.args) {
                out.append(String.format(Locale.ROOT, "  --%-14s %s%s%n", a.name, a.help, suffix(a)));
            }
        }
        if (!spec.oneOf.isEmpty()) {
            out.append("\nGive ")
                .append(spec.oneOfRequired ? "exactly" : "at most")
                .append(" one of: ")
                .append(String.join(", ", spec.oneOf))
                .append('\n');
        }
        if (!spec.returns.isEmpty()) {
            out.append("\nReturns: ")
                .append(spec.returns)
                .append('\n');
        }
        if (!spec.example.isEmpty()) {
            out.append(spec.example.contains("\n") ? "\nExamples:\n  " : "\nExample: ")
                .append(spec.example.replace("\n", "\n  "))
                .append('\n');
        }
        return out.toString();
    }

    private static String suffix(ArgSpec a) {
        StringBuilder s = new StringBuilder();
        if (a.required) s.append(" Required.");
        if (a.defaultValue != null) s.append(" Default ")
            .append(a.defaultValue)
            .append('.');
        if (!a.choices.isEmpty()) s.append(" One of ")
            .append(String.join(", ", a.choices))
            .append('.');
        return s.toString();
    }

    /** The full reference. Line endings are always \n so the staleness test is stable across platforms. */
    public static String markdown() {
        StringBuilder out = new StringBuilder();
        out.append("# marionette commands\n\n");
        out.append(
            "Generated from `CommandTable`. Do not edit by hand. Run `gradlew generateDocs` after changing it.\n");
        for (String group : CommandTable.groups()) {
            out.append("\n## ")
                .append(group)
                .append('\n');
            for (CommandSpec spec : CommandTable.ALL) {
                if (spec.group.equals(group)) section(out, spec);
            }
        }
        return out.toString();
    }

    private static void section(StringBuilder out, CommandSpec spec) {
        out.append("\n### `")
            .append(spec.name)
            .append("`\n\n")
            .append(spec.summary)
            .append("\n\nMCP tool: `")
            .append(spec.toolName())
            .append("`\n");
        if (spec.socketThread) out.append("\nAnswered on the socket thread, it never touches game state.\n");
        if (spec.offline)
            out.append("\nThe CLI can answer this from the game folder when the game is not reachable.\n");
        if (spec.cliOnly) out.append("\nAnswered by the CLI itself, no running game needed.\n");
        if (spec.onDedicated) out.append("\nAlso works on a dedicated server.\n");
        if (!spec.args.isEmpty()) {
            out.append("\n| Argument | Type | Required | Default | Description |\n");
            out.append("| --- | --- | --- | --- | --- |\n");
            for (ArgSpec a : spec.args) {
                String type = a.choices.isEmpty() ? a.type.jsonType : String.join(" \\| ", a.choices);
                out.append("| `--")
                    .append(a.name)
                    .append("` | ")
                    .append(type)
                    .append(" | ")
                    .append(a.required ? "yes" : "no")
                    .append(" | ")
                    .append(a.defaultValue == null ? "" : "`" + a.defaultValue + "`")
                    .append(" | ")
                    .append(a.help)
                    .append(" |\n");
            }
        }
        if (!spec.oneOf.isEmpty()) {
            out.append("\nGive ")
                .append(spec.oneOfRequired ? "exactly" : "at most")
                .append(" one of `")
                .append(String.join("`, `", spec.oneOf))
                .append("`.\n");
        }
        if (!spec.returns.isEmpty()) {
            out.append("\nReturns: ")
                .append(spec.returns)
                .append('\n');
        }
        if (!spec.example.isEmpty()) {
            out.append("\n```bash\n")
                .append(spec.example)
                .append("\n```\n");
        }
    }
}
