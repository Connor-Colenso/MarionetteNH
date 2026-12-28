package com.gtnewhorizons.marionettenh.client.command;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiSlot;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.inventory.Slot;
import net.minecraft.util.EnumChatFormatting;

import com.gtnewhorizons.marionettenh.client.ClientRuntime;
import com.gtnewhorizons.marionettenh.common.ReflectNames;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Phase;

/** Clicks, drags and scrolling on screens. */
final class MouseCommands extends ClientCommands {

    MouseCommands(ClientRuntime runtime) {
        super(runtime);
    }

    Object clickSlot(Map<String, Object> args) {
        GuiContainer gui = container();
        int index = intArg(args, "slot");
        Slot target = slot(gui, index);
        return new ClickTask(
            runtime,
            gui,
            target,
            slotGuiX(gui, target),
            slotGuiY(gui, target),
            mouseButton((String) args.get("button")),
            (Boolean) args.get("shift"),
            intArg(args, "settle-ticks")).with(args);
    }

    /** How long click-at --text waits for a greyed-out button, such as Respawn for its first second, to light up. */
    private static final long DISABLED_BUTTON_GRACE_MS = 2000;

    Object clickAt(Map<String, Object> args) throws IllegalAccessException {
        if (mc.currentScreen == null) {
            throw new CommandException("no_screen", "click-at needs an open screen");
        }
        if (args.containsKey("text")) {
            try {
                buttonLabelled((String) args.get("text"));
            } catch (CommandException e) {
                if (!"button_disabled".equals(e.code)) throw e;
                return waitForButton(args);
            }
        }
        return clickNow(args);
    }

    /** click-at --text once the button lights up, or button_disabled when it stays grey past the grace. */
    Deferred waitForButton(Map<String, Object> args) {
        GuiScreen screen = mc.currentScreen;
        long until = System.currentTimeMillis() + DISABLED_BUTTON_GRACE_MS;
        return new Deferred() {

            private Deferred click;

            @Override
            public Object poll(Phase phase) throws Exception {
                if (click != null) return click.poll(phase);
                if (phase != Phase.RENDER_START) return null;
                if (mc.currentScreen != screen) {
                    throw new CommandException("screen_changed", "the screen changed while the button was greyed out");
                }
                try {
                    buttonLabelled((String) args.get("text"));
                } catch (CommandException e) {
                    if ("button_disabled".equals(e.code) && System.currentTimeMillis() < until) return null;
                    throw e;
                }
                Object started = clickNow(args);
                if (!(started instanceof Deferred)) return started;
                click = (Deferred) started;
                return null;
            }

            @Override
            public void cancel() {
                if (click != null) click.cancel();
            }
        };
    }

    Object clickNow(Map<String, Object> args) throws IllegalAccessException {
        int x, y;
        if (args.containsKey("text")) {
            GuiButton button = buttonLabelled((String) args.get("text"));
            x = button.xPosition + ReflectNames.BUTTON_WIDTH.getInt(button) / 2;
            y = button.yPosition + ReflectNames.BUTTON_HEIGHT.getInt(button) / 2;
        } else {
            if (!args.containsKey("x") || !args.containsKey("y")) {
                throw new CommandException("bad_args", "click-at needs x and y, or text");
            }
            x = intArg(args, "x");
            y = intArg(args, "y");
            if (mc.currentScreen != null) requireOnScreen(mc.currentScreen, x, y);
        }
        return expectScreen(
            new ClickTask(
                runtime,
                mc.currentScreen,
                null,
                x,
                y,
                mouseButton((String) args.get("button")),
                (Boolean) args.get("shift"),
                intArg(args, "settle-ticks"),
                Boolean.TRUE.equals(args.get("double")) ? 2 : 1,
                Boolean.TRUE.equals(args.get("quick"))).with(args),
            args);
    }

