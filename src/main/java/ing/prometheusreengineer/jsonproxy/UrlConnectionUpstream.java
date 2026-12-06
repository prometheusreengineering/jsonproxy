package ing.prometheusreengineer.jsonproxy;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.HttpURLConnection;
import java.net.ProtocolException;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The upstream client for Java 8, over {@link HttpURLConnection}.
 * <br>
 * HttpURLConnection refuses methods outside HTTP/1.1's original list, PATCH among them, so those are set straight
 * into its {@code method} field. Java 8 allows that; on Java 16+ it needs {@code --add-opens java.base/java.net} (and
 * {@code java.base/sun.net.www.protocol.https} for HTTPS), but there {@link Upstream#create()} picks java.net.http.
 */
public final class UrlConnectionUpstream implements Upstream {
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 20_000;

    @Override
    public @NotNull Answer send(@NotNull String method, @NotNull String url, @NotNull Map<String, List<String>> headers,
                                byte @NotNull [] body) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setInstanceFollowRedirects(false);   // the client decides about redirects, not us
            connection.setUseCaches(false);
            for (Map.Entry<String, List<String>> header : headers.entrySet()) {
                for (String value : header.getValue()) connection.addRequestProperty(header.getKey(), value);
            }
            // a GET with a body would turn into a POST
            boolean output = body.length > 0 && !method.equalsIgnoreCase("GET");
            connection.setDoOutput(output);
            setMethod(connection, method);
            if (output) {
                connection.setFixedLengthStreamingMode(body.length);
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(body);
                }
            }

            int status = connection.getResponseCode();
            Map<String, List<String>> answerHeaders = new LinkedHashMap<>();
            for (Map.Entry<String, List<String>> header : connection.getHeaderFields().entrySet()) {
                if (header.getKey() != null) answerHeaders.put(header.getKey(), new ArrayList<>(header.getValue()));  // null: the status line
            }
            return new Answer(status, answerHeaders, read(status >= 400 ? connection.getErrorStream() : stream(connection)));
        } finally {
            connection.disconnect();
        }
    }

    /** The body, or null when there is none (a 204, a HEAD). */
    private static @Nullable InputStream stream(HttpURLConnection connection) throws IOException {
        try {
            return connection.getInputStream();
        } catch (IOException e) {
            InputStream error = connection.getErrorStream();
            if (error == null) throw e;
            return error;
        }
    }

    private static byte @NotNull [] read(@Nullable InputStream in) throws IOException {
        if (in == null) return new byte[0];
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = stream.read(buffer)) > 0; ) out.write(buffer, 0, n);
            return out.toByteArray();
        }
    }

    static void setMethod(@NotNull HttpURLConnection connection, @NotNull String method) throws ProtocolException {
        try {
            connection.setRequestMethod(method);
            return;
        } catch (ProtocolException unsupported) {
            try {
                Field field = HttpURLConnection.class.getDeclaredField("method");
                field.setAccessible(true);
                field.set(connection, method);
                // HTTPS connections hand the request to an inner HttpURLConnection
                Object delegate = delegate(connection);
                if (delegate != null) field.set(delegate, method);
            } catch (ReflectiveOperationException | RuntimeException e) {
                ProtocolException failure = new ProtocolException("can't send " + method + " on this JVM: " + e);
                failure.initCause(e);
                throw failure;
            }
        }
    }

    private static @Nullable Object delegate(HttpURLConnection connection) throws IllegalAccessException {
        for (Class<?> type = connection.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField("delegate");
                field.setAccessible(true);
                return field.get(connection);
            } catch (NoSuchFieldException ignored) {
                // not this class
            }
        }
        return null;
    }
}
