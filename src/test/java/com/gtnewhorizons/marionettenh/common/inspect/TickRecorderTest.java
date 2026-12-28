package com.gtnewhorizons.marionettenh.common.inspect;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

class TickRecorderTest {

    @Test
    void aValueWithACommaStaysInItsColumn() {
        assertEquals(
            "1,\"{\"\"id\"\":1,\"\"n\"\":2}\",,x",
            TickRecorder.row(Arrays.asList("1", "{\"id\":1,\"n\":2}", null, "x")));
        assertEquals(",2", TickRecorder.row(Arrays.asList("", "2")));
    }
}