    /** A button label to match on: no colour codes, lower case, and no trailing dots as in Options... */
    static String label(String text) {
        String plain = EnumChatFormatting.getTextWithoutFormattingCodes(text)
            .trim()
            .toLowerCase();
        while (plain.endsWith(".") || plain.endsWith("\u2026")) plain = plain.substring(0, plain.length() - 1)
            .trim();
        return plain;
    }

    /**
     * The visible button whose label is this text, ignoring case and colour codes. A label that only contains the text
     * counts when no label matches whole and only one contains it.
     */
    GuiButton buttonLabelled(String text) throws IllegalAccessException {
        String want = label(text);
        List<GuiButton> whole = new ArrayList<>();
        List<GuiButton> part = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (GuiButton button : (List<GuiButton>) ReflectNames.BUTTON_LIST.get(mc.currentScreen)) {
            if (!button.visible || button.displayString == null) continue;
            labels.add(
                EnumChatFormatting.getTextWithoutFormattingCodes(button.displayString)
                    .trim());
            String label = label(button.displayString);
            if (label.equals(want)) whole.add(button);
            else if (label.contains(want)) part.add(button);
        }
        List<GuiButton> found = whole.isEmpty() ? part : whole;
        if (found.isEmpty()) {
            throw new CommandException(
                "no_button",
                "no button on " + screenName() + " says " + text + ", its buttons say " + labels,
                map("buttons", labels));
        }
        if (found.size() > 1) {
            List<String> which = new ArrayList<>();
            for (GuiButton button : found)
                which.add(button.displayString + " at " + button.xPosition + "," + button.yPosition);
            throw new CommandException(
                "ambiguous",
                found.size() + " buttons say " + text + ": " + which + ". Click one with --x and --y",
                map("buttons", which));
        }
        GuiButton button = found.get(0);
        if (!button.enabled) {
            throw new CommandException("button_disabled", "the " + button.displayString + " button is greyed out");
        }
        return button;
    }

    /** A real mouse can't be off it, and in a container a click outside it drops the held stack. */
    private static void requireOnScreen(GuiScreen screen, int x, int y) {
        if (x >= 0 && y >= 0 && x < screen.width && y < screen.height) return;
        throw new CommandException(
            "bad_args",
            "x " + x
                + ", y "
                + y
                + " is off the screen, which is "
                + screen.width
                + " by "
                + screen.height
                + " GUI pixels");
    }

