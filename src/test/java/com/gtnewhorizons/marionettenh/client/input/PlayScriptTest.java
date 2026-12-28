package com.gtnewhorizons.marionettenh.client.input;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.client.input.PlayScript.Step;
import com.gtnewhorizons.marionettenh.client.input.PlayScript.Verb;

class PlayScriptTest {

    private static Step one(String text) {
        List<Step> steps = PlayScript.parse(text);
        assertEquals(1, steps.size());
        return steps.get(0);
    }

    private static void bad(String text, String why) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> PlayScript.parse(text));
        assertTrue(
            e.getMessage()
                .contains(why),
            e.getMessage());
    }

    @Test
    void aKeyNameAloneTapsIt() {
        Step step = one("Jump");
        assertEquals(Verb.TAP, step.verb);
        assertEquals(1, step.count);
        assertEquals(Arrays.asList("jump"), step.keys);
        step = one("forward sprint 40");
        assertEquals(40, step.count);
        assertEquals(Arrays.asList("forward", "sprint"), step.keys);
    }

    @Test
    void aNumberAloneIsItsKey() {
        assertEquals(Arrays.asList("3"), one("tap 3").keys);
        assertEquals(Arrays.asList("3"), one("3 5").keys);
        assertEquals(5, one("3 5").count);
    }

    @Test
    void splitsOnCommasAndLines() {
        assertEquals(
            4,
            PlayScript.parse("hold forward, wait 5\n# a comment\njump,,\r\nrelease")
                .size());
        bad(" , \n", "no steps");
    }

    @Test
    void turns() {
        assertArrayEquals(new double[] { -90, 12.5 }, one("look -90 12.5").numbers);
        assertEquals(1, one("look 0 0").count);
        assertEquals(10, one("look-at 1 64 -3 10").count);
        bad("look 90", "needs yaw and pitch");
        bad("look-at 1 2", "needs x, y and z");
        bad("turn 1 nan", "not a number");
    }

    @Test
    void untilTakesAConditionAndALimit() {
        assertEquals(PlayScript.UNTIL_TICKS, one("until ground").count);
        Step step = one("until x >= 10.5 within 400");
        assertEquals(400, step.count);
        assertTrue(step.until.compare(10.5));
        assertEquals(20, one("until ground within 20").count);
        assertEquals("GuiChest", one("until screen GuiChest").until.text);
        assertTrue(one("until x>=10.5").until.compare(10.5));
        bad("until x > ", "needs");
        bad("until rain", "can't wait for rain");
        bad("until ground 20", "within");
        bad("until screen", "which screen");
    }

    @Test
    void repeatsNest() {
        Step outer = one("repeat 3, jump, repeat until gone, attack, end, wait 2, end");
        assertEquals(3, outer.count);
        assertNull(outer.until);
        assertEquals(3, outer.body.size());
        assertEquals("gone", outer.body.get(1).until.what);
        bad("repeat 3, jump", "no end");
        bad("jump, end", "no repeat");
        bad("repeat 3, end", "nothing between");
        bad("repeat 0, jump, end", "whole number");
        bad("repeat until gone within 5, jump, end", "no within");
    }

    @Test
    void otherSteps() {
        assertNull(one("track off").name);
        assertEquals("EntityZombie", one("track EntityZombie").name);
        assertEquals(Arrays.asList("sprint"), one("go 10 -5 sprint").keys);
        assertTrue(one("release").keys.isEmpty());
        bad("slot 9", "0 to 8");
        bad("slot 2.7", "0 to 8");
        bad("turn 1e10 0", "3600");
        bad("turn 0 1e39", "3600");
        bad("wait 1.5", "whole number");
        bad("wait -1", "whole number");
        bad("go 1 2 fast", "sprint or sneak");
        bad("hold", "which keys");
    }
}
