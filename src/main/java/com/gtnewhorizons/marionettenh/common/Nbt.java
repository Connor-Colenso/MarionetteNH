package com.gtnewhorizons.marionettenh.common;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagIntArray;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;

/** NBT as plain JSON values, with compound keys sorted so two reads can be compared. */
final class Nbt {

    private static final int MAX_LIST = 300;

    private Nbt() {}

    static Object json(NBTBase tag) {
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
        return primitive(tag.toString());
    }

    /** Vanilla writes 1b, 2s, 3L, 1.5f, 2.5d. Anything else, such as a byte array, stays as its text. */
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
