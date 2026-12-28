package com.gtnewhorizons.marionettenh.common.data;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import net.minecraft.nbt.NBTException;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagIntArray;
import net.minecraft.nbt.NBTTagList;

import org.junit.jupiter.api.Test;

class NbtTest {

    @Test
    void aLongIntArraySaysHowMuchWasLeftOut() {
        List<?> cut = (List<?>) Nbt.json(new NBTTagIntArray(new int[305]));
        assertEquals(301, cut.size());
        assertEquals("... 5 more", cut.get(300));
        assertEquals(Arrays.asList(1L, 2L), Nbt.json(new NBTTagIntArray(new int[] { 1, 2 })));
    }

    @Test
    void byteArraysGoInAndComeOutAsTheSameText() throws Exception {
        NBTTagCompound tag = (NBTTagCompound) Nbt
            .parse("{a:[B;1, -2b,255],n:{b:[B;]},l:[[B;7],[B;8]],s:\"[B;1]\",i:[1,2],k:5}");
        assertArrayEquals(new byte[] { 1, -2, -1 }, tag.getByteArray("a"));
        assertArrayEquals(
            new byte[0],
            tag.getCompoundTag("n")
                .getByteArray("b"));
        assertEquals("[B;1]", tag.getString("s"), "a quoted one is only text");
        assertArrayEquals(new int[] { 1, 2 }, tag.getIntArray("i"));
        assertEquals(5, tag.getInteger("k"));
        Map<?, ?> json = (Map<?, ?>) Nbt.json(tag);
        assertEquals("[B;1,-2,-1]", json.get("a"));
        assertEquals(Arrays.asList("[B;7]", "[B;8]"), json.get("l"));
        assertThrows(NBTException.class, () -> Nbt.parse("{a:[B;1,300]}"));
        assertThrows(NBTException.class, () -> Nbt.parse("{a:[B;1"));
    }

    @Test
    void canonicalNbtIgnoresInsertionOrder() {
        NBTTagCompound a = new NBTTagCompound();
        a.setInteger("zeta", 1);
        a.setString("alpha", "x");
        NBTTagCompound b = new NBTTagCompound();
        b.setString("alpha", "x");
        b.setInteger("zeta", 1);
        NBTTagList list = new NBTTagList();
        list.appendTag(a);
        NBTTagCompound outer = new NBTTagCompound();
        outer.setTag("list", list);
        NBTTagList listB = new NBTTagList();
        listB.appendTag(b);
        NBTTagCompound outerB = new NBTTagCompound();
        outerB.setTag("list", listB);
        assertEquals(Dumps.canonicalNbt(outer), Dumps.canonicalNbt(outerB));
        assertTrue(
            Dumps.canonicalNbt(a)
                .indexOf("alpha")
                < Dumps.canonicalNbt(a)
                    .indexOf("zeta"));
        assertEquals(1, list.tagCount(), "the original list must not be consumed");
    }
}
