package ing.prometheusreengineer.jsonproxy.test;

import ing.prometheusreengineer.jsonproxy.Http.Exchange;
import ing.prometheusreengineer.jsonproxy.Http.Origin;
import ing.prometheusreengineer.jsonproxy.Http.Req;
import ing.prometheusreengineer.jsonproxy.Http.Res;
import ing.prometheusreengineer.jsonproxy.Json;
import ing.prometheusreengineer.jsonproxy.Match;
import ing.prometheusreengineer.jsonproxy.Rule;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static ing.prometheusreengineer.jsonproxy.test.MatchTest.req;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Each builder on its own; ProxyServerTest runs them through the pipeline. */
class RuleTest {
    private final Req json = req("PUT", "/loadout", "application/json", "{\"slot\": \"hat\"}");
    private final Req text = req("PUT", "/loadout", "text/plain", "not json");

    @Test
    void aRuleWithOnlyMatchesDoesNothingElse() throws Exception {
        Rule rule = new Rule() {
            @Override public boolean matches(Req req) { return true; }
        };
        Res res = Res.text(200, "ok");
        // Its class's simple name, which an anonymous class doesn't have.
        assertEquals("", rule.name());
        assertSame(json, rule.onRequest(json));
        assertNull(rule.respond(json));
        assertSame(res, rule.transform(json, res));
        rule.observe(new Exchange(json, res, null, Origin.UPSTREAM, 1));
    }

    @Test
    void buildersKeepTheirNameAndPredicate() {
        Rule rule = Rule.tap("named", Match.get("/x"), x -> {});
        assertEquals("named", rule.name());
        assertTrue(rule.matches(req("GET", "/x")));
        assertFalse(rule.matches(req("GET", "/y")));
    }

    @Test
    void byteLevelBuilders() throws Exception {
        Req edited = Rule.editRequest("e", Match.any(), r -> r.withBody(new byte[] {1})).onRequest(json);
        assertEquals(1, edited.body().length);

        Res answer = Rule.respond("r", Match.any(), r -> Res.text(201, "made")).respond(json);
        assertEquals(201, answer.status());
        assertEquals("made", answer.bodyText());
        assertEquals("text/plain; charset=utf-8", answer.header("Content-Type").toLowerCase());

        Res rewritten = Rule.rewrite("w", Match.any(), (r, res) -> res.withStatus(418)).transform(json, Res.empty(200));
        assertEquals(418, rewritten.status());

        List<Exchange> seen = new ArrayList<>();
        Exchange exchange = new Exchange(json, Res.empty(204), null, Origin.LOCAL, 3);
        Rule.tap("t", Match.any(), seen::add).observe(exchange);
        assertEquals(1, seen.size());
        assertSame(exchange, seen.get(0));
    }

    @Test
    void editRequestJsonEditsJsonOnly() throws Exception {
        Rule rule = Rule.editRequestJson("e", Match.any(), (r, doc) -> {
            Json.set(doc, "slot", "boots");
            return doc;
        });
        Req edited = rule.onRequest(json);
        assertEquals("boots", edited.jsonObject().get("slot"));
        assertEquals("application/json", edited.header("content-type"));
        assertSame(text, rule.onRequest(text));
        assertSame(json, Rule.editRequestJson("n", Match.any(), (r, doc) -> null).onRequest(json));
    }

    @Test
    void respondJsonAnswers200OrPasses() throws Exception {
        Res answer = Rule.respondJson("r", Match.any(), (r, doc) -> Json.map("echo", Json.get(doc, "slot")))
                .respond(json);
        assertEquals(200, answer.status());
        assertTrue(answer.isJson());
        assertEquals("hat", answer.jsonObject().get("echo"));
        assertNull(Rule.respondJson("p", Match.any(), (r, doc) -> null).respond(json));
    }

    @Test
    void rewriteJsonRewritesJsonOnly() throws Exception {
        Rule rule = Rule.rewriteJson("w", Match.any(), (r, doc) -> {
            Json.object(doc).put("owned", true);
            return doc;
        });
        Res upstream = Res.json(200, Json.map("id", 1L));
        Map<String, Object> out = rule.transform(json, upstream).jsonObject();
        assertEquals(Boolean.TRUE, out.get("owned"));
        assertEquals(1L, out.get("id"));
        Res plain = Res.text(200, "plain");
        assertSame(plain, rule.transform(json, plain));
        assertSame(upstream, Rule.rewriteJson("n", Match.any(), (r, doc) -> null).transform(json, upstream));
    }

    @Test
    void tapJsonSeesTheParsedResponse() throws Exception {
        List<Object> seen = new ArrayList<>();
        Res res = Res.json(200, Json.map("k", "v"));
        Res original = Res.json(200, Json.map("k", "upstream"));
        Exchange exchange = new Exchange(json, res, original, Origin.REWRITTEN, 2);
        Rule.tapJson("t", Match.any(), (x, doc) -> seen.add(doc)).observe(exchange);
        assertEquals(Json.map("k", "v"), seen.get(0));
        // What the exchange keeps besides the response.
        assertEquals(Json.map("k", "v"), exchange.responseJson());
        assertEquals(Json.map("slot", "hat"), exchange.requestJson());
        assertSame(original, exchange.original());
        assertEquals(Json.map("k", "upstream"), exchange.originalJson());
        assertSame(res, new Exchange(json, res, null, Origin.UPSTREAM, 2).original());
        assertEquals(2, exchange.millis());
    }
}