    Object drag(Map<String, Object> args) {
        GuiScreen screen = mc.currentScreen;
        if (screen == null) throw new CommandException("no_screen", "drag needs an open screen");
        int fromX = intArg(args, "x");
        int fromY = intArg(args, "y");
        int toX = intArg(args, "x2");
        int toY = intArg(args, "y2");
        requireOnScreen(screen, fromX, fromY);
        requireOnScreen(screen, toX, toY);
        int button = mouseButton((String) args.get("button"));
        int steps = intArg(args, "steps");
        int settleTicks = intArg(args, "settle-ticks");
        List<String> withNames = new ArrayList<>();
        List<Integer> withCodes = new ArrayList<>();
        ClickTask.parseWith(args, withNames, withCodes);
        return new Deferred() {

            private int stage;
            private int frames;
            private int step;
            private long waitUntilTick;
            private String screenBefore;
            private GuiScreen dragging;

            @Override
            public Object poll(Phase phase) {
                if (phase != Phase.RENDER_START) return null;
                long tick = runtime.clientTicks();
                if (stage >= 1 && stage <= 2 && mc.currentScreen != dragging) {
                    // With no screen a held left button breaks blocks, so stop rather than drag on in the world. The
                    // throw cancels the job, which lets the button go.
                    throw new CommandException(
                        "screen_changed",
                        "the screen changed mid-drag, from " + screenBefore + " to " + screenName());
                }
                switch (stage) {
                    case 0:
                        if (!runtime.input.acquire(this)) return null;
                        screenBefore = screenName();
                        dragging = mc.currentScreen;
                        for (int code : withCodes) runtime.input.hold(code);
                        runtime.input.pin(rawX(fromX), rawY(fromY));
                        stage = 1;
                        return null;
                    case 1:
                        // A frame with the mouse there first, so hover state is right when the press lands
                        if (++frames < 2) return null;
                        runtime.input.button(button, true);
                        runtime.input.holdButton(button);
                        // The press is only read on the next tick, moving before then would start somewhere else
                        waitUntilTick = tick + 1;
                        stage = 2;
                        return null;
                    case 2:
                        if (tick < waitUntilTick) return null;
                        // One step a frame, the way a hand moves the mouse. Screens that follow it per frame or per
                        // tick both see it go the whole way.
                        step++;
                        int x = fromX + (int) ((long) (toX - fromX) * step / steps);
                        int y = fromY + (int) ((long) (toY - fromY) * step / steps);
                        runtime.input.pin(rawX(x), rawY(y));
                        if (step < steps) return null;
                        waitUntilTick = tick + 1;
                        stage = 3;
                        return null;
                    case 3:
                        if (tick < waitUntilTick) return null;
                        runtime.input.button(button, false);
                        runtime.input.releaseButton(button);
                        waitUntilTick = tick + 1;
                        stage = 4;
                        return null;
                    case 4:
                        if (tick < waitUntilTick) return null;
                        runtime.input.release(this);
                        waitUntilTick = tick + settleTicks;
                        stage = 5;
                        return null;
                    default:
                        if (tick < waitUntilTick) return null;
                        Map<String, Object> out = map();
                        out.put("from", Arrays.asList((long) fromX, (long) fromY));
                        out.put("to", Arrays.asList((long) toX, (long) toY));
                        out.put("button", (long) button);
                        out.put("steps", (long) steps);
                        out.put("screenBefore", screenBefore);
                        out.put("screenAfter", screenName());
                        if (!withNames.isEmpty()) out.put("with", withNames);
                        runtime.event("drag", out);
                        return out;
                }
            }

            @Override
            public void cancel() {
                // release lets the button go with its up event, releaseButton first would skip that
                runtime.input.release(this);
            }
        };
    }

    Object clickList(Map<String, Object> args) throws IllegalAccessException {
        GuiScreen screen = mc.currentScreen;
        if (screen == null) throw new CommandException("no_screen", "click-list needs an open screen");
        List<GuiSlot> lists = GuiLists.guiSlots(screen);
        int which = intArg(args, "list");
        if (which >= lists.size()) {
            throw new CommandException(
                "not_found",
                screenName() + " has " + lists.size() + " scrolling list" + (lists.size() == 1 ? "" : "s"));
        }
        GuiSlot slot = lists.get(which);
        int index = intArg(args, "index");
        int size = GuiLists.slotSize(slot);
        if (index >= size)
            throw new CommandException("bad_args", "row " + index + " is out of range, the list has " + size);
        int y = GuiLists.rowY(slot, index);
        if (!GuiLists.rowVisible(slot, y)) {
            // What the scroll buttons and wheel end up doing, done in one go
            slot.scrollBy(y - (slot.top + slot.bottom) / 2);
            y = GuiLists.rowY(slot, index);
            if (!GuiLists.rowVisible(slot, y))
                throw new CommandException("failed", "could not scroll row " + index + " into view");
        }
        Long selectedBefore = GuiLists.selectedRow(slot);
        List<String> names = GuiLists.rowLabels(slot, size);
        ClickTask click = new ClickTask(
            runtime,
            screen,
            null,
            GuiLists.rowX(slot),
            y,
            BUTTON_LEFT,
            false,
            intArg(args, "settle-ticks"),
            Boolean.TRUE.equals(args.get("double")) ? 2 : 1);
        return new Deferred() {

            @Override
            public Object poll(Phase phase) throws Exception {
                Object result = click.poll(phase);
                if (result == null) return null;
                Map<String, Object> out = map("index", (long) index);
                if (names != null) out.put("label", names.get(index));
                out.put("selectedBefore", selectedBefore);
                if (mc.currentScreen == screen) out.put("selectedAfter", GuiLists.selectedRow(slot));
                out.put("click", result);
                return out;
            }

            @Override
            public void cancel() {
                click.cancel();
            }
        };
    }

