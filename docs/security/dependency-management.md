# Dependency and vulnerability management

How this repository keeps its dependencies current, how a known weakness is accepted, and the
evidence an auditor can read. It supports ISO/IEC 27001:2022 A.8.8 (management of technical
vulnerabilities), A.8.9 (configuration management), A.8.32 (change management) and A.5.9
(inventory of assets), and SOC 2 CC7.1 (detection of vulnerabilities), CC8.1 (change management)
and CC3.2 (risk assessment). It records what the controls are and where their evidence lives; it
does not claim certification.

## What is tracked, and by what

| Component | Where it is pinned | Tracked by | Gate |
|---|---|---|---|
| Maven dependencies, plugins, Spring Boot | `pom.xml` | Dependabot (`maven`), weekly | `depcheck` (OWASP Dependency-Check), `verify` |
| GitHub Actions | `.github/workflows/*.yml`, SHA-pinned | Dependabot (`github-actions`), weekly | `WorkflowGovernanceTest` |
| Python CLI | `ledger-cli/uv.lock` | Dependabot (`uv`), weekly | CLI job |
| Container images | Compose, local-kind overlay, `AbstractIntegrationTest`, stage 11d table | Renovate, weekly, one PR per image across all four sites | `ContainerImageMatrixTest`, stage 11d (Trivy) |
| Buildpack base images | `pom.xml` (digest-pinned) | Renovate, nightly currency check | `base-image-currency.yml` |
| Production database engines | `deploy/terraform` (`postgres_version`, Azure `version`) | This page (decisions below); not bumped by an image tag | Manual, planned migration |

The Renovate **Dependency Dashboard** issue is the live list of every detected dependency and every
pending update. A dependency that is not on it is not tracked.

## Cadence and clocks

Renovate and Dependabot each run weekly. Renovate's only schedule is the workflow cron
(`.github/workflows/renovate.yml`). The configuration file carries no second schedule window:
GitHub starts scheduled runs hours after their cron time, and a window that the run never falls
inside leaves every update under "Awaiting Schedule" with no pull request filed. That is how the
images drifted for months with both tools running.

Major versions are proposed, never suppressed. Each arrives as its own pull request so that its
diff is the decision. The exception is a version line held by a decision recorded in the table
below, which Renovate is configured not to cross.

## Service levels

| Finding | Fix available | Target |
|---|---|---|
| CRITICAL | yes | merged within 7 days of publication |
| HIGH | yes | merged within 30 days |
| CRITICAL or HIGH | no | exception below, reviewed at least every 30 days |
| A major version | n/a | adopted or held, with the decision recorded below, within one release cycle |

Stage 11d counts only findings with a fix available (`--ignore-unfixed`). A ceiling in that stage
pins drift and does not reduce risk, so a ceiling is never raised without a row in the register
below.

## Decisions

| Component | Decision | Reason | Decided |
|---|---|---|---|
| PostgreSQL (compose, kind, Testcontainers) | Track 18; Renovate does not propose 19 | Current supported major with a long support window; 19 is a first-year release | 2026-12-21 |
| PostgreSQL (production, `deploy/terraform`) | Held at 16 until a planned migration | An engine major upgrade needs a rehearsed procedure and a rollback; an image bump does not perform one | 2026-12-21 |

## Accepted exceptions (the register)

An exception is a finding that is accepted for a stated time, not a finding that is forgotten.
Every row names the component, what is accepted, why, what limits the exposure meanwhile, an owner,
the date it was opened and a review date no more than 90 days after it. `DependencyRegisterTest`
fails the build when a review date has passed or a row is incomplete, so an exception cannot
become permanent by neglect. Renewing one needs a new row with a new reason, not a changed date.

| ID | Component | Accepted finding | Why | Compensating control | Owner | Opened | Review by |
|---|---|---|---|---|---|---|---|
| EX-001 | `postgres` (compose, kind, tests) | Fixable CRITICAL/HIGH above zero (ceiling in stage 11d) | The tag is rolling; the fix arrives with the move to 18 | Local, test and kind stack only; no production traffic; not exposed beyond loopback | ffroliva | 2026-12-21 | 2027-01-18 |
| EX-002 | `redis` (compose, kind, tests) | Fixable CRITICAL/HIGH above zero (ceiling in stage 11d) | The tag is rolling; the fix arrives with the move to 8 | Local, test and kind stack only; loopback | ffroliva | 2026-12-21 | 2027-01-18 |
| EX-003 | `keycloak` (compose, kind, tests) | Fixable CRITICAL/HIGH above one (ceiling in stage 11d) | Patch release available and tracked in the image update | Local and test identity provider only; test realm with test credentials | ffroliva | 2026-12-21 | 2027-01-18 |
| EX-004 | `otel/opentelemetry-collector-contrib` (compose) | Fixable CRITICAL/HIGH above one (ceiling in stage 11d) | Newer release available and tracked in the image update | Compose only; receives telemetry from the local application | ffroliva | 2026-12-21 | 2027-01-18 |
