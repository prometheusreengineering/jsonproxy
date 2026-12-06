package ing.prometheusreengineer.jsonproxy.test;

import ing.prometheusreengineer.jsonproxy.Redact;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RedactTest {
    @Test
    void queryValuesAreHiddenAndKeysKept() {
        assertEquals("/has-joined/name?token=***", Redact.target("/has-joined/name", "token=abc123"));
        assertEquals("/x?a=***&flag&b=***&c=***", Redact.target("/x", "a=1&flag&b=&c=x=y"));
    }

    @Test
    void noQueryIsJustThePath() {
        assertEquals("/x", Redact.target("/x", null));
        assertEquals("/x", Redact.target("/x", ""));
    }

    @Test
    void credentialHeadersAreHiddenWhateverTheirCase() {
        assertEquals(Collections.singletonList("***"), Redact.header("Authorization", Arrays.asList("Bearer secret")));
        assertEquals(Collections.singletonList("***"), Redact.header("set-cookie", Arrays.asList("a=1", "b=2")));
        assertEquals(Arrays.asList("application/json"), Redact.header("Content-Type", Arrays.asList("application/json")));
    }
}