    Object scroll(Map<String, Object> args) throws IllegalAccessException {
        int amount = intArg(args, "amount");
        if (amount == 0) throw new CommandException("bad_args", "amount can't be 0");
        if (args.containsKey("x") != args.containsKey("y"))
            throw new CommandException("bad_args", "x and y go together");
        boolean at = args.containsKey("x");
        GuiScreen screen = mc.currentScreen;
        if (at && screen == null) throw new CommandException("no_screen", "x and y need an open screen");
        if (screen == null && mc.thePlayer == null) throw new CommandException("no_screen", "nothing to scroll");
        int guiX = at ? intArg(args, "x") : 0;
        int guiY = at ? intArg(args, "y") : 0;
        if (at) requireOnScreen(screen, guiX, guiY);
        int settleTicks = intArg(args, "settle-ticks");
        List<GuiSlot> lists = screen == null ? new ArrayList<>() : GuiLists.guiSlots(screen);
        List<String> withNames = new ArrayList<>();
        List<Integer> withCodes = new ArrayList<>();
        ClickTask.parseWith(args, withNames, withCodes);
        return new Deferred() {

            private int stage;
            private int frames;
            private int sent;
            private long waitUntil;
            private final List<Object> scrolledBefore = new ArrayList<>();
            private Long hotbarBefore;

            @Override
            public Object poll(Phase phase) {
                if (phase != Phase.RENDER_START) return null;
                switch (stage) {
                    case 0:
                        if (!runtime.input.acquire(this)) return null;
                        if (mc.currentScreen != screen)
                            throw new CommandException("screen_changed", "the screen changed");
                        for (GuiSlot slot : lists) scrolledBefore.add((long) slot.getAmountScrolled());
                        if (screen == null) hotbarBefore = (long) mc.thePlayer.inventory.currentItem;
                        for (int code : withCodes) runtime.input.hold(code);
                        if (at) runtime.input.pin(rawX(guiX), rawY(guiY));
                        stage = 1;
                        return null;
                    case 1:
                        // A frame with the mouse there first, GuiSlot only scrolls when the mouse is over it
                        if (++frames < 2) return null;
                        stage = 2;
                        return null;
                    case 2:
                        // One notch a frame, the same as spinning a real wheel
                        runtime.input.wheel(amount);
                        if (++sent < Math.abs(amount)) return null;
                        waitUntil = runtime.clientTicks() + Math.max(1, settleTicks);
                        stage = 3;
                        return null;
                    default:
                        if (runtime.clientTicks() < waitUntil) return null;
                        runtime.input.release(this);
                        Map<String, Object> out = map("amount", (long) amount);
                        if (at) {
                            out.put("x", (long) guiX);
                            out.put("y", (long) guiY);
                        }
                        out.put("screen", screenName());
                        if (hotbarBefore != null && mc.thePlayer != null) {
                            out.put("hotbarBefore", hotbarBefore);
                            out.put("hotbarAfter", (long) mc.thePlayer.inventory.currentItem);
                        }
                        if (!lists.isEmpty()) {
                            List<Object> views = new ArrayList<>();
                            for (int i = 0; i < lists.size(); i++) {
                                Map<String, Object> view = map("list", (long) i);
                                view.put("scrolledBefore", scrolledBefore.get(i));
                                view.put(
                                    "scrolledAfter",
                                    (long) lists.get(i)
                                        .getAmountScrolled());
                                views.add(view);
                            }
                            out.put("lists", views);
                        }
                        if (!withNames.isEmpty()) out.put("with", withNames);
                        runtime.event("scroll", out);
                        return out;
                }
            }

            @Override
            public void cancel() {
                runtime.input.release(this);
            }
        };
    }
}
