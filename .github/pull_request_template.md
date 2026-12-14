<!-- Title: Conventional Commits, e.g. `fix(match): match a trailing slash` or `feat: add Json.remove`. -->

## What and why

<!-- What this changes, and the problem it solves. Link the issue: "Fixes #123". -->

## How it was tested

<!-- `mvn verify` runs the tests and the coverage report. Say what else you checked: in a project built against this
branch (`mvn install`), or on Java 8. -->

## Checklist

- [ ] `mvn verify` passes, and the new code has tests.
- [ ] Main code targets Java 8 (no `var`, `List.of`, records, ...) and compiles against Log4j 2.0-beta9; only
      `src/main/java11` uses `java.net.http`.
- [ ] Public API was only added to, unless this is a major version.
- [ ] Logs and captures still never hold secrets (query values, credential headers).
- [ ] I followed the [AI policy](https://github.com/prometheusreengineering/jsonproxy/blob/master/CONTRIBUTING.md#ai): I wrote or understand every line, and I'm the one discussing
      this PR.
