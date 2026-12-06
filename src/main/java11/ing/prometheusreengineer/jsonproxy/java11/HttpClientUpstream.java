package ing.prometheusreengineer.jsonproxy.java11;

import ing.prometheusreengineer.jsonproxy.Upstream;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The upstream client on Java 11+, over java.net.http: any method, HTTP/2 when the server offers it.
 * <br>
 * Compiled for Java 11 on its own and only loaded by name ({@link Upstream#create()}), so Java 8 never sees it.
 */
public final class HttpClientUpstream implements Upstream {
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER) // the client decides about redirects, not us
            .build();

    @Override
    public @NotNull Answer send(@NotNull String method, @NotNull String url, @NotNull Map<String, List<String>> headers,
                                byte @NotNull [] body) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .method(method, body.length == 0
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofByteArray(body));
        headers.forEach((name, values) -> {
            for (String value : values) request.header(name, value);
        });

        HttpResponse<byte[]> response = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        Map<String, List<String>> answerHeaders = new LinkedHashMap<>();
        response.headers().map().forEach((name, values) -> {
            if (!name.startsWith(":")) answerHeaders.put(name, values); // HTTP/2 pseudo-headers are not real headers
        });
        return new Answer(response.statusCode(), answerHeaders, response.body());
    }
}
