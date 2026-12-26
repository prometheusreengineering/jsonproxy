# Contributing

Want help contributing? Join the [Discord](https://discord.gg/BFDWmPfmXg)!

## Code Contributions

jsonproxy is a loopback reverse proxy whose rules see request and response bodies as parsed JSON. The Prometheus
patches use it to change what a game and its backend say to each other:
[minecraft-dawn](https://github.com/prometheusreengineering/minecraft-dawn) shades it in under its own package.

[CLAUDE.md](CLAUDE.md) has the details: how a request goes through the proxy, what each class does, and the rules.

Please use [Conventional Commits](https://www.conventionalcommits.org/en/v1.0.0/) in your pull request titles.

### Building and testing

Use JDK 11 or newer (CI uses 25): the library and its tests are Java 8 bytecode, except `src/main/java11`. If `mvn` isn't on your PATH,
IntelliJ's bundled Maven works.

```
mvn verify                          # JUnit 5 tests, the coverage report (target/site/jacoco/index.html) and the javadoc
mvn verify -DexcludedGroups=network # without the tests that talk to httpbin.org
mvn verify -Djvm=<jdk 8>/bin/java   # with the tests on Java 8, as CI also runs them
mvn install                         # into ~/.m2, where a project can build against an unreleased version
```

The tests run a local upstream on the loopback address, once through each upstream client (`java.net.http` and
`HttpURLConnection`, the one Java 8 uses). `HttpbinProxyTest` also goes through the real httpbin.org, and skips itself
when that's unreachable.

On every pull request, CI runs `mvn verify` on Linux and Windows, with the tests on Java 8 and 25. The Tests and Coverage checks on the pull request
show the results, and the Coverage check marks the lines your change added that no test ran. No account is involved,
so pull requests from forks run it too.

### Rules

[CLAUDE.md](CLAUDE.md#rules) has all of them; the ones that matter most:

- Java 8 in `src/main/java`: no `var`, `List.of`, records and so on. `java.net.http` only in `src/main/java11`.
- Log4j is the game's: compile against the oldest one a game ships (2.0-beta9). No other dependencies.
- A rule that throws is logged and skipped: nothing a rule does may break the request.
- Logs and captures never hold secrets: request targets and headers go through `Redact`.

### Releasing

Write the release notes in `.github/release-notes/v<version>.md` (in [the pattern every release follows](https://github.com/prometheusreengineering/.github/blob/main/RELEASE_NOTES.md)), bump the version in `pom.xml` and the README's Usage,
commit, then push a tag like `v2.0.2`. The release workflow builds and tests that version (the tag sets it), deploys it
to the Prometheus Maven repo (maven.prometheusreengineer.ing) and GitHub Packages, and creates the GitHub release with
the jars and those notes (GitHub's generated ones if the file is missing). Run again, it skips what's already deployed
and attaches the jars again. Then update the version the projects that use it (Dawn's `jsonproxy.version`) depend on.

### AI

The use of AI-generated code is allowed so long as
 - It is used alongside human-generated code (fully vibe-coded PRs are not allowed)
 - You are the one creating and discussing the PR. We do not want to talk to your agent.
 - You are able to explain the code your agent has written as if you wrote it.
