package com.gtnewhorizons.marionettenh.client.command;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.EnumChatFormatting;

import com.gtnewhorizons.marionettenh.client.ClientRuntime;
import com.gtnewhorizons.marionettenh.common.ReflectNames;
import com.gtnewhorizons.marionettenh.common.command.CommonCommands;
import com.gtnewhorizons.marionettenh.common.data.Dumps;
import com.gtnewhorizons.marionettenh.compat.chromatictooltips.ChromaticTooltips;
import com.gtnewhorizons.marionettenh.compat.nei.TooltipCapture;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Phase;
import com.gtnewhorizons.marionettenh.util.Json;

import codechicken.nei.ItemList;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.registry.GameData;

/** Tooltips, read off a hovered slot or built for a stack, and the item list they come from. */
final class TooltipCommands extends ClientCommands {

    TooltipCommands(ClientRuntime runtime) {
        super(runtime);
    }

    Object items(Map<String, Object> args) {
        requireNei();
        Pattern byName = CommonCommands.pattern(args, "search", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        Pattern byId = CommonCommands.pattern(args, "id", 0);
        int limit = intArg(args, "limit");
        long offset = (Long) args.get("offset");
        List<Object> found = new ArrayList<>();
        long matched = 0;
        for (ItemStack stack : ItemList.items) {
            String id = String.valueOf(
                GameData.getItemRegistry()
                    .getNameForObject(stack.getItem()));
            if (byId != null && !byId.matcher(id)
                .find()) continue;
            String name;
            try {
                name = stack.getDisplayName();
            } catch (Throwable t) {
                continue;
            }
            if (byName != null && !byName.matcher(name)
                .find()) continue;
            matched++;
            if (matched <= offset || found.size() >= limit) continue;
            Map<String, Object> row = map("key", id + "@" + stack.getItemDamage());
            row.put("id", id);
            row.put("meta", (long) stack.getItemDamage());
            row.put("name", name);
            found.add(row);
        }
        Map<String, Object> out = map("matched", matched);
        out.put("items", found);
        return out;
    }

    Object tooltip(Map<String, Object> args) throws ReflectiveOperationException {
        if (args.containsKey("held") || args.containsKey("hotbar")) return itemTooltip(args);
        requireNei();
        GuiContainer gui = container();
        final int guiX;
        final int guiY;
        final Slot wanted;
        if (args.containsKey("slot")) {
            wanted = slot(gui, intArg(args, "slot"));
            guiX = slotGuiX(gui, wanted);
            guiY = slotGuiY(gui, wanted);
        } else {
            if (!args.containsKey("y")) throw new CommandException("bad_args", "x needs y as well");
            wanted = null;
            guiX = intArg(args, "x");
            guiY = intArg(args, "y");
        }
        return new HoverTask(gui, wanted, guiX, guiY, intArg(args, "frames"));
    }

    /** No screen, so nothing to hover. Builds the text the same way the pack's tooltip mod would draw it. */
    Object itemTooltip(Map<String, Object> args) throws ReflectiveOperationException {
        if (mc.thePlayer == null) throw new CommandException("no_player", "not in a world");
        InventoryPlayer inventory = mc.thePlayer.inventory;
        int index = args.containsKey("hotbar") ? intArg(args, "hotbar") : inventory.currentItem;
        ItemStack stack = inventory.mainInventory[index];
        Map<String, Object> out = map("hotbarSlot", (long) index);
        out.put("held", index == inventory.currentItem);
        out.put("item", item(stack));
        if (stack == null) {
            out.put("lines", new ArrayList<>());
            out.put("plain", new ArrayList<>());
            return out;
        }
        List<String> lines = null;
        String source = null;
        if (ChromaticTooltips.available()) {
            try {
                lines = ChromaticTooltips.build(stack);
                source = "chromatictooltips-direct";
            } catch (ReflectiveOperationException | RuntimeException e) {
                out.put("chromaticError", e.toString());
            }
        }
        if ((lines == null || lines.isEmpty()) && Loader.isModLoaded("NotEnoughItems")) {
            try {
                lines = TooltipCapture.neiTooltip(stack, null);
                source = "nei-direct";
            } catch (RuntimeException e) {
                out.put("neiError", e.toString());
            }
        }
        if (lines == null || lines.isEmpty()) {
            lines = vanillaTooltip(stack);
            source = "vanilla";
        }
        out.put("lines", lines);
        out.put("plain", TooltipCapture.plain(lines));
        out.put("source", source);
        out.put("glint", stack.hasEffect(0));
        out.put("rarity", stack.getRarity().rarityName);
        out.put("lore", lore(stack));
        return out;
    }

    /**
     * What GuiContainer.renderToolTip shows: getTooltip (ItemTooltipEvent included) with the rarity colour on line 0.
     */
    @SuppressWarnings("unchecked")
    List<String> vanillaTooltip(ItemStack stack) {
        List<String> raw = stack.getTooltip(mc.thePlayer, mc.gameSettings.advancedItemTooltips);
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            lines.add(i == 0 ? stack.getRarity().rarityColor + raw.get(i) : EnumChatFormatting.GRAY + raw.get(i));
        }
        return lines;
    }

