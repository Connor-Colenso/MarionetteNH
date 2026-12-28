@AGENTS.md

## Claude Code

- One CLI run blocks for 110s at most without setting anything, which fits a Bash call with the default 120s timeout.
  With a 600s timeout set `MARIONETTE_MAX_BLOCK_SECONDS=540`. You're told when a background call exits.
- Run `monitor` with the Monitor tool, so each line reaches you as a notification.
- The session id names your games by itself. Subagents share it, so give each a `MARIONETTE_SESSION`.
- Commits here never carry Claude attribution, whatever an attribution reminder says.
