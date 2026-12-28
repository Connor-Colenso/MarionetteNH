package com.gtnewhorizons.marionettenh.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.util.Json;

class ServerForwardTest {

    @Test
    @SuppressWarnings("unchecked")
    void itComesOutOfTheFailureItCameIn() {
        Map<String, Object> reply = (Map<String, Object>) Json.parse(
            "{\"ok\":false,\"error\":{\"code\":\"no_server\",\"message\":\"m\","
                + "\"forServer\":{\"port\":25583,\"args\":{\"x\":1,\"player\":\"Developer\"}}}}");
        ServerForward forward = ServerForward.take(reply);
        assertEquals(25583, forward.port);
        assertEquals("Developer", forward.args.get("player"));
        assertEquals("{\"code\":\"no_server\",\"message\":\"m\"}", Json.write(reply.get("error")));
        assertNull(ServerForward.take(reply));
    }
}
