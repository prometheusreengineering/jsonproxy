package dev.cootshk.jsonproxy.test;

import dev.cootshk.jsonproxy.Http.Exchange;
import dev.cootshk.jsonproxy.Http.Origin;
import dev.cootshk.jsonproxy.Http.Res;
import dev.cootshk.jsonproxy.Json;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Drives {@link HttpbinProxy} against the real httpbin.org. Skipped rather than
 * failed when the network is not there, since what it proves -- that headers
 * survive the round trip -- can only be proven against a live upstream.
 *
 * <p>Run just these: {@code mvn test -Dtest=HttpbinProxyTest}.
 */
@Tag("network")
class HttpbinProxyTest {

    private static HttpbinProxy proxy;

    @BeforeAll
    static void startProxy() throws Exception {
        Assumptions.assumeTrue(reachable("httpbin.org", 443), "httpbin.org is unreachable; skipping");
        proxy = new HttpbinProxy(0);   // 0: let the OS pick, so parallel runs don't collide
        proxy.start();
    }

    @AfterAll
    static void stopProxy() {
        if (proxy != null) proxy.close();
    }

    @Test
    @DisplayName("GET /get round-trips through the proxy to the real upstream")
    void roundTrip() throws Exception {
        Res res = proxy.get("/get");

        assertEquals(200, res.status(), () -> "upstream said: " + res.bodyText());
        assertTrue(res.isJson(), "httpbin answers JSON, so the proxy should hand back JSON");
        assertEquals(HttpbinProxy.UPSTREAM + "/get", Json.get(res.json(), "url"),
                "httpbin reflects the URL it served, which proves we reached it and not a stub");
    }

    @Test
    @DisplayName("a client header reaches upstream and shows up in the echo")
    void forwardsRequestHeaders() throws Exception {
        Res res = proxy.get("/get", "X-Jsonproxy", "round-trip");

        Map<String, Object> echoed = Json.object(Json.get(res.json(), "headers"));
        assertEquals("round-trip", echoed.get("X-Jsonproxy"), () -> "echoed headers: " + echoed);
        assertEquals("httpbin.org", echoed.get("Host"),
                "the proxy must drop the client's loopback Host and let the upstream URI set it");
    }

    @Test
    @DisplayName("upstream response headers reach the client")
    void returnsResponseHeaders() throws Exception {
        Res res = proxy.get("/get");

        assertFalse(res.headers().isEmpty(), "the client should see upstream's headers, not an empty map");
        assertNotNull(res.header("Content-Type"), () -> "headers were: " + res.headers().keySet());
        assertTrue(res.header("Content-Type").contains("json"));
        // Hop-by-hop headers are the proxy's business and must not be relayed.
        assertNull(res.header("Transfer-Encoding"));
        assertNull(res.header("Content-Encoding"));
    }

    @Test
    @DisplayName("the tap sees every exchange, with all three header sets populated")
    void tapObservesExchanges() throws Exception {
        int before = proxy.seen().size();
        proxy.get("/get", "X-Tap-Check", "yes");

        List<Exchange> seen = proxy.seen();
        assertEquals(before + 1, seen.size(), "the tap should fire exactly once per request");

        Exchange x = seen.get(seen.size() - 1);
        assertEquals("GET", x.req().method());
        assertEquals(Origin.UPSTREAM, x.origin(), "no rule answers, so this must come from httpbin");
        assertEquals("yes", x.req().header("X-Tap-Check"));
        assertFalse(x.res().headers().isEmpty());
        assertTrue(x.millis() >= 0);
    }

    private static boolean reachable(String host, int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), 5_000);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
