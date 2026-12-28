package com.gtnewhorizons.marionettenh.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class AttachTest {

    @Test
    void theDebuggersPortIsTheLastPart() {
        assertEquals(50560, Attach.port("dt_socket:50560"));
        assertEquals(5005, Attach.port("dt_socket:127.0.0.1:5005 "));
        assertEquals(null, Attach.port("null"));
        assertEquals(null, Attach.port(null));
    }
}
