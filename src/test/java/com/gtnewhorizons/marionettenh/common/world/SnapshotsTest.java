package com.gtnewhorizons.marionettenh.common.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

class SnapshotsTest {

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
}
