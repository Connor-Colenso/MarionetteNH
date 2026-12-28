package com.gtnewhorizons.marionettenh.client.command;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.settings.KeyBinding;

import org.lwjgl.input.Keyboard;

import com.gtnewhorizons.marionettenh.client.ClientRuntime;
import com.gtnewhorizons.marionettenh.client.input.KeyNames;
import com.gtnewhorizons.marionettenh.common.command.CommonCommands;
import com.gtnewhorizons.marionettenh.compat.controlling.KeyCombos;
import com.gtnewhorizons.marionettenh.network.CommandException;

/** The game's controls: what each action is bound to, and binding it to something else for a test. */
final class BindCommands extends ClientCommands {

    /** Mouse buttons are bound as this plus the button's number. */
    private static final int MOUSE = -100;

    private static final class Was {

        final int code;
        final String modifier;

        Was(KeyBinding binding) {
            code = binding.getKeyCode();
            modifier = KeyCombos.modifier(binding);
        }
    }

    private final Map<KeyBinding, Was> before = new IdentityHashMap<>();

    BindCommands(ClientRuntime runtime) {
        super(runtime);
    }

    Object bind(Map<String, Object> args) {
        String action = (String) args.get("action");
        String key = (String) args.get("key");
        String with = (String) args.get("with");
        if (Boolean.TRUE.equals(args.get("undo"))) return undo();
        if (action == null) {
            if (key != null || with != null)
                throw new CommandException("bad_args", "key and with need an action to bind to them");
            return list(CommonCommands.pattern(args, "filter", Pattern.CASE_INSENSITIVE));
        }
        KeyBinding binding = find(action);
        if (key == null && with == null) return describe(binding);
        int code = key == null ? binding.getKeyCode() : code(key);
        String modifier = with == null ? KeyCombos.NONE
            : with.trim()
                .toUpperCase(Locale.ROOT);
        if (with != null && !KeyCombos.modifiers()
            .contains(modifier)) {
            throw new CommandException(
                "bad_args",
                KeyCombos.present(binding) ? "with is one of " + KeyCombos.modifiers() + ", not " + with
                    : "with needs Controlling in the game, keys can't be combined without it");
        }
        Map<String, Object> out = map("before", combo(binding));
        before.putIfAbsent(binding, new Was(binding));
        set(binding, modifier, code);
        out.putAll(describe(binding));
        List<Object> shared = new ArrayList<>();
        for (KeyBinding other : mc.gameSettings.keyBindings) {
            if (other != binding && code != Keyboard.KEY_NONE && other.getKeyCode() == code) {
                String combo = KeyCombos.modifier(other);
                shared.add(
                    KeyCombos.NONE.equals(combo) ? other.getKeyDescription()
                        : other.getKeyDescription() + " with " + combo);
            }
        }
        // The game gives a press to only one of them, and which one isn't up to anybody
        if (!shared.isEmpty()) out.put("alsoOn", shared);
        return out;
    }

    private Object undo() {
        List<Object> undone = new ArrayList<>();
        for (Map.Entry<KeyBinding, Was> entry : before.entrySet()) {
            set(entry.getKey(), entry.getValue().modifier, entry.getValue().code);
            undone.add(describe(entry.getKey()));
        }
        before.clear();
        // Whatever saved the options since then saved the test's keys with them
        if (!undone.isEmpty()) mc.gameSettings.saveOptions();
        return map("undone", undone);
    }

    private Object list(Pattern filter) {
        List<Object> rows = new ArrayList<>();
        for (KeyBinding binding : mc.gameSettings.keyBindings) {
            // One by one, or ^ and $ would only fit the ends of all three together
            if (filter == null || Stream.of(binding.getKeyDescription(), label(binding), combo(binding))
                .anyMatch(
                    text -> filter.matcher(String.valueOf(text))
                        .find()))
                rows.add(describe(binding));
        }
        Map<String, Object> out = map("count", (long) rows.size());
        out.put("bindings", rows);
        return out;
    }

