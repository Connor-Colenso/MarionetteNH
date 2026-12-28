package com.gtnewhorizons.marionettenh.compat.opencomputers;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;

import com.gtnewhorizons.marionettenh.common.Reflect;
import com.gtnewhorizons.marionettenh.common.command.ServerCommands;
import com.gtnewhorizons.marionettenh.common.world.Chunks;
import com.gtnewhorizons.marionettenh.common.world.Coordinates;
import com.gtnewhorizons.marionettenh.common.world.Freeze;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Phase;
import com.gtnewhorizons.marionettenh.util.Json;

/**
 * oc-run and oc-screen: a Lua script on a computer that's really there in the world, on its network and with its
 * limits, and what a screen shows. By reflection, like the rest of what's here. Server thread only.
 */
public final class OcComputers {

    private static final String API = "li.cil.oc.api.";
    private static final String TILES = "li.cil.oc.common.tileentity.";
    /** Enough to boot OpenOS and drive a screen. */
    private static final List<String> PARTS = Arrays.asList("cpu3", "ram6", "ram6", "graphicsCard3");

    private OcComputers() {}

    // ---- oc-run ----

    public static Object run(Map<String, Object> args) throws ReflectiveOperationException, IOException {
        OcCommands.requireOc();
        return new Run(args);
    }

    private static final class Run implements Deferred {

        private enum Stage {
            JOIN,
            START,
            RUN,
            STOP
        }

        /** Ticks to let new parts join the computer, and to wait for a creative case to have made some power. */
        private static final int SETTLE = 3;
        private static final int POWER_WAIT = 60;
        private static final int STOP_WAIT = 40;

        private final Map<String, Object> out = new LinkedHashMap<>();
        private final TileEntity tile;
        private final IInventory slots;
        private final boolean built;
        private final boolean bare;
        private final List<String> parts = new ArrayList<>();
        private final byte[] program;
        private final long deadline;
        private long startedMs;
        private Stage stage = Stage.JOIN;
        private int waited;
        private int eepromSlot = -1;
        private ItemStack ownEeprom;
        private int lentSlot = -1;
        private String output = "";
        private CommandException failure;

        Run(Map<String, Object> args) throws ReflectiveOperationException, IOException {
            WorldServer world = ServerCommands.world(args);
            int x = Coordinates.block(args, "x"), y = Coordinates.block(args, "y"), z = Coordinates.block(args, "z");
            bare = Boolean.TRUE.equals(args.get("bare"));
            program = program(source(args), bare, (String) args.get("args"));
            if (args.get("parts") != null) {
                for (String part : ((String) args.get("parts")).split(",")) parts.add(part.trim());
            }
            // Before anything is placed, so a wrong name leaves nothing behind
            for (String part : parts) item(part);
            Chunks.load(world, x, z);
            TileEntity there = world.getTileEntity(x, y, z);
            built = there == null && world.isAirBlock(x, y, z);
            if (built) {
                Object casing = info("caseCreative");
                world.setBlock(x, y, z, (net.minecraft.block.Block) call(casing, "block"), 0, 3);
                there = world.getTileEntity(x, y, z);
            }
            if (!Class.forName(TILES + "Case")
                .isInstance(there)) {
                throw new CommandException(
                    "not_a_computer",
                    "there's no computer case at " + x
                        + " "
                        + y
                        + " "
                        + z
                        + ". Give a case, or an empty spot for one to be put in");
            }
            tile = there;
            slots = (IInventory) there;
            if (running()) {
                if (!Boolean.TRUE.equals(args.get("restart"))) {
                    throw new CommandException(
                        "running",
                        "that computer is on, and this would end what it's doing. Pass --restart to do it anyway");
                }
                call(machine(), "stop");
            }
            deadline = System.currentTimeMillis() + (long) (((Number) args.get("timeout")).doubleValue() * 1000);
            out.put("built", built);
        }

        private Object machine() throws ReflectiveOperationException {
            return call(tile, "machine");
        }

        private boolean running() throws ReflectiveOperationException {
            Object machine = machine();
            return machine != null && Boolean.TRUE.equals(call(machine, "isRunning"));
        }

