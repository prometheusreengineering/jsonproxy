package ing.prometheusreengineer.jsonproxy.test;

import ing.prometheusreengineer.jsonproxy.Config;
import ing.prometheusreengineer.jsonproxy.Http.Exchange;
import ing.prometheusreengineer.jsonproxy.Http.Res;
import ing.prometheusreengineer.jsonproxy.Json;
import ing.prometheusreengineer.jsonproxy.Match;
import ing.prometheusreengineer.jsonproxy.ProxyServer;
import ing.prometheusreengineer.jsonproxy.Rule;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A live upstream instead of a pretend one: the proxy sits in front of
 * <a href="https://httpbin.org/get">httpbin.org</a>, which echoes back the
 * headers it was handed. Every exchange logs three header sets, so you can
 * see what the client sent, what actually reached upstream, and what came back:
 *
 * <pre>{@code
 *   java -cp jsonproxy-testmod.jar:jsonproxy.jar ing.prometheusreengineer.jsonproxy.test.HttpbinProxy
 *   java ... HttpbinProxy --serve --port 8102     # stay up and keep proxying
 * }</pre>
 *
 * The instance is also the fixture {@link HttpbinProxyTest} drives: start it,
 * {@link #get} through it, read {@link #seen()}.
 */
public final class HttpbinProxy implements AutoCloseable {

    private static final Logger LOG = LogManager.getLogger("httpbin-proxy");

    /** The real backend. {@code /get} there returns the request it received, as JSON. */
    public static final String UPSTREAM = "https://httpbin.org";

    private final ProxyServer proxy;
    private final List<Exchange> seen = Collections.synchronizedList(new ArrayList<>());
    private final int requestedPort;
    private int port = -1;

    /**
     * @param port  the loopback port to listen on, or 0 to let the OS pick one
     * @param extra rules layered after the header tap, for callers that want to
     *              answer or rewrite some routes instead of only watching them
     */
    public HttpbinProxy(int port, Rule... extra) {
        this.requestedPort = port;
        List<Rule> rules = new ArrayList<>();
        rules.add(Rule.tap("print-headers", Match.any(), this::report));
        rules.addAll(Arrays.asList(extra));
        this.proxy = new ProxyServer(new Config()
                .label("httpbin-proxy")
                .port(port)
                .upstream(UPSTREAM)
                .rules(rules));
    }

    public void start() throws IOException {
        proxy.start();
        port = proxy.port();
        // ProxyServer logs the *configured* port, which is still 0 when the OS picked one.
        LOG.info("ready at {}  ->  {}", baseUrl(), UPSTREAM);
    }

    @Override public void close() { proxy.stop(); }

    /** The port actually bound, which differs from the requested one when that was 0. */
    public int port() { return port < 0 ? requestedPort : port; }

    public String baseUrl() { return "http://127.0.0.1:" + port(); }

    /** Every exchange the proxy has handled, oldest first. */
    public List<Exchange> seen() {
        synchronized (seen) {
            return new ArrayList<>(seen);
        }
    }

    /**
     * GET {@code route} through the proxy, so it lands on {@code httpbin.org/<route>}.
     *
     * @param headers alternating name/value pairs added to the outgoing request
     */
    public Res get(String route, String... headers) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(baseUrl() + route).openConnection();
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(30_000);
        for (int i = 0; i + 1 < headers.length; i += 2) connection.setRequestProperty(headers[i], headers[i + 1]);

        int status = connection.getResponseCode();
        Map<String, List<String>> out = new LinkedHashMap<>();
        connection.getHeaderFields().forEach((name, values) -> {
            if (name != null) out.put(name, values); // null is the status line
        });
        try (InputStream in = status >= 400 ? connection.getErrorStream() : connection.getInputStream()) {
            return new Res(status, out, readAll(in));
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; in != null && (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        return out.toByteArray();
    }

    // ---- the tap ------------------------------------------------------------

    /** Read-only: every matching exchange, logged and remembered. */
    private void report(Exchange x) {
        seen.add(x);

        StringBuilder sb = new StringBuilder();
        sb.append("=== ").append(x.req().method()).append(' ').append(x.req().target())
                .append("  ->  ").append(x.res().status()).append(' ').append(x.origin())
                .append("  (").append(x.millis()).append("ms)\n");

        headers(sb, "request headers (as the client sent them)", x.req().headers());
        headers(sb, "echoed by upstream (what actually arrived)", echoedHeaders(x));
        headers(sb, "response headers (as upstream replied)", x.res().headers());

        LOG.info(sb.toString().trim());
    }

    /**
     * httpbin's {@code /get} reflects the request in its body, so its "headers"
     * object is the only honest view of what the proxy forwarded -- the proxy
     * drops hop-by-hop headers and the HTTP client adds its own.
     */
    private static Map<String, List<String>> echoedHeaders(Exchange x) {
        Map<String, Object> echoed = Json.object(Json.get(x.originalJson(), "headers"));
        Map<String, List<String>> out = new LinkedHashMap<>();
        echoed.forEach((name, value) -> out.put(name, Collections.singletonList(String.valueOf(value))));
        return out;
    }

    private static void headers(StringBuilder sb, String title, Map<String, List<String>> headers) {
        sb.append("  -- ").append(title);
        if (headers.isEmpty()) {
            sb.append(": (none)\n");
            return;
        }
        sb.append('\n');
        // Sorted and case-insensitive: header order is not meaningful and the
        // casing upstream chose is not the casing the client used.
        Map<String, List<String>> sorted = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        sorted.putAll(headers);
        sorted.forEach((name, values) ->
                sb.append("     ").append(name).append(": ").append(String.join(", ", values)).append('\n'));
    }

    // ---- standalone ---------------------------------------------------------

    public static void main(String[] args) throws Exception {
        int port = 0;
        String route = "/get";
        boolean serve = false;
        List<String> a = Arrays.asList(args);
        for (int i = 0; i < a.size(); i++) {
            switch (a.get(i)) {
                case "--port":
                    port = Integer.parseInt(a.get(++i));
                    break;
                case "--route":
                    route = a.get(++i);
                    break;
                case "--serve":
                    serve = true;
                    break;
                default:
                    System.err.println("usage: HttpbinProxy [--port N] [--route /get] [--serve]");
                    System.exit(2);
            }
        }

        try (HttpbinProxy app = new HttpbinProxy(serve && port == 0 ? 8102 : port)) {
            app.start();
            if (serve) {
                LOG.info("try: curl -s {}{}", app.baseUrl(), route);
                Thread.currentThread().join();   // the tap logs; Ctrl-C to stop
            }
            Res res = app.get(route, "X-Jsonproxy", "hello-from-the-test-app");
            LOG.info("body:\n{}", Json.pretty(res.json()));
        }
    }
}