    private static void set(KeyBinding binding, String modifier, int code) {
        // Or it stays down for good, as the old key's release no longer finds it
        KeyBinding.setKeyBindState(binding.getKeyCode(), false);
        if (!KeyCombos.set(binding, modifier, code)) binding.setKeyCode(code);
        KeyBinding.resetKeyBindingArrayAndHash();
    }

    private Map<String, Object> describe(KeyBinding binding) {
        Map<String, Object> out = map("action", binding.getKeyDescription());
        out.put("label", label(binding));
        out.put("category", I18n.format(binding.getKeyCategory()));
        out.put("key", name(binding.getKeyCode()));
        String modifier = KeyCombos.modifier(binding);
        if (!KeyCombos.NONE.equals(modifier)) out.put("with", modifier);
        String normal = combo(binding.getKeyCodeDefault(), KeyCombos.defaultModifier(binding));
        if (!normal.equals(combo(binding))) out.put("default", normal);
        String context = KeyCombos.context(binding);
        if (context != null) out.put("context", context);
        return out;
    }

    private static String combo(KeyBinding binding) {
        return combo(binding.getKeyCode(), KeyCombos.modifier(binding));
    }

    private static String combo(int code, String modifier) {
        return KeyCombos.NONE.equals(modifier) ? name(code) : modifier + "+" + name(code);
    }

    /**
     * What the game makes of a key while it's held: the actions it takes as pressed, and those bound to it that it
     * doesn't, because something else on the same key won. Nothing with a screen open, which gets the key instead.
     */
    static void heldActions(Minecraft mc, int code, Map<String, Object> out) {
        if (mc.currentScreen != null) return;
        List<Object> held = new ArrayList<>();
        List<Object> notHeld = new ArrayList<>();
        for (KeyBinding binding : mc.gameSettings.keyBindings) {
            if (binding.getKeyCode() != code || !KeyCombos.modifierDown(binding)) continue;
            (binding.getIsKeyPressed() ? held : notHeld).add(binding.getKeyDescription());
        }
        if (!held.isEmpty()) out.put("actions", held);
        if (!notHeld.isEmpty()) out.put("actionsNotPressed", notHeld);
    }

    private static String label(KeyBinding binding) {
        return I18n.format(binding.getKeyDescription());
    }

    private KeyBinding find(String action) {
        String wanted = action.trim();
        List<KeyBinding> found = new ArrayList<>();
        for (KeyBinding binding : mc.gameSettings.keyBindings) {
            String id = binding.getKeyDescription();
            if (id.equalsIgnoreCase(wanted) || id.equalsIgnoreCase("key." + wanted)) return binding;
            if (label(binding).equalsIgnoreCase(wanted)) found.add(binding);
        }
        if (found.size() == 1) return found.get(0);
        List<Object> ids = new ArrayList<>();
        for (KeyBinding binding : found) ids.add(binding.getKeyDescription());
        throw new CommandException(
            "not_found",
            found.isEmpty() ? "no action " + action + ", bind --filter finds them by name"
                : "more than one action is called " + action + ", use one of " + ids);
    }

    private static int code(String key) {
        String name = key.trim()
            .toUpperCase(Locale.ROOT);
        if ("NONE".equals(name)) return Keyboard.KEY_NONE;
        if (name.matches("BUTTON\\d{1,2}")) return MOUSE + Integer.parseInt(name.substring("BUTTON".length()));
        if ("ESCAPE".equals(name)) {
            throw new CommandException(
                "bad_args",
                "nothing can be on Escape, it always opens the menu. The game's own controls screen unbinds with it,"
                    + " which is NONE here");
        }
        int code = KeyNames.code(name);
        if (code == Keyboard.KEY_NONE) {
            throw new CommandException(
                "bad_args",
                "unknown key " + key
                    + ". It takes LWJGL names such as F or LCONTROL, BUTTON0 for the left mouse"
                    + " button, BUTTON1 for the right, and NONE");
        }
        return code;
    }

    private static String name(int code) {
        if (code == Keyboard.KEY_NONE) return "NONE";
        if (code < 0) return "BUTTON" + (code - MOUSE);
        String name = Keyboard.getKeyName(code);
        return name == null ? "KEY" + code : name;
    }
}