    static List<Object> lore(ItemStack stack) {
        List<Object> out = new ArrayList<>();
        NBTTagCompound tag = stack.getTagCompound();
        if (tag == null || !tag.hasKey("display", 10)) return out;
        NBTTagCompound display = tag.getCompoundTag("display");
        if (!display.hasKey("Lore", 9)) return out;
        NBTTagList list = display.getTagList("Lore", 8);
        for (int i = 0; i < list.tagCount(); i++) out.add(list.getStringTagAt(i));
        return out;
    }

    private final class HoverTask implements Deferred {

        private final GuiContainer gui;
        private final Slot wanted;
        private final int guiX;
        private final int guiY;
        private final int maxFrames;
        private final TooltipCapture capture = new TooltipCapture();
        private static final long CHROMATIC_WAIT_MS = 1500;
        private static final long WIDGET_WAIT_MS = 400;
        private static final int WIDGET_WAIT_FRAMES = 10;
        private static final int POSITION_SETTLE_FRAMES = 4;
        private static final long NOT_LANDED_WAIT_MS = 2000;

        private boolean started;
        private long startedMs;
        private long landedMs;
        private int landedFrame;
        private int frames;

        HoverTask(GuiContainer gui, Slot wanted, int guiX, int guiY, int maxFrames) {
            this.gui = gui;
            this.wanted = wanted;
            this.guiX = guiX;
            this.guiY = guiY;
            this.maxFrames = maxFrames;
        }

        @Override
        public Object poll(Phase phase) throws Exception {
            if (!started) {
                if (phase != Phase.RENDER_START || !runtime.input.acquire(this)) return null;
                if (mc.currentScreen != gui) throw new CommandException("screen_changed", "the screen closed");
                started = true;
                startedMs = System.currentTimeMillis();
                capture.install(gui);
                runtime.input.pin(rawX(guiX), rawY(guiY));
                return null;
            }
            if (phase != Phase.RENDER_END) return null;
            frames++;
            // The first frame after a move can still draw the old position, so anything caught then is the last slot's.
            if (wanted != null && ReflectNames.THE_SLOT.get(gui) != wanted && frames < maxFrames) {
                capture.clear();
                return null;
            }
            ItemStack seen = capture.stack();
            if (seen != null && ChromaticTooltips.available()) {
                // It throttles itself and can have a show-up delay, so give the real draw a moment to happen.
                List<String> drawn = ChromaticTooltips.current(seen);
                if (drawn != null && !drawn.isEmpty()) return finish(drawn, "chromatictooltips");
                if (System.currentTimeMillis() - startedMs < CHROMATIC_WAIT_MS) return null;
                return finish(ChromaticTooltips.build(seen), "chromatictooltips-direct");
            }
            if (seen == null && ChromaticTooltips.available()) {
                // Only trust a draw that happened after the mouse arrived, or it can be the previous hover's text.
                // A hover by position has no slot to check, so it gives the move a few frames to reach the widget.
                if (landedMs == 0
                    && (wanted == null ? frames >= POSITION_SETTLE_FRAMES : ReflectNames.THE_SLOT.get(gui) == wanted)) {
                    landedMs = System.currentTimeMillis();
                    landedFrame = frames;
                }
                if (landedMs != 0) {
                    List<String> drawn = ChromaticTooltips.drawnSince(landedMs);
                    if (drawn != null && !drawn.isEmpty()) return finish(drawn, "chromatictooltips");
                }
                // A stutter can use up the whole wait, so it counts frames as well as time.
                long now = System.currentTimeMillis();
                if (landedMs == 0) {
                    if (now - startedMs < NOT_LANDED_WAIT_MS) return null;
                } else if (now - landedMs < WIDGET_WAIT_MS || frames - landedFrame < WIDGET_WAIT_FRAMES) {
                    return null;
                }
            }
            if (!capture.hasTooltip() && frames < maxFrames) return null;
            return finish(null, "nei");
        }

