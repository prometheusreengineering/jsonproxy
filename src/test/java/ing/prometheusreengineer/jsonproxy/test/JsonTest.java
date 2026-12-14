package ing.prometheusreengineer.jsonproxy.test;

import ing.prometheusreengineer.jsonproxy.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Json's parser, writer and path helpers, on documents shaped like the ones an upstream sends. */
class JsonTest {
    @Test
    void parsesEveryTypeIntoPlainJavaValues() {
        Map<String, Object> doc = Json.object(Json.parse(
                " { \"s\": \"text\", \"i\": -42, \"big\": 12345678901234567890, \"d\": 1.5e3, \"e\": 2E-1,"
                        + " \"t\": true, \"f\": false, \"n\": null, \"a\": [1, [], {}], \"o\": {\"k\": \"v\"} } "));
        assertEquals("text", doc.get("s"));
        assertEquals(-42L, doc.get("i"));
        // Too big for a long: a double rather than a failure.
        assertEquals(1.2345678901234567e19, doc.get("big"));
        assertEquals(1500.0, doc.get("d"));
        assertEquals(0.2, doc.get("e"));
        assertEquals(Boolean.TRUE, doc.get("t"));
        assertEquals(Boolean.FALSE, doc.get("f"));
        assertTrue(doc.containsKey("n"));
        assertNull(doc.get("n"));
        assertEquals(Arrays.asList(1L, new ArrayList<>(), new LinkedHashMap<>()), doc.get("a"));
        assertEquals(Collections.singletonMap("k", "v"), doc.get("o"));
        // Objects keep the upstream's key order.
        assertEquals(Arrays.asList("s", "i", "big", "d", "e", "t", "f", "n", "a", "o"), new ArrayList<>(doc.keySet()));
    }

    @Test
    void parsesEscapes() {
        assertEquals("\" \\ / \b \f \n \r \t é", Json.parse("\"\\\" \\\\ \\/ \\b \\f \\n \\r \\t \\u00e9\""));
        assertEquals("ü", Json.parse("\"ü\"".getBytes(StandardCharsets.UTF_8)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "{", "{\"a\" 1}", "{\"a\": 1,}", "{\"a\": 1 \"b\": 2}", "[1 2]", "[1,",
            "\"open", "\"\\x\"", "tru", "nul", "fals", "@", "1 2", "{} x", "-", "1.2.3", "\"\\u12\"", "\"\\u12", "\"\\uzzzz\""})
    void refusesWhatIsNotJson(String text) {
        assertThrows(IllegalArgumentException.class, () -> Json.parse(text));
        assertNull(Json.tryParse(text.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void tryParseTakesEmptyBodiesAsNoJson() {
        assertNull(Json.tryParse(new byte[0]));
        assertEquals(1L, Json.tryParse("1".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void writesCompactAndPretty() {
        Map<String, Object> doc = Json.map(
                "s", "a\"b\\c\n\r\t\b\f\u0001",
                "n", null,
                "num", 3L,
                "dbl", 0.5,
                "ok", true,
                "empty", new LinkedHashMap<>(),
                "none", new ArrayList<>(),
                "list", Arrays.asList(1L, Json.map("k", "v")),
                "other", new StringBuilder("as text"));
        String compact = Json.write(doc);
        assertEquals("{\"s\":\"a\\\"b\\\\c\\n\\r\\t\\b\\f\\u0001\",\"n\":null,\"num\":3,\"dbl\":0.5,\"ok\":true,"
                + "\"empty\":{},\"none\":[],\"list\":[1,{\"k\":\"v\"}],\"other\":\"as text\"}", compact);
        assertEquals("[\n  1,\n  {\n    \"k\": \"v\"\n  }\n]", Json.pretty(doc.get("list")));
        // Either form reads back as the same document (but for "other", which was written as a string).
        doc.put("other", "as text");
        assertEquals(doc, Json.parse(compact));
        assertEquals(doc, Json.parse(Json.pretty(doc)));
        assertEquals(compact, new String(Json.bytes(doc), StandardCharsets.UTF_8));
    }

    @Test
    void getDigsThroughObjectsAndArrays() {
        Object doc = Json.parse("{\"items\": [{\"id\": 1}, {\"id\": 2, \"tags\": [[\"x\", \"y\"]]}], \"top\": {\"n\": 5}}");
        assertEquals(5L, Json.get(doc, "top.n"));
        assertEquals(2L, Json.get(doc, "items[1].id"));
        assertEquals("y", Json.get(doc, "items[1].tags[0][1]"));
        assertEquals(1L, Json.get(Json.get(doc, "items"), "[0].id"));
        assertNull(Json.get(doc, "items[2].id"));
        assertNull(Json.get(doc, "items[-1]"));
        assertNull(Json.get(doc, "top.n.deeper"));
        assertNull(Json.get(doc, "missing.n"));
        assertNull(Json.get(null, "top"));
    }

    @Test
    void setCreatesWhatIsMissing() {
        Map<String, Object> doc = Json.map("a", Json.map("keep", 1L), "b", "not an object");
        Json.set(doc, "a.x.y", "new");
        Json.set(doc, "b.z", 2L);
        Json.set(doc, "top", true);
        assertEquals("{\"a\":{\"keep\":1,\"x\":{\"y\":\"new\"}},\"b\":{\"z\":2},\"top\":true}", Json.write(doc));
    }

    @Test
    void shapingHelpersNeverReturnNull() {
        Map<String, Object> object = Json.map("k", "v");
        List<Object> array = new ArrayList<>();
        assertSame(object, Json.object(object));
        assertSame(array, Json.array(array));
        assertTrue(Json.object("text").isEmpty());
        assertTrue(Json.array(null).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> Json.map("odd"));
    }
}
