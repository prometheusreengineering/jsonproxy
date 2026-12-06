package ing.prometheusreengineer.jsonproxy;

import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Sends a request to the upstream server: {@code java.net.http} where the JVM has it (Java 11+), else
 * {@code HttpURLConnection}-based {@link UrlConnectionUpstream} (Java 8, as Minecraft 1.8.9-1.16 runs).
 * <br>
 * The Java 11 one is compiled on its own (src/main/java11) and only loaded by name, so this jar still loads on Java 8.
 *
 * @see #create()
 */
public interface Upstream {
    /** Picks the {@code jsonproxy.upstream} system property's ({@code httpclient} or {@code urlconnection}) when set. */
    String PROPERTY = "jsonproxy.upstream";

    /**
     * @param method  any method, PATCH included
     * @param url     the full URL, query included
     * @param headers what to send; hop-by-hop headers are already gone
     * @param body    empty for none
     * @return the answer, redirects not followed, HTTP/2 pseudo-headers left out
     */
    @NotNull Answer send(@NotNull String method, @NotNull String url, @NotNull Map<String, List<String>> headers,
                         byte @NotNull [] body) throws IOException, InterruptedException;

    /** The upstream's status, headers and body. */
    final class Answer {
        public final int status;
        public final Map<String, List<String>> headers;
        public final byte[] body;

        public Answer(int status, Map<String, List<String>> headers, byte[] body) {
            this.status = status;
            this.headers = headers;
            this.body = body;
        }
    }

    /** The best client this JVM has. */
    static @NotNull Upstream create() {
        String wanted = System.getProperty(PROPERTY, "");
        if (!wanted.equals("urlconnection")) {
            try {
                Class.forName("java.net.http.HttpClient");
                return (Upstream) Class.forName("ing.prometheusreengineer.jsonproxy.java11.HttpClientUpstream")
                        .getConstructor().newInstance();
            } catch (ReflectiveOperationException | LinkageError e) {
                if (wanted.equals("httpclient")) throw new IllegalStateException("java.net.http is not available", e);
                // Java 8: fall through
            }
        }
        return new UrlConnectionUpstream();
    }
}
