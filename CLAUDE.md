# CLAUDE.md

jsonproxy: a loopback reverse proxy whose rules see bodies as parsed JSON (`ing.prometheusreengineer:jsonproxy`). The
README shows the API and the rule pipeline; [CONTRIBUTING.md](CONTRIBUTING.md) has the commit style (Conventional
Commits), releasing and the project's AI policy.

[minecraft-dawn](https://github.com/prometheusreengineering/minecraft-dawn) shades it in and renames its package
(`ing.prometheusreengineer.minecraft.dawn.shadow.jsonproxy`): the Prometheus loader adds a patch's jar as it is and
loads no nested jars. So it runs inside every game Dawn runs in, and a change reaches players with Dawn's next release
built against it.

## Layout

`src/main/java/ing/prometheusreengineer/jsonproxy/`

- `ProxyServer`: the JDK's `com.sun.net.httpserver` on 127.0.0.1. Each request goes through the rules in four phases
  (`onRequest`, `respond`, `transform`, `observe`; the README's table), is sent upstream unless a rule answered, and is
  logged as one line. `/__proxy/...` are control endpoints, matched before the rules and never forwarded. `main` runs
  it as a pass-through logger.
- `Config`: port (0 = any free one), upstream, a route prefix stripped before rules match, `offline` (nothing is sent
  upstream), verbose, the rules, the log label and the capture folder.
- `Rule`: the interface and its builders (`tapJson`, `respondJson`, `rewriteJson`, `editRequestJson` and the byte-level
  ones). A rule that throws is logged and skipped.
- `Match`: predicates on `Req.route()` with globs (`*` within a segment, `**` across), methods, `jsonEquals`,
  `bodyContains`.
- `Json`: parses into plain `Map`/`List`/`String`/`Number`/`Boolean`/`null` and writes them back; dotted paths for
  `get`/`set`. No Gson: the games' Gson versions differ.
- `Captures`: the newest exchange per route in memory, and a JSON file per exchange under the capture folder.
- `Redact`: query values and credential headers as `***`, for every log line and capture.
- `Http`: the values the rules see: `Req`, `Res` and `Exchange` (what the client got, and the untouched `upstream()`
  response when a rule changed it). Bodies are bytes, parsed as JSON on demand.
- `Upstream`: how a request reaches upstream. `Upstream.create()` picks `java11/HttpClientUpstream`
  (`src/main/java11`, compiled with `--release 11` and loaded by name only on Java 11+) or `UrlConnectionUpstream`
  (Java 8; sends PATCH by setting `HttpURLConnection`'s method field). `-Djsonproxy.upstream=httpclient|urlconnection`
  picks one by hand.

## Rules

- **Java 8** in `src/main/java`: no `var`, `List.of`, records or other post-8 API. Minecraft 1.8.9-1.16 runs on 8.
  `java.net.http` only in `src/main/java11`, which nothing references directly.
- **Log4j is `provided`**, at 2.0-beta9, the oldest a game ships (1.8.9): compiling against it only allows methods
  every newer one has. No other runtime dependency (the JetBrains annotations are compile-time only).
- **Never break a request.** A rule's exception is logged and the rule skipped; a failed upstream is a 502 to the
  client, and `observe` still runs.
- **No secrets in logs or captures.** Request targets and headers go through `Redact`. Bodies are kept as they are.
- **API:** only add to it in a minor or patch version; changes and removals need a major one (`refactor!:`), since
  projects pin a version.

## Building / checking

- Maven isn't on PATH on this machine. IntelliJ bundles it at
  `C:/Program Files/JetBrains/IntelliJ IDEA 2025.3/plugins/maven-plugin/lib/maven3/bin/mvn`. Building needs JDK 9+
  (`--release`; `src/main/java11` 11+), and CI uses 25. The tests are Java 8 code too, and run on a Java 8 JVM with
  `mvn verify -Djvm=<jdk 8>/bin/java`: there the proxy has only `UrlConnectionUpstream`.
- `mvn verify` runs the JUnit 5 tests, the JaCoCo report (`target/site/jacoco/`, report only: no minimum) and the
  javadoc (`doclint`). `-DexcludedGroups=network` leaves out `HttpbinProxyTest`, which goes through the real
  httpbin.org and skips itself when that's unreachable. `UpstreamTest` runs a local upstream once through each client.
- The tests' `--add-opens` go through `JDK_JAVA_OPTIONS`, not `argLine`: Java 8 refuses the option but ignores the variable.

## CI

`.github/workflows/unit-tests.yml` runs on pushes to `master` and on pull requests, forks included: no account, token
or secret.

- **Unit tests:** `mvn verify` on Linux and Windows, each with the tests on Java 8 (`-Djvm`) and on 25. JDK 25 always compiles.
- **Coverage:** each run reported against the classes it compiled, from both source roots (`SOURCES`,
  comma-separated), then merged by source line (`coverage_report.py`).
- **Reporting:** `pr-report.yml` (on `workflow_run`, so it only runs from `master`) posts one embed per run to Discord's CI channel (`pr_report.py discord`, with the org secret `DISCORD_CI_WEBHOOK`; nothing without it) and the Tests and Coverage check
  runs on the commit, with no pull request comments, and `master` runs push the unit tests and coverage badges to the
  orphan `badges` branch.
- A push to `master` whose code a successful run already tested, usually a merge, skips every job (`duplicates`). A new
  push to a pull request cancels its run in progress. The JaCoCo jars are cached by version (`actions/cache`), since
  Maven Central sometimes answers CI with 404 or 429.
- `coverage_report.py` and `pr_report.py` (the `ci` action), the `duplicates` step (`skip-duplicates`) and what `pr-report.yml` does (`report.yml`) come from [prometheusreengineering/.github](https://github.com/prometheusreengineering/.github): change them there, never here. The `paths-ignore` list is the standard one in its GUIDELINES.md.
- `release.yml`, on a pushed `v*.*.*` tag: deploys that version to the Prometheus Maven repo and GitHub Packages, and
  creates the GitHub release with `.github/release-notes/<tag>.md` (see CONTRIBUTING). It needs the
  `MAVEN_REPO_DEPLOY_KEY` secret.
