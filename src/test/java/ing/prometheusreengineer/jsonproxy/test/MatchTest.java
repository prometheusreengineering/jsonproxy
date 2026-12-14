package ing.prometheusreengineer.jsonproxy.test;

import ing.prometheusreengineer.jsonproxy.Http.Req;
import ing.prometheusreengineer.jsonproxy.Match;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchTest {
    static Req req(String method, String route, String contentType, String body) {
        Map<String, List<String>> headers = contentType == null
                ? Collections.emptyMap()
                : Collections.singletonMap("content-type", Collections.singletonList(contentType));
        return new Req(method, "/v2" + route, route, null, headers, body.getBytes(StandardCharsets.UTF_8));
    }

    static Req req(String method, String route) {
        return req(method, route, null, "");
    }

    @Test
    void oneStarStaysInASegmentTwoCrossThem() {
        Predicate<Req> one = Match.route("/users/*/profile");
        assertTrue(one.test(req("GET", "/users/42/profile")));
        assertFalse(one.test(req("GET", "/users/42/x/profile")));
        assertFalse(one.test(req("GET", "/users/42/profile/more")));

        Predicate<Req> two = Match.route("/users/**");
        assertTrue(two.test(req("GET", "/users/42/x/profile")));
        assertFalse(two.test(req("GET", "/user")));
    }

    @Test
    void routesCompareCaseInsensitivelyAndLiterally() {
        assertTrue(Match.route("/Profile/Me").test(req("GET", "/profile/me")));
        // Regex characters in a glob are literal.
        Predicate<Req> literal = Match.route("/a.b/(x)+[y]{z}|$^-?\\");
        assertTrue(literal.test(req("GET", "/a.b/(x)+[y]{z}|$^-?\\")));
        assertFalse(Match.route("/a.b").test(req("GET", "/axb")));
    }

    @Test
    void methodsMatchTheirVerbOnly() {
        assertTrue(Match.get("/x").test(req("get", "/x")));
        assertFalse(Match.get("/x").test(req("POST", "/x")));
        assertTrue(Match.put("/x").test(req("PUT", "/x")));
        assertTrue(Match.post("/x").test(req("POST", "/x")));
        assertTrue(Match.patch("/x").test(req("PATCH", "/x")));
        assertTrue(Match.delete("/x").test(req("DELETE", "/x")));
        assertFalse(Match.delete("/x").test(req("DELETE", "/y")));
        assertTrue(Match.method("OPTIONS").test(req("options", "/anything")));
        assertTrue(Match.any().test(req("HEAD", "/")));
    }

    @Test
    void bodyPredicates() {
        Req json = req("PUT", "/x", "application/json; charset=utf-8", "{\"slot\": {\"id\": 7}, \"name\": \"hat\"}");
        assertTrue(Match.bodyContains("hat").test(json));
        assertFalse(Match.bodyContains("boots").test(json));
        assertTrue(Match.jsonEquals("slot.id", 7L).test(json));
        assertFalse(Match.jsonEquals("slot.id", 8L).test(json));
        assertTrue(Match.jsonEquals("missing", null).test(json));
        assertTrue(Match.jsonBody().test(json));
        assertFalse(Match.jsonBody().test(req("PUT", "/x", "text/plain", "{}")));
        assertFalse(Match.jsonBody().test(req("PUT", "/x")));
    }
}
