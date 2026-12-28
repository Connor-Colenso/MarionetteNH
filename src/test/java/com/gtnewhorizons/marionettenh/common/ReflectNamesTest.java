package com.gtnewhorizons.marionettenh.common;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.Test;

class ReflectNamesTest {

    @Test
    void everyReflectedFieldExistsUnderItsMcpName() {
        for (Object[] row : ReflectNames.ALL) {
            assertNotNull(Reflect.field((Class<?>) row[0], (String) row[1]), (String) row[1]);
        }
    }
}
