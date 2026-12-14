package ing.prometheusreengineer.jsonproxy.test;

import com.sun.net.httpserver.HttpServer;
import ing.prometheusreengineer.jsonproxy.Captures;
import ing.prometheusreengineer.jsonproxy.Config;
import ing.prometheusreengineer.jsonproxy.Http.Exchange;
import ing.prometheusreengineer.jsonproxy.Http.Origin;
import ing.prometheusreengineer.jsonproxy.Http.Req;
import ing.prometheusreengineer.jsonproxy.Http.Res;
import ing.prometheusreengineer.jsonproxy.Json;
import ing.prometheusreengineer.jsonproxy.Match;
import ing.prometheusreengineer.jsonproxy.ProxyServer;
import ing.prometheusreengineer.jsonproxy.Rule;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pipeline end to end, on loopback only: rules in each phase, what a throwing rule doesn't break, the route
 * prefix, offline mode, a failed upstream and the control endpoints. The upstream answers with the route it was asked
 * for and the body it got.
 */
class ProxyServerTest {
    private static HttpServer upstream;
    private static String upstreamUrl;

    @TempDir
    Path captures;

    private ProxyServer proxy;
    private final List<Exchange> seen = Collections.synchronizedList(new ArrayList<>());

    @BeforeAll
    static void startUpstream() throws IOException {
        upstream = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        upstream.createContext("/", http -> {
            byte[] request = readAll(http.getRequestBody());
            byte[] body = Json.bytes(Json.map(
                    "path", http.getRequestURI().getRawPath(),
                    "body", new String(request, StandardCharsets.UTF_8),
                    "owned", false));
            http.getResponseHeaders().add("Content-Type", "application/json");
            http.getResponseHeaders().add("Set-Cookie", "session=secret");
            http.sendResponseHeaders(200, body.length);
            try (OutputStream out = http.getResponseBody()) {
                out.write(body);
            }
            http.close();
        });
        upstream.start();
        upstreamUrl = "http://127.0.0.1:" + upstream.getAddress().getPort() + "/";
    }

    @AfterAll
    static void stopUpstream() {
        upstream.stop(0);
    }

    @AfterEach
    void stop() {
        if (proxy != null) proxy.stop();
        Captures.directory(Paths.get("captures"));
    }

    private ProxyServer start(Config config) throws IOException {
        proxy = new ProxyServer(config.port(0).label("jsonproxy-test").captureDir(captures));
        proxy.start();
        return proxy;
    }

    private Rule observeAll() {
        return Rule.tap("seen", Match.any(), seen::add);
    }

    /** Throws in every phase, for every request. */
    private static final class Broken implements Rule {
        private final String phase;

        Broken(String phase) { this.phase = phase; }

        @Override public String name() { return "broken-" + phase; }

        private void fail(String now) {
            if (now.equals(phase)) throw new IllegalStateException(phase + " fails");
        }

        @Override public boolean matches(Req req) { fail("matches"); return true; }
        @Override public Req onRequest(Req req) { fail("onRequest"); return req; }
        @Override public Res respond(Req req) { fail("respond"); return null; }
        @Override public Res transform(Req req, Res res) { fail("transform"); return res; }
        @Override public void observe(Exchange exchange) { fail("observe"); }
    }

    @Test
    void rulesEditTheRequestAndTheResponseAndSeeTheExchange() throws Exception {
        start(new Config().upstream(upstreamUrl).routePrefix("v2/").verbose(true).rules(Arrays.asList(
                Rule.editRequestJson("add-slot", Match.put("/loadout"), (r, doc) -> {
                    Json.set(doc, "slot", "hat");
                    return doc;
                }),
                Rule.rewriteJson("unlock", Match.any(), (r, doc) -> {
                    Json.set(doc, "owned", true);
                    return doc;
                }),
                observeAll())));

        Answer answer = send("PUT", "/v2/loadout?access_token=secret", "{\"id\": 1}");
        assertEquals(200, answer.status);
        Map<String, Object> body = Json.object(Json.parse(answer.body));
        assertEquals(Boolean.TRUE, body.get("owned"));
        assertEquals("/v2/loadout", body.get("path"), "upstream gets the path as the client sent it");
        assertEquals(Json.map("id", 1L, "slot", "hat"), Json.parse((String) body.get("body")));
        // Credentials in response headers still reach the client.
        assertEquals("session=secret", answer.header("Set-Cookie"));

        Exchange exchange = seen.get(0);
        assertEquals(Origin.REWRITTEN, exchange.origin());
        assertEquals("/loadout", exchange.req().route());
        assertEquals(Boolean.FALSE, Json.get(exchange.originalJson(), "owned"));
    }

    @Test
    void theFirstRuleToAnswerWinsAndIsStillRewritten() throws Exception {
        start(new Config().upstream(upstreamUrl).rules(Arrays.asList(
                Rule.respond("pass", Match.any(), r -> null),
                Rule.respondJson("first", Match.get("/local"), (r, doc) -> Json.map("by", "first")),
                Rule.respondJson("second", Match.any(), (r, doc) -> Json.map("by", "second")),
                Rule.rewrite("teapot", Match.get("/local"), (r, res) -> res.withStatus(418)),
                observeAll())));

        Answer local = send("GET", "/local", "");
        assertEquals(418, local.status);
        assertEquals("first", Json.get(Json.parse(local.body), "by"));
        assertEquals(Origin.REWRITTEN, seen.get(0).origin());

        Answer other = send("GET", "/other", "");
        assertEquals(200, other.status);
        assertEquals("second", Json.get(Json.parse(other.body), "by"));
        assertEquals(Origin.LOCAL, seen.get(1).origin());
    }

