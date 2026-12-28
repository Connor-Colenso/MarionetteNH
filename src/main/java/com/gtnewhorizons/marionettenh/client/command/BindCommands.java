package com.gtnewhorizons.marionettenh.client.command;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import net.minecraft.client.resources.I18n;
import net.minecraft.client.settings.KeyBinding;

import org.lwjgl.input.Keyboard;

import com.gtnewhorizons.marionettenh.client.ClientRuntime;
import com.gtnewhorizons.marionettenh.client.input.KeyNames;
import com.gtnewhorizons.marionettenh.common.command.CommonCommands;
import com.gtnewhorizons.marionettenh.network.CommandException;

/** The game's controls: what each action is bound to, and binding it to something else for a test. */
final class BindCommands extends ClientCommands {

    /** Mouse buttons are bound as this plus the button's number. */
    private static final int MOUSE = -100;

    private final Map<KeyBinding, Integer> before = new IdentityHashMap<>();

    BindCommands(ClientRuntime runtime) {
        super(runtime);
    }

    Object bind(Map<String, Object> args) {
        String action = (String) args.get("action");
        String key = (String) args.get("key");
        if (Boolean.TRUE.equals(args.get("undo"))) return undo();
        if (action == null) {
            if (key != null) throw new CommandException("bad_args", "key needs an action to bind it to");
            return list(CommonCommands.pattern(args, "filter", Pattern.CASE_INSENSITIVE));
        }
        KeyBinding binding = find(action);
        if (key == null) return describe(binding);
        int code = code(key);
        Map<String, Object> out = map("before", name(binding.getKeyCode()));
        before.putIfAbsent(binding, binding.getKeyCode());
        set(binding, code);
        out.putAll(describe(binding));
        List<Object> shared = new ArrayList<>();
        for (KeyBinding other : mc.gameSettings.keyBindings) {
            if (other != binding && code != Keyboard.KEY_NONE && other.getKeyCode() == code) {
                shared.add(other.getKeyDescription());
            }
        }
        // The game gives a press to only one of them, and which one isn't up to anybody
        if (!shared.isEmpty()) out.put("alsoOn", shared);
        return out;
    }

    private Object undo() {
        List<Object> undone = new ArrayList<>();
        for (Map.Entry<KeyBinding, Integer> entry : before.entrySet()) {
            entry.getKey()
                .setKeyCode(entry.getValue());
            undone.add(describe(entry.getKey()));
        }
        before.clear();
        KeyBinding.resetKeyBindingArrayAndHash();
        return map("undone", undone);
    }

    private Object list(Pattern filter) {
        List<Object> rows = new ArrayList<>();
        for (KeyBinding binding : mc.gameSettings.keyBindings) {
            String text = binding.getKeyDescription() + " " + label(binding) + " " + name(binding.getKeyCode());
            if (filter == null || filter.matcher(text)
                .find()) rows.add(describe(binding));
        }
        Map<String, Object> out = map("count", (long) rows.size());
        out.put("bindings", rows);
        return out;
    }

    private static void set(KeyBinding binding, int code) {
        // Or it stays down for good, as the old key's release no longer finds it
        KeyBinding.setKeyBindState(binding.getKeyCode(), false);
        binding.setKeyCode(code);
        KeyBinding.resetKeyBindingArrayAndHash();
    }

    private Map<String, Object> describe(KeyBinding binding) {
        Map<String, Object> out = map("action", binding.getKeyDescription());
        out.put("label", label(binding));
        out.put("category", I18n.format(binding.getKeyCategory()));
        out.put("key", name(binding.getKeyCode()));
        if (binding.getKeyCode() != binding.getKeyCodeDefault()) {
            out.put("default", name(binding.getKeyCodeDefault()));
        }
        return out;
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
