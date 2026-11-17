package com.gtnewhorizons.marionettenh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.command.CommandTable;
import com.gtnewhorizons.marionettenh.common.Multiparts;
import com.gtnewhorizons.marionettenh.common.Snapshots;
import com.gtnewhorizons.marionettenh.common.Watch;

class TestToolsTest {

    @Test
    void aFloorGateReadsItsFrontAndInputsLikeProjectRed() {
        // A real AND gate from a reactor control room: orientation 1, so on the floor turned once. In game it took
        // gray from the south and !yellow from the west and drove east, with gateState 0b0000_0110.
        // ProjectRed's AND logic with all three inputs: inputMask 0b1110, outputMask 0b0001.
        Map<String, Object> gate = Multiparts.gate(0, 1, 0b0000_0110, 0b1110, 0b0001);
        assertEquals("down", gate.get("on"));
        assertEquals("east", gate.get("front"));
        assertEquals(Arrays.asList("south", "west", "north"), gate.get("inputs"));
        assertEquals(Arrays.asList("east"), gate.get("outputs"));
        assertEquals(Arrays.asList("south", "west"), gate.get("inputsOn"));
        assertEquals(Arrays.asList(), gate.get("outputsOn"));
        // A NOT gate facing south (orientation 2) with its input off drives its three outputs. Its outputs feed back
        // into the state's input bits, which must not show up as inputs (NOT: inputMask 0b0100, outputMask 0b1011).
        Map<String, Object> not = Multiparts.gate(0, 2, 0b1011_1011, 0b0100, 0b1011);
        assertEquals("south", not.get("front"));
        assertEquals(Arrays.asList("north"), not.get("inputs"));
        assertEquals(Arrays.asList(), not.get("inputsOn"));
        assertEquals(Arrays.asList("south", "west", "east"), not.get("outputsOn"));
    }

    @Test
    void wireConnectionBitsBecomeCompassDirections() {
        // Straight connections of a floor wire running north to south.
        assertEquals(Arrays.asList("south", "north"), Multiparts.directions(0, 0b0101));
        assertEquals(Arrays.asList("west", "east"), Multiparts.directions(0, 0b1010));
        // Every side has four different neighbours, none of them itself or its opposite.
        for (int side = 0; side < 6; side++) {
            Set<Integer> seen = new HashSet<>();
            for (int r = 0; r < 4; r++) {
                int s = Multiparts.rotateSide(side, r);
                assertTrue(s != side && s != (side ^ 1), "side " + side + " rotation " + r);
                seen.add(s);
            }
            assertEquals(4, seen.size());
        }
    }

    @Test
    void snapshotIndexCoversTheBoxOnce() {
        int sx = 3, sy = 4, sz = 5;
        Set<Integer> seen = new HashSet<>();
        for (int y = 0; y < sy; y++) for (int z = 0; z < sz; z++) for (int x = 0; x < sx; x++) {
            int i = Snapshots.index(x, y, z, sx, sz);
            assertTrue(i >= 0 && i < sx * sy * sz);
            seen.add(i);
        }
        assertEquals(sx * sy * sz, seen.size());
    }

    @Test
    void watchLinesStayOnOneLine() {
        assertEquals("120 heat 540", Watch.line(120, "heat", "540"));
        assertFalse(
            Watch.line(5, "w1", "a\nb\rc")
                .contains("\n"));
    }

    @Test
    void theNewCommandsWorkOnADedicatedServer() {
        for (String name : new String[] { "redstone", "inv", "inv-set", "watch", "snapshot", "restore" }) {
            assertTrue(CommandTable.get(name).onDedicated, name);
        }
    }
}
