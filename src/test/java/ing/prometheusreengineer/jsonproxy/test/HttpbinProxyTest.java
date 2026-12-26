package ing.prometheusreengineer.jsonproxy.test;

import ing.prometheusreengineer.jsonproxy.Http.Exchange;
import ing.prometheusreengineer.jsonproxy.Http.Origin;
import ing.prometheusreengineer.jsonproxy.Http.Res;
import ing.prometheusreengineer.jsonproxy.Json;
import ing.prometheusreengineer.jsonproxy.Match;
import ing.prometheusreengineer.jsonproxy.Rule;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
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
 * survive the round trip, and that a rule's own answer never reaches the wire --
 * can only be proven against a live upstream.
 *
 * <p>Run just these: {@code mvn test -Dtest=HttpbinProxyTest}.
 */
@Tag("network")
class HttpbinProxyTest {

    /**
     * The route the local responders answer. httpbin really serves it, and
     * serves it as a bodyless 418 -- so a 200 with a JSON body here is proof
     * that the request never left the proxy.
     */
    private static final String ANSWERED = "/status/418";

    /** Which responders were actually asked, in order; cleared before each test. */
    private static final List<String> RESPONDERS_RUN = Collections.synchronizedList(new ArrayList<>());

    private static HttpbinProxy proxy;

    @BeforeAll
    static void startProxy() throws Exception {
        Assumptions.assumeTrue(reachable("httpbin.org", 443), "httpbin.org is unreachable; skipping");
        proxy = new HttpbinProxy(0,   // 0: let the OS pick, so parallel runs don't collide
                Rule.respondJson("first", Match.get(ANSWERED), (req, json) -> {
                    RESPONDERS_RUN.add("first");
                    return Json.map("from", "first");
                }),
                // same route: must never be asked, the first answer ended the phase
                Rule.respondJson("second", Match.get(ANSWERED), (req, json) -> {
                    RESPONDERS_RUN.add("second");
                    return Json.map("from", "second");
                }),
                // ...but transform still gets its turn over that local answer
                Rule.rewriteJson("tag", Match.get(ANSWERED), (req, json) -> {
                    Json.set(json, "tagged", true);
                    return json;
                }),
                // a responder that opts out, leaving /get to the real httpbin
                Rule.respondJson("opt-out", Match.get("/get"), (req, json) -> {
                    RESPONDERS_RUN.add("opt-out");
                    return null;
                }));
        proxy.start();
    }

    @AfterAll
    static void stopProxy() {
        if (proxy != null) proxy.close();
    }

    @BeforeEach
    void reset() {
        RESPONDERS_RUN.clear();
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

    // ---- respond() ----------------------------------------------------------

    @Test
    @DisplayName("a non-null respond() keeps the request off the wire")
    void respondSkipsUpstream() throws Exception {
        Res res = proxy.get(ANSWERED);

        assertEquals(200, res.status(), "httpbin would have said 418: the request was never forwarded");
        assertEquals("first", Json.get(res.json(), "from"));
    }

    @Test
    @DisplayName("the first answer ends the phase: no later rule's respond() runs")
    void firstAnswerWins() throws Exception {
        Res res = proxy.get(ANSWERED);

        assertEquals(Collections.singletonList("first"), RESPONDERS_RUN, "'second' must never have been asked");
        assertEquals("first", Json.get(res.json(), "from"));
    }

    @Test
    @DisplayName("a locally-answered exchange still goes down through transform")
    void localAnswerIsTransformed() throws Exception {
        Res res = proxy.get(ANSWERED);

        Object body = res.json();
        assertEquals("first", Json.get(body, "from"));
        assertEquals(Boolean.TRUE, Json.get(body, "tagged"),
                "transform runs over a rule's answer, not just upstream's");
    }

    @Test
    @DisplayName("...and through observe, with the pre-rewrite answer kept")
    void localAnswerIsObserved() throws Exception {
        proxy.get(ANSWERED);

        Exchange x = last();
        assertEquals(Origin.REWRITTEN, x.origin(), "a rewritten local answer is REWRITTEN, not LOCAL");
        assertEquals(Boolean.TRUE, Json.get(x.responseJson(), "tagged"));
        assertNotNull(x.upstream(), "the answer before the rewrite is kept for taps");
        assertNull(Json.get(x.originalJson(), "tagged"),
                "original() is the answer 'first' gave, before 'tag' touched it");
    }

    @Test
    @DisplayName("returning null from respond() still lets the request through")
    void nullRespondPassesThrough() throws Exception {
        Res res = proxy.get("/get");

        assertEquals(Collections.singletonList("opt-out"), RESPONDERS_RUN, "the responder ran, and declined");
        assertEquals(200, res.status());
        assertEquals(HttpbinProxy.UPSTREAM + "/get", Json.get(res.json(), "url"),
                "declining means httpbin answered, not the rule");
        assertEquals(Origin.UPSTREAM, last().origin());
    }

    private static Exchange last() {
        List<Exchange> seen = proxy.seen();
        assertFalse(seen.isEmpty(), "the tap saw nothing");
        return seen.get(seen.size() - 1);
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