        @Override
        public Object poll(Phase phase) throws Exception {
            if (tile.isInvalid()) throw new CommandException("gone", "the computer was removed");
            Freeze.keepTicking(tile.getWorldObj());
            boolean late = System.currentTimeMillis() > deadline;
            switch (stage) {
                case JOIN -> {
                    // A new block joins its network on its first tick, and a stopped computer takes a few to go off
                    Object node = call(tile, "node");
                    if (node != null && call(node, "network") != null && !running()) {
                        fill();
                        next(Stage.START);
                    } else if (late) {
                        throw new CommandException(
                            "timeout",
                            "the computer never joined a network, is its chunk ticking?");
                    }
                }
                case START -> {
                    if (++waited < SETTLE) return null;
                    if (Boolean.TRUE.equals(call(machine(), "start"))) {
                        startedMs = System.currentTimeMillis();
                        next(Stage.RUN);
                        return null;
                    }
                    String error = error();
                    if ("NoEnergy".equals(error) && waited < POWER_WAIT && !late) return null;
                    fail("no_start", "the computer won't start: " + error);
                }
                case RUN -> {
                    String text = read("marionette-out");
                    if (text != null) output = text;
                    String done = read("marionette-done");
                    if (done != null && finish(done)) return null;
                    if (!running()) fail("crashed", "the computer stopped: " + error());
                    else if (late) fail("timeout", "the script was still running");
                }
                case STOP -> {
                    if (running() && ++waited < STOP_WAIT) return null;
                    putBack();
                    if (failure != null) throw failure;
                    return out;
                }
            }
            return null;
        }

        private void next(Stage to) {
            stage = to;
            waited = 0;
        }

        /** Whatever a computer needs that this one lacks, and our EEPROM in place of its own. */
        private void fill() throws ReflectiveOperationException {
            eepromSlot = slotWith("eeprom");
            if (eepromSlot >= 0) ownEeprom = slots.getStackInSlot(eepromSlot);
            List<String> wanted = new ArrayList<>(parts);
            if (built) wanted.addAll(0, PARTS);
            for (String part : wanted) {
                ItemStack stack = item(part);
                int slot = freeSlot(stack);
                if (slot < 0) throw new CommandException("no_room", "the computer has no free slot that takes " + part);
                slots.setInventorySlotContents(slot, stack);
            }
            if (!bare) {
                ItemStack floppy = item("openos");
                int slot = freeSlot(floppy);
                if (slot >= 0) slots.setInventorySlotContents(slot, floppy);
                if (!built) lentSlot = slot;
            }
            ItemStack eeprom = item("eeprom");
            NBTTagCompound data = new NBTTagCompound();
            data.setByteArray("oc:eeprom", program);
            data.setString("oc:label", "Marionette");
            NBTTagCompound tag = new NBTTagCompound();
            tag.setTag("oc:data", data);
            eeprom.setTagCompound(tag);
            if (eepromSlot < 0) eepromSlot = freeSlot(eeprom);
            if (eepromSlot < 0) throw new CommandException("no_room", "the computer has no EEPROM slot");
            slots.setInventorySlotContents(eepromSlot, eeprom);
        }

        private int slotWith(String name) throws ReflectiveOperationException {
            Method get = Class.forName(API + "Items")
                .getMethod("get", ItemStack.class);
            for (int i = 0; i < slots.getSizeInventory(); i++) {
                ItemStack stack = slots.getStackInSlot(i);
                Object info = stack == null ? null : get.invoke(null, stack);
                if (info != null && name.equals(call(info, "name"))) return i;
            }
            return -1;
        }

        /** A slot of the part's own tier before a better one, which the next part may need. */
        private int freeSlot(ItemStack stack) {
            int free = -1;
            for (int i = 0; i < slots.getSizeInventory(); i++) {
                if (slots.getStackInSlot(i) == null && slots.isItemValidForSlot(i, stack)) free = i;
            }
            return free;
        }

        private String error() throws ReflectiveOperationException {
            Object error = call(machine(), "lastError");
            return error == null ? "it gave no reason" : ((String) error).replace("gui.Error.", "");
        }

