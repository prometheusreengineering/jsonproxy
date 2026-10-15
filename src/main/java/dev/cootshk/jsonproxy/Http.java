package dev.cootshk.jsonproxy;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Request/response values. Bodies are bytes on the wire and JSON on demand. */
public final class Http {
    private Http() {}

    public record Req(String method, String path, String route, String query,
                      Map<String, List<String>> headers, byte[] body) {

        /** Path + query, as the client asked for it. */
        public String target() { return query == null || query.isEmpty() ? path : path + "?" + query; }

        public String bodyText() { return new String(body, StandardCharsets.UTF_8); }

        /** The request body as JSON, or null if absent / not JSON. */
        public Object json() { return Json.tryParse(body); }

        /** The request body as a JSON object (empty if absent / not an object). */
        public Map<String, Object> jsonObject() { return Json.object(json()); }

        public Req withBody(byte[] b) { return new Req(method, path, route, query, headers, b); }

        public Req withJson(Object value) {
            Req out = withBody(Json.bytes(value));
            out.headers().put("Content-Type", List.of("application/json"));
            return out;
        }

        public String header(String name) { return Headers.first(headers, name); }

        public boolean isJson() { return Headers.isJson(headers); }
    }

    public record Res(int status, Map<String, List<String>> headers, byte[] body) {

        public static Res json(int status, Object value) { return jsonText(status, Json.write(value)); }

        public static Res jsonText(int status, String rawJson) {
            return new Res(status, Headers.of("Content-Type", "application/json"),
                    rawJson.getBytes(StandardCharsets.UTF_8));
        }

        public static Res text(int status, String body) {
            return new Res(status, Headers.of("Content-Type", "text/plain; charset=utf-8"),
                    body.getBytes(StandardCharsets.UTF_8));
        }

        public static Res empty(int status) { return new Res(status, Map.of(), new byte[0]); }

        public String bodyText() { return new String(body, StandardCharsets.UTF_8); }

        /** The response body as JSON, or null if absent / not JSON. */
        public Object json() { return Json.tryParse(body); }

        public Map<String, Object> jsonObject() { return Json.object(json()); }

        public Res withBody(byte[] b) { return new Res(status, headers, b); }
        public Res withBody(String b) { return withBody(b.getBytes(StandardCharsets.UTF_8)); }
        public Res withJson(Object value) { return withBody(Json.bytes(value)); }
        public Res withStatus(int s) { return new Res(s, headers, body); }

        public String header(String name) { return Headers.first(headers, name); }

        public boolean isJson() { return Headers.isJson(headers); }
    }

    /** Where the response the client received actually came from. */
    public enum Origin { UPSTREAM, LOCAL, REWRITTEN, ERROR }

    /**
     * One completed request/response pair, handed to every matching tap.
     *
     * @param res      what the client actually received (after any rewrite)
     * @param upstream what upstream said before rewrites, or null if the exchange
     *                 never went upstream or no rule changed it
     */
    public record Exchange(Req req, Res res, Res upstream, Origin origin, long millis) {
        public Object responseJson() { return res.json(); }
        public Object requestJson() { return req.json(); }

        /** The unrewritten response when there is one, otherwise what the client got. */
        public Res original() { return upstream != null ? upstream : res; }
        public Object originalJson() { return original().json(); }
    }

    static final class Headers {
        static Map<String, List<String>> of(String name, String value) {
            return new java.util.LinkedHashMap<>(Map.of(name, List.of(value)));
        }

        static String first(Map<String, List<String>> headers, String name) {
            for (var e : headers.entrySet()) {
                if (e.getKey().equalsIgnoreCase(name) && !e.getValue().isEmpty()) return e.getValue().get(0);
            }
            return null;
        }

        static boolean isJson(Map<String, List<String>> headers) {
            String ct = first(headers, "Content-Type");
            return ct != null && ct.toLowerCase(Locale.ROOT).contains("json");
        }
    }
}
