# Security controls and their evidence

This page names the technological controls of ISO/IEC 27001:2022, Annex A.8, for which this
repository holds evidence in its own code, and the security points that are open. It shows alignment
with those controls. It does not claim compliance or certification, and nobody outside the project
has reviewed it.

A control that is not listed has no evidence here. That does not mean that it does not apply. A listed
control is covered only as far as its sentence says.

`ControlsRegisterTest` reads both tables on every pull request, in the `unit` job of `ci.yml`. It fails
when a cited test or workflow job does not exist, when an open point lacks a severity, a decision or a
valid end date, and when a section or a row cannot be read. It proves that the evidence exists; the
cited tests and jobs prove the behaviour when they run. A class whose name ends in `IT` runs against real
Postgres, Redis, Kafka and Keycloak containers in the `integration` job.

## Controls

| Control | Title | What the service does | Evidence |
|---|---|---|---|
| A.8.3 | Information access restriction | In the `full` profile, a caller reads the balance and the history of their own accounts only, and a role limits who may record a movement or read the audit trail. | `SecurityConfigIT#aValidTokenForTheWrongOwnerIsForbidden`, `SecurityConfigIT#aValidTokenForTheWrongOwnerCannotPageTheHistory`, `RoleAuthorizationIT#aReaderMayNotMoveMoney`, `RoleAuthorizationIT#aReaderIsRefusedTheTrail` |
| A.8.5 | Secure authentication | In the `full` profile, a request needs a bearer token that the configured issuer signed for this service; the service stores no user password. | `SecurityConfigIT#anUnauthenticatedRequestIsRefused`, `SecurityConfigIT#aTokenThisIssuerDidNotMintIsRefused`, `AudienceValidationIT#aTokenForADifferentAudienceIsRefused` |
| A.8.8 | Management of technical vulnerabilities | The pipeline scans the application image, the backing-service images and the Maven dependencies, and an accepted finding expires on its review date. | `ci.yml#security`, `depcheck.yml#depcheck`, `DependencyRegisterTest#noAcceptedExceptionIsPastItsReviewDate` |
| A.8.9 | Configuration management | Container images have one version in every file that names them, the trusted proxy address matches the deployed one, and a nightly job compares the pinned base images with their source. | `ContainerImageMatrixTest#everyImageAgreesAcrossEverySiteThatNamesIt`, `ProxyAddressPinTest#traefikIsPinnedToTheAddressTheApplicationTrusts`, `base-image-currency.yml#currency` |
| A.8.15 | Logging | Each ledger event reaches an audit trail that the service only appends to. The trail names the acting user, has no gaps after its consumer was stopped, and is open to the auditor role only. | `KafkaAuditModuleIT#aStoppedConsumerCatchesUpWithoutGapsOrDuplicates`, `SecurityConfigIT#anAdminRecordsACrossAccountMovementAndTheAuditTrailAttributesItToHim`, `SecurityConfigIT#theAuditTrailIsRefusedToAnOrdinaryToken` |
| A.8.24 | Use of cryptography | A Merkle proof over the hashes of an account's events shows a changed event, and the edge proxy serves HTTPS with a certificate that the end-to-end suite verifies. | `MerkleTreeTest#aForgedLeafFailsVerification`, `MerkleTreeTest#alteringAnyLeafChangesTheRoot`, `ci.yml#e2e` |
| A.8.29 | Security testing in development and acceptance | A pull request gets a passive scan of the running service, a passive scan of the API contract, and a static analysis with a quality gate. The analysis is skipped, with a warning, where its token is absent. | `ci.yml#zap`, `ci.yml#zap-api`, `ci.yml#sonar` |
| A.8.31 | Separation of development, test and production environments | The unauthenticated `standalone` profile refuses to start with the settings of the `full` profile or in a deployment that is classed as production. | `FailClosedGuardTest#refusesFullShapedConfigUnderStandalone`, `TenantProvenanceGuardTest#standaloneRefusesToStartUnderAProductionDeploymentClass` |

Accepted vulnerabilities have a register of their own, in
[`dependency-management.md`](dependency-management.md).

## Open points

Each point is a known limit that the linked document already describes. The severity is the
project's own judgement for the use that exists today: a local stack and the pipeline, with no
production deployment. A decision holds until its end date and is then taken again. The nightly
`controls-register` job in `base-image-currency.yml` fails when a date has passed; a pull request does
not. A closed point leaves the table in the commit that closes it, and its number is not used again.

| ID | Open point | Severity | Reason | Decision | Decision ends |
|---|---|---|---|---|---|
| TLC-001 | TLS ends at the edge proxy. The connections from there to the service, and from the service to Postgres, Redis and Kafka, are plaintext. | Medium | A service mesh is the tool for it, and none is in scope ([`security-material.md`](../security-material.md), [spec §6.4a](../spec.md)). | Accept: for the local stack and the pipeline only. A production deployment needs a new decision first. | 2027-03-31 |
| TLC-002 | An access token is a plain bearer token. It is not bound to the client that requested it, so whoever holds it can use it until it expires. | Medium | Sender-constrained tokens (DPoP) are adopted in the specification and not built ([spec §7.2](../spec.md)). | Accept: until the service has a client outside the test fixtures. | 2027-03-31 |
| TLC-003 | The root of a Merkle proof is not published outside the deployment. Someone who can rewrite the events and recompute the root leaves no difference to find. | Medium | An external anchor is the upgrade, and it is not built ([spec §2.6](../spec.md)). | Accept: a proof attests only to this system's own log, and the specification says so. | 2027-03-31 |
| TLC-004 | The image scans do not count a vulnerability that has no fix yet, so a green build can contain one. | Medium | A finding without a fix would keep the required check red with no action to take ([`dependency-management.md`](dependency-management.md)). | Accept: the finding blocks the build as soon as a fix is published. | 2027-03-31 |
| TLC-005 | The API scan is passive and sends the path templates unfilled, so it checks the headers and the error answers of each route and not its data paths. | Low | An active scan is excluded by choice, and the contract holds no values that lead to an existing account ([spec §12.1](../spec.md)). | Accept: the integration suite tests the behaviour of the data paths. | 2027-03-31 |
