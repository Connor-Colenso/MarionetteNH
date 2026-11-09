package com.gtnewhorizons.marionettenh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.marionettenh.command.Json;

class JsonTest {

    @Test
    void roundTrips() {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("text", "quote \" slash \\ newline \n tab \t");
        value.put("count", 42L);
        value.put("ratio", 1.5d);
        value.put("yes", Boolean.TRUE);
        value.put("nothing", null);
        value.put("list", Arrays.asList(1L, "two", null));
        assertEquals(value, Json.parse(Json.write(value)));
    }

    @Test
    void outputIsAsciiEvenForSectionSignsAndCjk() {
        String written = Json.write("\u00a7cHot \u6e29\u5ea6");
        assertTrue(
            written.chars()
                .allMatch(c -> c < 128),
            written);
        assertEquals("\u00a7cHot \u6e29\u5ea6", Json.parse(written));
    }

    @Test
    void parsesNestedStructures() {
        Object parsed = Json.parse(" { \"a\" : [ { \"b\" : -1.5e2 } , [ ] , { } ] } ");
        List<?> a = (List<?>) ((Map<?, ?>) parsed).get("a");
        assertEquals(-150.0d, ((Map<?, ?>) a.get(0)).get("b"));
    }

    @Test
    void rejectsGarbage() {
        assertThrows(Json.ParseException.class, () -> Json.parse("GET / HTTP/1.1"));
        assertThrows(Json.ParseException.class, () -> Json.parse("{\"a\":1} extra"));
        assertThrows(Json.ParseException.class, () -> Json.parse("{\"a\""));
        assertThrows(Json.ParseException.class, () -> Json.parse("\"\\u12\""));
    }

    @Test
    void deepNestingFailsCleanly() {
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 10000; i++) deep.append('[');
        assertThrows(Json.ParseException.class, () -> Json.parse(deep.toString()));
    }
}
