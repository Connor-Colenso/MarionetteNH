package com.gtnewhorizons.marionettenh.client.input;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.lwjgl.input.Keyboard;

class KeyNamesTest {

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
}
