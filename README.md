# jsonproxy

`ing.prometheusreengineer:jsonproxy:1.1.0`

A loopback reverse proxy where bodies are JSON documents, not bytes. No GSON, no
schema, no model classes: `Json` parses arbitrary blobs into plain
`Map`/`List`/`String`/`Number`/`Boolean` and writes them back.

[![Discord](https://img.shields.io/discord/1197794960985043034?style=for-the-badge&label=Discord&color=rgb(88%2C%20101%2C%20242)%20)](https://discord.gg/BFDWmPfmXg)

## Use it

```kotlin
repositories {
    maven("https://maven.prometheusreengineer.ing")
}

dependencies {
    implementation("ing.prometheusreengineer:jsonproxy:1.1.0")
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

## `Env.setenv(name, value)`

Sets an environment variable inside the running JVM, no flags and no agent.
`System.getenv` never touches libc (`ProcessEnvironment` snapshots `environ()` at
class-init), so a JNI `setenv` would be invisible; this unwraps the live
`Collections$UnmodifiableMap` with `Unsafe` and writes through the backing map.
Mutating in place rather than swapping the static field keeps map identity stable,
so handles taken earlier stay valid and JIT-folded reads of the `static final`
field can't go stale. `trySetenv` is the non-throwing variant.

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

Control endpoints are matched before the rules and never forwarded.

## Disclaimer

This project is intended for educational purposes only. We are not responsible for any damage caused by this project.

## License

GPLv3 © Prometheus Reengineering
