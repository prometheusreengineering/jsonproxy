# jsonproxy

`ing.prometheusreengineer:jsonproxy:2.0.1`

A loopback reverse proxy where bodies are JSON documents, not bytes. No GSON, no
schema, no model classes: `Json` parses arbitrary blobs into plain
`Map`/`List`/`String`/`Number`/`Boolean` and writes them back.

[![Discord](https://img.shields.io/discord/1197794960985043034?style=for-the-badge&label=Discord&color=rgb(88%2C%20101%2C%20242)%20)](https://discord.gg/BFDWmPfmXg)
[![Unit tests](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fprometheusreengineering%2Fjsonproxy%2Fbadges%2Funit-tests.json&style=for-the-badge)](https://github.com/prometheusreengineering/jsonproxy/actions/workflows/unit-tests.yml)
[![Coverage](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fprometheusreengineering%2Fjsonproxy%2Fbadges%2Fcoverage.json&style=for-the-badge)](https://github.com/prometheusreengineering/jsonproxy/actions/workflows/unit-tests.yml)

## Use it

```kotlin
repositories {
    maven("https://maven.prometheusreengineer.ing")
}

dependencies {
    implementation("ing.prometheusreengineer:jsonproxy:2.0.1")
}
```

```java
new ProxyServer(new ProxyServer.Config()
        .port(8099)
        .upstream("https://api.example.com")
        .routePrefix("/v2")          // stripped before rules match
        .rules(MyRules.ALL)).start();
```

## Java 8 and newer

The jar is Java 8 bytecode, so it runs in any game from Minecraft 1.8.9 on. Upstream
requests go through `java.net.http` on Java 11+ and through `HttpURLConnection` on
Java 8, which sends PATCH by setting the connection's method field (allowed on 8).
`-Djsonproxy.upstream=urlconnection` (or `httpclient`) picks one by hand.

## The rule pipeline

Every rule whose `matches()` passes takes part; there is no first-match-wins
except where a rule deliberately answers.

| phase | signature             | behaviour                                                                                                                             |
|-------|-----------------------|---------------------------------------------------------------------------------------------------------------------------------------|
| 1     | `onRequest(req)`      | Edit the outgoing request. Chained — each rule sees the previous output.                                                              |
| 2     | `respond(req)`        | Answer it yourself. First non-null wins — no later rule's `respond` runs and nothing is sent upstream; **`null` means "not mine"**, which is why writes pass through by default. |
| 3     | `transform(req, res)` | Edit the response. Chained.                                                        |
| 4     | `observe(exchange)`   | Read-only tap. Every matching rule, always — upstream, local, or failed.                                                              |

A rule that throws is logged and skipped; it never breaks the request.
`Exchange` carries both what the client received and, when a rule changed it,
the untouched `upstream()` response.

```java
// read data out of a GET, parsed
Rule.tapJson("watch-profile", Match.get("/profile/me"), (x, json) ->
        store(Json.get(json, "uuid"), Json.get(json, "username"))),

// edit a request body before it leaves the machine
Rule.editRequestJson("scrub", Match.put("/presence/me/location"), (req, json) -> {
    Json.set(json, "server", "redacted.example");
    return json;              // mutate in place and return it; null = leave alone
}),

// answer it yourself (any method)
Rule.respondJson("echo", Match.route("/poc/echo"), (req, json) ->
        Json.map("echo", json, "served_by", "my-mod")),

// cancel *some* writes, let the rest through
Rule.respondJson("guard", Match.put("/presence/me/status"), (req, json) ->
        "INVISIBLE".equals(Json.get(json, "status")) ? Json.map("ok", true) : null),

// edit what upstream said
Rule.rewriteJson("tag", Match.get("/geo"), (req, json) -> { Json.set(json, "via", "proxy"); return json; }),
```

`Match` matches on `Req.route()` with globs (`*` within a segment, `**` across) and
composes with `.and()`/`.or()`/`.negate()`; it also has `jsonEquals(path, value)`
and `bodyContains`. Byte-level builders (`respond`, `rewrite`, `editRequest`, `tap`)
exist for non-JSON traffic. For anything fancier, implement `Rule` directly.

`Json` has `parse`/`tryParse`/`write`/`pretty`/`map`/`object`/`array` plus dotted-path
`get(doc, "location.city")` and `set(doc, "items[0].id", v)`.

## Getting data out

`Captures::record` is a ready-made tap: newest-per-route in memory
(`Captures.latest("get.profile.me")`, `latestJson(...)`) and a JSON envelope per
exchange under `captures/` holding method, target, status, origin, timing, the
request body, response headers, the response — and `upstream_response` when a
rule changed it.

Logs and captures get pasted into bug reports, so they never hold secrets:
query values are written as `***` (`/has-joined/name?token=***`), and so are
credential headers (`Authorization`, `Cookie`, `Set-Cookie`, ...). Bodies are
kept as they are.

Control endpoints are matched before the rules and never forwarded.

## Disclaimer

This project is intended for educational purposes only. We are not responsible for any damage caused by this project.

Prometheus is not affiliated with or endorsed by Mojang, Microsoft, or any client or mod its patches target, or their
developers.

## License

AGPL-3.0-or-later © Prometheus Reengineering