        /** A file on the computer's tmpfs, or null. The script may be writing to another one meanwhile. */
        private String read(String path) throws ReflectiveOperationException, IOException {
            Object machine = machine();
            Object address = call(machine, "tmpAddress");
            Object network = call(call(machine, "node"), "network");
            if (address == null || network == null) {
                throw new CommandException("unsupported", "tmpSize is 0 in OpenComputers' config, oc-run needs it");
            }
            Object node = call(network, "node", address);
            if (node == null) return null;
            Object files = call(call(node, "host"), "fileSystem");
            synchronized (files) {
                if (!Boolean.TRUE.equals(call(files, "exists", path))) return null;
                Object read = Class.forName(API + "fs.Mode")
                    .getField("Read")
                    .get(null);
                Object handle = call(files, "getHandle", call(files, "open", path, read));
                try {
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    byte[] buffer = new byte[4096];
                    int count;
                    while ((count = (Integer) call(handle, "read", (Object) buffer)) > 0) bytes.write(buffer, 0, count);
                    return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
                } finally {
                    call(handle, "close");
                }
            }
        }

        /** False when not all of it has been written yet. */
        private boolean finish(String done) throws ReflectiveOperationException {
            Map<?, ?> reply;
            try {
                reply = (Map<?, ?>) Json.parse(done);
            } catch (RuntimeException e) {
                return false;
            }
            if (Boolean.TRUE.equals(reply.get("ok"))) {
                describe(out);
                out.put("result", reply.get("result"));
                call(machine(), "stop");
                next(Stage.STOP);
            } else {
                fail("script_error", String.valueOf(reply.get("error")));
            }
            return true;
        }

        private void describe(Map<String, Object> into) throws ReflectiveOperationException {
            into.put("seconds", (System.currentTimeMillis() - startedMs) / 1000.0);
            Map<?, ?> components = (Map<?, ?>) call(machine(), "components");
            into.put("components", new ArrayList<>(new TreeSet<>(components.values())));
            into.put("output", output.isEmpty() ? new ArrayList<>() : Arrays.asList(output.split("\n")));
            // Read now, since a screen goes blank with its computer
            List<Object> screens = new ArrayList<>();
            Object network = call(call(machine(), "node"), "network");
            for (Map.Entry<?, ?> component : components.entrySet()) {
                if (!"screen".equals(component.getValue()) || network == null) continue;
                Object node = call(network, "node", component.getKey());
                if (node != null) screens.add(shown(call(node, "host")));
            }
            if (!screens.isEmpty()) into.put("screens", screens);
        }

        private void fail(String code, String message) throws ReflectiveOperationException {
            Map<String, Object> detail = new LinkedHashMap<>(out);
            if (stage == Stage.RUN) describe(detail);
            failure = new CommandException(code, message, detail);
            call(machine(), "stop");
            next(Stage.STOP);
        }

        /** Its own EEPROM, or in a computer we built the ordinary one, so it can be switched on by hand. */
        private void putBack() throws ReflectiveOperationException {
            if (eepromSlot < 0) return;
            slots.setInventorySlotContents(eepromSlot, built ? item("luaBios") : ownEeprom);
            eepromSlot = -1;
            if (lentSlot >= 0) slots.setInventorySlotContents(lentSlot, null);
            lentSlot = -1;
        }

        @Override
        public void cancel() {
            try {
                if (tile.isInvalid()) return;
                call(machine(), "stop");
                putBack();
            } catch (ReflectiveOperationException | RuntimeException e) {
                // Whoever asked has gone, so there's nobody to tell
            }
        }
    }

    private static String source(Map<String, Object> args) throws IOException {
        if (args.get("code") != null) return (String) args.get("code");
        return new String(Files.readAllBytes(new File((String) args.get("file")).toPath()), StandardCharsets.UTF_8);
    }

