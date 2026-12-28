package com.gtnewhorizons.marionettenh.common;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import net.minecraft.nbt.NBTException;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagIntArray;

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
}
