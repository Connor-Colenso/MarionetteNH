package com.gtnewhorizons.marionettenh.common.data;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import net.minecraft.nbt.JsonToNBT;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTException;
import net.minecraft.nbt.NBTTagByteArray;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagIntArray;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;

/** NBT as plain JSON values, with compound keys sorted so two reads can be compared. */
public final class Nbt {

    private static final int MAX_LIST = 300;

    private Nbt() {}

    /**
     * Vanilla's own text form, plus [B;1,2,3] for a byte array, which vanilla can't write or read in 1.7.10. Each one
     * goes through the parser as a string nothing else would hold, then gets swapped for the real thing.
     */
    public static NBTBase parse(String text) throws NBTException {
        List<byte[]> arrays = new ArrayList<>();
        NBTBase tag = JsonToNBT.func_150315_a(takeByteArrays(text, arrays));
        return arrays.isEmpty() ? tag : putByteArrays(tag, arrays);
    }

    private static final String BYTES = "marionette-bytes-";

    static String takeByteArrays(String text, List<byte[]> arrays) throws NBTException {
        StringBuilder out = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"' && (i == 0 || text.charAt(i - 1) != '\\')) quoted = !quoted;
            if (quoted || !text.startsWith("[B;", i)) {
                out.append(c);
                continue;
            }
            int end = text.indexOf(']', i);
            if (end < 0) throw new NBTException("[B; without its closing ]");
            String inside = text.substring(i + 3, end)
                .trim();
            String[] numbers = inside.isEmpty() ? new String[0] : inside.split(",");
            byte[] bytes = new byte[numbers.length];
            for (int n = 0; n < numbers.length; n++) {
                String number = numbers[n].trim();
                if (number.endsWith("b") || number.endsWith("B")) number = number.substring(0, number.length() - 1);
                try {
                    int value = Integer.parseInt(number);
                    if (value < -128 || value > 255) throw new NumberFormatException();
                    bytes[n] = (byte) value;
                } catch (NumberFormatException e) {
                    throw new NBTException("not a byte in [B;...]: " + numbers[n].trim());
                }
            }
            out.append('"')
                .append(BYTES)
                .append(arrays.size())
                .append('"');
            arrays.add(bytes);
            i = end;
        }
        return out.toString();
    }

    private static NBTBase putByteArrays(NBTBase tag, List<byte[]> arrays) {
        if (tag instanceof NBTTagString string) {
            String value = string.func_150285_a_();
            return value.startsWith(BYTES)
                ? new NBTTagByteArray(arrays.get(Integer.parseInt(value.substring(BYTES.length()))))
                : tag;
        }
        if (tag instanceof NBTTagCompound compound) {
            for (Object key : new ArrayList<Object>(compound.func_150296_c())) {
                compound.setTag((String) key, putByteArrays(compound.getTag((String) key), arrays));
            }
        } else if (tag instanceof NBTTagList list) {
            NBTTagList out = new NBTTagList();
            while (list.tagCount() > 0) out.appendTag(putByteArrays(list.removeTag(0), arrays));
            return out;
        }
        return tag;
    }

    public static Object json(NBTBase tag) {
        if (tag instanceof NBTTagCompound) {
            NBTTagCompound compound = (NBTTagCompound) tag;
            Map<String, Object> out = new TreeMap<>();
            for (Object key : compound.func_150296_c()) {
                out.put((String) key, json(compound.getTag((String) key)));
            }
            return out;
        }
        if (tag instanceof NBTTagList) {
            NBTTagList copy = (NBTTagList) tag.copy();
            List<Object> out = new ArrayList<>();
            int total = copy.tagCount();
            while (copy.tagCount() > 0 && out.size() < MAX_LIST) {
                out.add(json(copy.removeTag(0)));
            }
            if (total > MAX_LIST) out.add("... " + (total - MAX_LIST) + " more");
            return out;
        }
        if (tag instanceof NBTTagString) {
            String text = tag.toString();
            return text.length() >= 2 && text.startsWith("\"") ? text.substring(1, text.length() - 1) : text;
        }
        if (tag instanceof NBTTagIntArray) {
            List<Object> out = new ArrayList<>();
            int[] values = ((NBTTagIntArray) tag).func_150302_c();
            for (int i = 0; i < values.length && i < MAX_LIST; i++) out.add((long) values[i]);
            if (values.length > MAX_LIST) out.add("... " + (values.length - MAX_LIST) + " more");
            return out;
        }
        if (tag instanceof NBTTagByteArray array) {
            // As --nbt takes it back, rather than vanilla's "[5 bytes]"
            byte[] values = array.func_150292_c();
            StringBuilder out = new StringBuilder("[B;");
            for (int i = 0; i < values.length && i < MAX_LIST; i++) {
                if (i > 0) out.append(',');
                out.append(values[i]);
            }
            if (values.length > MAX_LIST) out.append(", ... ")
                .append(values.length - MAX_LIST)
                .append(" more");
            return out.append(']')
                .toString();
        }
        return primitive(tag.toString());
    }

    /** Vanilla writes 1b, 2s, 3L, 1.5f, 2.5d. Anything else stays as its text. */
    private static Object primitive(String text) {
        if (text.isEmpty()) return text;
        String body = text;
        char last = text.charAt(text.length() - 1);
        boolean floating = last == 'f' || last == 'd';
        if (last == 'b' || last == 's' || last == 'L' || floating) body = text.substring(0, text.length() - 1);
        try {
            if (floating) return Double.parseDouble(body);
            return Long.parseLong(body);
        } catch (NumberFormatException e) {
            return text;
        }
    }
}
