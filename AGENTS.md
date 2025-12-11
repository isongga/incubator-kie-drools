# Repository Guidelines

## Project Structure & Modules
- Root `pom.xml` is the Maven aggregator; modules such as `drools-*`, `kie-*`, `efesto`, and `bom` are independent builds that inherit shared parents in `build-parent`.
- Source and unit tests live in each module under `src/main/java` and `src/test/java`; integration or system tests live beside them as `*IT`.
- Shared test utilities are in `drools-legacy-test-util` and `kie-test-util`; cross-module coverage aggregation sits in `drools-test-coverage`.
- Distribution artifacts and scripts live in `drools-distribution` and `script/`; documentation is under `drools-docs` and `aidocs`.

## Build, Test, and Development Commands
- Quick local loop: `make build-quickly` (Maven clean install with `-Dquickly`).
- Full build + verification: `make build` or `make test` (runs `mvn clean verify`).
- Unit-test focus: `make quick-test` (`-DquickTests` skips heavy suites).
- Locale-sensitive suites: append `-Ptest-en` or `-DTestEn` when your machine is not `en_US`.
- Dependency view: `make tree` (runs `mvn dependency:tree`).

## Coding Style & Naming Conventions
- Java 11+ style, 4-space indentation, and standard Maven directory layout.
- Prefer descriptive package names following module domain (e.g., `org.drools.core.*`).
- Tests use `*Test` for unit scope and `*IT` for integration; keep fixture/helper classes in `test` packages.
- Run formatters and static checks provided by modules; honor existing imports/orderings rather than reflowing entire files.

## Testing Guidelines
- Primary framework: JUnit (vintage and Jupiter) with Maven Surefire/Failsafe; use module-level profiles instead of custom runners.
- Add targeted regression tests near the code you touch; avoid new, slow cross-module suites unless required.
- When adding locale-sensitive assertions, document the expected locale or guard with the `test-en` profile.

## Commit & Pull Request Guidelines
- Commit messages mirror existing history: short imperative summaries, often prefixed with issue keys (e.g., `[KIE-XXXX] Fix ...`); avoid long bodies unless clarifying behavior changes.
- Keep PRs focused by module; note affected modules and risk areas in the description, and link Jira/GitHub issues.
- Provide repro steps and new commands when changing build/test flows; include screenshots only for docs or user-facing changes.
- Rebase rather than merge from `main` before requesting review; ensure `make build-quickly` passes at minimum.

## Security & Configuration Tips
- Avoid committing generated artifacts or secrets; check scripts under `.ci/` for environment variables before running release tasks.
- Prefer module-local configuration over root changes; discuss BOM or parent version bumps in PR notes because they affect the whole tree.