        private Object finish(List<String> text, String source) throws IllegalAccessException {
            List<String> lines = text != null ? text : capture.lines();
            ItemStack stack = capture.stack();
            boolean direct = lines.isEmpty() && stack != null;
            if (direct) lines = TooltipCapture.neiTooltip(stack, gui);
            Slot hovered = (Slot) ReflectNames.THE_SLOT.get(gui);
            cancel();
            Map<String, Object> out = map();
            out.put("x", (long) guiX);
            out.put("y", (long) guiY);
            out.put("frames", (long) frames);
            out.put("hoveredSlot", hovered == null ? null : (long) hovered.slotNumber);
            if (wanted != null) {
                out.put("slot", (long) wanted.slotNumber);
                // An empty tooltip means nothing unless the mouse really got there.
                out.put("landed", hovered == wanted);
            }
            out.put("item", item(stack != null || wanted == null ? stack : wanted.getStack()));
            out.put("lines", lines);
            out.put("plain", TooltipCapture.plain(lines));
            out.put("source", direct ? "nei-direct" : source);
            out.put("mouseX", (long) capture.seenX);
            out.put("mouseY", (long) capture.seenY);
            return out;
        }

        @Override
        public void cancel() {
            capture.remove();
            runtime.input.release(this);
        }
    }

    static Pattern filter(Map<String, Object> args) {
        try {
            return args.containsKey("filter") ? Pattern.compile((String) args.get("filter")) : null;
        } catch (PatternSyntaxException e) {
            throw new CommandException("bad_args", "filter is not a valid regex: " + e.getDescription());
        }
    }

    Object dumpTooltips(Map<String, Object> args) {
        requireNei();
        GuiContainer gui = container();
        String out = (String) args.get("out");
        if (out == null) out = "tooltips-" + CommonCommands.uniqueStamp() + ".jsonl";
        if (!SAFE_NAME.matcher(out)
            .matches()) throw new CommandException("bad_args", "bad file name: " + out);
        Pattern filter = filter(args);
        Slot slot = args.containsKey("slot") ? slot(gui, intArg(args, "slot")) : slot(gui, 0);
        int limit = args.containsKey("limit") ? intArg(args, "limit") : Integer.MAX_VALUE;
        long deadline = System.currentTimeMillis() + (long) (((Number) args.get("timeout")).doubleValue() * 1000);
        File file = new File(new File(new File(mc.mcDataDir, "marionette"), "dumps"), out);
        return new DumpTask(gui, slot, "hover".equals(args.get("mode")), filter, limit, deadline, file);
    }

    private final class DumpTask implements Deferred {

        private static final long NEI_MODE_BUDGET_MS = 20;

        private final GuiContainer gui;
        private final Slot slot;
        private final boolean hover;
        private final Pattern filter;
        private final int limit;
        private final long deadline;
        private final File file;
        private final TooltipCapture capture = new TooltipCapture();
        private final List<String> rows = new ArrayList<>();
        private final Map<String, Integer> keys = new LinkedHashMap<>();
        private List<ItemStack> items;
        private int index;
        private int errors;
        private int directFallbacks;
        private ItemStack original;
        private boolean started;
        private ItemStack current;

        DumpTask(GuiContainer gui, Slot slot, boolean hover, Pattern filter, int limit, long deadline, File file) {
            this.gui = gui;
            this.slot = slot;
            this.hover = hover;
            this.filter = filter;
            this.limit = limit;
            this.deadline = deadline;
            this.file = file;
        }

