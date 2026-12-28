package com.gtnewhorizons.marionettenh.common;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.List;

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
}
