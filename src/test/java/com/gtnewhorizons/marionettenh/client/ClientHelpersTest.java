package com.gtnewhorizons.marionettenh.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import org.junit.jupiter.api.Test;
import org.lwjgl.input.Keyboard;

import com.gtnewhorizons.marionettenh.common.Dumps;

class ClientHelpersTest {

    /** The maths GuiScreen.handleMouseInput does, so the test checks against the game's own rounding. */
    private static int guiXFromRaw(int raw, int guiWidth, int displayWidth) {
        return raw * guiWidth / displayWidth;
    }

    private static int guiYFromRaw(int raw, int guiHeight, int displayHeight) {
        return guiHeight - raw * guiHeight / displayHeight - 1;
    }

    @Test
    void rawCoordinatesLandBackOnTheSameGuiPoint() {
        int[][] displays = { { 854, 480 }, { 1920, 1080 }, { 1001, 677 }, { 2560, 1440 }, { 3840, 2160 } };
        for (int[] display : displays) {
            for (int scale = 1; scale <= 4; scale++) {
                int guiWidth = (int) Math.ceil(display[0] / (double) scale);
                int guiHeight = (int) Math.ceil(display[1] / (double) scale);
                for (int x = 0; x < guiWidth; x++) {
                    int raw = Coords.rawX(x, guiWidth, display[0]);
                    assertEquals(x, guiXFromRaw(raw, guiWidth, display[0]));
                    assertTrue(raw >= 0 && raw < display[0]);
                }
                for (int y = 0; y < guiHeight; y++) {
                    int raw = Coords.rawY(y, guiHeight, display[1]);
                    assertEquals(y, guiYFromRaw(raw, guiHeight, display[1]));
                    assertTrue(raw >= 0 && raw < display[1]);
                }
            }
        }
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

    @Test
    void keyNamesTakeTheLwjglConstantNames() {
        assertEquals(Keyboard.KEY_LSHIFT, KeyNames.code("LSHIFT"));
        assertEquals(Keyboard.KEY_LCONTROL, KeyNames.code("LCONTROL"));
        assertEquals(Keyboard.KEY_F3, KeyNames.code("F3"));
        assertEquals(Keyboard.KEY_RETURN, KeyNames.code("RETURN"));
        assertEquals(Keyboard.KEY_A, KeyNames.code("A"));
        assertEquals(Keyboard.KEY_1, KeyNames.code("1"));
        assertEquals(Keyboard.KEY_NONE, KeyNames.code("NONE"));
        assertEquals(Keyboard.KEY_NONE, KeyNames.code("NOT A KEY"));
    }

    @Test
    void everyReflectedFieldExistsUnderItsMcpName() {
        for (Object[] row : ReflectNames.ALL) {
            assertNotNull(Reflect.field((Class<?>) row[0], (String) row[1]), (String) row[1]);
        }
    }
}
