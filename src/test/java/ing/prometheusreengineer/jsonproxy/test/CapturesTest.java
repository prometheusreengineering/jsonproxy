package ing.prometheusreengineer.jsonproxy.test;

import ing.prometheusreengineer.jsonproxy.Captures;
import ing.prometheusreengineer.jsonproxy.Http.Exchange;
import ing.prometheusreengineer.jsonproxy.Http.Origin;
import ing.prometheusreengineer.jsonproxy.Http.Req;
import ing.prometheusreengineer.jsonproxy.Http.Res;
import ing.prometheusreengineer.jsonproxy.Json;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Captures is static, so each test points it at its own folder and puts the defaults back. */
class CapturesTest {
    @TempDir
    Path dir;

    @AfterEach
    void defaults() {
        Captures.directory(Paths.get("captures"));
        Captures.writeToDisk(true);
    }

    private static Req req(String method, String route, String query, String body) {
        return new Req(method, "/v2" + route, route, query,
                Collections.singletonMap("Content-Type", Collections.singletonList("application/json")),
                body.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void slugNamesTheRouteNotItsQuery() {
        assertEquals("get.profile.me", Captures.slug(req("GET", "/Profile/Me", "token=x", "")));
        assertEquals("put.cosmetics.equipped", Captures.slug(req("PUT", "/cosmetics/equipped/", null, "")));
    }

    @Test
    void keepsTheNewestPerRouteInMemory() {
        Captures.writeToDisk(false);
        Captures.directory(dir);
        Exchange first = new Exchange(req("GET", "/captures-test/a", null, ""), Res.json(200, Json.map("n", 1L)),
                null, Origin.UPSTREAM, 1);
        Exchange second = new Exchange(req("GET", "/captures-test/a", "page=2", ""), Res.json(200, Json.map("n", 2L)),
                null, Origin.UPSTREAM, 1);
        Captures.record(first);
        Captures.record(second);

        assertSame(second, Captures.latest("get.captures.test.a"));
        assertEquals(Json.map("n", 2L), Captures.latestJson("get.captures.test.a"));
        assertNull(Captures.latest("get.never"));
        assertNull(Captures.latestJson("get.never"));
        Map<String, Exchange> all = Captures.all();
        assertSame(second, all.get("get.captures.test.a"));
        assertThrows(UnsupportedOperationException.class, () -> all.clear());
        // Nothing on disk.
        assertFalse(Files.exists(dir.resolve("0001-get.captures.test.a.json")));
    }

    @Test
    void writesOneEnvelopePerExchangeWithSecretsHidden() throws IOException {
        Captures.directory(dir.resolve("nested"));
        Map<String, List<String>> headers = new java.util.LinkedHashMap<>();
        headers.put("Content-Type", Collections.singletonList("application/json"));
        headers.put("Authorization", Collections.singletonList("Bearer secret"));
        headers.put("X-Multi", Arrays.asList("a", "b"));
        Res upstream = new Res(200, headers, Json.bytes(Json.map("owned", false)));
        Res rewritten = upstream.withJson(Json.map("owned", true));
        Captures.record(new Exchange(req("PUT", "/captures-test/disk", "access_token=secret&page=2",
                "{\"slot\": \"hat\"}"), rewritten, upstream, Origin.REWRITTEN, 7));
        Captures.record(new Exchange(req("GET", "/captures-test/text", null, ""),
                Res.text(500, "not json"), null, Origin.UPSTREAM, 3));

        List<Path> files;
        try (Stream<Path> list = Files.list(dir.resolve("nested"))) {
            files = list.sorted().collect(Collectors.toList());
        }
        assertEquals(2, files.size());
        assertTrue(files.get(0).getFileName().toString().endsWith("-put.captures.test.disk.json"), files.toString());

        String written = new String(Files.readAllBytes(files.get(0)), StandardCharsets.UTF_8);
        assertFalse(written.contains("secret"), written);
        Map<String, Object> envelope = Json.object(Json.parse(written));
        assertEquals("PUT", envelope.get("method"));
        assertTrue(((String) envelope.get("target")).startsWith("/v2/captures-test/disk?"), written);
        assertEquals(200L, envelope.get("status"));
        assertEquals("REWRITTEN", envelope.get("origin"));
        assertEquals(7L, envelope.get("ms"));
        assertEquals(Json.map("slot", "hat"), envelope.get("request"));
        assertEquals(Json.map("owned", true), envelope.get("response"));
        assertEquals(Json.map("owned", false), envelope.get("upstream_response"));
        Map<String, Object> savedHeaders = Json.object(envelope.get("response_headers"));
        assertEquals("a, b", savedHeaders.get("X-Multi"));

        // A body that isn't JSON is kept as text; no request body, no "request".
        Map<String, Object> text = Json.object(Json.parse(new String(Files.readAllBytes(files.get(1)),
                StandardCharsets.UTF_8)));
        assertEquals("not json", text.get("response"));
        assertFalse(text.containsKey("request"));
        assertFalse(text.containsKey("upstream_response"));
    }

    @Test
    void aFailedWriteIsLoggedNotThrown() throws IOException {
        Path file = Files.createFile(dir.resolve("not-a-folder"));
        Captures.directory(file);
        Exchange exchange = new Exchange(req("GET", "/captures-test/fails", null, ""), Res.empty(204), null,
                Origin.LOCAL, 0);
        Captures.record(exchange);
        assertSame(exchange, Captures.latest("get.captures.test.fails"));
    }
}
