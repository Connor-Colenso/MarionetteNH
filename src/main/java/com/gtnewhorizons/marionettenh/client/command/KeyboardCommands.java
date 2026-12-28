package com.gtnewhorizons.marionettenh.client.command;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.gui.GuiScreen;

import org.lwjgl.input.Keyboard;

import com.gtnewhorizons.marionettenh.client.ClientRuntime;
import com.gtnewhorizons.marionettenh.client.input.KeyNames;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Phase;

/** Keys, typing and closing screens. */
final class KeyboardCommands extends ClientCommands {

    KeyboardCommands(ClientRuntime runtime) {
        super(runtime);
    }

    static char keyChar(int code) {
        String name = Keyboard.getKeyName(code);
        if (name != null && name.length() == 1) {
            return Character.toLowerCase(name.charAt(0));
        }
        return code == Keyboard.KEY_SPACE ? ' ' : '\0';
    }

    /**
     * Escape with no screen open opens the pause menu, and in singleplayer that stops the integrated server, so every
     * server command after it waits for nothing. Closing a screen is what a test nearly always means, so that's close.
     */
    void refuseBareEscape(int code, Map<String, Object> args) {
        if (code != Keyboard.KEY_ESCAPE || mc.currentScreen != null || mc.theWorld == null) return;
        if (Boolean.TRUE.equals(args.get("allow-pause"))) return;
        throw new CommandException(
            "would_pause",
            "no screen is open, so Escape would open the pause menu, and in singleplayer that pauses the server."
                + " Use close to close a screen, or pass --allow-pause true to open the pause menu on purpose");
    }

    /** Closes the open screen with a real Escape, the way a player would. Does nothing when no screen is open. */
    Object close(Map<String, Object> args) {
        if (mc.currentScreen == null) {
            Map<String, Object> out = map("closed", null);
            out.put("screen", null);
            return out;
        }
        String before = screenName();
        GuiScreen beforeScreen = mc.currentScreen;
        Map<String, Object> keyArgs = map("key", "ESCAPE");
        keyArgs.put("hold-ticks", 1L);
        Deferred press = (Deferred) key(keyArgs);
        return new Deferred() {

            @Override
            public Object poll(Phase phase) throws Exception {
                if (press.poll(phase) == null) return null;
                if (mc.currentScreen == beforeScreen) {
                    // The death screen and some mod screens ignore Escape. Saying "closed" here sent a caller on
                    // into commands that then failed against a screen it thought was gone.
                    throw new CommandException(
                        "not_closed",
                        before + " is still open, it ignores Escape"
                            + (beforeScreen instanceof net.minecraft.client.gui.GuiGameOver
                                ? ". The player is dead: marionette click-at --text Respawn"
                                : ". Click its own button to leave it (ui lists them)"));
                }
                Map<String, Object> out = map("closed", before);
                out.put("screen", screenName());
                return out;
            }

            @Override
            public void cancel() {
                press.cancel();
            }
        };
    }