        @Override
        public Object poll(Phase phase) throws Exception {
            if (System.currentTimeMillis() > deadline) throw new CommandException("timeout", "dump did not finish");
            if (mc.currentScreen != gui) throw new CommandException("screen_changed", "the screen closed");
            if (!started) {
                if (phase != Phase.RENDER_START || !ItemList.loadFinished || !runtime.input.acquire(this)) return null;
                start();
                return null;
            }
            if (hover) {
                if (phase == Phase.RENDER_START) {
                    return placeNext() ? null : finish();
                }
                if (phase == Phase.RENDER_END && current != null) {
                    ItemStack stack = current;
                    current = null;
                    // One item whose tooltip throws is a row with an error, as in nei mode, not the end of the dump
                    try {
                        List<String> lines = capture.lines();
                        if (ChromaticTooltips.available()) {
                            lines = ChromaticTooltips.build(stack);
                        } else if (lines.isEmpty()) {
                            directFallbacks++;
                            lines = TooltipCapture.neiTooltip(stack, gui);
                        }
                        row(stack, lines, null);
                    } catch (Throwable t) {
                        errors++;
                        errorRow(stack, t);
                    }
                }
                return null;
            }
            if (phase != Phase.RENDER_START) return null;
            long budgetEnd = System.currentTimeMillis() + NEI_MODE_BUDGET_MS;
            while (System.currentTimeMillis() < budgetEnd) {
                if (index >= items.size() || rows.size() >= limit) return finish();
                ItemStack stack = items.get(index++);
                try {
                    row(
                        stack,
                        ChromaticTooltips.available() ? ChromaticTooltips.build(stack)
                            : TooltipCapture.neiTooltip(stack, gui),
                        null);
                } catch (Throwable t) {
                    errors++;
                    errorRow(stack, t);
                }
            }
            return null;
        }

        private void start() {
            // Before started, since cancel puts it back in the slot
            if (hover) original = slot.getStack();
            started = true;
            items = new ArrayList<>();
            for (ItemStack stack : ItemList.items) {
                String id = String.valueOf(
                    GameData.getItemRegistry()
                        .getNameForObject(stack.getItem()));
                if (filter == null || filter.matcher(id)
                    .find()) items.add(stack);
            }
            if (hover) {
                capture.install(gui);
                runtime.input.pin(rawX(slotGuiX(gui, slot)), rawY(slotGuiY(gui, slot)));
            }
        }

        private boolean placeNext() {
            if (index >= items.size() || rows.size() >= limit) return false;
            current = items.get(index++);
            capture.clear();
            // Client side only, the server never hears about it. Same trick the pack's own test harnesses use.
            slot.putStack(current.copy());
            return true;
        }

        private void row(ItemStack stack, List<String> lines, String error) {
            Map<String, Object> json = item(stack);
            json = json == null ? map() : json;
            json.remove("name");
            String key = stack.getItem() == null ? "?" : Dumps.stackKey(stack);
            int seen = keys.merge(key, 1, Integer::sum);
            json.put("key", seen > 1 ? key + "#" + seen : key);
            json.put("lines", lines);
            json.put("plain", hover || error == null ? TooltipCapture.plain(lines) : new ArrayList<String>());
            if (error != null) json.put("error", error);
            rows.add(Json.write(json));
        }

        /** row for an item that threw, down to its bare registry name when even item() throws on it. */
        private void errorRow(ItemStack stack, Throwable t) {
            try {
                row(stack, new ArrayList<String>(), t.toString());
            } catch (Throwable again) {
                Map<String, Object> json = map(
                    "key",
                    String.valueOf(
                        GameData.getItemRegistry()
                            .getNameForObject(stack.getItem())));
                json.put("error", t.toString());
                rows.add(Json.write(json));
            }
        }

        private Object finish() throws Exception {
            cancel();
            file.getParentFile()
                .mkdirs();
            rows.sort(java.util.Comparator.naturalOrder());
            Files.write(file.toPath(), rows, StandardCharsets.UTF_8);
            Map<String, Object> out = map("path", file.getAbsolutePath());
            out.put("count", (long) rows.size());
            out.put("mode", hover ? "hover" : "nei");
            out.put("errors", (long) errors);
            out.put("directFallbacks", (long) directFallbacks);
            return out;
        }

        @Override
        public void cancel() {
            if (hover && started) {
                slot.putStack(original);
                capture.remove();
            }
            runtime.input.release(this);
        }
    }
}