    private static byte[] program(String source, boolean bare, String json) throws IOException {
        StringBuilder text = new StringBuilder("local source, bare, arguments = ");
        text.append(literal(source))
            .append(", ")
            .append(bare)
            .append(", ")
            .append(arguments(json))
            .append('\n');
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.write(
            text.toString()
                .getBytes(StandardCharsets.US_ASCII));
        try (InputStream in = OcComputers.class.getResourceAsStream("/assets/marionettenh/lua/oc-run.lua")) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = in.read(buffer)) > 0) bytes.write(buffer, 0, count);
        }
        return bytes.toByteArray();
    }

    static String arguments(String json) {
        Object parsed;
        try {
            parsed = json == null ? new ArrayList<>() : Json.parse(json);
        } catch (RuntimeException e) {
            throw new CommandException("bad_args", "args isn't JSON: " + e.getMessage());
        }
        if (!(parsed instanceof List<?>list)) {
            throw new CommandException("bad_args", "args is a JSON list, such as '[1, \"iron\"]'");
        }
        StringBuilder out = new StringBuilder("{n=").append(list.size());
        for (Object value : list) out.append(", ")
            .append(lua(value));
        return out.append('}')
            .toString();
    }

    private static String lua(Object value) {
        if (value == null) return "nil";
        if (value instanceof String text) return literal(text);
        if (value instanceof List<?>list) {
            StringBuilder out = new StringBuilder("{");
            for (Object element : list) out.append(lua(element))
                .append(", ");
            return out.append('}')
                .toString();
        }
        if (value instanceof Map<?, ?>map) {
            StringBuilder out = new StringBuilder("{");
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                out.append('[')
                    .append(literal(String.valueOf(entry.getKey())))
                    .append("] = ")
                    .append(lua(entry.getValue()))
                    .append(", ");
            }
            return out.append('}')
                .toString();
        }
        return String.valueOf(value);
    }

    /** A Lua string in plain ASCII whatever is in it. Three digits always, or a digit after it would join in. */
    static String literal(String text) {
        StringBuilder out = new StringBuilder("\"");
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
            if (b >= ' ' && b < 127 && b != '"' && b != '\\') out.append((char) b);
            else out.append(String.format("\\%03d", b & 0xff));
        }
        return out.append('"')
            .toString();
    }

    // ---- oc-screen ----

    /** The screen has settled once its text has been the same for this many ticks. */
    private static final int STILL = 10;
    private static final int MOST_WAIT = 200;

    public static Object screen(Map<String, Object> args) throws ReflectiveOperationException {
        OcCommands.requireOc();
        TileEntity tile = Chunks.tile(args);
        if (!Class.forName(TILES + "Screen")
            .isInstance(tile)) throw new CommandException("not_a_screen", "there's no OpenComputers screen there");
        // The one block of a bigger screen that has the text
        Object buffer = call(call(tile, "origin"), "buffer");
        String type = args.get("type") == null ? "" : (String) args.get("type");
        String paste = (String) args.get("paste");
        String touch = (String) args.get("touch");
        if (type.isEmpty() && paste == null && touch == null) return shown(buffer);
        Object node = call(buffer, "node");
        Object keyboard = type.isEmpty() && paste == null ? null : keyboard(buffer, node);
        if (touch != null) touch(node, touch);
        if (paste != null) {
            // The keyboard sends a line at a time as well
            for (String line : paste.split("(?<=\n)")) signal(keyboard, "clipboard", line, "Marionette");
        }
        return new Deferred() {

            private int typed;
            private int still;
            private int waited;
            private Map<String, Object> last;

            @Override
            public Object poll(Phase phase) throws Exception {
                Freeze.keepTicking(tile.getWorldObj());
                // A program takes about one key a tick, and what doesn't fit in the computer's queue is lost
                if (typed < type.length()) {
                    press(keyboard, type.charAt(typed++));
                    return null;
                }
                Map<String, Object> now = shown(buffer);
                still = now.equals(last) ? still + 1 : 0;
                last = now;
                return still >= STILL || ++waited >= MOST_WAIT ? now : null;
            }
        };
    }

    private static Object keyboard(Object buffer, Object node) throws ReflectiveOperationException {
        Object[] found = (Object[]) call(buffer, "getKeyboards", OcCommands.context(new ArrayList<>()), null);
        // A list of addresses, inside the list a callback returns
        String[] addresses = found != null && found.length > 0 && found[0] instanceof String[]list ? list
            : new String[0];
        Object network = call(node, "network");
        Object keyboard = addresses.length == 0 || network == null ? null : call(network, "node", addresses[0]);
        if (keyboard == null) throw new CommandException("no_keyboard", "that screen has no keyboard next to it");
        return keyboard;
    }

    /** As the keyboard sends it, without a player who has to stand near it. */
    private static void press(Object keyboard, char typed) throws ReflectiveOperationException {
        char character = typed == '\n' ? '\r' : typed;
        for (String event : new String[] { "key_down", "key_up" }) {
            signal(keyboard, event, character, keyCode(character), "Marionette");
        }
    }

    private static void touch(Object screen, String where) throws ReflectiveOperationException {
        String[] parts = where.trim()
            .split("[,\\s]+");
        try {
            signal(
                screen,
                "touch",
                Integer.valueOf(parts[0]),
                Integer.valueOf(parts[1]),
                parts.length > 2 ? Integer.valueOf(parts[2]) : Integer.valueOf(0),
                "Marionette");
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
            throw new CommandException("bad_args", "touch is a column and a row, from 1, such as \"12,5\"");
        }
    }

    private static void signal(Object node, String name, Object... values) throws ReflectiveOperationException {
        Object[] data = new Object[values.length + 1];
        data[0] = name;
        System.arraycopy(values, 0, data, 1, values.length);
        call(node, "sendToReachable", "computer.signal", data);
    }

    private static final String[] KEYS = { "1234567890-=", "!@#$%^&*()_+", "qwertyuiop[]", "QWERTYUIOP{}",
        "asdfghjkl;'`", "ASDFGHJKL:\"~", "\\zxcvbnm,./", "|ZXCVBNM<>?" };
    private static final int[] FIRST_CODES = { 2, 16, 30, 43 };

    /** LWJGL's number for the key, which a server can't look up. 0 for one no keyboard here has. */
    static int keyCode(char character) {
        switch (character) {
            case '\r' -> {
                return 28;
            }
            case '\t' -> {
                return 15;
            }
            case '\b' -> {
                return 14;
            }
            case ' ' -> {
                return 57;
            }
            default -> {
                for (int row = 0; row < KEYS.length; row++) {
                    int at = KEYS[row].indexOf(character);
                    if (at >= 0) return FIRST_CODES[row / 2] + at;
                }
                return 0;
            }
        }
    }

    private static Map<String, Object> shown(Object buffer) throws ReflectiveOperationException {
        int width = (Integer) call(buffer, "getViewportWidth"), height = (Integer) call(buffer, "getViewportHeight");
        Method get = Reflect.methodTaking(buffer, "getCodePoint", 0, 0);
        List<String> lines = new ArrayList<>();
        int last = 0;
        for (int y = 0; y < height; y++) {
            StringBuilder line = new StringBuilder();
            for (int x = 0; x < width; x++) {
                int point = (Integer) get.invoke(buffer, x, y);
                line.appendCodePoint(point == 0 ? ' ' : point);
            }
            int end = line.length();
            while (end > 0 && line.charAt(end - 1) == ' ') end--;
            lines.add(line.substring(0, end));
            if (end > 0) last = lines.size();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("width", (long) width);
        out.put("height", (long) height);
        out.put("on", call(buffer, "getPowerState"));
        out.put("lines", new ArrayList<>(lines.subList(0, last)));
        return out;
    }

    // ---- shared ----

    private static Object info(String name) throws ReflectiveOperationException {
        Object info = Class.forName(API + "Items")
            .getMethod("get", String.class)
            .invoke(null, name);
        if (info == null) {
            throw new CommandException(
                "unknown_item",
                "OpenComputers has no part called " + name
                    + ". They are its own names, such as internetCard or redstoneCard1");
        }
        return info;
    }

    private static ItemStack item(String name) throws ReflectiveOperationException {
        return (ItemStack) call(info(name), "createItemStack", 1);
    }

    private static Object call(Object target, String name, Object... arguments) throws ReflectiveOperationException {
        Method method = Reflect.methodTaking(target, name, arguments);
        if (method == null) {
            throw new CommandException("unsupported", "this OpenComputers has no " + name + " on " + target.getClass());
        }
        try {
            return method.invoke(target, arguments);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException cause) throw cause;
            throw e;
        }
    }
}
