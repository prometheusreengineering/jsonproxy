package ing.prometheusreengineer.jsonproxy.test;

import com.sun.net.httpserver.HttpServer;
import ing.prometheusreengineer.jsonproxy.Config;
import ing.prometheusreengineer.jsonproxy.Json;
import ing.prometheusreengineer.jsonproxy.ProxyServer;
import ing.prometheusreengineer.jsonproxy.Upstream;
import ing.prometheusreengineer.jsonproxy.UrlConnectionUpstream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Every method through the proxy, with each upstream client: {@code java.net.http} (Java 11+) and
 * {@code HttpURLConnection} (Java 8), against a loopback upstream that echoes what it got. On Java 8 only the second
 * exists.
 */
class UpstreamTest {
    private static HttpServer echo;
    private static String upstream;

    private static boolean java8() {
        return System.getProperty("java.specification.version").equals("1.8");
    }

    static List<String> clients() {
        return java8() ? Collections.singletonList("urlconnection") : Arrays.asList("httpclient", "urlconnection");
    }

    @BeforeAll
    static void startEcho() throws IOException {
        echo = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        echo.createContext("/", http -> {
            byte[] request = readAll(http.getRequestBody());
            String path = http.getRequestURI().getPath();
            if (path.equals("/redirect")) {
                http.getResponseHeaders().add("Location", "/elsewhere");
                http.sendResponseHeaders(302, -1);
            } else if (path.equals("/empty")) {
                http.sendResponseHeaders(204, -1);
            } else {
                byte[] body = Json.bytes(Json.map(
                        "method", http.getRequestMethod(),
                        "query", http.getRequestURI().getRawQuery(),
                        "body", new String(request, StandardCharsets.UTF_8),
                        "header", http.getRequestHeaders().getFirst("X-Test")));
                http.getResponseHeaders().add("Content-Type", "application/json");
                http.getResponseHeaders().add("X-Echo", "yes");
                http.sendResponseHeaders(path.equals("/missing") ? 404 : 200, body.length);
                try (OutputStream out = http.getResponseBody()) {
                    out.write(body);
                }
            }
            http.close();
        });
        echo.start();
        upstream = "http://127.0.0.1:" + echo.getAddress().getPort();
    }

    @AfterAll
    static void stopEcho() {
        echo.stop(0);
    }

    @ParameterizedTest
    @MethodSource("clients")
    void everyMethodGoesThrough(String client) throws Exception {
        ProxyServer proxy = start(client);
        try {
            for (String method : new String[]{"GET", "POST", "PUT", "PATCH", "DELETE"}) {
                String body = method.equals("GET") ? "" : "{\"m\":\"" + method + "\"}";
                Answer answer = send(proxy, method, "/echo?a=1", body);
                assertEquals(200, answer.status, method);
                Object json = Json.parse(answer.body);
                assertEquals(method, Json.get(json, "method"));
                assertEquals("a=1", Json.get(json, "query"), method);
                assertEquals(body, Json.get(json, "body"), method);
                assertEquals("kept", Json.get(json, "header"), method);
                assertEquals("yes", answer.header("X-Echo"), method);
            }
        } finally {
            proxy.stop();
        }
    }

    @ParameterizedTest
    @MethodSource("clients")
    void errorsEmptyAnswersAndRedirectsPassThrough(String client) throws Exception {
        ProxyServer proxy = start(client);
        try {
            Answer missing = send(proxy, "GET", "/missing", "");
            assertEquals(404, missing.status);
            assertEquals("GET", Json.get(Json.parse(missing.body), "method"));

            Answer empty = send(proxy, "DELETE", "/empty", "");
            assertEquals(204, empty.status);
            assertEquals("", empty.body);

            Answer redirect = send(proxy, "GET", "/redirect", "");
            assertEquals(302, redirect.status, "the proxy must not follow redirects");
            assertEquals("/elsewhere", redirect.header("Location"));
        } finally {
            proxy.stop();
        }
    }

    @ParameterizedTest
    @MethodSource("clients")
    void theChosenClientIsUsed(String client) {
        String previous = System.setProperty(Upstream.PROPERTY, client);
        try {
            String expected = client.equals("httpclient") ? "HttpClientUpstream" : "UrlConnectionUpstream";
            assertEquals(expected, Upstream.create().getClass().getSimpleName());
        } finally {
            restore(previous);
        }
    }

    @Test
    void withoutAChoiceTheJavaVersionDecides() {
        String previous = System.clearProperty(Upstream.PROPERTY);
        try {
            assertEquals(java8() ? "UrlConnectionUpstream" : "HttpClientUpstream",
                    Upstream.create().getClass().getSimpleName());
        } finally {
            restore(previous);
        }
    }

    private static ProxyServer start(String client) throws IOException {
        String previous = System.setProperty(Upstream.PROPERTY, client);
        try {
            ProxyServer proxy = new ProxyServer(new Config().port(0).upstream(upstream)
                    .rules(Collections.emptyList()).label("upstream-test-" + client));
            proxy.start();
            return proxy;
        } finally {
            restore(previous);
        }
    }

    private static void restore(String previous) {
        if (previous == null) System.clearProperty(Upstream.PROPERTY);
        else System.setProperty(Upstream.PROPERTY, previous);
    }

    /**
     * Through the proxy with plain HttpURLConnection. PATCH goes through {@link UrlConnectionUpstream}, since
     * HttpURLConnection only sends it the way that class does.
     */
    private static Answer send(ProxyServer proxy, String method, String target, String body) throws Exception {
        String url = "http://127.0.0.1:" + proxy.port() + target;
        if (method.equals("PATCH")) {
            Upstream.Answer answer = new UrlConnectionUpstream().send(method, url,
                    Collections.singletonMap("X-Test", Collections.singletonList("kept")),
                    body.getBytes(StandardCharsets.UTF_8));
            return new Answer(answer.status, answer.headers, new String(answer.body, StandardCharsets.UTF_8));
        }
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("X-Test", "kept");
        connection.setRequestMethod(method);
        if (!body.isEmpty()) {
            connection.setDoOutput(true);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        int status = connection.getResponseCode();
        InputStream in = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        String text = in == null ? "" : new String(readAll(in), StandardCharsets.UTF_8);
        return new Answer(status, connection.getHeaderFields(), text);
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        return out.toByteArray();
    }

    private static final class Answer {
        final int status;
        final Map<String, List<String>> headers;
        final String body;

        Answer(int status, Map<String, List<String>> headers, String body) {
            this.status = status;
            this.headers = headers;
            this.body = body;
        }

        String header(String name) {
            for (Map.Entry<String, List<String>> e : headers.entrySet()) {
                if (name.equalsIgnoreCase(e.getKey()) && !e.getValue().isEmpty()) return e.getValue().get(0);
            }
            return null;
        }
    }
}