    Object key(Map<String, Object> args) {
        String name = ((String) args.get("key")).toUpperCase(java.util.Locale.ROOT);
        int code = KeyNames.code(name);
        if (code == Keyboard.KEY_NONE) throw new CommandException("bad_args", "unknown key: " + name);
        refuseBareEscape(code, args);
        int holdTicks = intArg(args, "hold-ticks");
        List<String> withNames = new ArrayList<>();
        List<Integer> withCodes = new ArrayList<>();
        ClickTask.parseWith(args, withNames, withCodes);
        return new Deferred() {

            private int stage = withCodes.isEmpty() ? 1 : 0;
            private long waitUntil;
            private boolean acquired;
            private final Map<String, Object> actions = new LinkedHashMap<>();

            @Override
            public Object poll(Phase phase) {
                if (phase != Phase.RENDER_START) return null;
                long tick = runtime.clientTicks();
                if (!acquired) {
                    if (!runtime.input.acquire(this)) return null;
                    acquired = true;
                }
                switch (stage) {
                    case 0:
                        // The held keys go down first and stay down, the way fingers on F3 or shift would.
                        for (int modifier : withCodes) {
                            runtime.input.key(modifier, '\0', true);
                            runtime.input.hold(modifier);
                        }
                        waitUntil = tick + 1;
                        stage = 1;
                        return null;
                    case 1:
                        if (tick < waitUntil) return null;
                        try {
                            // The screen can have closed since the command came in.
                            refuseBareEscape(code, args);
                        } catch (CommandException e) {
                            for (int i = withCodes.size() - 1; i >= 0; i--) {
                                runtime.input.unhold(withCodes.get(i));
                                runtime.input.key(withCodes.get(i), '\0', false);
                            }
                            runtime.input.release(this);
                            throw e;
                        }
                        runtime.input.key(code, keyChar(code), true);
                        // Down for isKeyDown as well as in the event, for the whole hold, like a real key. With only
                        // the event, sneak never read as held in a Java 17+ pack.
                        if (!withCodes.contains(code)) runtime.input.hold(code);
                        waitUntil = tick + holdTicks;
                        stage = 2;
                        return null;
                    case 2:
                        if (tick < waitUntil) return null;
                        BindCommands.heldActions(mc, code, actions);
                        if (!withCodes.contains(code)) runtime.input.unhold(code);
                        runtime.input.key(code, '\0', false);
                        waitUntil = tick + 1;
                        stage = 3;
                        return null;
                    case 3:
                        if (tick < waitUntil) return null;
                        for (int i = withCodes.size() - 1; i >= 0; i--) {
                            runtime.input.unhold(withCodes.get(i));
                            runtime.input.key(withCodes.get(i), '\0', false);
                        }
                        waitUntil = tick + 2;
                        stage = 4;
                        return null;
                    default:
                        if (tick < waitUntil) return null;
                        runtime.input.release(this);
                        Map<String, Object> out = map("key", name);
                        out.put("code", (long) code);
                        if (!withNames.isEmpty()) out.put("with", withNames);
                        out.putAll(actions);
                        out.put("screen", screenName());
                        return out;
                }
            }

            @Override
            public void cancel() {
                runtime.input.release(this);
            }
        };
    }

    Object type(Map<String, Object> args) {
        String text = (String) args.get("text");
        return new Deferred() {

            private int position;
            private long waitUntil = -1;

            @Override
            public Object poll(Phase phase) {
                if (phase != Phase.RENDER_START || !runtime.input.acquire(this)) return null;
                long tick = runtime.clientTicks();
                if (waitUntil >= 0 && tick < waitUntil) return null;
                if (position >= text.length()) {
                    runtime.input.release(this);
                    Map<String, Object> out = map("typed", (long) text.length());
                    // What the focused field holds now, so text that never landed shows instead of passing silently
                    try {
                        if (mc.currentScreen != null) {
                            for (Object field : StateCommands.textFields(mc.currentScreen)) {
                                Map<?, ?> view = (Map<?, ?>) field;
                                if (Boolean.TRUE.equals(view.get("focused"))) {
                                    out.put("fieldText", view.get("text"));
                                    break;
                                }
                            }
                        }
                    } catch (IllegalAccessException | RuntimeException e) {
                        // only a report, the typing is done
                    }
                    out.put("screen", screenName());
                    return out;
                }
                // LWJGL2's queue holds 50 events, so send a few characters per tick.
                int end = Math.min(text.length(), position + 8);
                for (; position < end; position++) {
                    char c = text.charAt(position);
                    int code = charKey(c);
                    runtime.input.key(code, c, true);
                    runtime.input.key(code, '\0', false);
                }
                waitUntil = tick + 1;
                return null;
            }

            @Override
            public void cancel() {
                runtime.input.release(this);
            }
        };
    }

    static int charKey(char c) {
        if (Character.isLetterOrDigit(c) && c < 128) {
            return KeyNames.code(String.valueOf(Character.toUpperCase(c)));
        }
        switch (c) {
            case ' ':
                return Keyboard.KEY_SPACE;
            case '/':
                return Keyboard.KEY_SLASH;
            case '-':
                return Keyboard.KEY_MINUS;
            case '.':
                return Keyboard.KEY_PERIOD;
            case ':':
                return Keyboard.KEY_COLON;
            default:
                return Keyboard.KEY_NONE;
        }
    }
}