    @Test
    void aThrowingRuleIsSkippedInEveryPhase() throws Exception {
        List<Rule> rules = new ArrayList<>();
        for (String phase : new String[] {"matches", "onRequest", "respond", "transform", "observe"}) {
            rules.add(new Broken(phase));
        }
        rules.add(observeAll());
        start(new Config().upstream(upstreamUrl).rules(rules));

        Answer answer = send("POST", "/anything", "plain text");
        assertEquals(200, answer.status);
        assertEquals("plain text", Json.get(Json.parse(answer.body), "body"));
        assertEquals(Origin.UPSTREAM, seen.get(0).origin());
    }

    @Test
    void theRoutePrefixIsStrippedOnlyOnASegmentBoundary() throws Exception {
        List<String> routes = Collections.synchronizedList(new ArrayList<>());
        start(new Config().upstream(upstreamUrl).routePrefix("v2").rules(Collections.singletonList(
                Rule.respond("route", Match.any(), r -> {
                    routes.add(r.route());
                    return Res.empty(204);
                }))));
        for (String path : new String[] {"/v2/x", "/v2", "/v2000/x", "/other"}) {
            assertEquals(204, send("GET", path, "").status, path);
        }
        assertEquals(Arrays.asList("/x", "/", "/v2000/x", "/other"), routes);
    }

    @Test
    void offlineAnswersOnlyFromRules() throws Exception {
        start(new Config().offline(true).rules(Arrays.asList(
                Rule.respondJson("known", Match.get("/known"), (r, doc) -> Json.map("ok", true)),
                Rule.rewrite("never", Match.any(), (r, res) -> res.withStatus(299)),
                observeAll())));

        assertEquals(299, send("GET", "/known", "").status);
        Answer unknown = send("GET", "/unknown", "");
        assertEquals(503, unknown.status);
        assertEquals("offline and no rule answered", Json.get(Json.parse(unknown.body), "error"));
        // The proxy's own errors aren't rewritten.
        assertEquals(Origin.ERROR, seen.get(1).origin());
    }

    @Test
    void anUnreachableUpstreamIsA502() throws Exception {
        int closed;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closed = socket.getLocalPort();
        }
        start(new Config().upstream("http://127.0.0.1:" + closed).rules(Collections.singletonList(observeAll())));

        Answer answer = send("GET", "/x", "");
        assertEquals(502, answer.status);
        assertTrue(String.valueOf(Json.get(Json.parse(answer.body), "error")).contains("Exception"), answer.body);
        assertEquals(Origin.ERROR, seen.get(0).origin());
    }

    @Test
    void controlEndpointsShowRulesAndCaptures() throws Exception {
        start(new Config().offline(true).rules(Arrays.asList(
                Rule.respondJson("profile", Match.get("/proxy-test/profile"), (r, doc) -> Json.map("name", "me")),
                Rule.tap("capture", Match.any(), Captures::record))));
        assertEquals(200, send("GET", "/proxy-test/profile", "").status);

        assertEquals(Arrays.asList("profile", "capture"), Json.parse(send("GET", "/__proxy/rules", "").body));

        boolean listed = false;
        for (Object row : Json.array(Json.parse(send("GET", "/__proxy/captures", "").body))) {
            if ("get.proxy.test.profile".equals(Json.get(row, "slug"))) {
                listed = true;
                assertEquals("LOCAL", Json.get(row, "origin"));
                assertEquals(200L, Json.get(row, "status"));
                assertEquals("/proxy-test/profile", Json.get(row, "route"));
            }
        }
        assertTrue(listed);

        Answer latest = send("GET", "/__proxy/captures/get.proxy.test.profile", "");
        assertEquals(200, latest.status);
        assertEquals(Json.map("name", "me"), Json.parse(latest.body));
        assertEquals(404, send("GET", "/__proxy/captures/get.nothing", "").status);
        assertEquals(404, send("GET", "/__proxy/nothing", "").status);
    }

    @Test
    void configNormalisesWhatItIsGiven() {
        Config config = new Config().upstream("https://api.example.com///").port(1234);
        assertEquals("https://api.example.com", config.upstream());
        assertEquals(1234, config.port());
        assertEquals(1234, new ProxyServer(config).port(), "before start, the configured port");
    }

    // ---- client -------------------------------------------------------------

    private static final class Answer {
        final int status;
        final String body;
        final Map<String, List<String>> headers;

        Answer(int status, String body, Map<String, List<String>> headers) {
            this.status = status;
            this.body = body;
            this.headers = headers;
        }

        String header(String name) {
            for (Map.Entry<String, List<String>> e : headers.entrySet()) {
                if (name.equalsIgnoreCase(e.getKey())) return e.getValue().get(0);
            }
            return null;
        }
    }

    private Answer send(String method, String target, String body) throws IOException {
        HttpURLConnection connection = (HttpURLConnection)
                new URL("http://127.0.0.1:" + proxy.port() + target).openConnection();
        connection.setRequestMethod(method);
        if (!body.isEmpty()) {
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type",
                    body.startsWith("{") ? "application/json" : "text/plain");
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        int status = connection.getResponseCode();
        InputStream in = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        String text = in == null ? "" : new String(readAll(in), StandardCharsets.UTF_8);
        return new Answer(status, text, connection.getHeaderFields());
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = stream.read(buffer)) > 0; ) out.write(buffer, 0, n);
            return out.toByteArray();
        }
    }
}
