package ing.prometheusreengineer.jsonproxy;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * What the proxy's log may show of a request. Logs get pasted into bug reports, so secrets stay out: query values
 * (tokens ride there, like a Minecraft server join's) and credential headers are replaced by {@link #HIDDEN}.
 */
public final class Redact {
    public static final String HIDDEN = "***";
    private static final List<String> CREDENTIAL_HEADERS = Arrays.asList(
            "authorization", "proxy-authorization", "cookie", "set-cookie", "x-api-key");

    private Redact() {}

    /** {@code path?a=1&b} as {@code path?a=***&b}: the keys stay, so the log still says what was asked. */
    public static @NotNull String target(@NotNull String path, @Nullable String query) {
        if (query == null || query.isEmpty()) return path;
        StringBuilder out = new StringBuilder(path).append('?');
        String[] pairs = query.split("&", -1);
        for (int i = 0; i < pairs.length; i++) {
            if (i > 0) out.append('&');
            int eq = pairs[i].indexOf('=');
            out.append(eq < 0 ? pairs[i] : pairs[i].substring(0, eq + 1) + HIDDEN);
        }
        return out.toString();
    }

    /** The header's values, or {@link #HIDDEN} for a credential. */
    public static @NotNull List<String> header(@NotNull String name, @NotNull List<String> values) {
        return CREDENTIAL_HEADERS.contains(name.toLowerCase(Locale.ROOT)) ? Collections.singletonList(HIDDEN) : values;
    }
}
